package com.minibrowser.server.m2.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * C2 {@code POST /sessions/{sessionId}/control} 的入参。
 *
 * <p>响应直接复用 {@link SessionDtos.Control}：契约里 {@code ControlState} 和会话上的
 * {@code control} 字段本来就是同一个结构（holder / version / changedAt）。
 * 为了"看起来更正式"再抄一个同名 record，只会让两处逐渐长歪。
 *
 * <p><b>take 与 release 合成一个接口</b>，是契约的既定设计：分成两个接口的话，
 * 迟早出现"release 忘了带版本号"的不对称漏洞——而 release 恰恰是最需要 CAS 的那个方向。
 */
public final class ControlDtos {

    private ControlDtos() {
    }

    /** 契约 ControlRequest.reason 的封闭枚举。写错就是 400，不接受"自定义原因"。 */
    public static final List<String> REASONS = List.of(
            "user_takeover", "user_release", "agent_handover", "timeout_auto_release");

    /** 契约 ControlHolder。一期只有两个值，多一个都要先改真源。 */
    public static final List<String> HOLDERS = List.of("AGENT", "HUMAN");

    /**
     * @param expectedVersion 调用方本地持有的版本。不符返 409 且**不排队、不自动重试**——
     *                        排队会让两个客户端互相把对方挤掉，最后一个赢，谁都不知道为什么
     * @param reason           只用于审计与日志，不参与判断。缺省允许（调用方常常不关心）
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ControlRequest(String holder, Integer expectedVersion, String reason) {
    }
}
