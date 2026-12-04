package com.forme.shop.config;

import com.forme.shop.member.dto.PasswordConstraintValidator;
import com.forme.shop.member.entity.Member;
import com.forme.shop.member.repository.MemberRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final MemberRepository memberRepository;
    private final PasswordEncoder passwordEncoder;

    // 하드코딩된 기본 비밀번호("1234") 대신 배포 환경마다 다른 값을 강제하기 위해 필수 환경변수로 주입
    @Value("${admin.init-password}")
    private String adminInitPassword;

    @Override
    public void run(String... args) {
        // 관리자 계정이 없으면 자동 생성
        String adminEmail = "admin@forme.com";
        if (memberRepository.findByEmailIgnoreCase(adminEmail).isEmpty()) {
            // 이 경로는 MemberRequestDto.Register의 @ValidPassword(HTTP 요청 전용 검증)를 거치지
            // 않고 환경변수를 바로 인코딩한다. admin.init-password가 공백뿐이거나 너무 짧거나
            // 72바이트를 넘으면(BCrypt가 encode() 안에서 IllegalArgumentException을 던짐) 그
            // 문제가 있는 그대로 계정이 만들어지거나(공백/길이), 원인을 알기 어려운 BCrypt
            // 예외로 서버 기동 자체가 실패한다(72바이트 — 처음엔 이 바이트 길이만 따로 검사했는데,
            // 공백/최소길이는 빠져 있던 것을 교차검증에서 발견). 이 경로는 @Valid/
            // GlobalExceptionHandler의 적용 범위 밖(CommandLineRunner)이라 둘 다 여기서 먼저
            // 막아야 한다 — 일반 회원가입(Register.password)과 똑같은 기준(ValidPassword/
            // PasswordConstraintValidator)을 그대로 재사용해 두 검증이 어긋나지 않게 한다.
            // 관리자 계정이 아직 없는 최초 기동에서만 이 분기를 탄다.
            String passwordError = PasswordConstraintValidator.failureMessage(adminInitPassword, true);
            if (passwordError != null) {
                throw new IllegalStateException(
                        "admin.init-password(환경변수 ADMIN_INIT_PASSWORD)가 올바르지 않습니다: " + passwordError);
            }
            Member admin = Member.builder()
                    .email(adminEmail)
                    .password(passwordEncoder.encode(adminInitPassword))
                    .name("관리자")
                    .role("ROLE_ADMIN")
                    .grade("VIP")
                    // 구매 이력이 없는 시드 계정이라, gradeManual을 안 켜두면 이 계정이 첫 주문을
                    // 하는 순간 OrderService.updateMemberGrade()가 구매액(0원)만 보고 BRONZE로
                    // 되돌려버린다(교차검증에서 발견 — MemberService.changeGrade()로 등급을
                    // 수동 지정할 때만 이 플래그를 켜던 게 빠져있던 시드 데이터 경로).
                    .gradeManual(true)
                    .build();
            memberRepository.save(admin);
            log.info("✅ 관리자 계정 생성: {}", adminEmail);
        } else {
            log.info("✅ 관리자 계정 이미 존재: {}", adminEmail);
        }
    }
}
