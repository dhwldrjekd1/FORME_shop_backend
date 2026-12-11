package com.forme.shop.member.service;

import com.forme.shop.config.jwt.JwtUtil;
import com.forme.shop.config.jwt.TokenBlacklistService;
import com.forme.shop.member.repository.MemberRepository;
import com.forme.shop.order.entity.Orders;
import com.forme.shop.order.repository.OrderRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// MemberService.changeGrade()로 수동 지정한 등급(gradeManual=true)을 되돌릴 방법이 없어
// 영구히 고정되던 문제(다른 방향에서 버그를 찾다가 발견)를 고친 resetGradeToAutomatic() 검증.
// 실제 DB 없이 MemberRepository/OrderRepository를 모킹한 순수 유닛 테스트.
class MemberServiceGradeResetTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@forme.com", null,
                        AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
    }

    private MemberService newService(MemberRepository memberRepository, OrderRepository orderRepository) {
        return new MemberService(memberRepository, orderRepository, mock(PasswordEncoder.class),
                mock(JwtUtil.class), mock(TokenBlacklistService.class), new LoginAttemptService());
    }

    @Test
    void 수동등급을_구매액_기준_자동등급으로_되돌린다() {
        loginAsAdmin();
        MemberRepository memberRepository = mock(MemberRepository.class);
        OrderRepository orderRepository = mock(OrderRepository.class);

        when(memberRepository.existsById(1L)).thenReturn(true);

        Orders paidOrder = Orders.builder().status("PAID").paidAt(LocalDateTime.now()).totalPrice(600_000).build();
        Orders cancelledOrder = Orders.builder().status("CANCELLED").paidAt(LocalDateTime.now()).totalPrice(900_000).build();
        when(orderRepository.findByMemberIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(paidOrder, cancelledOrder));

        MemberService service = newService(memberRepository, orderRepository);
        service.resetGradeToAutomatic(1L);

        // 취소된 주문은 집계에서 제외되므로 60만원만 반영 → SILVER(50만원 이상)
        verify(memberRepository).resetGradeManual(1L, "SILVER");
    }

    @Test
    void 관리자가_아니면_거부된다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        OrderRepository orderRepository = mock(OrderRepository.class);
        MemberService service = newService(memberRepository, orderRepository);

        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> service.resetGradeToAutomatic(1L));
        verify(memberRepository, never()).existsById(any());
    }
}
