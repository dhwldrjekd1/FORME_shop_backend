package com.forme.shop.member.service;

import com.forme.shop.common.security.SecurityUtil;
import com.forme.shop.common.util.GradeCalculator;
import com.forme.shop.config.jwt.JwtUtil;
import com.forme.shop.config.jwt.TokenBlacklistService;
import com.forme.shop.member.dto.MemberRequestDto;
import com.forme.shop.member.dto.MemberResponseDto;
import com.forme.shop.member.entity.Member;  // 반드시 우리 Member 클래스 import
import com.forme.shop.member.repository.MemberRepository;
import com.forme.shop.order.entity.Orders;
import com.forme.shop.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

@Slf4j
@Service                          // 스프링 빈으로 등록, 비즈니스 로직 담당
@RequiredArgsConstructor          // Lombok: final 필드를 생성자 주입으로 자동 처리
@Transactional(readOnly = true)   // 기본적으로 읽기 전용 트랜잭션 (조회 성능 최적화)
public class MemberService {

    private final MemberRepository memberRepository;
    private final OrderRepository orderRepository;
    private final PasswordEncoder passwordEncoder;  // BCrypt 암호화

    // 회원가입
    // @Transactional: 데이터 변경이 있으므로 쓰기 트랜잭션 적용
    @Transactional
    public MemberResponseDto register(MemberRequestDto.Register dto) {

        // 이메일 중복 체크 (대소문자 무시, 활성 회원만 — MemberRepository.
        // existsByEmailIgnoreCaseAndIsActiveTrue 참고). 탈퇴한 회원의 이메일은 새 계정으로
        // 재가입할 수 있게 허용한다(정책 결정 — 탈퇴 기록/주문이력은 예전 계정에 그대로 남고,
        // 재가입은 완전히 별개의 새 계정이 된다). isActive 조건 없이 전체를 봤다면 탈퇴한
        // 회원의 이메일이 영구히 재사용 불가능했을 것(다른 방향에서 버그를 찾다가 발견).
        if (memberRepository.existsByEmailIgnoreCaseAndIsActiveTrue(dto.getEmail())) {
            throw new IllegalArgumentException("이미 사용 중인 이메일입니다.");
        }

        // 빌더 패턴으로 Member 엔티티 생성
        // 비밀번호는 BCrypt로 암호화해서 저장
        Member member = Member.builder()
                .email(dto.getEmail())
                .password(passwordEncoder.encode(dto.getPassword()))
                .name(dto.getName())
                .phone(dto.getPhone())
                .address(dto.getAddress())
                .height(dto.getHeight())
                .weight(dto.getWeight())
                .fit(dto.getFit())
                .build();

        // DB에 저장 후 DTO로 변환해서 반환. 위의 existsByEmail 확인과 이 save() 사이에 같은
        // 이메일로 동시에 들어온 다른 가입 요청이 먼저 커밋되면(둘 다 중복확인을 통과하는 TOCTOU),
        // email 컬럼의 DB 유니크 제약이 실제 중복 저장은 막아주지만 그 경우 예외가 날것의 500으로
        // 노출된다 — 다른 이메일을 쓰라는 안내로 바꿔준다.
        try {
            return MemberResponseDto.from(memberRepository.save(member));
        } catch (DataIntegrityViolationException e) {
            throw new IllegalArgumentException("이미 사용 중인 이메일입니다.");
        }
    }

    // 회원 단건 조회 (마이페이지)
    public MemberResponseDto getMember(Long id) {
        return MemberResponseDto.from(findSelfOrAdminMember(id));
    }

