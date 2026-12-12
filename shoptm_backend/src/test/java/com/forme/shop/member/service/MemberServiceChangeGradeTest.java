package com.forme.shop.member.service;

import com.forme.shop.config.jwt.JwtUtil;
import com.forme.shop.config.jwt.TokenBlacklistService;
import com.forme.shop.member.repository.MemberRepository;
import com.forme.shop.order.repository.OrderRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// MemberService.changeGrade()가 findById+setter(더티체킹 전체 컬럼 UPDATE) 대신
// MemberRepository.setGradeManual() 원자적 UPDATE로 저장하는지 검증(resetGradeManual을
// 만들며 같은 종류의 다른 필드 덮어쓰기 위험이 changeGrade()에도 남아있던 것을 발견해 수정).
// 실제 DB 없이 MemberRepository를 모킹한 순수 유닛 테스트.
class MemberServiceChangeGradeTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@forme.com", null,
                        AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
    }

    private MemberService newService(MemberRepository memberRepository) {
        return new MemberService(memberRepository, mock(OrderRepository.class), mock(PasswordEncoder.class),
                mock(JwtUtil.class), mock(TokenBlacklistService.class), new LoginAttemptService());
    }

    @Test
    void 유효한_등급이면_원자적_UPDATE로_저장한다() {
        loginAsAdmin();
        MemberRepository memberRepository = mock(MemberRepository.class);
        when(memberRepository.existsById(1L)).thenReturn(true);

        newService(memberRepository).changeGrade(1L, "VIP");

        verify(memberRepository).setGradeManual(1L, "VIP");
        verify(memberRepository, never()).findById(any());
        verify(memberRepository, never()).save(any());
    }

    @Test
    void 올바르지_않은_등급이면_거부하고_저장하지_않는다() {
        loginAsAdmin();
        MemberRepository memberRepository = mock(MemberRepository.class);

        MemberService service = newService(memberRepository);
        assertThrows(IllegalArgumentException.class, () -> service.changeGrade(1L, "GOId"));
        verify(memberRepository, never()).setGradeManual(any(), any());
    }

    @Test
    void 존재하지_않는_회원이면_거부한다() {
        loginAsAdmin();
        MemberRepository memberRepository = mock(MemberRepository.class);
        when(memberRepository.existsById(1L)).thenReturn(false);

        MemberService service = newService(memberRepository);
        assertThrows(IllegalArgumentException.class, () -> service.changeGrade(1L, "VIP"));
        verify(memberRepository, never()).setGradeManual(any(), any());
    }

    @Test
    void 관리자가_아니면_거부된다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        MemberService service = newService(memberRepository);

        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> service.changeGrade(1L, "VIP"));
        verify(memberRepository, never()).existsById(any());
    }
}
