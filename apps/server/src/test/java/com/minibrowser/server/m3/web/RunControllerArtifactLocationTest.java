package com.minibrowser.server.m3.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.minibrowser.server.m3.service.ControlService;
import com.minibrowser.server.m3.service.QueryService;
import com.minibrowser.server.m3.service.TaskService;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

/**
 * 证据帧 302 Location 的浏览器可达性：只有与本服务当前请求同源（scheme/host/port 一致）的 M2 本地媒体地址
 * 才收敛为同源相对路径；外域 /api/media 地址与外部对象存储地址保持绝对，避免跨源部署被错误指向 M3 自身。
 *
 * <p>相对 Location 由浏览器按发起请求的 URL 解析，因此“与当前请求同源”正是可以安全改写为相对路径的充要条件。
 */
class RunControllerArtifactLocationTest {

    private static final String PROJECT = "prj-1";
    private static final String TOKEN = "jwt-token";
    private static final String RUN = "run-1";
    private static final String LOCAL_ORIGIN = "http://localhost:8080";

    private QueryService queryService;
    private RunController controller;

    @BeforeEach
    void setUp() {
        queryService = mock(QueryService.class);
        controller = new RunController(mock(TaskService.class), queryService, mock(ControlService.class));
    }

    /** 模拟浏览器经 http://localhost:8080 访问本服务（开发/默认部署）。 */
    private URI locationFor(String mediaUrl) {
        return locationFor(mediaUrl, "http", "localhost", 8080);
    }

    private URI locationFor(String mediaUrl, String requestScheme, String requestHost, int requestPort) {
        when(queryService.resolveArtifactLocation(PROJECT, TOKEN, RUN, 5)).thenReturn(mediaUrl);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setScheme(requestScheme);
        request.setServerName(requestHost);
        request.setServerPort(requestPort);
        ResponseEntity<Void> response = controller.resolveArtifactContent(
                PROJECT, "Bearer " + TOKEN, RUN, 5, request);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        return response.getHeaders().getLocation();
    }

    @Test
    @DisplayName("本服务同源（http://localhost:8080）的 /api/media 绝对地址 -> 同源相对路径，保留 path 与签名查询串")
    void localMediaAbsoluteUrlBecomesRelative() {
        String signed = "http://localhost:8080/api/media/snap-s1.jpg?exp=1798278142&sig=f570ee9a";
        URI location = locationFor(signed);
        assertThat(location).isEqualTo(URI.create("/api/media/snap-s1.jpg?exp=1798278142&sig=f570ee9a"));
        assertThat(location.isAbsolute()).isFalse();
        assertThat(location.getRawQuery()).isEqualTo("exp=1798278142&sig=f570ee9a");
    }

    @Test
    @DisplayName("同服务自定义端口/自定义域名与 https：与当前请求 origin 完全一致才重写，并保留 query")
    void sameServiceCustomPortAndHttpsBecomeRelative() {
        String httpsUrl = "https://media.internal:8443/api/media/snap-s2.jpg?exp=1798278142&sig=abc%2Bdef";
        URI location = locationFor(httpsUrl, "https", "media.internal", 8443);
        assertThat(location).isEqualTo(URI.create("/api/media/snap-s2.jpg?exp=1798278142&sig=abc%2Bdef"));
        assertThat(location.isAbsolute()).isFalse();
        assertThat(location.getRawQuery()).isEqualTo("exp=1798278142&sig=abc%2Bdef");

        String plainCustomPort = "http://127.0.0.1:18080/api/media/snap-s3.jpg?exp=1&sig=2";
        URI viaIpAndPort = locationFor(plainCustomPort, "http", "127.0.0.1", 18080);
        assertThat(viaIpAndPort).isEqualTo(URI.create("/api/media/snap-s3.jpg?exp=1&sig=2"));
    }

    @Test
    @DisplayName("默认端口等价：https 443 / http 80 与省略端口视为同源")
    void defaultPortsAreEquivalentForSameOrigin() {
        URI httpsDefault = locationFor("https://media.example.com/api/media/snap-s4.jpg?exp=7&sig=8",
                "https", "media.example.com", 443);
        assertThat(httpsDefault).isEqualTo(URI.create("/api/media/snap-s4.jpg?exp=7&sig=8"));

        URI explicitDefault = locationFor("http://localhost:80/api/media/snap-s5.jpg?exp=9",
                "http", "localhost", 80);
        assertThat(explicitDefault).isEqualTo(URI.create("/api/media/snap-s5.jpg?exp=9"));
    }

