package dev.growth.trading.common;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResult<Void>> biz(BizException exception) {
        HttpStatus status = switch (exception.code()) {
            case "2003" -> HttpStatus.NOT_FOUND;
            case "3001" -> HttpStatus.CONFLICT;
            case "4291" -> HttpStatus.TOO_MANY_REQUESTS;
            case "5031" -> HttpStatus.SERVICE_UNAVAILABLE;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(ApiResult.fail(exception.code(), exception.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResult<Void>> badArg(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(ApiResult.fail("1001", exception.getMessage()));
    }
}