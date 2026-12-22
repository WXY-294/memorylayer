# MemoryLayer

**带遗忘机制与冲突消解的 Agent 记忆层** · 纯 Java 实现 · 零第三方依赖

> 记忆库如果只做「加」，上下文会越攒越脏 —— 三个月前的端口号和今天的端口号
> 同时躺在上下文里，模型看到两个都合理的值，往往会答出旧的。
> MemoryLayer 让记忆**会遗忘**，并且能**认出自己记错了什么**。

[![Java](https://img.shields.io/badge/JDK-17%2B-orange?style=flat-square)]()
[![License](https://img.shields.io/badge/license-MIT-green?style=flat-square)]()
[![Dependencies](https://img.shields.io/badge/dependencies-0-blue?style=flat-square)]()
[![Tests](https://img.shields.io/badge/self--tests-70%20passed-brightgreen?style=flat-square)]()

![MemoryLayer 终端输出](docs/demo.png)

---

## 这是什么

主流记忆方案（mem0、claude-mem 等）的共同做法是「抽取 → 写入 → 冲突时让 LLM 改写」。
它们解决了「记不住」，但没有解决**「记太多」和「记错了」**。

MemoryLayer 是一个记忆层，它做三件不一样的事：

1. **会遗忘** —— 召回分数包含指数衰减项，旧记忆自然淡出，而不是永远抢占上下文
2. **能认出矛盾** —— 把自然语言压成「主体 → 值」的结构化断言，检测值冲突与否定冲突
3. **记得自己错在哪** —— 被取代的记忆不删除，而是降级并记录演化链，可完整回放变化过程

### 特点

| | |
|---|---|
| **零第三方依赖** | 只用 JDK 标准库，`javac` 就能编译，不需要 Maven/Gradle |
| **零外部服务** | 不调用 LLM API，不需要 embedding 模型，不联网 |
| **规则可解释** | 每条记忆为什么被召回、为什么被降级，都有可追溯的原因 |
| **自带评测体系** | 语料、评测集、三场景对照评测全部随仓库提供 |

---

## 快速开始

### 环境要求

JDK 17 或更高版本。

```bash
git clone https://github.com/WXY-294/memorylayer.git
cd memorylayer
```

### 编译与自测

**Windows**

```bat
build.bat
```

**macOS / Linux**

```bash
chmod +x build.sh && ./build.sh
```

产物在 `build/memorylayer.jar`。自测覆盖断言抽取、主题签名、冲突检测、衰减打分、
四种裁决策略、多重冲突降级、召回排序、演化链回溯、指标计算与端到端评测共 70 项断言。

### 试一下

```bash
# 按时间顺序写入语料，观察冲突检测与裁决过程
java -jar build/memorylayer.jar ingest --corpus ./corpus/memories.tsv

# 三场景对照评测
java -jar build/memorylayer.jar eval --corpus ./corpus/memories.tsv --eval ./eval/cases.tsv

# 在某个时间点召回记忆
java -jar build/memorylayer.jar recall --corpus ./corpus/memories.tsv \
    --query "部署方式是什么" --date 2026-05-15 --k 5

# 观察一条记忆的衰减曲线
java -jar build/memorylayer.jar decay --half-life 30
```

---

## 实际效果

在仓库自带的 24 条时序记忆、30 条时效敏感评测用例上：

### 三场景对照评测

| 场景 | 陈旧回答率 | 准确率 | Top1 准确率 | 冲突检出率 | 裁决准确率 |
|---|---|---|---|---|---|
| 基线 · 仅按重要度排序 | **0.433** | 0.567 | 0.567 | 1.000 | — |
| 仅衰减 · 指数衰减排序 | **0.000** | 1.000 | 1.000 | 1.000 | — |
| 完整系统 · 衰减 + 冲突裁决 | **0.000** | 1.000 | 1.000 | 0.917 | 1.000 |

**基线**模拟「记忆库只有增删改、没有遗忘」：43.3% 的问题会得到过期答案。
**指数衰减**把陈旧回答率降到 0 —— 衰减这一项机制就解决了绝大部分问题。

### 记忆库状态

| 场景 | 总记忆数 | 生效 | 已降级 | 演化链条数 |
|---|---|---|---|---|
| 基线 · 仅按重要度排序 | 24 | 24 | 0 | 0 |
| 仅衰减 · 指数衰减排序 | 24 | 24 | 0 | 0 |
| 完整系统 · 衰减 + 冲突裁决 | 24 | **12** | **12** | **18** |

裁决策略的独特价值在这里：**它不改变召回排序，而是清理记忆库本身**。
12 条被取代的记忆降级留存而不是删除，18 条记忆串起了演化链 —— 随时可以回答
「这个配置是什么时候、从什么变成现在的」。

> 完整系统的冲突检出率（0.917）略低于基线（1.000），**这不是退化**：
> 裁决后旧记忆被降级、不再参与比对，后续冲突的检出机会相应减少。这本身
> 就是裁决生效的证据。

---

## 实现要点

### 指数衰减打分

```
score = w_recency   · exp(-λ · ageDays)
      + w_importance · importance
      + w_frequency · log1p(accessCount) / log1p(refAccess)
      + w_type      · typeWeight
```

λ 与记忆类型相乘后再被重要度调制 —— 属性与事实变化快、遗忘也快，
偏好与指令稳定、遗忘慢。不同类型的基础衰减率在 `MemoryType.baseDecayRate()` 中定义。

用指数衰减而非线性，是因为指数衰减符合遗忘曲线的经验形状：
**遗忘在初期最快，随后趋于平缓**。线性衰减会让记忆要么瞬间消失、要么永不消失。

### 断言抽取：把自然语言压成结构

判断两条记忆是否矛盾，靠字符串相似度是不够的 ——「端口是 8080」和「端口是 9090」
字面相似度很高但不是矛盾；「端口是 8080」和「服务已改用 8080」相似度一般却是同一件事。

必须先抽成结构：

```
"数据库端口是 5432"        → 主体=数据库端口, 值=5432, 类型=NUMBER, 否定=否
"部署方式是 \"Docker Compose\"" → 主体=部署方式, 值=docker compose, 类型=TERM
"数据库端口不再使用 5432"   → 主体=数据库端口, 值=5432, 类型=NUMBER, 否定=是
```

规则驱动而非模型驱动：可解释、可测试、可离线运行。抽取顺序上日期与版本必须排在数字之前，
否则「2026-01-15」会被拆成「2026」。

### 冲突判定与裁决

| 互斥类型 | 判据 | 例子 |
|---|---|---|
| `VALUE_MISMATCH` | 同主体、同值类型、值不同 | 端口 8080 vs 9090 |
| `NEGATION` | 同主体、同值、一方否定 | 「在用 A」vs「不再用 A」 |
| `POSSIBLE_MISMATCH` | 同主体、值类型不同 | 不自动裁决，交人工 |

裁决策略四种可配：`RECENCY`（新覆盖旧）、`IMPORTANCE`（重要者胜）、
`SCORE`（按综合得分，默认）、`KEEP_BOTH`（不自动裁决，标记冲突态交上层）。

### 主题签名：把「值」从相关性计算中剥离

这是本项目最微妙的一个设计。

召回时的相关性计算如果直接用原文，会出现一个隐蔽偏差 ——
「部署方式是 "Docker Compose"」比「部署方式是 "Kubernetes"」多一个词，
两段文本的 shingle 集合大小不同，Jaccard 相似度也就不同。结果是：
**查询问的是「部署方式是什么」（并不关心具体值），值短的那条反而更「相关」，
陈旧值就赢了**。

解决办法是引入**主题签名**：把文本中所有断言的值去掉后的剩余部分。
这样同一主体的不同取值得到完全相同的主题签名 ——「谁是最新的」交给衰减与裁决决定，
相关性只负责回答「这条记忆讲的是不是这个主题」。**职责分离后行为可预测。**

### 演化链：记忆不删除，只降级

被取代的记忆不会从库里消失，而是标记为 `SUPERSEDED` 并记录 `supersededBy`，
新记忆记录 `supersedes`。`history(id)` 可以沿链条回放完整的变化过程。

```
mem-00010 (Kubernetes)  ──被取代──>  mem-00017 (Docker Compose)
```

---

## 项目结构

```
memorylayer/
├── build.sh / build.bat        # 构建脚本（无需 Maven/Gradle）
├── corpus/memories.tsv         # 时序语料：24 条记忆，同一项目随时间演进
├── eval/cases.tsv              # 30 条时效敏感评测用例
├── docs/                       # 生成物（由 CI 自动刷新）
│   ├── demo.png                #   README 首屏终端截图
│   └── report.html             #   自包含 HTML 报告（GitHub Pages）
├── src/main/java/io/github/memorylayer/
│   ├── core/                   # 记忆内核
│   │   ├── Memory.java         #   记忆模型与演化链引用
│   │   ├── MemoryType.java     #   记忆类型与基础衰减率
│   │   ├── MemoryStatus.java   #   状态与召回权重
│   │   ├── DecayScorer.java    #   指数衰减打分
│   │   ├── ClaimExtractor.java #   断言抽取与主题签名
│   │   ├── Claim.java          #   断言与互斥判定
│   │   ├── ConflictDetector.java #  冲突检测
│   │   ├── Conflict.java       #   冲突记录
│   │   ├── ArbitrationPolicy.java #  四种裁决策略
│   │   ├── MemoryStore.java    #   存储接口与内存实现
│   │   ├── MemoryService.java  #   记忆服务门面
│   │   └── Provenance.java     #   溯源信息
│   ├── eval/                   # 评测体系
│   │   ├── Metrics.java        #   陈旧回答率 / 检出率 / 裁决准确率
│   │   ├── EvalCase.java
│   │   └── MemoryEvaluator.java #  三场景对照评测
│   ├── render/                 # 报告渲染
│   │   ├── HtmlReport.java
│   │   └── TerminalImage.java
│   ├── io/
│   │   ├── CorpusLoader.java   #   时序语料加载
│   │   └── Console.java        #   CJK 显示宽度对齐
│   └── cli/Cli.java            # 命令行入口
├── src/test/java/              # 自测套件（70 项断言，无 JUnit）
└── DESIGN.md                   # 设计决策与取舍记录
```

---

## 设计取舍记录

关键决策及其理由，详见 [DESIGN.md](DESIGN.md)。

| 决策 | 理由 |
|---|---|
| 不用 LLM 做冲突消解 | 规则驱动可解释、可离线、可测试；把 LLM 放在生成层而非记忆层 |
| 用主题签名而非原文算相关性 | 否则「值短的那条更相关」，陈旧值会赢 |
| 记忆降级而非删除 | 可回放演化过程，保留溯源能力 |
| 衰减用指数而非线性 | 符合遗忘曲线形状：初期遗忘快、后期趋平 |
| 不用 JUnit / JSON | 保持「克隆即可运行」的核心主张 |

---

## 扩展方向

- **接入真实 embedding**：把主题签名与相似度换成向量检索，语义泛化能力更强
- **仲裁接入 LLM**：规则判定不了的 `POSSIBLE_MISMATCH` 交给模型裁决
- **持久化后端**：`MemoryStore` 接口已抽象，可接文件 / 数据库 / 向量库
- **分层记忆**：短期会话记忆与长期事实记忆分离，各自独立衰减

---

## License

MIT
