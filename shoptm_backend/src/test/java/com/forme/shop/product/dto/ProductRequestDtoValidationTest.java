package com.forme.shop.product.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

// 상품 가격에 상한(1억원)이 없어서 수량/품목 수와 겹치면 int 오버플로로 이어질 수 있던 문제를
// 고친 뒤 검증 — Spring의 Validator 빈을 직접 호출하는 순수 검증 테스트(HTTP/DB 변경 없음).
class ProductRequestDtoValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void Create_가격이_상한을_넘으면_거부된다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("테스트상품");
        dto.setPrice(ProductRequestDto.MAX_PRICE + 1);
        dto.setStock(1);
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "price".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Create_가격이_정확히_상한이면_통과한다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("테스트상품");
        dto.setPrice(ProductRequestDto.MAX_PRICE);
        dto.setStock(1);
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().noneMatch(v -> "price".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Create_할인전가격도_상한을_넘으면_거부된다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("테스트상품");
        dto.setPrice(1000);
        dto.setStock(1);
        dto.setOriginalPrice(ProductRequestDto.MAX_PRICE + 1);
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "originalPrice".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Update_가격이_상한을_넘으면_거부된다() {
        var dto = new ProductRequestDto.Update();
        dto.setPrice(ProductRequestDto.MAX_PRICE + 1);
        Set<ConstraintViolation<ProductRequestDto.Update>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "price".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Create_재고가_상한을_넘으면_거부된다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("테스트상품");
        dto.setPrice(1000);
        dto.setStock(ProductRequestDto.MAX_STOCK + 1);
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "stock".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Create_재고가_정확히_상한이면_통과한다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("테스트상품");
        dto.setPrice(1000);
        dto.setStock(ProductRequestDto.MAX_STOCK);
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().noneMatch(v -> "stock".equals(v.getPropertyPath().toString())));
    }

    @Test
    void SizeStock_재고가_상한을_넘으면_거부된다() {
        var sizeStock = new ProductRequestDto.SizeStock();
        sizeStock.setSize("M");
        sizeStock.setStock(ProductRequestDto.MAX_STOCK + 1);
        Set<ConstraintViolation<ProductRequestDto.SizeStock>> violations = validator.validate(sizeStock);
        assertTrue(violations.stream().anyMatch(v -> "stock".equals(v.getPropertyPath().toString())));
    }

    // Product 컬럼 길이(name 100 / size 50 / gender 10 / brand 50 / colorName 50 / colorHex 10 /
    // imageUrl 500 / imageUrls 2000)를 넘는 값을 DTO 단계에서 거부하는지 검증 — 없으면 DB가
    // 거부하는 DataIntegrityViolationException이 그대로 500으로 노출된다.

    @Test
    void Create_이름이_컬럼길이를_넘으면_거부된다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("가".repeat(101));
        dto.setPrice(1000);
        dto.setStock(1);
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "name".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Create_이름이_정확히_컬럼길이면_통과한다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("가".repeat(100));
        dto.setPrice(1000);
        dto.setStock(1);
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().noneMatch(v -> "name".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Update_이름이_컬럼길이를_넘으면_거부된다() {
        var dto = new ProductRequestDto.Update();
        dto.setName("가".repeat(101));
        Set<ConstraintViolation<ProductRequestDto.Update>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "name".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Update_이름이_없으면_통과한다() {
        var dto = new ProductRequestDto.Update();
        Set<ConstraintViolation<ProductRequestDto.Update>> violations = validator.validate(dto);
        assertTrue(violations.stream().noneMatch(v -> "name".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Create_사이즈_성별_브랜드_색상이_컬럼길이를_넘으면_거부된다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("테스트상품");
        dto.setPrice(1000);
        dto.setStock(1);
        dto.setSize("S".repeat(51));
        dto.setGender("남".repeat(11));
        dto.setBrand("B".repeat(51));
        dto.setColorName("색".repeat(51));
        dto.setColorHex("#".repeat(11));
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "size".equals(v.getPropertyPath().toString())));
        assertTrue(violations.stream().anyMatch(v -> "gender".equals(v.getPropertyPath().toString())));
        assertTrue(violations.stream().anyMatch(v -> "brand".equals(v.getPropertyPath().toString())));
        assertTrue(violations.stream().anyMatch(v -> "colorName".equals(v.getPropertyPath().toString())));
        assertTrue(violations.stream().anyMatch(v -> "colorHex".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Create_이미지URL이_컬럼길이를_넘으면_거부된다() {
        var dto = new ProductRequestDto.Create();
        dto.setName("테스트상품");
        dto.setPrice(1000);
        dto.setStock(1);
        dto.setImageUrl("a".repeat(501));
        dto.setImageUrls("a".repeat(2001));
        dto.setThumbnailUrl("a".repeat(501));
        dto.setCuratorImageUrl("a".repeat(501));
        Set<ConstraintViolation<ProductRequestDto.Create>> violations = validator.validate(dto);
        assertTrue(violations.stream().anyMatch(v -> "imageUrl".equals(v.getPropertyPath().toString())));
        assertTrue(violations.stream().anyMatch(v -> "imageUrls".equals(v.getPropertyPath().toString())));
        assertTrue(violations.stream().anyMatch(v -> "thumbnailUrl".equals(v.getPropertyPath().toString())));
        assertTrue(violations.stream().anyMatch(v -> "curatorImageUrl".equals(v.getPropertyPath().toString())));
    }

    @Test
    void Update_사이즈_성별_브랜드_색상_이미지URL이_없으면_통과한다() {
        var dto = new ProductRequestDto.Update();
        Set<ConstraintViolation<ProductRequestDto.Update>> violations = validator.validate(dto);
        assertTrue(violations.isEmpty());
    }
}
