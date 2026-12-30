package com.minibrowser.server.m3.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.regex.Pattern;

/**
 * 观测结果中的可交互节点（M2 {@code Observation.nodes[]}）。
 *
 * @param ref        节点引用序号，同一 observationId 内有效
 * @param role       ARIA role
 * @param name       可访问名称
 * @param value      当前值（可空）
 * @param htmlTag    标签名（如 button / input）
 * @param bounds     包围盒（可空）
 * @param enabled    是否可用
 * @param focused    是否聚焦
 * @param inViewport 是否位于视口内
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record NodeInfo(
        int ref,
        String role,
        String name,
        String value,
        String htmlTag,
        BoundsInfo bounds,
        boolean enabled,
        boolean focused,
        boolean inViewport
) {
    private static final Pattern SENSITIVE = Pattern.compile(
            "password|passcode|one-time|(?:verification|security)[ _-]?code|credit.card|cc-(number|csc)|"
            + "验证码|密码|口令|银行卡|信用卡|安全码|"
            + "(?:^|[^a-z])(otp|cvv|cvc|pin)(?:[^a-z]|$)", Pattern.CASE_INSENSITIVE);

    // 兼容旧 Worker。格式化、普通 extract 和模型重试共用这一对象。
    public NodeInfo {
        if (sensitive(role, name)) value = null;
    }

    public boolean sensitiveInput() {
        // Worker 识别出的敏感输入没有 value，正常空表单为 ""。缺少值时保守回退到纯文本。
        return sensitive(role, name) || (value == null && ("input".equalsIgnoreCase(htmlTag)
                || "textarea".equalsIgnoreCase(htmlTag) || "select".equalsIgnoreCase(htmlTag)));
    }

    private static boolean sensitive(String role, String name) {
        return SENSITIVE.matcher(role + " " + name).find();
    }
}
