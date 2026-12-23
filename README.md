# MemoryLayer

**带遗忘机制与冲突消解的 Agent 记忆层** · 会遗忘 · 识矛盾 · 可溯源

> 记忆库如果只做「加」，上下文会越攒越脏 —— 三个月前的端口号和今天的端口号
> 同时躺在上下文里，模型看到两个都合理的值，往往会答出旧的。
> MemoryLayer 让记忆**会遗忘**，并且能**认出自己记错了什么**。

[![CI](https://github.com/WXY-294/memorylayer/actions/workflows/ci.yml/badge.svg)](https://github.com/WXY-294/memorylayer/actions/workflows/ci.yml)
[![License](https://img.shields.io/badge/license-MIT-green?style=flat-square)](LICENSE)

**English:** an agent-memory layer with exponential decay, claim-level conflict resolution and a complete version history for every superseded fact.

![MemoryLayer 终端输出](docs/demo.png)

[在线报告](https://wxy-294.github.io/memorylayer/)

---

## 这是什么

常见记忆方案大多采用「抽取 → 写入 → 冲突时让 LLM 改写」。这类方案解决了「记不住」，
但「记太多」和「记错了」仍然会慢慢污染上下文。

MemoryLayer 做三件不一样的事：

1. **会遗忘** —— 召回分数包含指数衰减项，旧记忆自然淡出，而不是永远抢占上下文
2. **能认出矛盾** —— 把自然语言压成「主体 → 值」的结构化断言，检测值冲突与否定冲突
3. **记得自己错在哪** —— 被取代的记忆不删除，而是降级并记录演化链，可回放完整变化过程

当前版本不调用 LLM：断言抽取与冲突判定都是**规则驱动**。这让行为完全可复现、可回归测试，
也意味着它还没有验证真实 LLM 的抽取/裁决能力 —— 这是下一步要补的实验（见下文「边界与下一步」）。

---

## 快速开始

需要 JDK 17 或更高版本。

```bash
git clone https://github.com/WXY-294/memorylayer.git
cd memorylayer
```

Windows 用 `build.bat`，macOS / Linux 用：

```bash
chmod +x build.sh && ./build.sh
```

构建脚本会编译、打包并运行 70 项自测，产物在 `build/memorylayer.jar`。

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

## 示例结果

语料：24 条时序记忆（同一项目随时间演进）。评测集：30 条时效敏感用例。

| 场景 | 陈旧回答率 | 准确率 | Top1 准确率 | 冲突检出率 | 裁决准确率 |
|---|---:|---:|---:|---:|---:|
| 基线 · 仅按重要度排序 | **0.433** | 0.567 | 0.567 | 1.000 | — |
| 仅衰减 · 指数衰减排序 | **0.000** | 1.000 | 1.000 | 1.000 | — |
| 完整系统 · 衰减 + 冲突裁决 | **0.000** | 1.000 | 1.000 | 0.917 | 1.000 |

| 场景 | 总记忆数 | 生效 | 已降级 | 演化链条数 |
|---|---:|---:|---:|---:|
| 基线 | 24 | 24 | 0 | 0 |
| 仅衰减 | 24 | 24 | 0 | 0 |
| 完整系统 | 24 | **12** | **12** | **18** |

在这份自建语料上可以观察到：

- 指数衰减把陈旧回答率从 43.3% 降到 0。
- 冲突裁决不改变召回排序，而是清理记忆库：12 条旧记忆降级留存、18 条演化链可回放。
- 完整系统的冲突检出率 0.917 低于基线的 1.000，是因为旧记忆裁决后不再参与比对；
  这是裁决生效的结果，不是退化。

> 这是规则版系统、24 条记忆的自建场景；数字用于验证机制是否按设计工作，不是公开基准上的
> 效果估计。详细设计见 [DESIGN.md](DESIGN.md)。

---

## 实现要点

| 机制 | 做法 |
|---|---|
| 指数衰减 | `score = w_recency·exp(-λ·age) + w_importance·importance + w_frequency·log1p(access) + w_type·typeWeight`；类型决定基础衰减率 |
| 断言抽取 | 把文本抽成「主体 → 值」结构，识别否定与值类型；规则抽取可解释、可离线、可单测 |
| 冲突判定 | `VALUE_MISMATCH`（同主体、同类型、不同值）、`NEGATION`（同主体、同值、一方否定）、`POSSIBLE_MISMATCH`（类型不同，不自动裁决） |
| 裁决策略 | `RECENCY`、`IMPORTANCE`、`SCORE`（默认）、`KEEP_BOTH` 可配 |
| 主题签名 | 相关性计算前把「值」剥离，只比较主题；否则值短的陈旧记忆会因文本相似度更高而胜出 |
| 演化链 | 记忆标为 `SUPERSEDED` 而非删除，保留 `supersedes` / `supersededBy` 双向引用 |

为什么选这些机制、如何避免「值污染相关性」、以及多重冲突的处理方式，见 [DESIGN.md](DESIGN.md)。

---

## 边界与下一步

- **边界**：规则抽取 + 自建 24 条记忆/30 条用例；没有接入真实 LLM，也没有在公开记忆基准上跑过。
- **下一步**：把断言抽取和 `POSSIBLE_MISMATCH` 仲裁接入真实 LLM，用 LongMemEval / LoCoMo 这类公开
  时序记忆基准复核；再考虑持久化存储与多层记忆。

相关项目：[DocLens](https://github.com/WXY-294/doclens) · [AgentTrace](https://github.com/WXY-294/agenttrace) · [ServeBench](https://github.com/WXY-294/servebench)

## License 与联系

MIT · 联系：[2949719173@qq.com](mailto:2949719173@qq.com)