    // "회원 id로 대상을 찾되, 본인 것이거나 관리자일 때만 결과를 내어준다"를 한 번에 처리한다.
    // 대상을 먼저 조회해서 없으면 400, 있는데 내 게 아니면 403을 따로 응답하면(예전 코드),
    // 로그인만 한 상태로 남의 id를 넣어봤을 때 그 응답 차이만으로 유효한 회원 id를 하나씩
    // 찾아낼 수 있는 열거(enumeration) 통로가 생긴다. 그래서 관리자가 아니면 "존재하지 않음"과
    // "존재하지만 내 게 아님"을 구분하지 않고 항상 같은 403 하나로만 응답한다 — 이 프로젝트
    // 곳곳에서 memberId를 받는 다른 서비스(장바구니/주문/찜/Q&A/게시판·댓글)도 전부 이 메서드를
    // 통해 회원을 조회하도록 해서 같은 열거 통로가 반복해서 생기지 않게 한다.
    public Member findSelfOrAdminMember(Long id) {
        Member member = memberRepository.findById(id).orElse(null);
        if (SecurityUtil.isAdmin()) {
            if (member == null) {
                throw new IllegalArgumentException("존재하지 않는 회원입니다.");
            }
            return member;
        }
        if (member == null || !SecurityUtil.isSelf(member.getEmail())) {
            throw new AccessDeniedException("본인의 정보만 접근할 수 있습니다.");
        }
        return member;
    }

    private final JwtUtil jwtUtil;  // 필드에 추가
    private final TokenBlacklistService tokenBlacklistService;
    private final LoginAttemptService loginAttemptService;

    // 로그인
    // 응답에 token + 회원 식별/표시 정보 포함 (프론트가 마이페이지·Q&A 작성 등에 사용)
    @Transactional(readOnly = true)
    public Map<String, Object> login(MemberRequestDto.Login dto) {

        // 브루트포스/크리덴셜 스터핑 방지 — 같은 이메일로 짧은 시간에 반복 실패하면 잠금.
        // 비밀번호 확인보다 먼저 확인해서, 잠긴 동안은 비밀번호 대입 자체가 의미 없게 한다.
        if (loginAttemptService.isLocked(dto.getEmail())) {
            throw new IllegalArgumentException("로그인 시도가 너무 많습니다. 잠시 후 다시 시도해주세요.");
        }

        // 실패 카운트는 자격증명 확인 실패에만 반응해야 한다 — 토큰 발급 등 인증 이후
        // 단계에서 나는 서버 쪽 오류까지 "로그인 실패"로 집계되면, 비밀번호는 맞았는데도
        // 시스템 오류 때문에 정상 사용자가 잠길 수 있어 확인 범위를 여기로 좁힌다.
        Member member;
        try {
            member = authenticate(dto);
        } catch (IllegalArgumentException e) {
            loginAttemptService.recordFailure(dto.getEmail());
            throw e;
        }
        loginAttemptService.recordSuccess(dto.getEmail());

        // JWT 토큰 생성
        String token = jwtUtil.generateToken(member.getEmail(), member.getRole());

        // 토큰 + 회원 정보 같이 반환
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("token", token);
        result.put("id", member.getId());
        result.put("email", member.getEmail());
        result.put("name", member.getName());
        result.put("role", member.getRole());
        result.put("grade", member.getGrade());
        result.put("height", member.getHeight());
        result.put("weight", member.getWeight());
        result.put("fit", member.getFit());
        return result;
    }

