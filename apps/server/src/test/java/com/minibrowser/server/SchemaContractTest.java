package com.minibrowser.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 守住 schema.sql 与 Java 侧认知的一致性。
 *
 * 为什么需要这个测试：M2 的建表来源只有 schema.sql 一处，H2 与 PostgreSQL 都跑它，
 * Hibernate 只做 validate。一旦有人改表忘了改脚本（或反过来），开发机能起来、
 * 验收库却建不出来——这类问题在联调当天才暴露，代价最高。
 *
 * 判据来自 schema.sql 本身（历史出处是《M2-Week1-详细设计-C2契约与接口.md》§6.2）：
 *   browser_session        31 列
 *   browser_session_event   8 列
 * 改表时请同时改 schema.sql 和这里的断言，两者应始终相等。
 */
@SpringBootTest
class SchemaContractTest {

    private static final List<String> SESSION_COLUMNS = List.of(
            "ID", "PROJECT_ID", "PROFILE_REF", "CORRELATION_ID", "WORKER_ID", "STATUS",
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
    @DisplayName("browser_session 是 31 列，且列名与 schema.sql 一致")
    void sessionColumnsMatchDoc() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            assertThat(columnsOf(c, "BROWSER_SESSION"))
                    .as("列集合应与 schema.sql 完全一致；多一列或少一列都要先改脚本再改断言")
                    .containsExactlyInAnyOrderElementsOf(SESSION_COLUMNS);
            assertThat(columnsOf(c, "BROWSER_SESSION")).hasSize(31);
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

    @Test
    @DisplayName("长内容装得下：current_url / allowed_domains 不能是窄 VARCHAR")
    void longTextColumnsAreWideEnough() throws Exception {
        // 只比列名的测试有漏洞：把 VARCHAR(2048) 改小，列名不变、测试照绿，
        // 但 PostgreSQL 的 VARCHAR(n) 超长是直接报错（不像 MySQL 截断），运行时才炸。
        // 所以这里用行为断言：真写一条 5000 字符的 URL 与一个长域名数组进去。
        String longUrl = "data:text/html;base64," + "A".repeat(5000);
        String domains = "[\"very-long-subdomain.example-corporation.com\"]";
        try (Connection c = dataSource.getConnection();
             PreparedStatement p = c.prepareStatement(
                     "INSERT INTO browser_session (id, project_id, created_at, current_url, allowed_domains)"
                             + " VALUES (?, ?, ?, ?, ?)")) {
            p.setString(1, "sess-longtext");
            p.setString(2, "proj-longtext");
            p.setTimestamp(3, new java.sql.Timestamp(System.currentTimeMillis()));
            p.setString(4, longUrl);
            p.setString(5, domains);
            p.executeUpdate();
        }
        try (Connection c = dataSource.getConnection();
             PreparedStatement p = c.prepareStatement(
                     "SELECT LENGTH(current_url) FROM browser_session WHERE id = ?")) {
            p.setString(1, "sess-longtext");
            try (ResultSet r = p.executeQuery()) {
                assertThat(r.next()).isTrue();
                assertThat(r.getInt(1)).as("5000+ 字符的 URL 必须原样存下，不许被截断").isEqualTo(longUrl.length());
            }
        }
    }

    @Test
    @DisplayName("默认值真的写进了 DDL，不是只写在文档里")
    void columnDefaultsMatchDoc() throws Exception {
        // 文档 §6.3 声称 status 默认 CREATING、idle_timeout_seconds 默认 600 等。
        // 之前 DDL 一个 DEFAULT 都没有，全靠应用层赋值——那是"说一套做一套"。
        try (Connection c = dataSource.getConnection();
             PreparedStatement p = c.prepareStatement(
                     "INSERT INTO browser_session (id, project_id, created_at) VALUES (?, ?, ?)")) {
            p.setString(1, "sess-defaults");
            p.setString(2, "proj-defaults");
            p.setTimestamp(3, new java.sql.Timestamp(System.currentTimeMillis()));
            p.executeUpdate();
        }
        try (Connection c = dataSource.getConnection();
             PreparedStatement p = c.prepareStatement(
                     "SELECT status, control_holder, control_version, viewport_width, recording_enabled,"
                             + " recording_mode, recording_frame_count, screenshot_count, idle_timeout_seconds"
                             + " FROM browser_session WHERE id = ?")) {
            p.setString(1, "sess-defaults");
            try (ResultSet r = p.executeQuery()) {
                assertThat(r.next()).isTrue();
                assertThat(r.getString("status")).isEqualTo("CREATING");
                assertThat(r.getString("control_holder")).isEqualTo("AGENT");
                assertThat(r.getInt("control_version")).isZero();
                assertThat(r.getInt("viewport_width")).isEqualTo(1280);
                assertThat(r.getBoolean("recording_enabled")).isTrue();
                assertThat(r.getString("recording_mode")).isEqualTo("KEYFRAMES");
                assertThat(r.getInt("recording_frame_count")).isZero();
                assertThat(r.getInt("screenshot_count")).isZero();
                assertThat(r.getInt("idle_timeout_seconds")).isEqualTo(600);
            }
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
