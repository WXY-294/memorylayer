package io.github.memorylayer.cli;

import io.github.memorylayer.core.ArbitrationPolicy;
import io.github.memorylayer.core.Conflict;
import io.github.memorylayer.core.ConflictDetector;
import io.github.memorylayer.core.DecayScorer;
import io.github.memorylayer.core.Memory;
import io.github.memorylayer.core.MemoryService;
import io.github.memorylayer.core.MemoryStore;
import io.github.memorylayer.eval.MemoryEvaluator;
import io.github.memorylayer.io.Console;
import io.github.memorylayer.io.CorpusLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 命令行入口。
 *
 * <p>子命令：
 * <ul>
 *   <li>{@code ingest} —— 按时间顺序写入语料，观察冲突检测与裁决过程</li>
 *   <li>{@code eval} —— 三场景对照评测，量化遗忘机制的价值</li>
 *   <li>{@code recall} —— 在指定时间点召回记忆</li>
 *   <li>{@code decay} —— 展示单条记忆随时间衰减的曲线</li>
 *   <li>{@code demo} —— 生成演示用的终端记录（可渲染为 PNG）</li>
 * </ul>
 */
public final class Cli {

    private Cli() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0 || args[0].equals("--help") || args[0].equals("-h") || args[0].equals("help")) {
            printHelp();
            return;
        }
        String command = args[0];
        Map<String, String> opts = parseOptions(args, 1);

        try {
            switch (command) {
                case "ingest" -> cmdIngest(opts);
                case "eval" -> cmdEval(opts);
                case "recall" -> cmdRecall(opts);
                case "decay" -> cmdDecay(opts);
                case "demo" -> cmdDemo(opts);
                default -> {
                    System.err.println("未知命令: " + command);
                    printHelp();
                    System.exit(2);
                }
            }
        } catch (IllegalArgumentException e) {
            System.err.println("参数错误: " + e.getMessage());
            System.exit(2);
        }
    }

    // ── ingest ─────────────────────────────────────────────────────────
    private static void cmdIngest(Map<String, String> opts) throws IOException {
        Path corpus = requirePath(opts, "corpus");
        List<CorpusLoader.Record> records = CorpusLoader.load(corpus);

        MemoryStore.InMemory store = new MemoryStore.InMemory();
        MemoryService service = new MemoryService(store,
                new DecayScorer(30, 5),
                new ConflictDetector(0.20),
                ArbitrationPolicy.valueOf(opts.getOrDefault("policy", "SCORE").toUpperCase()),
                0.20);

        System.out.println();
        System.out.println("按时间顺序写入语料");
        System.out.println("─".repeat(96));
        System.out.printf("%-6s %-12s %-52s %s%n", "id", "日期", "内容", "处理结果");
        System.out.println("─".repeat(96));

        int conflicts = 0;
        int arbitrated = 0;
        for (CorpusLoader.Record record : records) {
            MemoryService.WriteResult result = service.remember(
                    record.content(), record.type(), record.importance(),
                    record.provenance(), record.timestamp());

            String outcome;
            if (!result.conflicts().isEmpty()) {
                conflicts++;
                Conflict conflict = result.conflicts().get(0);
                if (result.arbitration() != null && result.arbitration().resolved()) {
                    arbitrated++;
                    outcome = "检测冲突并裁决：" + conflict.describe();
                } else {
                    outcome = "检测冲突，待人工裁决：" + conflict.describe();
                }
            } else {
                outcome = "写入";
            }
            System.out.printf("%-6s %-12s %-52s %s%n",
                    record.id(), record.date(), Console.cell(record.content(), 52),
                    outcome);
        }

        System.out.println("─".repeat(96));
        System.out.printf("共写入 %d 条记忆，检出 %d 处冲突，自动裁决 %d 处%n",
                records.size(), conflicts, arbitrated);

        // 演化链展示
        System.out.println();
        System.out.println("记忆演化链");
        System.out.println("─".repeat(96));
        for (Memory memory : store.active()) {
            if (memory.supersedes() != null) {
                System.out.printf("  %s 取代了 %s   （%s）%n",
                        memory.id(), memory.supersedes(),
                        Console.truncate(memory.content(), 56));
            }
        }
        System.out.println();
    }

    // ── eval ───────────────────────────────────────────────────────────
    private static void cmdEval(Map<String, String> opts) throws IOException {
        Path corpus = requirePath(opts, "corpus");
        Path evalFile = requirePath(opts, "eval");
        List<CorpusLoader.Record> records = CorpusLoader.load(corpus);
        List<CorpusLoader.Case> cases = CorpusLoader.loadCases(evalFile);

        // 与 demo 共用同一份文本生成逻辑，避免两处输出不一致
        System.out.print(evalReportText(records, cases));

        String htmlOut = opts.get("html");
        if (htmlOut != null && !htmlOut.isBlank()) {
            var results = MemoryEvaluator.evaluateAll(records, cases);
            var conflicts = MemoryEvaluator.listConflicts(records);
            var meta = List.of(
                    "语料：" + records.size() + " 条记忆",
                    "评测用例：" + cases.size() + " 条",
                    "半衰期：30 天",
                    "裁决策略：SCORE");
            String html = io.github.memorylayer.render.HtmlReport.render(
                    "MemoryLayer 评测报告", results, conflicts, meta);
            io.github.memorylayer.render.HtmlReport.write(Paths.get(htmlOut), html);
            System.out.println("HTML 报告已写入: " + htmlOut);
        }
    }

    // ── recall ─────────────────────────────────────────────────────────
    private static void cmdRecall(Map<String, String> opts) throws IOException {
        Path corpus = requirePath(opts, "corpus");
        List<CorpusLoader.Record> records = CorpusLoader.load(corpus);
        String query = requireValue(opts, "query");
        long asOf = opts.containsKey("date")
                ? LocalDate.parse(opts.get("date")).atStartOfDay(ZoneId.systemDefault())
                        .toInstant().toEpochMilli()
                : records.stream().mapToLong(CorpusLoader.Record::timestamp).max().orElse(0L);
        int topK = Integer.parseInt(opts.getOrDefault("k", "5"));
        boolean includeInactive = "true".equalsIgnoreCase(opts.getOrDefault("include-inactive", "false"));

        MemoryStore.InMemory store = new MemoryStore.InMemory();
        MemoryService service = new MemoryService(store,
                new DecayScorer(Double.parseDouble(opts.getOrDefault("half-life", "30")), 5),
                new ConflictDetector(0.20), ArbitrationPolicy.SCORE, 0.20);
        // 只重放到评估时间点为止 —— 否则等于让 Agent 在历史时间点看到未来的记忆
        for (CorpusLoader.Record record : records) {
            if (record.timestamp() > asOf) {
                break;
            }
            service.remember(record.content(), record.type(), record.importance(),
                    record.provenance(), record.timestamp());
        }

        List<MemoryService.ScoredMemory> hits = service.recall(query, topK, asOf, includeInactive);

        System.out.println();
        System.out.println("查询: " + query + "    评估时间: "
                + LocalDate.ofInstant(java.time.Instant.ofEpochMilli(asOf), ZoneId.systemDefault()));
        System.out.println("─".repeat(96));
        System.out.printf("%-10s %10s %10s %-11s %s%n",
                "id", "得分", "新近度", "状态", "内容");
        System.out.println("─".repeat(96));
        for (MemoryService.ScoredMemory hit : hits) {
            System.out.printf("%-10s %10s %10s %-11s %s%n",
                    hit.memory().id(), fmt(hit.score()), fmt(hit.recency()),
                    hit.memory().status().name(),
                    Console.truncate(hit.memory().content(), 44));
        }
        if (hits.isEmpty()) {
            System.out.println("无召回结果。");
        }
        System.out.println();
    }

    // ── decay ──────────────────────────────────────────────────────────
    private static void cmdDecay(Map<String, String> opts) {
        double halfLife = Double.parseDouble(opts.getOrDefault("half-life", "30"));
        double importance = Double.parseDouble(opts.getOrDefault("importance", "0.35"));
        DecayScorer scorer = new DecayScorer(halfLife, 5);
        long base = LocalDate.parse(opts.getOrDefault("from", "2026-01-01"))
                .atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();

        System.out.println();
        System.out.printf("衰减曲线（半衰期 %.0f 天，重要度 %.2f）%n", halfLife, importance);
        System.out.println("─".repeat(96));
        System.out.printf("%-8s %10s %12s %s%n", "天数", "新近度", "得分", "衰减示意");
        System.out.println("─".repeat(96));
        for (int day : new int[]{0, 7, 15, 30, 60, 90, 120, 180, 270, 365}) {
            Memory memory = new Memory("m", "示例记忆", io.github.memorylayer.core.MemoryType.ATTRIBUTE,
                    importance, base, java.util.Set.of(), null);
            long now = base + day * 86_400_000L;
            double recency = scorer.recencyScore(memory, now);
            double score = scorer.score(memory, now);
            int bars = (int) Math.round(recency * 30);
            System.out.printf("%-8d %10s %12s %s%n", day, fmt(recency), fmt(score),
                    "#".repeat(Math.max(0, bars)));
        }
        System.out.println();
    }

    // ── demo ───────────────────────────────────────────────────────────
    private static void cmdDemo(Map<String, String> opts) throws IOException {
        Path corpus = requirePath(opts, "corpus");
        Path evalFile = requirePath(opts, "eval");
        List<CorpusLoader.Record> records = CorpusLoader.load(corpus);
        List<CorpusLoader.Case> cases = CorpusLoader.loadCases(evalFile);

        List<String> lines = new ArrayList<>();
        lines.add("$ java -jar memorylayer.jar eval --corpus ./corpus --eval ./eval/cases.tsv");
        lines.addAll(List.of(evalReportText(records, cases).split("\n", -1)));

        String png = opts.get("png");
        if (png != null && !png.isBlank()) {
            String title = opts.getOrDefault("title", "MemoryLayer — 记忆系统评测");
            new io.github.memorylayer.render.TerminalImage(title)
                    .render(lines, Paths.get(png).toFile());
            System.out.println("终端截图已生成: " + png);
        } else {
            lines.forEach(System.out::println);
        }
    }

    /** 生成评测报告文本，供 CLI 与 demo 共用。 */
    private static String evalReportText(List<CorpusLoader.Record> records,
                                         List<CorpusLoader.Case> cases) {
        StringBuilder sb = new StringBuilder();
        List<MemoryEvaluator.ScenarioResult> results =
                MemoryEvaluator.evaluateAll(records, cases);

        sb.append('\n');
        sb.append("三场景对照评测\n");
        sb.append("─".repeat(96)).append('\n');
        sb.append(String.format("语料 %d 条记忆 / 评测用例 %d 条%n", records.size(), cases.size()));
        sb.append('\n');
        sb.append(String.format("%s %12s %12s %12s %12s %12s%n",
                Console.cell("场景", 30), "陈旧回答率", "准确率", "Top1准确率",
                "冲突检出率", "裁决准确率"));
        sb.append("─".repeat(96)).append('\n');
        for (MemoryEvaluator.ScenarioResult r : results) {
            sb.append(String.format("%s %12s %12s %12s %12s %12s%n",
                    Console.cell(r.label(), 30),
                    fmt(r.staleAnswerRate()), fmt(r.accurateRate()), fmt(r.top1Accuracy()),
                    r.plantedConflicts() == 0 ? "—" : fmt(r.conflictDetectionRate()),
                    r.arbitratedConflicts() == 0 ? "—" : fmt(r.arbitrationAccuracy())));
        }
        sb.append("─".repeat(96)).append('\n');

        sb.append('\n');
        sb.append("记忆库状态\n");
        sb.append("─".repeat(96)).append('\n');
        sb.append(String.format("%s %10s %10s %10s %12s%n",
                Console.cell("场景", 30), "总记忆数", "生效", "已降级", "演化链条数"));
        sb.append("─".repeat(96)).append('\n');
        for (MemoryEvaluator.ScenarioResult r : results) {
            sb.append(String.format("%s %10d %10d %10d %12d%n",
                    Console.cell(r.label(), 30), r.totalMemories(), r.activeMemories(),
                    r.prunedMemories(), r.chainMemories()));
        }
        sb.append("─".repeat(96)).append('\n');
        sb.append("  说明：冲突检出率在完整系统下略低于基线，不是退化 ——\n");
        sb.append("        裁决后旧记忆被降级、不再参与比对，因此后续冲突的检出机会相应减少。\n");

        MemoryEvaluator.ScenarioResult best = results.get(results.size() - 1);
        sb.append('\n');
        sb.append("分类别陈旧回答率（完整系统）\n");
        sb.append("─".repeat(96)).append('\n');
        best.staleByCategory().forEach((cat, rate) ->
                sb.append(String.format("  %s %s%n", Console.cell(cat, 24), fmt(rate))));

        if (!best.staleDetails().isEmpty()) {
            sb.append('\n');
            sb.append("仍给出过期信息的用例\n");
            sb.append("─".repeat(96)).append('\n');
            for (String detail : best.staleDetails()) {
                sb.append("  ").append(detail).append('\n');
            }
        }

        sb.append('\n');
        sb.append("检出的冲突明细\n");
        sb.append("─".repeat(96)).append('\n');
        List<Conflict> conflicts = MemoryEvaluator.listConflicts(records);
        for (Conflict conflict : conflicts) {
            sb.append(String.format("  [%s] %s%n", conflict.type(), conflict.describe()));
            sb.append(String.format("        %s  vs  %s%n",
                    Console.truncate(conflict.left().content(), 44),
                    Console.truncate(conflict.right().content(), 44)));
        }
        sb.append(String.format("共 %d 处%n", conflicts.size()));
        sb.append('\n');
        return sb.toString();
    }

    // ── helpers ─────────────────────────────────────────────────────────
    private static Map<String, String> parseOptions(String[] args, int from) {
        Map<String, String> opts = new LinkedHashMap<>();
        for (int i = from; i < args.length; i++) {
            String arg = args[i];
            if (!arg.startsWith("--")) {
                continue;
            }
            String key = arg.substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                opts.put(key, args[++i]);
            } else {
                opts.put(key, "true");
            }
        }
        return opts;
    }

    private static Path requirePath(Map<String, String> opts, String key) {
        String value = requireValue(opts, key);
        Path path = Paths.get(value);
        if (!Files.exists(path)) {
            throw new IllegalArgumentException("路径不存在: " + value);
        }
        return path;
    }

    private static String requireValue(Map<String, String> opts, String key) {
        String value = opts.get(key);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缺少必需参数 --" + key);
        }
        return value;
    }

    private static String fmt(double value) {
        return String.format("%.3f", value);
    }

    private static void printHelp() {
        System.out.println("""
                MemoryLayer —— 带遗忘机制与冲突消解的记忆层

                用法:
                  java -jar memorylayer.jar <命令> [选项]

                命令:
                  ingest    按时间顺序写入语料，观察冲突检测与裁决
                  eval      三场景对照评测，量化遗忘机制的价值
                  recall    在指定时间点召回记忆
                  decay     展示记忆随时间衰减的曲线
                  demo      生成演示用的终端记录（可渲染为 PNG）

                通用选项:
                  --corpus <file>      时序语料 TSV（必填）
                  --eval <file>        评测用例 TSV（eval 必填）

                ingest 选项:
                  --policy <name>      裁决策略 RECENCY|IMPORTANCE|SCORE|KEEP_BOTH（默认 SCORE）

                recall 选项:
                  --query <text>       查询串（必填）
                  --date <yyyy-MM-dd>  评估时间点（默认语料最新时间）
                  --k <n>              返回条数（默认 5）
                  --half-life <days>   记忆半衰期（默认 30）
                  --include-inactive   是否包含已失效记忆

                decay 选项:
                  --half-life <days>   半衰期（默认 30）
                  --importance <0-1>   重要度（默认 0.35）
                  --from <date>        起始日期（默认 2026-01-01）

                demo 选项:
                  --png <file>         把终端记录渲染成 PNG
                  --title <text>       图片窗口标题

                示例:
                  java -jar memorylayer.jar ingest --corpus ./corpus/memories.tsv
                  java -jar memorylayer.jar eval --corpus ./corpus/memories.tsv --eval ./eval/cases.tsv
                  java -jar memorylayer.jar recall --corpus ./corpus/memories.tsv --query "API 端口" --date 2026-07-15
                  java -jar memorylayer.jar decay --half-life 30
                """);
    }
}
