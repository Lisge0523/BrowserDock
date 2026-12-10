package com.minibrowser.server.m2.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * C2 {@code POST /sessions/{sessionId}/act} 的出入参。
 *
 * <p><b>这个接口唯一容易做错的地方是"什么算错误"</b>，所以先把分工写在这儿：
 * <ul>
 *   <li>请求本身不合法（{@code type} 没给 text、{@code wait} 的 ms 超上限）→ <b>400</b>。
 *       调用方该改请求。</li>
 *   <li>版本/状态不对（{@code expectedVersion} 不符、控制权不在 AGENT、observationId 不是最新一帧）
 *       → <b>409</b>，且**一个字节都没往页面上发**。调用方该重新 getSession / observation。</li>
 *   <li>动作执行了但没成功（元素没了、点不动、导航被白名单挡住）→ <b>200 + ok=false</b>，
 *       细因在 {@code error.code}。调用方该重新观察，不是重试同一个请求。</li>
 * </ul>
 * 三者混成一种会让调用方写出"遇到 409 就重试"的循环——而 409 重试多少次都不会成功。
 */
public final class ActDtos {

    private ActDtos() {
    }

    /** 契约 ActRequest.action 的封闭枚举。 */
    public static final List<String> ACTIONS = List.of(
            "click", "type", "key", "scroll", "select", "hover", "navigate", "wait");

    /**
     * 契约 {@code ActRequest}。除了 {@code action}/{@code expectedVersion}/{@code observationId}
     * 必填，其余字段按 action 分支校验——校验在 {@code SessionService} 里，
     * 这里刻意不写 {@code @NotNull}：那样错误会变成 Spring 的 400 参数异常体，
     * 格式和我们的 problem+json 不一致，而契约要求所有 4xx 同一个形状。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActRequest(
            String action,
            String observationId,
            Integer ref,
            Target target,
            String text,
            String key,
            String optionValue,
            Integer deltaX,
            Integer deltaY,
            Integer ms,
            String url,
            Integer expectedVersion) {
    }

    /**
     * 契约 {@code Target}。三种定位方式任选其一，优先级 role+name &gt; selector &gt; 坐标。
     *
     * <p>{@code x/y} 是**视口坐标**（契约原文），和 observation 里 {@code Bounds} 给的
     * 页面绝对坐标不是一套坐标系。混用会点在同一页的另一个位置，而两边都不会报错。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Target(String role, String name, Integer nth, String selector, Integer x, Integer y) {
    }

    /**
     * 契约 {@code ActResult}。{@code ok}/{@code action}/{@code durationMs}/{@code control} 必填，
     * 所以用 {@code boolean} 与 {@code int}；
     * 其余可空，靠 {@code NON_NULL} 在序列化时整个字段消失（不是给一个 null）。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActResult(
            boolean ok,
            String action,
            int durationMs,
            Boolean pageChanged,
            Boolean staleRef,
            String url,
            SessionDtos.Control control,
            ActError error) {
    }

    /**
     * 契约 {@code ActError}。{@code code} 的取值是**另一套枚举**，不是 {@code ErrorCode}：
     * 这些是"动作层面的失败"，不是"接口层面的错误"。所以它活在 200 的响应体里，
     * 不进 problem+json，也不该被 ApiException 拿去当 code 用。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ActError(String code, String message) {

        public static final String TARGET_NOT_FOUND = "TARGET_NOT_FOUND";
        public static final String TARGET_NOT_INTERACTABLE = "TARGET_NOT_INTERACTABLE";
        public static final String TIMEOUT = "TIMEOUT";
        public static final String NAVIGATION_BLOCKED = "NAVIGATION_BLOCKED";
        public static final String EVALUATION_ERROR = "EVALUATION_ERROR";

        /** 契约 ActError.code 的封闭枚举，用于校验 worker 回来的码不是现编的。 */
        public static final List<String> CODES = List.of(
                TARGET_NOT_FOUND, TARGET_NOT_INTERACTABLE, TIMEOUT, NAVIGATION_BLOCKED, EVALUATION_ERROR);
    }
}
