package com.forme.shop.member.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

// fit(선호 핏)에 화이트리스트(slim/standard/wide) 검증이 없어서 임의 문자열이 그대로 저장될
// 수 있던 문제(다른 방향에서 버그를 찾다가 발견)를 고친 뒤 검증 — Validator를 직접 호출하는
// 순수 검증 테스트(HTTP/DB 없음).
class MemberRequestDtoFitWhitelistTest {

    private static final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private MemberRequestDto.Register validRegisterDto() {
        MemberRequestDto.Register dto = new MemberRequestDto.Register();
        dto.setEmail("a@a.com");
        dto.setName("홍길동");
        dto.setPassword("password1");
        dto.setHeight(170.0);
        dto.setWeight(60.0);
        return dto;
    }

    private <T> boolean hasFitViolation(Set<ConstraintViolation<T>> violations) {
        return violations.stream().anyMatch(v -> v.getPropertyPath().toString().equals("fit"));
    }

    @Test
    void Register_화이트리스트_밖의_값은_거부된다() {
        MemberRequestDto.Register dto = validRegisterDto();
        dto.setFit("GOId");

        assertTrue(hasFitViolation(validator.validate(dto)));
    }

    @Test
    void Register_화이트리스트_값은_통과한다() {
        for (String fit : new String[]{"slim", "standard", "wide"}) {
            MemberRequestDto.Register dto = validRegisterDto();
            dto.setFit(fit);

            assertFalse(hasFitViolation(validator.validate(dto)), fit + "는 통과해야 함");
        }
    }

    @Test
    void Register_fit이_없으면_필수_위반으로_거부된다() {
        MemberRequestDto.Register dto = validRegisterDto();

        assertTrue(hasFitViolation(validator.validate(dto)));
    }

    @Test
    void Update_화이트리스트_밖의_값은_거부된다() {
        MemberRequestDto.Update dto = new MemberRequestDto.Update();
        dto.setFit("casual");

        assertTrue(hasFitViolation(validator.validate(dto)));
    }

    @Test
    void Update_fit을_안_보내면_변경_안_함으로_통과한다() {
        MemberRequestDto.Update dto = new MemberRequestDto.Update();

        assertFalse(hasFitViolation(validator.validate(dto)));
    }
}
