package com.forme.shop.cart.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

// DTO(Data Transfer Object): 클라이언트 ↔ 서버 간 데이터 전달 전용 객체
public class CartRequestDto {

    // 장바구니 담기 요청 DTO
    @Getter @Setter
    public static class Add {

        @NotNull(message = "상품을 선택해주세요.")
        private Long productId;    // 담을 상품 ID

        @NotNull(message = "수량을 입력해주세요.")
        @Min(value = 1, message = "수량은 1개 이상이어야 합니다.")  // 최소 1개
        // 상한이 없으면 기존 수량과 더한 값이 DB integer 범위를 넘겨 원자적 담기(upsertCart)의
        // UPDATE 연산 자체가 정수 오버플로 오류로 실패할 수 있어(직접 확인함) 상한을 둠
        @Max(value = 999, message = "수량은 999개 이하여야 합니다.")
        private Integer quantity;  // 담을 수량

        // Cart.size는 @Column(length=20) — 검증 없이 그대로 두면 일반 회원이 호출 가능한
        // 장바구니 담기 API에서 20자를 넘는 size를 보냈을 때 DataIntegrityViolationException이
        // GlobalExceptionHandler의 Exception.class 캐치올로 떨어져 500으로 노출됐다(다른
        // 방향에서 버그를 찾다가 발견). 컬럼 길이와 동일한 상한을 걸어 400으로 먼저 막는다.
        @Size(max = 20, message = "사이즈 값이 너무 깁니다.")
        private String size;       // 선택한 사이즈
    }

    // 장바구니 수량 수정 요청 DTO
    @Getter @Setter
    public static class Update {

        @NotNull(message = "수량을 입력해주세요.")
        @Min(value = 1, message = "수량은 1개 이상이어야 합니다.")  // 최소 1개
        @Max(value = 999, message = "수량은 999개 이하여야 합니다.")
        private Integer quantity;  // 변경할 수량
    }
}