    // 이메일/비밀번호/활성 여부만 확인하고 그 회원을 반환한다 — 실패하면 항상
    // IllegalArgumentException(메시지는 각 케이스별)을 던진다.
    private Member authenticate(MemberRequestDto.Login dto) {
        // 이메일로 회원 조회 (대소문자 무시 — MemberRepository.findAllByEmailIgnoreCase 참고).
        // 탈퇴한 회원이 같은 이메일로 재가입을 허용하면서(register() 참고) 같은 이메일로 행이
        // 2개 이상(탈퇴한 것 + 재가입한 것) 있는 게 정상 상황이 됐다 — 단일 결과를 기대하는
        // findByEmailIgnoreCase를 그대로 썼다면 재가입한 회원은 로그인할 때마다
        // IncorrectResultSizeDataAccessException으로 매번 "서버 오류"가 났을 것(다른 방향에서
        // 버그를 찾다가 발견). 후보를 전부 가져와 비밀번호가 맞는 계정(진짜 본인)을 가려낸다 —
        // 보통은 활성 계정 하나만 비밀번호가 맞겠지만, 탈퇴한 계정의 비밀번호를 그대로 입력해도
        // 그 계정을 찾아내 아래 활성 여부 체크로 "사용할 수 없는 계정입니다"를 안내할 수 있다.
        // findAllByEmailIgnoreCase는 정렬을 보장하지 않으므로, 비밀번호가 맞는 후보가 여러 개면
        // (재가입 시 예전과 같은 비밀번호를 그대로 쓰는 흔한 경우 — 탈퇴 계정과 재가입 활성
        // 계정이 같은 평문 비밀번호를 쓰면 둘 다 matches()가 true) DB가 우연히 반환한 순서에
        // 따라 탈퇴 계정이 먼저 뽑혀 정상 로그인이 간헐적으로 "사용할 수 없는 계정입니다"로
        // 실패할 수 있었다(교차검증에서 발견). isActive=true인 후보를 항상 우선하도록 정렬해,
        // 활성 계정이 있으면 반드시 그걸 고르게 한다.
        Member member = memberRepository.findAllByEmailIgnoreCase(dto.getEmail()).stream()
                .filter(m -> passwordEncoder.matches(dto.getPassword(), m.getPassword()))
                .max(java.util.Comparator.comparing(Member::getIsActive))
                .orElseThrow(() -> new IllegalArgumentException("이메일 또는 비밀번호가 틀렸습니다."));

        // 탈퇴/강퇴 회원 체크 — 비밀번호가 맞은 뒤에만 활성 여부를 알려준다. 순서가 바뀌면,
        // 비밀번호를 전혀 몰라도 아무 값이나 넣어 "사용할 수 없는 계정입니다"가 뜨는지만 보고
        // 그 이메일이 정지/탈퇴된 계정인지 알아낼 수 있는 계정 상태 열거(enumeration) 통로가
        // 생긴다.
        if (!member.getIsActive()) {
            throw new IllegalArgumentException("사용할 수 없는 계정입니다.");
        }
        return member;
    }

    // 회원정보 수정
    @Transactional
    public MemberResponseDto update(Long id, MemberRequestDto.Update dto) {
        Member member = findSelfOrAdminMember(id);

        // null 체크 후 값이 있을 때만 수정 (부분 수정 가능)
        if (dto.getName()     != null) member.setName(dto.getName());
        if (dto.getPhone()    != null) member.setPhone(dto.getPhone());
        if (dto.getAddress()  != null) member.setAddress(dto.getAddress());
        if (dto.getPassword() != null) {
            requireCurrentPasswordIfSelf(member, dto.getCurrentPassword());
            member.setPassword(passwordEncoder.encode(dto.getPassword()));
        }
        if (dto.getHeight()   != null) member.setHeight(dto.getHeight());
        if (dto.getWeight()   != null) member.setWeight(dto.getWeight());
        if (dto.getFit()      != null) member.setFit(dto.getFit());

        return MemberResponseDto.from(member);
    }

    // 회원탈퇴 (소프트 삭제)
    // 실제 DB에서 삭제하지 않고 isActive = false 로 변경
    @Transactional
    public void withdraw(Long id, String currentPassword) {
        Member member = findSelfOrAdminMember(id);

        requireCurrentPasswordIfSelf(member, currentPassword);

        member.setIsActive(false);  // 비활성화 처리
        member.setDeactivatedAt(LocalDateTime.now());
        // 이미 발급된 토큰이 남아있으면(다른 기기 로그인 등) 탈퇴 후에도 만료 전까지
        // 계속 인증되던 문제 — 이 회원의 모든 토큰을 즉시 무효화
        tokenBlacklistService.revokeAllForEmail(member.getEmail());
    }

