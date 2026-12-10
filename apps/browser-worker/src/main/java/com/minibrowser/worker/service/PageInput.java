package com.minibrowser.worker.service;

import com.microsoft.playwright.Mouse;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.MouseButton;

import java.util.List;

/**
 * 执行一条人工键鼠（WS 上行 {@code input} 落到页面上的那一步）。
 *
 * <p><b>为什么不用 {@link PageAction} 那条路</b>：{@code PageAction} 是"按 ref/selector 找一个元素
 * 再操作它"，而人工键鼠是**按坐标、按按键**直接作用于页面，它连元素是什么都不需要知道——
 * 人看得见、点得准，服务端不需要也不应该再猜一遍"他想点哪个元素"。两条路混在一起，
 * 会让"AI 点了哪"和"人点了哪"在日志上变成同一种记录。
 *
 * <p><b>修饰键的处理</b>：先按下一路修饰键、执行、再反序松开（{@code finally} 里）。
 * 直接拼 {@code "Control+a"} 字符串也能用，但那样只在 {@code press} 上成立，
 * {@code down}/{@code click}/{@code insertText} 全都用不了——同一个 {@code modifiers} 字段
 * 在四种 action 下要走同一套语义，才不会有"按住 Shift 点击"在某个 action 上静默失效。
 */
public final class PageInput {

    private PageInput() {
    }

    /**
     * 一条输入。字段与契约 {@code InputEventPayload} 一一对应，**不做裁剪**：
     * 裁剪（比如"mouse 用不到 key"）只会让 server 侧少一个能校验的东西。
     */
    public record Command(String kind, String action, Integer x, Integer y, String button,
                          Integer clickCount, String key, String text, List<String> modifiers,
                          Integer deltaX, Integer deltaY) {
    }

    public static void apply(Page page, Command cmd) {
        List<String> mods = cmd.modifiers() == null ? List.of() : cmd.modifiers();
        int pressed = 0;
        try {
            for (String m : mods) {
                page.keyboard().down(m);
                pressed++;
            }
            switch (cmd.kind()) {
                case "mouse" -> mouse(page, cmd);
                case "key" -> key(page, cmd);
                case "wheel" -> page.mouse().wheel(nz(cmd.deltaX()), nz(cmd.deltaY()));
                case "text" -> page.keyboard().insertText(cmd.text());
                default -> throw new IllegalArgumentException(
                        "不认识的人工输入 kind=" + cmd.kind() + "（合法值 mouse / key / wheel / text）");
            }
        } finally {
            // 反序松开。不松开的话修饰键会一直按着——用户的下一句话就变成了 Ctrl+X，
            // 而这条输入本身是"成功"的，日志上看不出来。
            for (int i = pressed - 1; i >= 0; i--) {
                try {
                    page.keyboard().up(mods.get(i));
                } catch (RuntimeException ignored) {
                    // 页面在这一次操作里导航走了，松开事件发不出去。此时按住状态随旧页面一起没了，
                    // 不需要补救，更不该让"松开失败"盖掉真正的那条异常。
                }
            }
        }
    }

    private static void mouse(Page page, Command cmd) {
        double x = nz(cmd.x());
        double y = nz(cmd.y());
        MouseButton button = button(cmd.button());
        switch (cmd.action()) {
            case "move" -> page.mouse().move(x, y);
            case "down" -> page.mouse().down(new Mouse.DownOptions().setButton(button));
            case "up" -> page.mouse().up(new Mouse.UpOptions().setButton(button));
            case "click", "double" -> {
                // double 等价于 clickCount=2，但**显式给 clickCount 可以表达三击**（契约原文），
                // 所以显式的值优先于 action 隐含的值。
                int count = cmd.clickCount() != null ? cmd.clickCount() : ("double".equals(cmd.action()) ? 2 : 1);
                page.mouse().click(x, y, new Mouse.ClickOptions()
                        .setButton(button)
                        .setClickCount(Math.max(1, count)));
            }
            default -> throw new IllegalArgumentException("kind=mouse 不支持的 action=" + cmd.action());
        }
    }

    private static void key(Page page, Command cmd) {
        switch (cmd.action()) {
            case "press" -> page.keyboard().press(cmd.key());
            // type 逐字符发 keydown/keypress/input/keyup。中文等打不出来的文本要走
            // kind=text + insert（契约里那句话就是这个意思），type 对它们只会发出空按键。
            case "type" -> page.keyboard().type(cmd.text());
            default -> throw new IllegalArgumentException("kind=key 不支持的 action=" + cmd.action());
        }
    }

    private static MouseButton button(String name) {
        if (name == null) {
            return MouseButton.LEFT;
        }
        return switch (name) {
            case "right" -> MouseButton.RIGHT;
            case "middle" -> MouseButton.MIDDLE;
            case "left" -> MouseButton.LEFT;
            default -> throw new IllegalArgumentException("不认识的鼠标键 " + name);
        };
    }

    private static double nz(Integer v) {
        return v == null ? 0 : v;
    }
}
