package io.github.memorylayer.test;

import io.github.memorylayer.core.ArbitrationPolicy;
import io.github.memorylayer.core.Claim;
import io.github.memorylayer.core.ClaimExtractor;
import io.github.memorylayer.core.Conflict;
import io.github.memorylayer.core.ConflictDetector;
import io.github.memorylayer.core.DecayScorer;
import io.github.memorylayer.core.Memory;
import io.github.memorylayer.core.MemoryService;
import io.github.memorylayer.core.MemoryStatus;
import io.github.memorylayer.core.MemoryStore;
import io.github.memorylayer.core.MemoryType;
import io.github.memorylayer.core.Provenance;
import io.github.memorylayer.eval.EvalCase;
import io.github.memorylayer.eval.MemoryEvaluator;
import io.github.memorylayer.eval.Metrics;
import io.github.memorylayer.io.Console;
import io.github.memorylayer.io.CorpusLoader;
import io.github.memorylayer.render.HtmlReport;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 自测套件。
 *
 * <p>刻意不引入 JUnit —— 保持「克隆下来就能编译运行」这一主张。
 */
public final class SelfTest {

    private static int passed = 0;
    private static int failed = 0;
    private static final List<String> FAILURES = new ArrayList<>();

    private static final long DAY = 86_400_000L;
    private static final long T0 = 1_767_225_600_000L; // 2026-01-01

    public static void main(String[] args) {
        System.out.println("MemoryLayer 自测");
        System.out.println("=".repeat(70));

        testClaimExtraction();
        testTopicSignature();
        testConflictDetection();
        testSimilarity();
        testDecayScorer();
        testArbitration();
        testMultiConflictSupersede();
        testMemoryServiceRecall();
        testHistoryChain();
        testMetrics();
        testConsoleWidth();
        testCorpusAndEval();

        System.out.println("=".repeat(70));
        System.out.printf("通过 %d 项，失败 %d 项%n", passed, failed);
        if (failed > 0) {
            System.out.println();
            FAILURES.forEach(f -> System.out.println("  [FAIL] " + f));
            System.exit(1);
        }
        System.out.println("全部通过");
    }

    // ── 断言抽取 ────────────────────────────────────────────────────────
    private static void testClaimExtraction() {
        ClaimExtractor extractor = new ClaimExtractor();

        var r1 = extractor.extract("数据库端口是 5432");
        check("抽取数值断言", r1.claims().size() == 1);
        check("主体归一化为「数据库端口」", r1.claims().get(0).subject().equals("数据库端口"));
        check("值为 5432", r1.claims().get(0).value().equals("5432"));
        check("数值类型", r1.claims().get(0).valueKind() == Claim.ValueKind.NUMBER);

        var r2 = extractor.extract("部署方式是 \"Docker Compose\"");
        check("抽取术语断言", r2.claims().size() == 1);
        check("术语值为 docker compose", r2.claims().get(0).value().equals("docker compose"));
        check("术语类型", r2.claims().get(0).valueKind() == Claim.ValueKind.TERM);

        var r3 = extractor.extract("数据库版本是 15.3");
        check("版本号被识别为 VERSION", r3.claims().get(0).valueKind() == Claim.ValueKind.VERSION);

        var r4 = extractor.extract("数据库端口不再使用 5432");
        check("识别否定陈述", !r4.claims().isEmpty() && r4.claims().get(0).negated());
        check("否定陈述的主体剥离否定词",
                r4.claims().get(0).subject().equals("数据库端口"));

        check("空文本无断言", extractor.extract("").claims().isEmpty());
        check("null 无断言", extractor.extract(null).claims().isEmpty());
    }

    // ── 主题签名 ────────────────────────────────────────────────────────
    private static void testTopicSignature() {
        ClaimExtractor extractor = new ClaimExtractor();
        String a = extractor.topicSignature("部署方式是 \"Docker Compose\"");
        String b = extractor.topicSignature("部署方式是 \"Kubernetes\"");
        check("同一主体的不同取值主题签名相同", a.equals(b));

        String c = extractor.topicSignature("部署方式是 \"Docker Compose\"");
        String d = extractor.topicSignature("数据库端口是 5432");
        check("不同主体的主题签名不同", !c.equals(d));

        String e = extractor.topicSignature("用户偏好回答使用中文");
        check("无断言的记忆保留原文", e.contains("用户偏好"));
    }

