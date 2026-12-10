package com.minibrowser.server.m2.ws;

/**
 * 帧格式的常量与编码器。**契约 {@code ws/v0.1.md} §3 的 Java 侧唯一副本。**
 *
 * <p>把"13 字节头怎么拼"收在一个方法里，是为了让 {@link WsFramePump} 和测试用同一个实现。
 * 让每个发送点各自 {@code ByteBuffer.allocate(13)} 拼一遍，第一次就能拼对，第二次改口径时
 * 一定会漏一处——而漏掉的那处表现为"前端画面偶尔花屏"，是最难定位的一类问题。
 */
public final class WsProtocol {

    private WsProtocol() {
    }

    /**
     * 线上协议版本，随 {@code hello} 下发。
     *
     * <p>契约 §10：帧格式一变就进位（{@code 0.1} → {@code 0.2}），并在 CHANGELOG 写清
     * "老前端会怎样"。所以这个值**不许**跟着 app 版本号走，它只描述帧格式。
     */
    public static final String VERSION = "0.1";

    /** 13 字节头：uint8 type + uint32BE frameId + int64BE ts。 */
    public static final int FRAME_HEADER_BYTES = 13;

    /** 一期只有这一种帧类型。0x02 及以后留给后续版本，老前端靠"未知类型整帧丢弃"活着。 */
    public static final int FRAME_TYPE_JPEG = 0x01;

    /**
     * 拼一帧二进制画面。
     *
     * <p><b>全部大端</b>（{@link java.nio.ByteOrder#BIG_ENDIAN} 是 {@code ByteBuffer} 的默认值，
     * 但这里显式写出来）：契约 §3.2 把"大小端"列为三条容易错的坑之首，JS 侧靠
     * {@code DataView} 的第二个参数读，两边只要有一边靠默认值，换个人重写就会错。
     *
     * <p>{@code ts} 是**帧产出时刻**，不是发送时刻（契约 §3.1）。差别在于：帧泵取到 JPEG
     * 到广播出去之间可能有几百毫秒（连接慢、GC），用发送时刻会让前端算延迟时凭空多出这一段，
     * 从而误判"网络很差"。
     *
     * @param frameId 会话生命周期内单调递增，**重连不重置**（契约 §3.3）。丢帧会导致跳号，
     *                客户端不许拿它做连续性判断。
     * @param tsMillis 服务端 UTC 毫秒
     */
    public static byte[] encodeFrame(long frameId, long tsMillis, byte[] jpeg) {
        java.nio.ByteBuffer buf = java.nio.ByteBuffer
                .allocate(FRAME_HEADER_BYTES + jpeg.length)
                .order(java.nio.ByteOrder.BIG_ENDIAN);
        buf.put((byte) FRAME_TYPE_JPEG);
        buf.putInt((int) frameId);
        buf.putLong(tsMillis);
        buf.put(jpeg);
        buf.flip();
        return buf.array();
    }
}
