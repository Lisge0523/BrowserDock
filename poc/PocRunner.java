package poc;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 最小 POC：验证 Playwright + 模型能否稳定输出可执行动作。
 *
 * 验证边界（写入结论时必须如实说明）：
 * 1. 只跑固定测试页的 5 类基础动作，不代表真实网站或复杂页面；
 * 2. 模型输出用宽松正则提取 JSON，不做 Schema 强校验；
 * 3. 成本按 token 用量计，单价需按服务商实时价格换算，这里只报 token 数；
 * 4. Key 从 code/.env 读取，绝不打印完整 Key。
 */
public class PocRunner {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15)).build();

    private static String apiKey;
    private static String baseUrl;
    private static String model;
    private static Path testPage;

    public static void main(String[] args) throws Exception {
        loadEnv();

        int rounds = args.length > 0 ? Integer.parseInt(args[0]) : 3;
        System.out.println("POC 配置: model=" + model + ", rounds=" + rounds);
        System.out.println("测试页: " + testPage.toUri());

        List<StepResult> results = new ArrayList<>();

        try (Playwright playwright = Playwright.create()) {
            BrowserType.LaunchOptions launch = new BrowserType.LaunchOptions().setHeadless(true);
            try (Browser browser = playwright.chromium().launch(launch)) {
                for (int r = 1; r <= rounds; r++) {
                    System.out.println("\n=== 第 " + r + " 轮 ===");
                    Page page = browser.newPage();
                    try {
                        page.navigate(testPage.toUri().toString());

                        // 1. 点击
                        results.add(runStep(page, r, "点击",
                                "点击 id 为 target-btn 的按钮",
                                "click", "#target-btn", null,
                                p -> "Button clicked".equals(p.locator("#status").textContent())));

                        // 2. 输入
                        results.add(runStep(page, r, "输入",
                                "在 id 为 name-input 的输入框里填入 MiniBrowser",
                                "fill", "#name-input", "MiniBrowser",
                                p -> "MiniBrowser".equals(p.locator("#name-input").inputValue())));

                        // 3. 选择
                        results.add(runStep(page, r, "选择",
                                "在 id 为 color-select 的下拉框中选择 Blue",
                                "select", "#color-select", "Blue",
                                p -> "Blue".equals(p.locator("#color-select").inputValue())));

                        // 4. 读文本
                        results.add(runStep(page, r, "读文本",
                                "读出 id 为 result-text 的文本内容",
                                "read", "#result-text", null,
                                p -> "Hello POC".equals(p.locator("#result-text").textContent())));

                        // 5. 判断结束
                        results.add(runStep(page, r, "判断结束",
                                "确认任务已完成，输出 finish",
                                "finish", null, null,
                                p -> true));
                    } finally {
                        page.close();
                    }
                }
            }
        }

        printSummary(results);
    }

    /** 执行单步：调模型 → 解析动作 → Playwright 执行 → 校验结果。 */
    private static StepResult runStep(Page page, int round, String label, String instruction,
                                      String expectedAction, String expectedSelector,
                                      String expectedValue, java.util.function.Predicate<Page> verify) {
        long start = System.nanoTime();
        StepResult result = new StepResult(round, label, expectedAction);

        try {
            String snapshot = page.evaluate(
                    "() => Array.from(document.querySelectorAll('button,input,select,p')).map(e => " +
                    "e.tagName + (e.id ? '#' + e.id : '') + ' text=' + JSON.stringify(e.value !== undefined ? e.value : e.textContent)).join('\\n')"
            ).toString();

            String prompt = "你是浏览器操作助手。只能输出一个 JSON 对象，不要输出任何其他文字。\n" +
                    "可选 action: click / fill / select / read / finish。\n" +
                    "字段: action, selector(CSS选择器), value(仅 fill/select 需要)。\n" +
                    "当前页面元素:\n" + snapshot + "\n" +
                    "任务: " + instruction;

            ChatResponse chat = callModel(prompt);
            result.promptTokens += chat.promptTokens;
            result.completionTokens += chat.completionTokens;

            JsonNode action = parseAction(chat.content);
            String actualAction = action.path("action").asText("");
            String selector = action.path("selector").asText("");
            String value = action.path("value").asText("");

            result.modelAction = actualAction;

            if (!expectedAction.equals(actualAction)) {
                result.error = "动作不符: 期望 " + expectedAction + " 实际 " + actualAction;
                return result;
            }

            switch (actualAction) {
                case "click":
                    if (!expectedSelector.equals(selector)) {
                        result.error = "选择器不符: " + selector;
                        return result;
                    }
                    page.click(selector);
                    break;
                case "fill":
                    if (!expectedSelector.equals(selector) || !expectedValue.equals(value)) {
                        result.error = "参数不符: selector=" + selector + ", value=" + value;
                        return result;
                    }
                    page.fill(selector, value);
                    break;
                case "select":
                    if (!expectedSelector.equals(selector) || !expectedValue.equals(value)) {
                        result.error = "参数不符: selector=" + selector + ", value=" + value;
                        return result;
                    }
                    page.selectOption(selector, value);
                    break;
                case "read":
                case "finish":
                    break;
                default:
                    result.error = "未知动作: " + actualAction;
                    return result;
            }

            result.success = verify.test(page);
            if (!result.success) result.error = "页面状态校验失败";
        } catch (Exception e) {
            result.error = e.getClass().getSimpleName() + ": " + e.getMessage();
            if (result.error.length() > 120) result.error = result.error.substring(0, 120);
        } finally {
            result.elapsedMs = (System.nanoTime() - start) / 1_000_000;
        }
        return result;
    }

    /** 调 OpenAI 兼容的 chat/completions 接口。 */
    private static ChatResponse callModel(String prompt) throws IOException, InterruptedException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "user", "content", prompt)));
        body.put("max_tokens", 200);

        String bodyJson = JSON.writeValueAsString(body);
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson))
                .build();

        HttpResponse<String> resp = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IOException("HTTP " + resp.statusCode() + ": " + resp.body().substring(0, Math.min(200, resp.body().length())));
        }

        JsonNode root = JSON.readTree(resp.body());
        String content = root.path("choices").path(0).path("message").path("content").asText("");
        JsonNode usage = root.path("usage");
        return new ChatResponse(content,
                usage.path("prompt_tokens").asInt(0),
                usage.path("completion_tokens").asInt(0));
    }

    /** 从模型输出中提取 JSON；容忍 Markdown 代码块包裹和前后多余文字。 */
    private static JsonNode parseAction(String text) throws IOException {
        Pattern pattern = Pattern.compile("\\{[^{}]*\\}");
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) throw new IOException("模型输出中找不到 JSON: " + text.substring(0, Math.min(120, text.length())));
        return JSON.readTree(matcher.group());
    }

    /** 只读取 .env，绝不把 Key 打到 stdout。 */
    private static void loadEnv() throws IOException {
        Path env = Paths.get("D:/MiniBrowserUseAgent/code/.env");
        for (String line : Files.readAllLines(env)) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
            int idx = trimmed.indexOf('=');
            if (idx < 0) continue;
            String key = trimmed.substring(0, idx).trim();
            String value = trimmed.substring(idx + 1).trim();
            switch (key) {
                case "DEEPSEEK_API_KEY": apiKey = value; break;
                case "DEEPSEEK_BASE_URL": baseUrl = value; break;
                case "DEEPSEEK_MODEL": model = value; break;
                default: break;
            }
        }
        if (apiKey == null || baseUrl == null || model == null) {
            throw new IOException(".env 缺少 DEEPSEEK_API_KEY / DEEPSEEK_BASE_URL / DEEPSEEK_MODEL");
        }
        testPage = Paths.get("D:/MiniBrowserUseAgent/code/poc/test-page.html");
    }

    private static void printSummary(List<StepResult> results) {
        System.out.println("\n========== POC 实测汇总 ==========");
        System.out.printf("%-4s %-10s %-12s %-8s %-10s %-8s %s%n",
                "轮", "动作", "模型输出", "耗时ms", "token", "结果", "错误");
        for (StepResult r : results) {
            System.out.printf("%-4d %-10s %-12s %-8d %-10d %-8s %s%n",
                    r.round, r.label, r.modelAction, r.elapsedMs,
                    r.promptTokens + r.completionTokens,
                    r.success ? "PASS" : "FAIL",
                    r.error == null ? "" : r.error);
        }

        int pass = 0, totalTokens = 0;
        long totalMs = 0;
        for (StepResult r : results) {
            if (r.success) pass++;
            totalTokens += r.promptTokens + r.completionTokens;
            totalMs += r.elapsedMs;
        }
        System.out.println("----------------------------------");
        System.out.printf("成功率: %d/%d = %.1f%%%n", pass, results.size(), 100.0 * pass / results.size());
        System.out.printf("平均耗时: %.0f ms/步%n", (double) totalMs / results.size());
        System.out.printf("总 token: %d, 平均 %.0f token/步%n", totalTokens, (double) totalTokens / results.size());
        System.out.println("判定: " + (pass == results.size() ? "GO - 模型能稳定输出可执行动作" : "NO-GO - 存在失败步骤，需换模型或改方案"));
    }

    private static class ChatResponse {
        final String content;
        final int promptTokens;
        final int completionTokens;
        ChatResponse(String content, int promptTokens, int completionTokens) {
            this.content = content;
            this.promptTokens = promptTokens;
            this.completionTokens = completionTokens;
        }
    }

    private static class StepResult {
        final int round;
        final String label;
        final String expectedAction;
        String modelAction = "-";
        long elapsedMs = 0;
        int promptTokens = 0;
        int completionTokens = 0;
        boolean success = false;
        String error = null;
        StepResult(int round, String label, String expectedAction) {
            this.round = round;
            this.label = label;
            this.expectedAction = expectedAction;
        }
    }
}
