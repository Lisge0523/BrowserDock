package com.minibrowser.server.m2.ws;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 下行文本帧（契约 {@code ws/v0.1.md} §7.1）。一帧一条 JSON，{@code type} 区分。
 *
 * <p>全部用 record + {@code @JsonInclude(NON_NULL)}：契约里这些可选字段是"没传就没有这个字段"，
 * 不是"值为 null"。区别在客户端上是 {@code reason?: string} 和 {@code reason: string | null}——
 * 后者会逼着调用方在每个分支里写 {@code if (reason != null)}，而真正的语义是"这次没有原因"。
 */
public final class WsDownlinkFrames {

    private WsDownlinkFrames() {
    }

    /**
     * 连接建立后**第一帧，必定是它**（契约 §7.1）。
     *
     * @param protocolVersion 帧格式版本，见 {@link WsProtocol#VERSION}
     * @param status          会话状态。客户端要靠它判断"我是接上了一个活会话，还是一个正在收尾的"
     * @param serverTime      **给前端算时钟偏移用**：{@code ts} 是服务端时钟，前端本地钟不准时
     *                        按它校正，否则自己算出来的延迟会有一个几百毫秒的常数误差
     */
    public record Hello(String protocolVersion,
                        String sessionId,
                        Viewport viewport,
                        int fps,
                        Control control,
                        String status,
                        long serverTime) {

        public static final String TYPE = "hello";

        /**
         * 帧类型。**必须打 {@code @JsonProperty}**：Jackson 对 record 只认组件，
         * 额外声明的 {@code type()} 访问器默认不会被当成属性——不显式标注的话，
         * 序列化出来的 JSON 里就没有 {@code type} 字段，而前端靠它分支。
         * 这个坑在单测里表现为"hello 的 type 是空串"，在生产里表现为"前端收到帧但不认识"。
         */
        @JsonProperty("type")
        public String type() {
            return TYPE;
        }
    }

    public record Viewport(int width, int height) {
    }

    /**
     * 控制权变更。字段与 OpenAPI {@code ControlState} 一致，再多一个 {@code reason}。
     *
     * <p>{@code version} 是前端下一次 {@code input} 必须携带的值——所以这条帧不只是"通知"，
     * 它是**下一条上行帧的凭据来源**。丢掉它，前端下一次输入必然被
     * {@code session-version-conflict} 拒掉。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Control(String holder, int version, Long changedAt, String reason) {

        public static final String TYPE = "control";

        /**
         * 帧类型。**必须打 {@code @JsonProperty}**：Jackson 对 record 只认组件，
         * 额外声明的 {@code type()} 访问器默认不会被当成属性——不显式标注的话，
         * 序列化出来的 JSON 里就没有 {@code type} 字段，而前端靠它分支。
         * 这个坑在单测里表现为"hello 的 type 是空串"，在生产里表现为"前端收到帧但不认识"。
         */
        @JsonProperty("type")
        public String type() {
            return TYPE;
        }
    }

    /**
     * 会话状态变化（STOPPING / STOPPED / FAILED），或降帧提示（契约 §4 第 4 条）。
     *
     * <p>{@code fps} 是本实现对契约 §4 第 4 条的一处**补字段**：那一条要求"把 fps 降到 5，
     * 并推一条 status 提示"，但 §7.1 给 {@code status} 定义的负载只有
     * {@code {status, failReason?}}——没有任何地方能表达"你现在被降帧了"。
     * 三个选项里：编一个假的 status 值是撒谎；新开一个 {@code type} 是加能力（要改契约文档）；
     * 加一个可选字段是老客户端天然忽略的（它只读自己认识的键）。
     * 选第三个，并在这里写明它是契约外的扩展，需要补一行文档。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Status(String status, String failReason, Integer fps) {

        public static final String TYPE = "status";

        /**
         * 帧类型。**必须打 {@code @JsonProperty}**：Jackson 对 record 只认组件，
         * 额外声明的 {@code type()} 访问器默认不会被当成属性——不显式标注的话，
         * 序列化出来的 JSON 里就没有 {@code type} 字段，而前端靠它分支。
         * 这个坑在单测里表现为"hello 的 type 是空串"，在生产里表现为"前端收到帧但不认识"。
         */
        @JsonProperty("type")
        public String type() {
            return TYPE;
        }
    }

    /**
     * 协议级错误。**不关连接**（契约 §7.3），除非同时发 close。
     *
     * <p>{@code code} 只能取 OpenAPI {@code ErrorCode} 里已有的值，不新增 WS 专用码。
     */
    public record Error(String code, String message) {

        public static final String TYPE = "error";

        /**
         * 帧类型。**必须打 {@code @JsonProperty}**：Jackson 对 record 只认组件，
         * 额外声明的 {@code type()} 访问器默认不会被当成属性——不显式标注的话，
         * 序列化出来的 JSON 里就没有 {@code type} 字段，而前端靠它分支。
         * 这个坑在单测里表现为"hello 的 type 是空串"，在生产里表现为"前端收到帧但不认识"。
         */
        @JsonProperty("type")
        public String type() {
            return TYPE;
        }
    }

    /**
     * 心跳。客户端原样带回 {@code ts} 到 {@code pong}，服务端据此算 RTT。
     *
     * <p>{@code ping}/{@code pong} **不续期会话空闲计时**（契约 §5.3 与 §6 两处都写了）：
     * 一条挂着的连接不是"有人在用"的证据，否则一个忘关的 tab 就能让浏览器实例永不释放。
     */
    public record Ping(long ts) {

        public static final String TYPE = "ping";

        /**
         * 帧类型。**必须打 {@code @JsonProperty}**：Jackson 对 record 只认组件，
         * 额外声明的 {@code type()} 访问器默认不会被当成属性——不显式标注的话，
         * 序列化出来的 JSON 里就没有 {@code type} 字段，而前端靠它分支。
         * 这个坑在单测里表现为"hello 的 type 是空串"，在生产里表现为"前端收到帧但不认识"。
         */
        @JsonProperty("type")
        public String type() {
            return TYPE;
        }
    }
}
