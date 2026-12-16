package com.forme.shop.order.service;

import com.forme.shop.member.entity.Member;
import com.forme.shop.member.repository.MemberRepository;
import com.forme.shop.member.service.MemberService;
import com.forme.shop.order.dto.OrderRequestDto;
import com.forme.shop.order.entity.Orders;
import com.forme.shop.order.repository.OrderRepository;
import com.forme.shop.payment.service.PaymentService;
import com.forme.shop.product.repository.ProductRepository;
import com.forme.shop.product.repository.ProductSizeRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

// 관리자가 이미 배송완료(DELIVERED)된 주문을 그대로 취소(전액환불+재고복구 자동 실행)할 수
// 있었던 정책 공백(다른 방향에서 버그를 찾다가 발견 — 사용자 확인 후 "DELIVERED는 취소 자체를
// 막는다"로 결정)을 고친 뒤 검증. 실제 DB 없이 OrderRepository 등을 모킹한 순수 유닛 테스트.
class OrderServiceDeliveredCancelTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private void loginAsAdmin() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin@forme.com", null,
                        AuthorityUtils.createAuthorityList("ROLE_ADMIN")));
    }

    private OrderService newService(OrderRepository orderRepository) {
        return new OrderService(orderRepository, mock(MemberRepository.class), mock(MemberService.class),
                mock(ProductRepository.class), mock(ProductSizeRepository.class), mock(PaymentService.class));
    }

    @Test
    void 배송완료된_주문은_관리자도_취소할_수_없다() {
        loginAsAdmin();
        OrderRepository orderRepository = mock(OrderRepository.class);

        Orders delivered = Orders.builder().id(1L).status("DELIVERED")
                .member(Member.builder().id(1L).build())
                .orderItems(new ArrayList<>())
                .build();
        when(orderRepository.findById(1L)).thenReturn(Optional.of(delivered));

        OrderService service = newService(orderRepository);
        OrderRequestDto.UpdateStatus dto = new OrderRequestDto.UpdateStatus();
        dto.setStatus("CANCELLED");

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.updateOrderStatus(1L, dto));
        assertEquals("배송 완료된 주문은 취소할 수 없습니다. 반품/환불 절차를 이용해주세요.", ex.getMessage());
        verify(orderRepository, never()).cancelIfNotCancelled(any());
    }

    @Test
    void 배송완료가_아닌_주문은_관리자가_정상적으로_취소할_수_있다() {
        loginAsAdmin();
        OrderRepository orderRepository = mock(OrderRepository.class);

        Orders paid = Orders.builder().id(1L).status("PAID")
                .member(Member.builder().id(1L).build())
                .orderItems(new ArrayList<>())
                .build();
        when(orderRepository.findById(1L)).thenReturn(Optional.of(paid));
        when(orderRepository.cancelIfNotCancelled(1L)).thenReturn(1);

        OrderService service = newService(orderRepository);
        OrderRequestDto.UpdateStatus dto = new OrderRequestDto.UpdateStatus();
        dto.setStatus("CANCELLED");

        assertDoesNotThrow(() -> service.updateOrderStatus(1L, dto));
        verify(orderRepository).cancelIfNotCancelled(1L);
    }
}