    // ── 冲突检测 ────────────────────────────────────────────────────────
    private static void testConflictDetection() {
        ClaimExtractor extractor = new ClaimExtractor();
        var a = extractor.extract("数据库端口是 5432").claims().get(0);
        var b = extractor.extract("数据库端口是 5433").claims().get(0);
        check("同主体不同值互斥", a.exclusivityWith(b) == Claim.Exclusivity.DEFINITE);
        check("同值不互斥", a.exclusivityWith(extractor.extract("数据库端口是 5432").claims().get(0)) == null);

        var neg = extractor.extract("数据库端口不再使用 5432").claims().get(0);
        check("一正一反构成否定冲突", a.exclusivityWith(neg) == Claim.Exclusivity.NEGATION);

        var other = extractor.extract("缓存服务是 \"Redis 7\"").claims().get(0);
        check("不同主体不互斥", a.exclusivityWith(other) == null);

        // 端到端检测
        ConflictDetector detector = new ConflictDetector(0.20);
        Memory m1 = mem("m1", "数据库端口是 5432", 0.35, T0);
        Memory m2 = mem("m2", "数据库端口是 5433", 0.35, T0 + 30 * DAY);
        List<Conflict> conflicts = detector.detect(m2, List.of(m1));
        check("检测器发现值冲突", conflicts.size() == 1);
        check("冲突类型为 VALUE_MISMATCH",
                !conflicts.isEmpty() && conflicts.get(0).type() == Conflict.ConflictType.VALUE_MISMATCH);
    }

    // ── 相似度 ──────────────────────────────────────────────────────────
    private static void testSimilarity() {
        double same = ConflictDetector.similarity("部署方式是 Kubernetes", "部署方式是 Docker Compose");
        double diff = ConflictDetector.similarity("部署方式是 Kubernetes", "用户偏好回答使用中文");
        check("同主题相似度更高", same > diff);
        check("完全相同的文本相似度为 1",
                Math.abs(ConflictDetector.similarity("abc def", "abc def") - 1.0) < 1e-9);
        check("空文本相似度为 0", ConflictDetector.similarity("", "abc") == 0.0);
    }

