package com.minibrowser.server.m2.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 守住 JPEG 尺寸解析。这段代码的失败模式不是崩溃，而是<b>悄悄给出错数字</b>——
 * 宽高反了、把熵编码数据撞出的假标记当 SOF、把截断的文件读成 1×1。
 * 这些都不会让任何用例变红，只会让产物列表里显示一个看着像真的、其实错掉的尺寸。
 *
 * <p>所以用例的重点在"什么时候必须返回 null"，而不是"正常情况能读出数"。
 */
class JpegSizeTest {

    /** 造一个最小可解析的 JPEG 头：SOI + SOF0(高 w 宽) + SOS。 */
    private static byte[] jpeg(int width, int height) {
        return new byte[]{
                (byte) 0xFF, (byte) 0xD8,                         // SOI
                (byte) 0xFF, (byte) 0xC0, 0x00, 0x11, 0x08,      // SOF0，段长 17，精度 8
                (byte) ((height >> 8) & 0xFF), (byte) (height & 0xFF),
                (byte) ((width >> 8) & 0xFF), (byte) (width & 0xFF),
                0x03,                                            // 3 个分量
                0x01, 0x11, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
                (byte) 0xFF, (byte) 0xDA, 0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        };
    }

    @Test
    @DisplayName("1280×720：宽高不能读反（读反了不会报错，只会显示一个假尺寸）")
    void readsWidthAndHeightInRightOrder() {
        JpegSize.Size size = JpegSize.of(jpeg(1280, 720));

        assertThat(size).isNotNull();
        assertThat(size.width()).isEqualTo(1280);
        assertThat(size.height()).isEqualTo(720);
    }

    @Test
    @DisplayName("非正方形才能发现宽高读反；这里再用 720×1280 反向核一次")
    void catchesSwappedDimensions() {
        JpegSize.Size size = JpegSize.of(jpeg(720, 1280));

        assertThat(size.width()).isEqualTo(720);
        assertThat(size.height()).isEqualTo(1280);
    }

    @Test
    @DisplayName("PNG 冒充 JPEG：返 null，绝不能把 PNG 的 IHDR 当 SOF 读出个尺寸")
    void pngIsNotJpeg() {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D,
                'I', 'H', 'D', 'R', 0, 0, 0x05, 0, 0, 0, 0x02, (byte) 0xD0};

        assertThat(JpegSize.of(png)).isNull();
    }

    @Test
    @DisplayName("截断在 SOF 中间：返 null，不给半个尺寸")
    void truncatedBeforeSofPayload() {
        byte[] full = jpeg(1280, 720);
        // 只留到 SOF 的段长字段为止（下标 5），宽高都还没读到
        byte[] cut = Arrays.copyOf(full, 6);

        assertThat(JpegSize.of(cut)).isNull();
    }

    @Test
    @DisplayName("空数组 / null / 过短：返 null 而不是抛异常（这段在存证主路径上）")
    void degenerateInputs() {
        assertThat(JpegSize.of(null)).isNull();
        assertThat(JpegSize.of(new byte[0])).isNull();
        assertThat(JpegSize.of(new byte[]{(byte) 0xFF, (byte) 0xD8})).isNull();
    }

    @Test
    @DisplayName("尺寸为 0 的非法 SOF：返 null，不返 0×0（0 会被前端当真渲染）")
    void zeroDimensionsAreUnknownNotZero() {
        assertThat(JpegSize.of(jpeg(0, 0))).isNull();
    }

    @Test
    @DisplayName("DHT(C4)/DAC(CC) 落在 SOF 区段里，不能被误当帧头")
    void skipsNonFrameSofRangeMarkers() {
        // SOI + DHT 段（段长 4，载荷 2 字节）+ SOF0(640×480) + SOS
        byte[] data = new byte[]{
                (byte) 0xFF, (byte) 0xD8,
                (byte) 0xFF, (byte) 0xC4, 0x00, 0x04, 0x00, 0x00,
                (byte) 0xFF, (byte) 0xC0, 0x00, 0x11, 0x08,
                0x01, (byte) 0xE0,   // 高 480
                0x02, (byte) 0x80,   // 宽 640
                0x03,
                0x01, 0x11, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
                (byte) 0xFF, (byte) 0xDA, 0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        };

        JpegSize.Size size = JpegSize.of(data);

        assertThat(size).isNotNull();
        assertThat(size.width()).isEqualTo(640);
        assertThat(size.height()).isEqualTo(480);
    }
}
