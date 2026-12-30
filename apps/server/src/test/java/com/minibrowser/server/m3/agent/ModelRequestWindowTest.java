package com.minibrowser.server.m3.agent;

import com.minibrowser.server.m3.config.M3Properties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class ModelRequestWindowTest {
    @Test
    void concurrentRequestsShareOneRollingMinute() {
        var time = new AtomicLong();
        var window = new ModelRequestWindow(25, time::get);
        assertThat(IntStream.range(0, 100).parallel().filter(i -> window.tryAcquire()).count()).isEqualTo(25);
        time.set(TimeUnit.MINUTES.toNanos(1) - 1);
        assertThat(window.tryAcquire()).isFalse();
        time.incrementAndGet();
        assertThat(window.tryAcquire()).isTrue();
    }

    @Test
    void retriesUseQuotaAndObserveRetryAfter() {
        var properties = new M3Properties();
        properties.getModel().setApiKey("fixture");
        properties.getModel().setBaseUrl("http://model.test");
        properties.getModel().setRequestsPerMinute(1);
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://model.test/chat/completions"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "8"));
        AtomicLong slept = new AtomicLong();
        var client = new HttpModelClient(properties, builder.build(), 500L, slept::addAndGet);
        assertThatThrownBy(() -> client.chat(List.of(ChatMessage.user("test"))))
                .isInstanceOf(ModelThrottledException.class).hasMessageContaining("每分钟");
        assertThat(slept.get()).isEqualTo(8000);
        server.verify();
    }
}