    // ── 衰减打分 ────────────────────────────────────────────────────────
    private static void testDecayScorer() {
        DecayScorer scorer = new DecayScorer(30, 5);
        Memory fresh = mem("m", "缓存服务是 \"Redis 7\"", 0.35, T0);
        Memory old = mem("m", "缓存服务是 \"Redis 7\"", 0.35, T0);

        double freshScore = scorer.score(fresh, T0 + 1 * DAY);
        double oldScore = scorer.score(old, T0 + 365 * DAY);
        check("新记忆得分高于旧记忆", freshScore > oldScore);

        // 半衰期行为
        DecayScorer halfLife30 = new DecayScorer(30, 5);
        DecayScorer halfLife90 = new DecayScorer(90, 5);
        Memory m = mem("m", "缓存服务是 \"Redis 7\"", 0.35, T0);
        check("半衰期越长衰减越慢",
                halfLife90.recencyScore(m, T0 + 60 * DAY) > halfLife30.recencyScore(m, T0 + 60 * DAY));

        // 重要度影响衰减速度
        DecayScorer s = new DecayScorer(30, 5);
        Memory important = mem("m", "用户偏好回答使用中文", 0.9, T0);
        Memory trivial = mem("m", "用户偏好回答使用中文", 0.1, T0);
        check("重要记忆衰减更慢",
                s.recencyScore(important, T0 + 90 * DAY) > s.recencyScore(trivial, T0 + 90 * DAY));

        // 频率提升得分
        Memory used = mem("m", "缓存服务是 \"Redis 7\"", 0.35, T0);
        used.touch(T0); used.touch(T0); used.touch(T0);
        Memory unused = mem("m", "缓存服务是 \"Redis 7\"", 0.35, T0);
        check("被频繁使用的记忆得分更高",
                s.score(used, T0 + 10 * DAY) > s.score(unused, T0 + 10 * DAY));

        // 状态影响得分
        Memory deprecated = mem("m", "缓存服务是 \"Redis 7\"", 0.35, T0);
        deprecated.markDeprecated();
        check("已废弃的记忆得分为 0", s.score(deprecated, T0) == 0.0);

        boolean threw = false;
        try {
            new DecayScorer(0, 5);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("非法半衰期被拒绝", threw);
    }

    // ── 裁决策略 ────────────────────────────────────────────────────────
    private static void testArbitration() {
        DecayScorer scorer = new DecayScorer(30, 5);
        ClaimExtractor extractor = new ClaimExtractor();
        Claim oldClaim = extractor.extract("数据库端口是 5432").claims().get(0);
        Claim newClaim = extractor.extract("数据库端口是 5433").claims().get(0);

        Memory older = mem("m1", "数据库端口是 5432", 0.35, T0);
        Memory newer = mem("m2", "数据库端口是 5433", 0.35, T0 + 30 * DAY);
        Conflict conflict = new Conflict(Conflict.ConflictType.VALUE_MISMATCH,
                older, newer, oldClaim, newClaim, 0.8);

        var recency = ArbitrationPolicy.RECENCY.arbitrate(conflict, scorer, T0 + 30 * DAY);
        check("RECENCY 保留较新者", recency.resolved() && recency.winner().id().equals("m2"));

        Memory importantOld = mem("m1", "数据库端口是 5432", 0.9, T0);
        Memory trivialNew = mem("m2", "数据库端口是 5433", 0.1, T0 + 30 * DAY);
        Conflict c2 = new Conflict(Conflict.ConflictType.VALUE_MISMATCH,
                importantOld, trivialNew, oldClaim, newClaim, 0.8);
        var imp = ArbitrationPolicy.IMPORTANCE.arbitrate(c2, scorer, T0 + 30 * DAY);
        check("IMPORTANCE 保留重要者", imp.resolved() && imp.winner().id().equals("m1"));

        var keep = ArbitrationPolicy.KEEP_BOTH.arbitrate(conflict, scorer, T0 + 30 * DAY);
        check("KEEP_BOTH 不自动裁决", !keep.resolved());
    }

    // ── 多重冲突一并降级 ────────────────────────────────────────────────
    private static void testMultiConflictSupersede() {
        MemoryStore.InMemory store = new MemoryStore.InMemory();
        MemoryService service = new MemoryService(store, new DecayScorer(30, 5),
                new ConflictDetector(0.20), ArbitrationPolicy.SCORE, 0.20);

        service.remember("部署方式是 \"Kubernetes\"", MemoryType.ATTRIBUTE, 0.4, null, T0);
        service.remember("部署方式是 \"Kubernetes\"", MemoryType.ATTRIBUTE, 0.4, null, T0 + 10 * DAY);
        service.remember("部署方式是 \"Docker Compose\"", MemoryType.ATTRIBUTE, 0.4, null, T0 + 20 * DAY);

        // 新值应与两条旧值都冲突，两条都应被降级
        long activeDeploy = store.active().stream()
                .filter(m -> m.content().contains("部署方式")).count();
        check("同一主题的多条旧记忆被一并降级", activeDeploy == 1);
        check("降级数量正确", store.size() - store.active().size() == 2);
    }

    // ── 召回 ────────────────────────────────────────────────────────────
    private static void testMemoryServiceRecall() {
        MemoryStore.InMemory store = new MemoryStore.InMemory();
        MemoryService service = new MemoryService(store, new DecayScorer(30, 5),
                new ConflictDetector(0.20), ArbitrationPolicy.SCORE, 0.20);

        service.remember("数据库端口是 5432", MemoryType.ATTRIBUTE, 0.35, null, T0);
        service.remember("数据库端口是 5433", MemoryType.ATTRIBUTE, 0.35, null, T0 + 30 * DAY);
        service.remember("用户偏好回答使用中文", MemoryType.PREFERENCE, 0.8, null, T0);

        var hits = service.recall("数据库端口是什么", 5, T0 + 30 * DAY);
        check("召回有结果", !hits.isEmpty());
        check("召回的是最新值", hits.get(0).memory().content().contains("5433"));

        var prefs = service.recall("用户偏好回答使用中文", 5, T0 + 30 * DAY);
        check("偏好类记忆可被召回", !prefs.isEmpty());

        // 失效记忆默认不参与召回
        String id = store.active().get(0).id();
        service.forget(id, "测试");
        check("遗忘后不再生效", store.get(id).get().status() == MemoryStatus.DEPRECATED);
        long activeAfter = service.recall("数据库端口是什么", 5, T0 + 30 * DAY).stream()
                .filter(h -> h.memory().id().equals(id)).count();
        check("已废弃的记忆不出现在召回结果中", activeAfter == 0);
    }

    // ── 演化链 ──────────────────────────────────────────────────────────
    private static void testHistoryChain() {
        MemoryStore.InMemory store = new MemoryStore.InMemory();
        MemoryService service = new MemoryService(store, new DecayScorer(30, 5),
                new ConflictDetector(0.20), ArbitrationPolicy.SCORE, 0.20);

        var r1 = service.remember("数据库端口是 5432", MemoryType.ATTRIBUTE, 0.35, null, T0);
        service.remember("数据库端口是 5433", MemoryType.ATTRIBUTE, 0.35, null, T0 + 30 * DAY);
        service.remember("数据库端口是 5434", MemoryType.ATTRIBUTE, 0.35, null, T0 + 60 * DAY);

        var chain = service.history(r1.memory().id());
        check("演化链包含三次变更", chain.size() == 3);
        check("演化链按时间正序", chain.get(0).createdAt() <= chain.get(2).createdAt());
        check("演化链能回溯到最新值",
                chain.get(chain.size() - 1).content().contains("5434"));
    }

    // ── 指标 ────────────────────────────────────────────────────────────
    private static void testMetrics() {
        List<EvalCase> cases = List.of(
                new EvalCase("q1", "查询", "主体", "正确值", T0, "类别"));
        check("陈旧回答率：答对为 0", Metrics.staleAnswerRate(cases, List.of("内容含正确值")) == 0.0);
        check("陈旧回答率：答错为 1", Metrics.staleAnswerRate(cases, List.of("错误值")) == 1.0);
        check("准确率与陈旧率互补",
                Math.abs(Metrics.accurateAnswerRate(cases, List.of("错误值"))
                        + Metrics.staleAnswerRate(cases, List.of("错误值")) - 1.0) < 1e-9);
        check("冲突检出率", Metrics.conflictDetectionRate(10, 9) == 0.9);
        check("裁决准确率", Metrics.arbitrationAccuracy(10, 8) == 0.8);
        check("无植入冲突时检出率为 1", Metrics.conflictDetectionRate(0, 0) == 1.0);
        check("Top1 准确率",
                Metrics.top1Accuracy(cases, List.of(List.of("含正确值"))) == 1.0);
    }

    // ── CJK 对齐 ────────────────────────────────────────────────────────
    private static void testConsoleWidth() {
        check("ASCII 宽度等于字符数", Console.displayWidth("abc") == 3);
        check("中文按双列计算", Console.displayWidth("中文") == 4);
        check("中英混排宽度正确", Console.displayWidth("重排RAG") == 4 + 3);
        check("右侧补齐到目标宽度", Console.displayWidth(Console.padRight("链路", 10)) == 10);
        check("单元格对齐到固定列宽", Console.displayWidth(Console.cell("混合召回 (RRF)", 24)) == 24);
        check("超宽文本截断不超宽",
                Console.displayWidth(Console.truncate("这是一段很长的中文文本内容", 10)) <= 10);
    }

    // ── 语料与评测 ──────────────────────────────────────────────────────
    private static void testCorpusAndEval() {
        Path corpus = Paths.get("corpus/memories.tsv");
        Path evalFile = Paths.get("eval/cases.tsv");
        if (!Files.exists(corpus) || !Files.exists(evalFile)) {
            check("语料与评测集存在", false);
            return;
        }
        check("语料与评测集存在", true);
        try {
            var records = CorpusLoader.load(corpus);
            var cases = CorpusLoader.loadCases(evalFile);
            check("语料加载成功", records.size() > 0);
            check("评测用例加载成功", cases.size() > 0);

            var results = MemoryEvaluator.evaluateAll(records, cases);
            check("产出三个对照场景", results.size() == 3);

            var baseline = results.get(0);
            var decay = results.get(1);
            var full = results.get(2);

            check("无遗忘机制时陈旧回答率明显偏高", baseline.staleAnswerRate() > 0.3);
            check("衰减机制显著降低陈旧回答率",
                    decay.staleAnswerRate() < baseline.staleAnswerRate());
            check("完整系统陈旧回答率不高于纯衰减",
                    full.staleAnswerRate() <= decay.staleAnswerRate());
            check("完整系统检出冲突", full.detectedConflicts() > 0);
            check("完整系统裁决准确率为 1", full.arbitrationAccuracy() == 1.0);
            check("裁决会清理记忆库", full.activeMemories() < full.totalMemories());
            check("裁决会建立演化链", full.chainMemories() > 0);

            // HTML 报告结构
            var conflicts = MemoryEvaluator.listConflicts(records);
            String html = HtmlReport.render("测试报告", results, conflicts, List.of("语料：24 条"));
            check("HTML 报告以 DOCTYPE 开头", html.startsWith("<!DOCTYPE html>"));
            check("HTML 报告闭合 body/html", html.contains("</body>") && html.contains("</html>"));
            check("HTML 报告无外部依赖", !html.contains("<link") && !html.contains("src=\"http"));
        } catch (Exception e) {
            check("语料加载无异常: " + e.getMessage(), false);
        }
    }

    // ── 辅助 ────────────────────────────────────────────────────────────
    private static Memory mem(String id, String content, double importance, long createdAt) {
        return new Memory(id, content, MemoryType.ATTRIBUTE, importance, createdAt,
                Set.of(), Provenance.unknown());
    }

    private static void check(String name, boolean condition) {
        if (condition) {
            passed++;
            System.out.printf("  [PASS] %s%n", name);
        } else {
            failed++;
            FAILURES.add(name);
            System.out.printf("  [FAIL] %s%n", name);
        }
    }
}
