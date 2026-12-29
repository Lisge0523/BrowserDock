package com.minibrowser.server.m2;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 守住媒体端点的跨源放行。
 *
 * <p>为什么需要这组测试：这两个头<b>漏了不会让任何单测变红</b>，只会让浏览器里的回放页
 * 显示「Failed to fetch」，而用 curl 请求同一个地址又是 200 正常。2026-12-29 就踩过一次：
 * 清单 850 字节、9 帧全在，页面关键帧恒为 0，最后定位到缺 CORS 头。
 *
 * <p>两条断言的语义不同，缺任一条都算坏：
 * <ul>
 *   <li><b>GET 要带 {@code Access-Control-Allow-Origin}</b>——实际请求本身要能被 JS 读到。
 *       注意这里断言的是 <b>403 响应也带头</b>：头是拦截器在进 handler 之前加的，
 *       和业务是否失败无关。要是哪天有人把加头挪进 handler，错误响应就会丢头，
 *       浏览器只会给一句 CORS 错误，连 403 里的 {@code media-url-invalid} 都读不到。</li>
 *   <li><b>OPTIONS 预检不能返 401</b>——浏览器预检不带 {@code Authorization}，
 *       安全链一旦把它当未认证请求拦掉，跨源读媒体的自定义头用法直接死在第一步。</li>
 * </ul>
 *
 * <p>用真实签名校验失败的对象来测，而不是造一个真对象：这里关心的是"响应头在不在"，
 * 与对象内容无关；顺带把"匿名 + 错误签名"这条最常见的攻击路径也覆盖了。
 */
@SpringBootTest
@AutoConfigureMockMvc
class MediaCorsTest {

    /** 开发期前端端口。写成常量而不是读配置：这个值的意义是"前端在哪个源"，不是部署参数。 */
    private static final String DEV_FRONTEND_ORIGIN = "http://localhost:5173";

    @Autowired
    private MockMvc mvc;

    @Test
    @DisplayName("GET 媒体地址带跨源头，且 403 也带 —— 否则浏览器读不到 media-url-invalid")
    void mediaGetCarriesCorsHeaderEvenOnError() throws Exception {
        // 这里断言的是"403 也带 ACAO"：头由拦截器在进 handler 之前加，与业务成败无关。
        // 要是哪天有人把加头挪进 handler，错误响应就会丢头，浏览器只给一句 CORS 错误，
        // 连 403 里的 media-url-invalid 都读不到。
        // 刻意不断言 CORP：它是成功路径上写的（只有真取到字节才谈得上"这资源能不能嵌"），
        // 而 CORP 本身只约束 no-cors 请求，CORS 模式的 fetch 不看它，错误响应缺它不影响任何事。
        mvc.perform(get("/api/media/snap-s-1-step-7-abc.jpg")
                        .param("exp", "1")
                        .param("sig", "bad")
                        .header("Origin", DEV_FRONTEND_ORIGIN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("media-url-invalid"))
                .andExpect(header().string("Access-Control-Allow-Origin", "*"));
    }

    @Test
    @DisplayName("OPTIONS 预检返 200 且放行 GET —— 返 401 等于跨源直接报废")
    void preflightIsNotBlockedByAuth() throws Exception {
        mvc.perform(options("/api/media/rec-x-manifest.json")
                        .header("Origin", DEV_FRONTEND_ORIGIN)
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "*"))
                .andExpect(header().string("Access-Control-Allow-Methods",
                        org.hamcrest.Matchers.containsString("GET")));
    }

    @Test
    @DisplayName("换签接口不受跨源放行惠及：匿名 POST 仍然 401")
    void reSignIsStillProtected() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .post("/api/media/snap-s-1-step-7-abc.jpg/re-sign")
                        .header("Origin", DEV_FRONTEND_ORIGIN))
                .andExpect(status().isUnauthorized());
    }
}
