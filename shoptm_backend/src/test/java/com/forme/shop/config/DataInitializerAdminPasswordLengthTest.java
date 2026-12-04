package com.forme.shop.config;

import com.forme.shop.member.repository.MemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Field;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// DataInitializer 참고 — admin.init-password가 72바이트를 넘으면 BCryptPasswordEncoder.encode()가
// CommandLineRunner.run() 안에서 IllegalArgumentException을 던지고(이 경로는 @Valid/
// GlobalExceptionHandler의 적용 범위 밖이라) 서버 기동 자체가 실패한다(교차검증에서 발견).
// 이걸 BCrypt 예외 대신 IllegalStateException으로 먼저, 명확한 메시지로 실패시키는지,
// 그리고 관리자 계정이 이미 있으면 길이와 무관하게 이 검사 자체를 안 타는지 확인한다.
// 공백뿐이거나 8자 미만인 경우도 PasswordConstraintValidator.failureMessage()를 그대로
// 재사용해 똑같이 막는지(교차검증에서 처음엔 72바이트만 검사하고 이 두 가지가 빠져 있던 것을
// 발견) 함께 확인한다.
class DataInitializerAdminPasswordLengthTest {

    private DataInitializer newInitializer(MemberRepository memberRepository,
                                             PasswordEncoder passwordEncoder,
                                             String adminInitPassword) throws Exception {
        DataInitializer initializer = new DataInitializer(memberRepository, passwordEncoder);
        Field field = DataInitializer.class.getDeclaredField("adminInitPassword");
        field.setAccessible(true);
        field.set(initializer, adminInitPassword);
        return initializer;
    }

    @Test
    void 관리자_초기_비밀번호가_72바이트를_넘으면_인코딩_전에_명확한_예외로_기동이_중단된다() throws Exception {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.findByEmailIgnoreCase("admin@forme.com")).thenReturn(Optional.empty());

        String tooLong = "가".repeat(25); // 한글 1자 = UTF-8 3바이트 → 75바이트
        DataInitializer initializer = newInitializer(memberRepository, passwordEncoder, tooLong);

        assertThrows(IllegalStateException.class, initializer::run);
        verify(passwordEncoder, never()).encode(any());
        verify(memberRepository, never()).save(any());
    }

    @Test
    void 관리자_초기_비밀번호가_72바이트_이하면_정상적으로_계정이_생성된다() throws Exception {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.findByEmailIgnoreCase("admin@forme.com")).thenReturn(Optional.empty());
        when(passwordEncoder.encode(any())).thenReturn("encoded");

        DataInitializer initializer = newInitializer(memberRepository, passwordEncoder, "a".repeat(72));

        assertDoesNotThrow(() -> initializer.run());
        verify(passwordEncoder).encode("a".repeat(72));
        verify(memberRepository).save(any());
    }

    @Test
    void 관리자_초기_비밀번호가_공백뿐이면_인코딩_전에_거부된다() throws Exception {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.findByEmailIgnoreCase("admin@forme.com")).thenReturn(Optional.empty());

        DataInitializer initializer = newInitializer(memberRepository, passwordEncoder, "        ");

        assertThrows(IllegalStateException.class, initializer::run);
        verify(passwordEncoder, never()).encode(any());
        verify(memberRepository, never()).save(any());
    }

    @Test
    void 관리자_초기_비밀번호가_8자_미만이면_인코딩_전에_거부된다() throws Exception {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.findByEmailIgnoreCase("admin@forme.com")).thenReturn(Optional.empty());

        DataInitializer initializer = newInitializer(memberRepository, passwordEncoder, "short");

        assertThrows(IllegalStateException.class, initializer::run);
        verify(passwordEncoder, never()).encode(any());
        verify(memberRepository, never()).save(any());
    }

    @Test
    void 관리자_계정이_이미_있으면_길이와_무관하게_검사_자체를_하지_않는다() throws Exception {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.findByEmailIgnoreCase("admin@forme.com"))
                .thenReturn(Optional.of(mock(com.forme.shop.member.entity.Member.class)));

        DataInitializer initializer = newInitializer(memberRepository, passwordEncoder, "가".repeat(25));

        assertDoesNotThrow(() -> initializer.run());
        verify(passwordEncoder, never()).encode(any());
        verify(memberRepository, never()).save(any());
    }
}
