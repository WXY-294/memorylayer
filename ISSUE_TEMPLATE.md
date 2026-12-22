# 提问与反馈

欢迎提问！尤其是这两类：

- **记忆系统上的真实问题**：你的 Agent 有没有出现过「记着旧信息答错」的情况？MemoryLayer 能定位到吗？
- **设计上的质疑**：为什么用规则而不用 LLM 消解冲突？（理由在 [DESIGN.md](DESIGN.md) 第 1 节，但很可能有更好的答案）

## 提问时附上信息

排查问题时请附上：

```bash
java -version
java -jar build/memorylayer.jar eval --corpus ./corpus/memories.tsv --eval ./eval/cases.tsv
java -jar build/memorylayer.jar ingest --corpus ./corpus/memories.tsv
```

`ingest` 的输出会列出每条记忆的冲突检测与裁决过程，对定位问题帮助最大。

## 反馈 Bug

请附上：

1. 复现命令
2. 实际输出与期望输出
3. 语料规模（记忆条数、评测用例数）
4. JDK 版本

## 功能建议

描述你希望解决的问题比描述你希望的解决方案更有帮助。比如「我的记忆库里同一条配置有五个历史版本，召回时总是选到最旧的那个」比「请加个 TTL」能提供更多信息。
