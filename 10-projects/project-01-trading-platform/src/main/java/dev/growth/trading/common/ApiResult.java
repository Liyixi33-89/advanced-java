package dev.growth.trading.common;

public record ApiResult<T>(String code, String message, T data, String traceId) {
    public static <T> ApiResult<T> ok(T data) {
        return new ApiResult<>("0", "ok", data, TraceContext.current());
    }

    public static <T> ApiResult<T> fail(String code, String message) {
        return new ApiResult<>(code, message, null, TraceContext.current());
    }
}