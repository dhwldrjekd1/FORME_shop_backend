package com.forme.shop.member.service;

import com.forme.shop.config.jwt.JwtUtil;
import com.forme.shop.config.jwt.TokenBlacklistService;
import com.forme.shop.member.dto.MemberRequestDto;
import com.forme.shop.member.entity.Member;
import com.forme.shop.member.repository.MemberRepository;
import com.forme.shop.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

// MemberService 참고 — 이메일 대소문자를 구분하던 register()/authenticate()가, 가입 시와 다른
// 대소문자로 로그인하면 비밀번호가 맞아도 거부되고 반복되면 계정이 잠기던 문제(교차검증에서
// 발견)를 findAllByEmailIgnoreCase/existsByEmailIgnoreCaseAndIsActiveTrue로 고쳤는지 확인한다.
// 실제 DB 없이 MemberRepository/PasswordEncoder 등을 모킹한 순수 유닛 테스트.
class MemberServiceEmailCaseTest {

    private MemberService newService(MemberRepository memberRepository, PasswordEncoder passwordEncoder) {
        return new MemberService(memberRepository, mock(OrderRepository.class), passwordEncoder,
                mock(JwtUtil.class), mock(TokenBlacklistService.class), new LoginAttemptService());
    }

    @Test
    void 가입_시_중복확인이_대소문자를_무시한다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        when(memberRepository.existsByEmailIgnoreCaseAndIsActiveTrue("User@Test.com")).thenReturn(true);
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
        when(memberRepository.findAllByEmailIgnoreCase("user@test.com")).thenReturn(List.of(member));
        when(passwordEncoder.matches("password1", "encoded")).thenReturn(true);

        MemberService service = newService(memberRepository, passwordEncoder);
        MemberRequestDto.Login dto = new MemberRequestDto.Login();
        dto.setEmail("user@test.com");
        dto.setPassword("password1");

        var result = service.login(dto);
        assertEquals("User@Test.com", result.get("email"));
    }

    @Test
    void 탈퇴_후_재가입한_계정이_섞여있어도_비밀번호가_맞는_계정으로_로그인된다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

        Member withdrawn = Member.builder().email("user@test.com").password("old-encoded").isActive(false).build();
        Member reRegistered = Member.builder().email("user@test.com").password("new-encoded").isActive(true).build();
        when(memberRepository.findAllByEmailIgnoreCase("user@test.com"))
                .thenReturn(List.of(withdrawn, reRegistered));
        when(passwordEncoder.matches("newPassword1", "old-encoded")).thenReturn(false);
        when(passwordEncoder.matches("newPassword1", "new-encoded")).thenReturn(true);

        MemberService service = newService(memberRepository, passwordEncoder);
        MemberRequestDto.Login dto = new MemberRequestDto.Login();
        dto.setEmail("user@test.com");
        dto.setPassword("newPassword1");

        var result = service.login(dto);
        assertEquals("user@test.com", result.get("email"));
    }

    @Test
    void 탈퇴계정과_재가입계정이_같은_비밀번호를_써도_활성계정으로_로그인된다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

        // 재가입 시 예전과 같은 비밀번호를 그대로 쓰는 흔한 경우 — 둘 다 matches()가 true가
        // 되므로, findAllByEmailIgnoreCase가 어느 순서로 반환하든 activeAccount가 선택돼야 한다.
        Member withdrawn = Member.builder().email("user@test.com").password("same-encoded")
                .name("탈퇴전이름").isActive(false).build();
        Member reRegistered = Member.builder().email("user@test.com").password("same-encoded")
                .name("재가입후이름").isActive(true).build();
        // 탈퇴 계정이 먼저 오는 순서로 반환해 "먼저 매치되는 걸 고르면 틀린다"는 걸 검증한다.
        when(memberRepository.findAllByEmailIgnoreCase("user@test.com"))
                .thenReturn(List.of(withdrawn, reRegistered));
        when(passwordEncoder.matches("samePassword1", "same-encoded")).thenReturn(true);

        MemberService service = newService(memberRepository, passwordEncoder);
        MemberRequestDto.Login dto = new MemberRequestDto.Login();
        dto.setEmail("user@test.com");
        dto.setPassword("samePassword1");

        var result = service.login(dto);
        assertEquals("재가입후이름", result.get("name"));
    }

    @Test
    void 탈퇴한_계정의_비밀번호로_로그인하면_사용할_수_없는_계정으로_안내된다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);

        Member withdrawn = Member.builder().email("user@test.com").password("old-encoded").isActive(false).build();
        when(memberRepository.findAllByEmailIgnoreCase("user@test.com")).thenReturn(List.of(withdrawn));
        when(passwordEncoder.matches("oldPassword1", "old-encoded")).thenReturn(true);

        MemberService service = newService(memberRepository, passwordEncoder);
        MemberRequestDto.Login dto = new MemberRequestDto.Login();
        dto.setEmail("user@test.com");
        dto.setPassword("oldPassword1");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> service.login(dto));
        assertEquals("사용할 수 없는 계정입니다.", ex.getMessage());
    }
}
