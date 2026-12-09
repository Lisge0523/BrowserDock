package com.minibrowser.server.m2.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * 把 {@link ApiException} 转成契约要求的 problem+json。
 *
 * <p>响应头 {@code Content-Type} 必须是 {@code application/problem+json}，不是
 * {@code application/json}：契约里 check.mjs 的断言就是按这个媒体类型查的，
 * 前端也按它决定走错误分支还是业务分支。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApi(ApiException ex) {
        // 4xx 是调用方的错，不记堆栈（否则日志里全是别人写错的参数，真正的 500 被淹掉）
        if (ex.getStatus() >= 500) {
            log.error("M2 {} {}: {}", ex.getStatus(), ex.getCode(), ex.getMessage(), ex);
        } else {
            log.debug("M2 {} {}: {}", ex.getStatus(), ex.getCode(), ex.getMessage());
        }
        return ResponseEntity.status(ex.getStatus())
                .contentType(MediaType.parseMediaType("application/problem+json"))
                .body(ex.toProblemBody());
    }

    /**
     * 兜底：任何没被识别的异常都不能漏成 Spring 默认的 WHITE LABEL 页面。
     * 契约里 500 的 code 只有一个值 {@code internal}，且要求带 sessionId——
     * 这里拿不到 sessionId，所以只保证格式对，具体排查靠日志里的堆栈。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpected(Exception ex) {
        log.error("M2 未预期异常", ex);
        ApiException wrapped = new ApiException(500, "internal", "服务内部错误，请记录时间与请求路径后报给 M2");
        return ResponseEntity.status(500)
                .contentType(MediaType.parseMediaType("application/problem+json"))
                .body(wrapped.toProblemBody());
    }
}
