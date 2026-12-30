package com.minibrowser.server.m2.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.WebSocketSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class WsConnectionRegistryHandoffTest {
    @Test
    void closingOldViewerPreservesHandoffAndStillEnforcesCapacity() {
        var registry = new WsConnectionRegistry(new ObjectMapper(), 2);
        var old = new WsConnection(mock(WebSocketSession.class), "s", "p");
        var canvas = new WsConnection(mock(WebSocketSession.class), "s", "p");
        var other = new WsConnection(mock(WebSocketSession.class), "s", "p");
        assertThat(registry.register(old)).isEqualTo(WsConnectionRegistry.Admission.OK);
        assertThat(registry.register(canvas)).isEqualTo(WsConnectionRegistry.Admission.OK);
        assertThat(registry.register(other)).isEqualTo(WsConnectionRegistry.Admission.AT_CAPACITY);
        registry.unregister(old);
        registry.unregister(old);
        assertThat(registry.connections("s")).containsExactly(canvas);
        assertThat(registry.register(other)).isEqualTo(WsConnectionRegistry.Admission.OK);
        assertThat(registry.count("s")).isEqualTo(2);
        registry.unregister(other);
        registry.unregister(canvas);
        assertThat(registry.viewedSessions()).isEmpty();
    }
}