    @Test
    @DisplayName("外域 http/https 的 /api/media 地址原样保留，不重写为 M3 自身路径（query 完整保留）")
    void externalHostMediaUrlStaysAbsolute() {
        String externalHttp = "http://media.example.com/api/media/snap-s1.jpg?exp=1798278142&sig=f570ee9a";
        URI httpLocation = locationFor(externalHttp);
        assertThat(httpLocation).isEqualTo(URI.create(externalHttp));
        assertThat(httpLocation.isAbsolute()).isTrue();

        String externalHttps = "https://cdn.example.com/api/media/snap-s1.jpg?exp=1798278142&sig=f570ee9a";
        URI httpsLocation = locationFor(externalHttps);
        assertThat(httpsLocation).isEqualTo(URI.create(externalHttps));

        // 反向：本服务在媒体域名/端口上时，访问 M3 的 localhost:8080 地址同样属于外域，原样保留。
        String m3Absolute = "http://localhost:8080/api/media/snap-s1.jpg?exp=1";
        URI viaOtherOrigin = locationFor(m3Absolute, "https", "media.example.com", 443);
        assertThat(viaOtherOrigin).isEqualTo(URI.create(m3Absolute));
    }

    @Test
    @DisplayName("同 host 不同端口或不同 scheme 属于跨源：即使路径是 /api/media 也原样保留")
    void sameHostDifferentPortOrSchemeStaysAbsolute() {
        String otherPort = "http://localhost:8081/api/media/snap-s6.jpg?exp=1&sig=2";
        assertThat(locationFor(otherPort)).isEqualTo(URI.create(otherPort));

        String upgradedScheme = "https://localhost:8080/api/media/snap-s7.jpg?exp=3&sig=4";
        assertThat(locationFor(upgradedScheme)).isEqualTo(URI.create(upgradedScheme));

        String downgradedScheme = "http://media.example.com:8443/api/media/snap-s8.jpg?exp=5";
        assertThat(locationFor(downgradedScheme, "https", "media.example.com", 8443))
                .isEqualTo(URI.create(downgradedScheme));
    }

    @Test
    @DisplayName("外部对象存储（如 MinIO）的绝对预签名地址保持原样")
    void externalPresignedUrlStaysAbsolute() {
        String signed = "https://storage.example.com/bucket/snap-s1.jpg?X-Amz-Signature=abc";
        assertThat(locationFor(signed)).isEqualTo(URI.create(signed));
    }

    @Test
    @DisplayName("已经相对/非 http 的地址按原样透传；同源的非 /api/media 路径不重写")
    void relativeNonHttpOrNonMediaPathPassesThrough() {
        assertThat(locationFor("/fresh")).isEqualTo(URI.create("/fresh"));
        assertThat(locationFor("m3://local/media/snap-s1.jpg")).isEqualTo(URI.create("m3://local/media/snap-s1.jpg"));
        // 相对地址即使带 /api/media 也原样透传（不改变相对基准）。
        assertThat(locationFor("/api/media/snap-s9.jpg?exp=1&sig=2"))
                .isEqualTo(URI.create("/api/media/snap-s9.jpg?exp=1&sig=2"));
        String sameOriginOtherPath = "http://localhost:8080/api/other/snap-s1.jpg?exp=1";
        assertThat(locationFor(sameOriginOtherPath)).isEqualTo(URI.create(sameOriginOtherPath));
    }

    @Test
    @DisplayName("静态 helper：缺少/非法 selfOrigin 时保守不改写；带 userinfo 的同源地址不改写")
    void helperNeverRewritesWithoutValidSelfOrigin() {
        String local = "http://localhost:8080/api/media/snap-s1.jpg?exp=1&sig=2";
        assertThat(RunController.browserReachableLocation(local, null)).isEqualTo(URI.create(local));
        assertThat(RunController.browserReachableLocation(local, "  ")).isEqualTo(URI.create(local));
        assertThat(RunController.browserReachableLocation(local, "not a uri")).isEqualTo(URI.create(local));
        String withUserInfo = "http://user:pass@localhost:8080/api/media/snap-s1.jpg?exp=1";
        assertThat(RunController.browserReachableLocation(withUserInfo, LOCAL_ORIGIN))
                .isEqualTo(URI.create(withUserInfo));
        assertThat(RunController.browserReachableLocation(local, LOCAL_ORIGIN))
                .isEqualTo(URI.create("/api/media/snap-s1.jpg?exp=1&sig=2"));
    }
}
