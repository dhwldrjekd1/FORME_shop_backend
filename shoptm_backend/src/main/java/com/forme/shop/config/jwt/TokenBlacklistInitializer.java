package com.forme.shop.config.jwt;

import com.forme.shop.member.entity.Member;
import com.forme.shop.member.repository.MemberRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// TokenBlacklistService의 회원 단위 전체무효화(정지/탈퇴)는 메모리에만 있어서, 서버가
// 재시작될 때마다 비어버리면 이미 강퇴된 회원의 남은 토큰이 다시 유효해지는 문제가 있었음.
// 기동 시 DB에서 비활성 회원(isActive=false, deactivatedAt 있음)을 읽어와 메모리에
// 다시 채워 넣어서, 재배포해도 밴 기록이 풀리지 않도록 함.
//
// CommandLineRunner가 아니라 @PostConstruct를 쓴 이유: CommandLineRunner는 내장 톰캣이 이미
// 요청을 받기 시작한 뒤에(ApplicationContext.refresh() 완료 후) 실행되지만, @PostConstruct는
// 빈 초기화 단계(톰캣이 열리기 전)에 실행돼서 복원이 끝나기 전에 요청이 들어올 여지를 최대한
// 줄여줌 — 다만 Spring Boot 내장 웹서버 구조상 이 창을 완전히 0으로 만들 수는 없고(이 프로젝트
// 트래픽 규모에서는 사실상 무시 가능한 수준), 정확히 0으로 만들려면 서버 시작 자체를 지연시키는
// 더 큰 구조 변경이 필요해 지금 범위에서는 하지 않음.
@Slf4j
@Component
@RequiredArgsConstructor
public class TokenBlacklistInitializer {

    private final MemberRepository memberRepository;
    private final TokenBlacklistService tokenBlacklistService;

    @PostConstruct
    public void restoreRevocations() {
        List<Member> deactivated = memberRepository.findByIsActiveFalseAndDeactivatedAtIsNotNull();
        if (deactivated.isEmpty()) return;

        // 탈퇴한 회원이 같은 이메일로 재가입한 뒤 다시 탈퇴하면, 같은 이메일을 가진 비활성
        // 회원 행이 2개 이상 생길 수 있다(MemberService.register() 참고 — 탈퇴 회원의 이메일
        // 재사용을 허용하는 정책 변경으로 처음 가능해진 상태). 병합 함수 없는 toMap은 키가
        // 중복되면 IllegalStateException을 던져 이 메서드가 @PostConstruct라 애플리케이션
        // 기동 자체가 실패한다(다른 방향에서 버그를 찾다가 발견). 같은 이메일이 여러 번이면
        // 가장 늦게(최근에) 탈퇴한 시각만 남긴다 — TokenBlacklistService가 "이 시각 이전 토큰
        // 전부 무효" 기준으로 쓰므로, 더 오래된 탈퇴 시각이 남으면 그 사이에 발급된 토큰(예:
        // 재가입 후 다시 탈퇴하기 전 로그인한 세션)이 재시작 후 다시 유효해지는 구멍이 생긴다.
        Map<String, Instant> cutoffsByEmail = deactivated.stream()
                .collect(Collectors.toMap(
                        Member::getEmail,
                        m -> m.getDeactivatedAt().atZone(ZoneId.systemDefault()).toInstant(),
                        (earlier, later) -> later.isAfter(earlier) ? later : earlier
                ));
        tokenBlacklistService.restoreRevocations(cutoffsByEmail);
        log.info("✅ 정지/탈퇴 회원 {}명의 토큰 무효화 상태를 복원했습니다.", deactivated.size());
    }
}