    // 본인이 자기 계정에 대해 민감한 작업(비밀번호 변경, 탈퇴)을 할 때 현재 비밀번호를 요구한다 —
    // 세션이 탈취된 상태(XSS, 방치된 브라우저 등)에서도 진짜 비밀번호를 몰라야 이런 작업을 못 하게
    // 막기 위함. "본인 여부" 판단은 role이 아니라 isSelf(대상 계정 == 현재 로그인 계정)로 해야
    // 한다 — role로만 판단하면(!isAdmin()) 관리자가 '자기 자신'에 대해 이 작업을 할 때도 확인이
    // 빠져서, 정작 이 검사가 막으려던 것과 똑같이 관리자 세션이 탈취된 경우에 그대로 뚫린다.
    // 관리자가 '다른' 회원을 대신 처리하는 경우(비밀번호 분실 지원, 강제 탈퇴 등)는 제외한다 —
    // 그때는 애초에 그 회원의 비밀번호를 모르는 게 정상 시나리오이므로.
    private void requireCurrentPasswordIfSelf(Member member, String currentPassword) {
        if (SecurityUtil.isSelf(member.getEmail())) {
            if (currentPassword == null || !passwordEncoder.matches(currentPassword, member.getPassword())) {
                throw new IllegalArgumentException("현재 비밀번호가 일치하지 않습니다.");
            }
        }
    }

    // 로그아웃 — 지금 쓰던 토큰의 jti를 블랙리스트에 등록해서 만료 전이라도 즉시 무효화
    public void logout(String token) {
        if (token == null || !jwtUtil.validateToken(token)) return;  // 없거나 이미 무효한 토큰이면 등록할 필요 없음

        String jti = jwtUtil.getJti(token);
        java.time.Instant expiresAt = jwtUtil.getExpiration(token).toInstant();
        tokenBlacklistService.revoke(jti, expiresAt);
    }

    // 관리자 - 전체 회원 목록 조회. 예전엔 findAll()로 전체 테이블을 한 번에 응답으로
    // 돌려줘서, 회원 수가 늘어날수록 응답 지연·브라우저 메모리 증가로 이어지는 구조였다
    // (교차검증에서 발견 — 관리자 화면 전체에 공통된 문제, 다른 목록 화면도 같은 방식으로
    // 순차 개선 중). Pageable을 받아 JpaRepository가 기본 제공하는 findAll(Pageable)로
    // DB 쪽에서 페이지 단위로만 가져온다.
    public Page<MemberResponseDto> getAllMembers(Pageable pageable) {
        SecurityUtil.requireAdmin();
        return memberRepository.findAll(pageable).map(MemberResponseDto::from);
    }

    // 관리자 - 회원 강퇴 (소프트 삭제, 탈퇴와 동일한 처리)
    @Transactional
    public void banMember(Long id, String currentPassword) {
        SecurityUtil.requireAdmin();
        Member member = memberRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 회원입니다."));

        // 관리자가 "자기 자신의" 계정을 대상으로 이 API를 호출하는 경우엔 현재 비밀번호 확인을
        // 요구한다 — 이 확인이 없으면, 관리자 세션이 탈취된 상태(XSS, 방치된 브라우저 등)에서
        // 진짜 비밀번호를 몰라도 이 관리자용 강퇴 API로 자기 자신을 비활성화시킬 수 있었음.
        // 이건 회원탈퇴(withdraw)에서 막은 것과 정확히 같은 결과(본인 계정 비활성화)를 다른
        // 엔드포인트로 우회해서 만들어낼 수 있는 경로였다. 다른 회원을 강퇴하는 정상적인
        // 경우(악성 이용자 강제 탈퇴 등)는 그대로 확인 없이 동작한다.
        requireCurrentPasswordIfSelf(member, currentPassword);

        member.setIsActive(false);  // 비활성화 처리
        member.setDeactivatedAt(LocalDateTime.now());
        // 강퇴는 특히 "지금 당장 접근을 끊어야 하는" 상황이므로, 남은 세션이
        // 토큰 만료 시각(최대 24시간)까지 계속 유효하게 남아있으면 안 됨
        tokenBlacklistService.revokeAllForEmail(member.getEmail());
    }

