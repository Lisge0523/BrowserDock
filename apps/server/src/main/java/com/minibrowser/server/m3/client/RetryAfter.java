package com.minibrowser.server.m3.client;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/** Retry-After 的秒数或 HTTP 日期。无效值交给调用方使用本地退避。 */
public final class RetryAfter {
    private RetryAfter() {}

    public static long delayMs(String value, Instant now) {
        if (value == null || value.isBlank()) return 0;
        String text = value.trim();
        try {
            if (text.matches("[0-9]+")) return Math.multiplyExact(Long.parseLong(text), 1000L);
            Instant until = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return Math.max(0, Duration.between(now, until).toMillis());
        } catch (NumberFormatException | ArithmeticException | DateTimeParseException invalid) {
            return 0;
        }
    }
}
