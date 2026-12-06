package com.forme.shop.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import static org.junit.jupiter.api.Assertions.*;

// GlobalExceptionHandler 참고 — @PathVariable/@RequestParam 타입 변환 실패와 필수
// @RequestParam 누락이 핸들러가 없어 handleException(Exception.class)으로 떨어져 500으로
// 노출되던 문제(다른 방향에서 버그를 찾다가 발견)를 고친 뒤 검증. 컨트롤러/HTTP 없이 핸들러
// 메서드를 직접 호출하는 순수 유닛 테스트.
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void 파라미터_타입_변환_실패는_500이_아니라_400으로_응답한다() {
        var ex = new MethodArgumentTypeMismatchException("abc", Long.class, "id", null, null);

        var response = handler.handleTypeMismatchException(ex);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(400, response.getBody().getStatus());
    }

    @Test
    void 필수_파라미터_누락은_500이_아니라_400으로_응답한다() {
        var ex = new MissingServletRequestParameterException("categoryId", "Long");

        var response = handler.handleMissingParameterException(ex);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(400, response.getBody().getStatus());
    }
}
