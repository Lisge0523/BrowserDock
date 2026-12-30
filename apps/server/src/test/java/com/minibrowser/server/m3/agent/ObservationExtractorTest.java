package com.minibrowser.server.m3.agent;

import com.minibrowser.server.m3.client.NodeInfo;
import com.minibrowser.server.m3.client.ObservationInfo;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class ObservationExtractorTest {
    private final ObservationInfo obs = new ObservationInfo("o", "AGENT", 1, "https://example.test", "示例",
            null, null, List.of(new NodeInfo(3, "button", "提交", "private", "button", null, true, false, true)),
            1, false, null, 1L);

    private String extract(Integer ref, String key, String type) {
        var schema = Map.of("type", "object", "properties", Map.of(key, Map.of("type", type)), "required", List.of(key));
        return ObservationExtractor.extract(obs, new AgentAction("extract",
                ref == null ? Map.of("schema", schema) : Map.of("ref", ref, "schema", schema), null, null, null, null));
    }

    @Test
    void projectionReadsPageAndNodeInTheirOwnScopes() {
        assertThat(extract(null, "title", "string")).isEqualTo("{\"title\":\"示例\"}");
        assertThat(extract(3, "enabled", "boolean")).isEqualTo("{\"enabled\":true}");
        assertThat(extract(3, "ref", "integer")).isEqualTo("{\"ref\":3}");
    }

    @Test
    void rejectsMissingOrPrivateFieldsAndWrongTypes() {
        assertThatThrownBy(() -> extract(null, "text", "string")).isInstanceOf(ModelOutputInvalidException.class);
        assertThatThrownBy(() -> extract(4, "name", "string")).isInstanceOf(ModelOutputInvalidException.class);
        assertThatThrownBy(() -> extract(3, "value", "string")).isInstanceOf(ModelOutputInvalidException.class);
        assertThatThrownBy(() -> extract(3, "ref", "string")).isInstanceOf(ModelOutputInvalidException.class);
    }
}
