package com.minibrowser.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 守住 schema.sql 与文档 §6.2 的一致性。
 *
 * 为什么需要这个测试：M2 的建表来源只有 schema.sql 一处，H2 与 PostgreSQL 都跑它，
 * Hibernate 只做 validate。一旦有人改表忘了改脚本（或反过来），开发机能起来、
 * 验收库却建不出来——这类问题在联调当天才暴露，代价最高。
 *
 * 判据来自《M2-Week1-详细设计-C2契约与接口.md》§6.2：
 *   browser_session        30 列
 *   browser_session_event   8 列
 * 改表时请同时改文档、schema.sql 和这里的三处断言，三者应始终相等。
 */
@SpringBootTest
class SchemaContractTest {

    private static final List<String> SESSION_COLUMNS = List.of(
            "ID", "PROJECT_ID", "PROFILE_REF", "WORKER_ID", "STATUS",
            "CONTROL_HOLDER", "CONTROL_VERSION", "CONTROL_CHANGED_AT",
            "VIEWPORT_WIDTH", "VIEWPORT_HEIGHT", "ALLOWED_DOMAINS",
            "RECORDING_ENABLED", "RECORDING_MODE", "RECORDING_STATUS",
            "RECORDING_MANIFEST_KEY", "RECORDING_FRAME_COUNT", "RECORDING_DURATION_MS",
            "RECORDING_VIDEO_KEY", "SCREENSHOT_COUNT", "CURRENT_URL",
            "FAIL_CODE", "FAIL_MESSAGE", "STOP_REASON",
            "IDLE_TIMEOUT_SECONDS", "IDLE_SINCE", "CREATED_AT", "READY_AT",
            "STOPPED_AT", "LAST_FRAME_AT", "LAST_ACTIVE_AT");

    private static final List<String> EVENT_COLUMNS = List.of(
            "ID", "SESSION_ID", "SEQ", "TS_UTC_MS", "TYPE", "ACTOR", "PAYLOAD", "TRUNCATED");

    @Autowired
    private DataSource dataSource;

    @Test
    @DisplayName("schema.sql 已被执行，两张表存在")
    void tablesExist() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            assertThat(columnsOf(c, "BROWSER_SESSION")).isNotEmpty();
            assertThat(columnsOf(c, "BROWSER_SESSION_EVENT")).isNotEmpty();
        }
    }

    @Test
    @DisplayName("browser_session 是 30 列，且列名与文档 §6.2 一致")
    void sessionColumnsMatchDoc() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            assertThat(columnsOf(c, "BROWSER_SESSION"))
                    .as("列集合应与 §6.2 完全一致；多一列或少一列都要先改文档再改脚本")
                    .containsExactlyInAnyOrderElementsOf(SESSION_COLUMNS);
            assertThat(columnsOf(c, "BROWSER_SESSION")).hasSize(30);
        }
    }

    @Test
    @DisplayName("browser_session_event 是 8 列，且列名与文档 §6.2 一致")
    void eventColumnsMatchDoc() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            assertThat(columnsOf(c, "BROWSER_SESSION_EVENT"))
                    .containsExactlyInAnyOrderElementsOf(EVENT_COLUMNS);
            assertThat(columnsOf(c, "BROWSER_SESSION_EVENT")).hasSize(8);
        }
    }

    private List<String> columnsOf(Connection c, String table) throws Exception {
        List<String> names = new ArrayList<>();
        try (ResultSet r = c.getMetaData().getColumns(null, null, table, null)) {
            while (r.next()) {
                names.add(r.getString("COLUMN_NAME").toUpperCase());
            }
        }
        return names;
    }
}
