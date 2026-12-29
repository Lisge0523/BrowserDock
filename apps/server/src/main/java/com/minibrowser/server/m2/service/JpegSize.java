package com.minibrowser.server.m2.service;

/**
 * 从 JPEG 字节里读宽高。**不引第三方图片库**：只为拿两个整数把 ImageIO 拉进来不值当
 * （ImageIO 会完整解码一遍，一张 1280×720 的截图解码出上百万像素的 int[]，而这里只需要
 * 头部 4 个字节），何况 worker 侧本来就是 Chromium 出的标准 JPEG，标记结构规整。
 *
 * <p><b>为什么 M2 要提供这个</b>：M3 的 {@code RunArtifact} 契约里有 {@code width/height/sizeBytes}
 * 三个字段，但 v0.1 的 {@code SnapshotRef} 只有 {@code key/url/capturedAt}，M3 拿不到尺寸，
 * 只能把 {@code sizeBytes} 写死 0、宽高留 null。字节数 M2 本来就有（{@code jpeg.length}），
 * 宽高只在 SOF 段里，两者都是"顺手就有"的信息，缺了纯属没往下传。
 *
 * <p><b>解析失败一律返回 null，不抛异常</b>：这段代码在存证主路径上，一张图读不出尺寸
 * 不该让整次存证失败——证据的价值在于图本身，元数据缺了顶多是列表里少显示两个数字。
 * 与之相对，调用方拿到 null 后必须<b>不写</b>这两个字段，而不是写 0：
 * {@code width=0} 会被前端当真（渲染成 0 宽），而 {@code null} 会被当成"未知"跳过。
 */
public final class JpegSize {

    private static final int MARKER_PREFIX = 0xFF;
    /** SOF0..SOF15，但 C4(DHT)、C8(JPG)、CC(DAC) 不是帧头，要跳过。 */
    private static final int SOF_MIN = 0xC0;
    private static final int SOF_MAX = 0xCF;
    private static final int DHT = 0xC4;
    private static final int JPG = 0xC8;
    private static final int DAC = 0xCC;
    /** SOI + 一个最简 APP0 段 + SOS，最短合法头部也远超这个数；比它短的一定不是 JPEG。 */
    private static final int MIN_LENGTH = 16;

    private JpegSize() {
    }

    /**
     * @param jpeg 完整的 JPEG 字节
     * @return 宽高；不是 JPEG、被截断、或没有 SOF 段时返回 {@code null}
     */
    public static Size of(byte[] jpeg) {
        if (jpeg == null || jpeg.length < MIN_LENGTH) {
            return null;
        }
        // 契约上叫 JPEG，但真收到 PNG 也不能崩：先认 SOI(FFD8)，不是就当未知。
        if ((jpeg[0] & 0xFF) != MARKER_PREFIX || (jpeg[1] & 0xFF) != 0xD8) {
            return null;
        }
        int i = 2;
        while (i + 3 < jpeg.length) {
            // 段与段之间允许填充 0xFF，也允许 0xFF 后面跟 0x00（字节填充），都要跳过。
            if ((jpeg[i] & 0xFF) != MARKER_PREFIX) {
                // 段边界错乱说明数据已经不可信，继续读只会读出一个离谱的数字。
                return null;
            }
            while (i < jpeg.length && (jpeg[i] & 0xFF) == MARKER_PREFIX) {
                i++;
            }
            if (i >= jpeg.length) {
                return null;
            }
            int marker = jpeg[i] & 0xFF;
            i++;
            // 无载荷的独立标记（RSTn、TEM）不占长度字段，直接看下一个。
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
                continue;
            }
            if (i + 1 >= jpeg.length) {
                return null;
            }
            int segmentLength = ((jpeg[i] & 0xFF) << 8) | (jpeg[i + 1] & 0xFF);
            // 长度字段本身算在内，所以 <2 就是坏数据；越界同理。
            if (segmentLength < 2 || i + segmentLength > jpeg.length) {
                return null;
            }
            if (marker >= SOF_MIN && marker <= SOF_MAX
                    && marker != DHT && marker != JPG && marker != DAC) {
                // SOF 段：长度(2) 精度(1) 高(2) 宽(2)；从段首 i 算起，高在 i+3、宽在 i+5。
                if (segmentLength < 7) {
                    return null;
                }
                int height = ((jpeg[i + 3] & 0xFF) << 8) | (jpeg[i + 4] & 0xFF);
                int width = ((jpeg[i + 5] & 0xFF) << 8) | (jpeg[i + 6] & 0xFF);
                // 0 尺寸在 JPEG 里不合法（渐进式也至少 1×1），当未知处理更安全。
                return (width > 0 && height > 0) ? new Size(width, height) : null;
            }
            if (marker == 0xDA) {
                // SOS 之后是压缩数据，再往后找 SOF 只会在熵编码数据里撞出假标记。
                return null;
            }
            i += segmentLength;
        }
        return null;
    }

    /** 图片尺寸。用 int 而不是 long：JPEG 的 SOF 段就是 16 位无符号，上限 65535。 */
    public record Size(int width, int height) {
    }
}
