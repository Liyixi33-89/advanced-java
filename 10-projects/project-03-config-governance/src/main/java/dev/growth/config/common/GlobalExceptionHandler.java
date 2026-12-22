package dev.growth.config.common;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResult<Void>> biz(BizException exception) {
        HttpStatus status = switch (exception.code()) {
            case "2001" -> HttpStatus.NOT_FOUND;
            case "2002", "3001" -> HttpStatus.CONFLICT;
            case "2003" -> HttpStatus.FORBIDDEN;
            default -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(ApiResult.fail(exception.code(), exception.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResult<Void>> badArg(IllegalArgumentException exception) {
        return ResponseEntity.badRequest().body(ApiResult.fail("1001", exception.getMessage()));
    }
}