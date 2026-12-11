package com.forme.shop.member.service;

import com.forme.shop.config.jwt.JwtUtil;
import com.forme.shop.config.jwt.TokenBlacklistService;
import com.forme.shop.member.dto.MemberRequestDto;
import com.forme.shop.member.entity.Member;
import com.forme.shop.member.repository.MemberRepository;
import com.forme.shop.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

// MemberService 참고 — 이메일 대소문자를 구분하던 register()/authenticate()가, 가입 시와 다른
// 대소문자로 로그인하면 비밀번호가 맞아도 거부되고 반복되면 계정이 잠기던 문제(교차검증에서
// 발견)를 findByEmailIgnoreCase/existsByEmailIgnoreCase로 고쳤는지 확인한다. 실제 DB 없이
// MemberRepository/PasswordEncoder 등을 모킹한 순수 유닛 테스트.
class MemberServiceEmailCaseTest {

    private MemberService newService(MemberRepository memberRepository, PasswordEncoder passwordEncoder) {
        return new MemberService(memberRepository, mock(OrderRepository.class), passwordEncoder,
                mock(JwtUtil.class), mock(TokenBlacklistService.class), new LoginAttemptService());
    }

    @Test
    void 가입_시_중복확인이_대소문자를_무시한다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.existsByEmailIgnoreCase("User@Test.com")).thenReturn(true);
        MemberService service = newService(memberRepository, passwordEncoder);

        MemberRequestDto.Register dto = new MemberRequestDto.Register();
        dto.setEmail("User@Test.com");
        dto.setPassword("password1");

        assertThrows(IllegalArgumentException.class, () -> service.register(dto));
        verify(memberRepository, never()).save(any());
    }

    @Test
    void 가입과_다른_대소문자로_로그인해도_인증에_성공한다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

        Member member = Member.builder()
                .email("User@Test.com")
                .password("encoded")
                .isActive(true)
                .build();
        when(memberRepository.findByEmailIgnoreCase("user@test.com")).thenReturn(Optional.of(member));
        when(passwordEncoder.matches("password1", "encoded")).thenReturn(true);

        MemberService service = newService(memberRepository, passwordEncoder);
        MemberRequestDto.Login dto = new MemberRequestDto.Login();
        dto.setEmail("user@test.com");
        dto.setPassword("password1");

        var result = service.login(dto);
        assertEquals("User@Test.com", result.get("email"));
    }

    @Test
    void 대소문자만_다른_중복계정이_있으면_로그인_실패로_안전하게_처리된다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.findByEmailIgnoreCase("user@test.com"))
                .thenThrow(new IncorrectResultSizeDataAccessException(1));

        MemberService service = newService(memberRepository, passwordEncoder);
        MemberRequestDto.Login dto = new MemberRequestDto.Login();
        dto.setEmail("user@test.com");
        dto.setPassword("password1");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> service.login(dto));
        assertEquals("이메일 또는 비밀번호가 틀렸습니다.", ex.getMessage());
        verify(passwordEncoder, never()).matches(any(), any());
    }
}