    // OrderService.getGradeDiscount()/updateMemberGrade()가 실제로 인식하는 등급과 동일하게
    // 맞춘 화이트리스트. 여기 없는 값은 등급 할인 계산에서 전부 "할인 없음"으로 취급되므로,
    // 검증 없이 그대로 저장하면 관리자가 오타(예: "GOId")를 내도 400 에러 없이 그 값이 저장된
    // 채로 남아있다가, 다음 주문의 등급 자동 재계산 시점에야 조용히 정상화되는 문제가 있었음.
    private static final java.util.Set<String> VALID_GRADES = java.util.Set.of(
            "BRONZE", "SILVER", "GOLD", "VIP");

    // 관리자 - 회원 등급 변경 (BRONZE / SILVER / GOLD / VIP)
    @Transactional
    public void changeGrade(Long id, String grade) {
        SecurityUtil.requireAdmin();
        // Set.of(...).contains(null)은 false가 아니라 NPE를 던지므로(불변 컬렉션이 null 인자
        // 자체를 거부함) null도 먼저 걸러야 한다 — 지금은 @RequestParam String grade가 필수라
        // API로는 null이 들어올 수 없지만, 이 메서드를 다른 경로(내부 호출 등)에서도 안전하게
        // 쓸 수 있도록 방어한다.
        if (grade == null || !VALID_GRADES.contains(grade)) {
            throw new IllegalArgumentException("올바르지 않은 등급입니다.");
        }
        if (!memberRepository.existsById(id)) {
            throw new IllegalArgumentException("존재하지 않는 회원입니다.");
        }
        // grade/gradeManual 두 컬럼만 원자적으로 바꿔, findById+setter(더티체킹 전체 컬럼
        // UPDATE)로 인해 그 사이 다른 요청이 커밋한 다른 필드를 덮어쓰는 것을 막는다
        // (MemberRepository.setGradeManual 주석 참고 — resetGradeManual을 만들며 같은 패턴이
        // 여기도 남아있던 것을 발견). gradeManual=true로 남겨, 이후 주문 완료 시 OrderService.
        // updateMemberGrade()의 구매액 기반 자동 재계산이 이 값을 덮어쓰지 않게 한다
        // (Member.gradeManual 필드 주석 참고 — 교차검증에서 "관리자가 VIP로 올려줘도 다음
        // 결제 한 번에 자동으로 되돌아간다"는 지적을 받아 추가).
        memberRepository.setGradeManual(id, grade);
    }

    // 관리자 - changeGrade()로 수동 지정해둔 등급을 다시 구매액 기반 자동 계산으로 되돌린다.
    // changeGrade() 호출 이후로는 gradeManual=true인 회원을 OrderService.updateMemberGrade()의
    // WHERE절(gradeManual = false)이 그대로 건너뛰어, 지금까지는 이 플래그를 다시 끌 방법이
    // DB를 직접 고치는 것 말고는 없었다(다른 방향에서 버그를 찾다가 발견). gradeManual만 끄고
    // 끝내면 그 다음 주문이 생길 때까지 등급이 실제 구매액과 맞지 않는 값으로 남으므로, 여기서
    // OrderService.updateMemberGrade()와 같은 기준(GradeCalculator)으로 즉시 재계산까지 한다.
    @Transactional
    public void resetGradeToAutomatic(Long id) {
        SecurityUtil.requireAdmin();
        if (!memberRepository.existsById(id)) {
            throw new IllegalArgumentException("존재하지 않는 회원입니다.");
        }

        // OrderService.updateMemberGrade()와 동일한 집계 기준(결제 완료 + 취소되지 않은 주문만).
        int totalSpent = orderRepository.findByMemberIdOrderByCreatedAtDesc(id)
                .stream()
                .filter(o -> o.getPaidAt() != null && !"CANCELLED".equals(o.getStatus()))
                .mapToInt(Orders::getTotalPrice)
                .sum();

        // grade/gradeManual 두 컬럼만 원자적으로 바꿔, findById+setter(더티체킹 전체 컬럼
        // UPDATE)로 인해 그 사이 다른 요청이 커밋한 다른 필드를 덮어쓰는 것을 막는다
        // (MemberRepository.resetGradeManual 주석 참고 — 교차검증에서 발견).
        memberRepository.resetGradeManual(id, GradeCalculator.fromTotalSpent(totalSpent));
    }
}