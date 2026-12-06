package com.forme.shop.common.exception;

import com.forme.shop.common.dto.ErrorResponseDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

// @RestControllerAdvice: 모든 컨트롤러에서 발생하는 예외를 한 곳에서 처리
// 전역 예외 처리기
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // @Valid 유효성 검증 실패 시 발생하는 예외 처리
    // 예: @NotBlank, @Email, @Size 등 검증 실패
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponseDto> handleValidationException(
            MethodArgumentNotValidException ex) {

        // 필드별 에러 메시지 수집
        Map<String, String> errors = new HashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            // key: 필드명, value: 에러 메시지
            errors.put(error.getField(), error.getDefaultMessage());
        }

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)  // 400
                .body(ErrorResponseDto.builder()
                        .status(400)
                        .message("입력값이 올바르지 않습니다.")
                        .errors(errors)           // 필드별 에러 메시지
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // 비즈니스 로직 예외 처리
    // 예: 이메일 중복, 재고 부족, 존재하지 않는 회원 등
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponseDto> handleIllegalArgumentException(
            IllegalArgumentException ex) {

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)  // 400
                .body(ErrorResponseDto.builder()
                        .status(400)
                        .message(ex.getMessage())  // 서비스에서 던진 메시지 그대로 반환
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // 인증되지 않은 사용자 예외 처리
    // 예: 로그인 없이 보호된 API 접근
    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<ErrorResponseDto> handleSecurityException(
            SecurityException ex) {

        return ResponseEntity
                .status(HttpStatus.UNAUTHORIZED)  // 401
                .body(ErrorResponseDto.builder()
                        .status(401)
                        .message("로그인이 필요합니다.")
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // 로그인은 했지만 본인 소유가 아닌 리소스에 접근할 때
    // 예: 다른 회원의 주문/장바구니/회원정보를 URL의 id만 바꿔서 접근 시도 (각 서비스의 findSelfOrAdmin*)
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ErrorResponseDto> handleAccessDeniedException(
            org.springframework.security.access.AccessDeniedException ex) {

        return ResponseEntity
                .status(HttpStatus.FORBIDDEN)  // 403
                .body(ErrorResponseDto.builder()
                        .status(403)
                        .message(ex.getMessage())
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // JSON 파싱 오류
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponseDto> handleJsonParseException(
            org.springframework.http.converter.HttpMessageNotReadableException ex) {
        log.warn("JSON 파싱 오류", ex);
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponseDto.builder()
                        .status(400)
                        .message("요청 형식이 올바르지 않습니다.")  // 파싱 실패 원문 메시지는 서버 로그에만 남김
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // @PathVariable/@RequestParam의 타입 변환 실패(예: Long 파라미터에 숫자가 아닌 값) —
    // 지금까지 이 핸들러가 없어서 아래 handleException(Exception.class)으로 떨어져 단순 입력
    // 형식 오류가 500으로 노출되고 있었다(다른 방향에서 버그를 찾다가 발견). @PathVariable Long
    // 을 쓰는 거의 모든 조회 API(비로그인 공개 라우트 포함)에서 누구나 쉽게 유발 가능했고, 매번
    // handleException의 log.error로 스택트레이스가 쌓여 실제 장애처럼 모니터링에 집계되는
    // 문제도 있었다. HttpMessageNotReadableException(JSON 파싱 오류)과 같은 성격의 "클라이언트
    // 입력 형식 오류"라 같은 패턴(원인은 서버 로그에만, 클라이언트에는 일반화된 메시지)으로 처리.
    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponseDto> handleTypeMismatchException(
            org.springframework.web.method.annotation.MethodArgumentTypeMismatchException ex) {
        log.warn("파라미터 타입 변환 오류: {}={}", ex.getName(), ex.getValue());
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponseDto.builder()
                        .status(400)
                        .message("요청 형식이 올바르지 않습니다.")
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // 필수 @RequestParam이 누락된 경우(예: categoryId 없이 상품 목록 조회) — 위와 같은 이유로
    // 같은 패턴으로 400 처리한다.
    @ExceptionHandler(org.springframework.web.bind.MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponseDto> handleMissingParameterException(
            org.springframework.web.bind.MissingServletRequestParameterException ex) {
        log.warn("필수 파라미터 누락: {}", ex.getParameterName());
        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponseDto.builder()
                        .status(400)
                        .message("필수 요청 값이 누락되었습니다.")
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // @Version(낙관적 락) 충돌 — 같은 행을 동시에 수정한 두 요청 중 나중에 커밋을 시도한 쪽에서
    // 발생. Delivery.version 참고(배송 상태를 두 관리자가 거의 동시에 바꿀 때를 막기 위해 도입).
    // ProductService/DeliveryService의 expectedUpdatedAt 사전 확인과 같은 상황이라 같은 안내로
    // 응답한다 — 사전 확인은 "읽은 뒤 쓰기 전"에만 걸리고, 이 예외는 그보다 더 좁은, 두 요청이
    // 거의 동시에 들어와 사전 확인까지는 둘 다 통과한 뒤에야 걸리는 진짜 동시 레이스를 잡는다.
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponseDto> handleOptimisticLockingFailureException(
            OptimisticLockingFailureException ex) {

        return ResponseEntity
                .status(HttpStatus.CONFLICT)  // 409
                .body(ErrorResponseDto.builder()
                        .status(409)
                        .message("다른 곳에서 이미 변경되었습니다. 새로고침 후 다시 시도해주세요.")
                        .timestamp(LocalDateTime.now())
                        .build());
    }

    // 그 외 예상치 못한 예외 처리
    // 500 Internal Server Error 반환
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponseDto> handleException(Exception ex) {
        log.error("처리되지 않은 예외 발생", ex);  // 서버 로그에는 상세 스택트레이스 기록
        return ResponseEntity
                .status(HttpStatus.INTERNAL_SERVER_ERROR)  // 500
                .body(ErrorResponseDto.builder()
                        .status(500)
                        .message("서버 오류가 발생했습니다. 잠시 후 다시 시도해주세요.")  // 클라이언트에는 내부 구현 정보를 노출하지 않음
                        .timestamp(LocalDateTime.now())
                        .build());
    }
}