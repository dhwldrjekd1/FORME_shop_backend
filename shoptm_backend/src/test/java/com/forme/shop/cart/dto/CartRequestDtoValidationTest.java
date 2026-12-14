package com.forme.shop.cart.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

// Cart.size가 @Column(length=20)인데 CartRequestDto.Add.size에는 길이 검증이 없어서,
// 일반 회원이 호출 가능한 장바구니 담기 API에서 20자를 넘는 size를 보내면
// DataIntegrityViolationException이 500으로 노출될 수 있던 문제를 고친 뒤 검증 — Spring의
// Validator 빈을 직접 호출하는 순수 검증 테스트(HTTP/DB 변경 없음).
class CartRequestDtoValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void Add_사이즈가_컬럼_길이를_넘으면_거부된다() {
        var dto = new CartRequestDto.Add();
        dto.setProductId(1L);
        dto.setQuantity(1);
        dto.setSize("a".repeat(21));

        Set<ConstraintViolation<CartRequestDto.Add>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "size".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Add_사이즈가_정확히_컬럼_길이면_통과한다() {
        var dto = new CartRequestDto.Add();
        dto.setProductId(1L);
        dto.setQuantity(1);
        dto.setSize("a".repeat(20));

        Set<ConstraintViolation<CartRequestDto.Add>> violations = validator.validate(dto);
        assertTrue(violations.stream().noneMatch(v -> "size".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Add_사이즈가_없어도_통과한다() {
        var dto = new CartRequestDto.Add();
        dto.setProductId(1L);
        dto.setQuantity(1);

        Set<ConstraintViolation<CartRequestDto.Add>> violations = validator.validate(dto);
        assertTrue(violations.stream().noneMatch(v -> "size".equals(v.getPropertyPath().toString())));
    }
}
