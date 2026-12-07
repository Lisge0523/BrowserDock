# poc —— 模型可执行性验证（一次性验证，不是业务代码）

这个目录**不参与构建**。它不在任何 Maven 模块的 `src/` 下，`./mvnw test` 不会编译它，
`apps/` 下的业务代码也不允许 import 这里的任何类。留着它是为了两件事：

1. 让"模型能稳定输出可执行动作"这个结论**可复现、可复算**，不是一句口头的"我试过了"；
2. 后续有人质疑成本或耗时，能直接跑一遍对账，不必重新搭环境。

## 它验证了什么，没验证什么

跑的是固定测试页 `test-page.html`（点击 / 输入 / 选择 / 读文本 / 判断结束 五种动作），
**不代表真实网站，也不代表复杂页面**。具体边界写在 `PocRunner.java` 头部注释里，共 4 条，
引用结论时请连同边界一起引用，别只引"100%"。

## 实测结果

见 `result.txt`（原始控制台输出的转码版，内容未改动，只去掉了 Playwright 下载进度条）：

| 指标 | 值 |
|---|---|
| 模型 | `deepseek-v4.1-flash`（阿里云百炼兼容模式） |
| 成功率 | **15/15 = 100%**（3 轮 × 5 动作） |
| 平均耗时 | 930 ms/步（单步最慢 2075 ms，出现在第 3 轮首次点击） |
| 平均 token | 189 token/步（总 2831） |

判定：GO —— 模型能稳定输出可执行动作。

## 怎么跑

> **说明**：原始运行命令当时没有留档，下面给的是等价做法，不是"当时的原命令"。
> 依赖只有两个：Playwright（Java 版）+ Jackson，版本与 `pom.xml` 里一致即可。

```bash
# 1. Key 只放本地 .env，已被 .gitignore 排除，绝不提交
cd code
cat > .env <<'EOF'
DEEPSEEK_API_KEY=sk-你的key
DEEPSEEK_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode/v1
DEEPSEEK_MODEL=deepseek-v4.1-flash
EOF

# 2. 首次运行会让 Playwright 自动下载浏览器（约 85MB，落在 ~/.cache/ms-playwright）
#    这一步不需要单独准备，跑起来就行

# 3. 编译与运行：把 Playwright + Jackson 的 jar 加进 classpath
#    jar 路径可以从 Maven 本地仓库取，例如：
#      ~/.m2/repository/com/microsoft/playwright/playwright/<ver>/playwright-<ver>.jar
#      ~/.m2/repository/com/fasterxml/jackson/core/jackson-databind/<ver>/jackson-databind-<ver>.jar
javac -cp "<上面那些 jar，用分隔符连起来>" -d /tmp/poc-classes poc/PocRunner.java
java  -cp "/tmp/poc-classes;<同上>" poc.PocRunner
```

> **Windows 的坑**：classpath 分隔符是 `;` 不是 `:`；`.env` 用 GBK 写会读出乱码，
> 统一存成 UTF-8。`result.txt` 当初就是 GBK 控制台输出，提交前转过码。

## 两个已知瑕疵（都是原样保留，没改）

1. `result.txt` 里 `测试页:` 那行是**我本机的绝对路径**（`file:///D:/MiniBrowserUseAgent/...`）。
   换机器跑路径不一样，属正常，不改它是因为它是证据的一部分。
2. `result.txt` 里 `=== 第 1/2/3 轮 ===` 三节是空的——原始输出里逐轮明细没被写进这个文件，
   只有末尾的汇总表。想要逐轮明细得重跑。

