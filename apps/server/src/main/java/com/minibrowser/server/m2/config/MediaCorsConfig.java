package com.minibrowser.server.m2.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 媒体读端点的跨源放行。**只有 {@code /api/media/**} 一条**，其余接口不在此列。
 *
 * <p><b>为什么需要它</b>：开发期前端在 {@code :5173}、媒体在 {@code :8080}，是两个源。
 * {@code <img src>} 不受同源策略约束，但 M4 回放页是 {@code fetch(manifestUrl)} 读录制清单的
 * （清单是 JSON，必须过 fetch 才能解析成时间轴）。2026-12-29 实测：缺少 {@code Access-Control-Allow-Origin}
 * 时浏览器直接判 {@code net::ERR_FAILED}，回放页显示「时间轴清单无效或加载失败：Failed to fetch」，
 * 关键帧恒为 0；而同一个地址单独用 curl 请求是 200 + 850 字节的合法 JSON。问题只在浏览器侧。
 *
 * <p><b>为什么用这里而不是在 Controller 里逐个 {@code .header("Access-Control-Allow-Origin", "*")}</b>：
 * 手写只能覆盖"实际请求"，覆盖不到"预检"。一旦有人给媒体地址加了自定义头（例如带
 * {@code Authorization} 去取证据帧），浏览器会先发 {@code OPTIONS}；此时 Spring MVC 因为
 * 找不到任何 CORS 配置，会直接抛 {@code Invalid CORS request}（实测 403），
 * 而这个报错既不像鉴权错、也不像跨源错，归因成本很高。把策略注册到 MVC 层，
 * 预检和实际请求走同一份配置，不会出现两份各自漂移的口径。
 *
 * <p><b>放开源不等于放开读</b>：这个端点的授权完全在 query 的 {@code exp + sig} 里
 * （见 {@code MediaController} 类注释："地址本身即凭证"）。源不参与"这个地址是否被授权"的判定，
 * 所以允许任意源是自洽的。刻意<b>不</b>开 {@code allowCredentials}：它要求来源写死、
 * 且会允许携带 Cookie，而这里本来就不该收到 Cookie。
 *
 * <p>不放 {@code POST /api/media/{key}/re-sign}：换签要先确认"你有资格要这个对象的地址"，
 * 那是带 JWT 的业务接口，不该被跨源策略顺带放开。
 */
@Configuration
public class MediaCorsConfig implements WebMvcConfigurer {

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/media/**")
                .allowedOrigins("*")
                .allowedMethods("GET", "HEAD", "OPTIONS")
                .allowedHeaders("*")
                // 预检结果缓存 10 分钟：回放页一次要拉清单 + 每帧图片，没有缓存会反复预检。
                .maxAge(600)
                // 前端若想读长度/文件名做进度或另存，这两个头必须显式暴露，否则 JS 取到 null。
                .exposedHeaders("Content-Length", "Content-Disposition");
    }
}
