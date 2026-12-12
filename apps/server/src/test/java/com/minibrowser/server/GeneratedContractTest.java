package com.minibrowser.server;

import static org.assertj.core.api.Assertions.assertThat;

import com.minibrowser.server.contract.model.CreateSessionRequest;
import com.minibrowser.server.contract.model.ErrorCode;
import com.minibrowser.server.contract.model.Recording;
import com.minibrowser.server.contract.model.SessionResponse;
import com.minibrowser.server.contract.model.SessionStatus;
import com.minibrowser.server.contract.model.TaskEvent;
import com.minibrowser.server.contract.model.WsTicket;
import jakarta.validation.constraints.NotNull;
import java.lang.reflect.Field;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 守着「契约 → Java 生成物」这条链**真的接通了**，而不是 pom 里挂着插件、target 里却没有类。
 *
 * <p>这个类能编译过本身就是第一道断言：下面 import 的六个类全部由
 * {@code openapi-generator-maven-plugin} 在 generate-sources 阶段生成。谁把插件删了、
 * 把 inputSpec 指错、把 generateModels 关掉，编译先红，轮不到运行时才发现。
 *
 * <p>为什么不塞进 {@code SchemaContractTest}：那个类校验的是 schema.sql 与实体列的对应
 * （数据库层），这个类校验的是契约与 Java 类型的对应（编译层）。两者失效的原因完全不同，
 * 混在一起将来红了一片分不清是哪边坏了。
 */
class GeneratedContractTest {

    @Test
    @DisplayName("TaskEvent.errorCode 不能生成成 JsonNullable —— 那会多一个运行时依赖，取值还得 orElse(null)")
    void errorCodeIsNotJsonNullable() throws Exception {
        Field f = TaskEvent.class.getDeclaredField("errorCode");

        assertThat(f.getType().getName())
                .as("errorCode 的实际类型是 %s", f.getType().getName())
                .doesNotContain("JsonNullable");

        // 现状：inline enum 生成的是嵌套 enum（TaskEvent$ErrorCodeEnum），不是 String。
        // 两者都可接受——核心是它必须是普通引用类型，null 直接表达，不套包装器。
        // 若将来 M2 真要消费 TaskEvent，记得给生成器开 enumUnknownDefaultCase，
        // 否则 M3 往契约里加一个新码、M2 没重生成时，Jackson 遇到未知枚举值会抛错。
        assertThat(f.getType().getName()).isIn(
                "java.lang.String",
                "com.minibrowser.server.contract.model.TaskEvent$ErrorCodeEnum");
    }

    @Test
    @DisplayName("ErrorCode 常量数与契约码表一致，且保留 kebab-case 原值")
    void errorCodeMatchesContract() {
        assertThat(ErrorCode.values()).hasSize(34);
        // 常量名被转成 SCREAMING_SNAKE，原值必须原样留在 getValue() 里：
        // 线上返回的 code 是 kebab-case，任何一处改名都会让调用方的 switch 静默失配。
        assertThat(Arrays.stream(ErrorCode.values()).map(ErrorCode::getValue))
                .contains("invalid-argument", "recording-not-found", "media-url-invalid", "profile-login-required", "eval-run-not-finished", "eval-run-state-conflict");
    }

    @Test
    @DisplayName("required + nullable 的字段是包装类型且不加 @NotNull：retentionUntil 必须能表达 null")
    void requiredNullableFieldStaysNullable() throws Exception {
        Field f = Recording.class.getDeclaredField("retentionUntil");

        assertThat(f.getType())
                .as("必须是 Long 而不是 long，否则「字段必须出现、值可以是 null」里的 null 无处安放")
                .isEqualTo(Long.class);
        assertThat(f.getAnnotations())
                .as("@NotNull 会把「值可为 null」变成「值不能为 null」，与契约直接冲突")
                .noneMatch(a -> a.annotationType() == NotNull.class);
    }

    @Test
    @DisplayName("会话状态枚举与契约一致：五个值，一个不多一个不少")
    void sessionStatusMatchesContract() {
        assertThat(SessionStatus.values())
                .extracting(Enum::name)
                .containsExactly("CREATING", "READY", "STOPPING", "STOPPED", "FAILED");
    }

    @Test
    @DisplayName("生成物落在独立包，不会顶掉手写 DTO")
    void generatedModelsLiveInOwnPackage() {
        // 手写 DTO 在 m2.api / api 下，生成物在 contract.model 下。两条路分开走，
        // 将来逐个替换时才能一次只换一个，而不是"要么全换要么不动"。
        assertThat(SessionResponse.class.getPackageName()).isEqualTo("com.minibrowser.server.contract.model");
        assertThat(WsTicket.class.getPackageName()).isEqualTo("com.minibrowser.server.contract.model");
        assertThat(CreateSessionRequest.class.getPackageName()).isEqualTo("com.minibrowser.server.contract.model");
        assertThat(com.minibrowser.server.m2.api.SessionDtos.SessionResponse.class.getPackageName())
                .isEqualTo("com.minibrowser.server.m2.api");
    }
}
