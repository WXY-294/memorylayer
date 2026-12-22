package io.github.memorylayer.eval;

import io.github.memorylayer.core.ArbitrationPolicy;
import io.github.memorylayer.core.Conflict;
import io.github.memorylayer.core.ConflictDetector;
import io.github.memorylayer.core.DecayScorer;
import io.github.memorylayer.core.Memory;
import io.github.memorylayer.core.MemoryService;
import io.github.memorylayer.core.MemoryStore;
import io.github.memorylayer.io.CorpusLoader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 记忆系统评测器。
 *
 * <p>核心是跑三个对照场景，回答三个不同的问题：
 *
 * <table border="1">
 *   <caption>三个场景</caption>
 *   <tr><th>场景</th><th>回答的问题</th></tr>
 *   <tr><td>基线：仅按重要度排序</td><td>没有遗忘机制时，Agent 会说出多少过期信息？</td></tr>
 *   <tr><td>仅衰减：KEEP_BOTH + 指数衰减</td><td>光靠时间衰减能不能解决？</td></tr>
 *   <tr><td>完整系统：衰减 + 冲突裁决</td><td>写入时裁决能再补上多少？</td></tr>
 * </table>
 *
 * <p>这三个数字放在一起，就是「遗忘机制值不值得做」的完整答案。
 */
public final class MemoryEvaluator {

    /** 单个场景的评测结果。 */
    public record ScenarioResult(
            String label,
            String description,
            int caseCount,
            double staleAnswerRate,
            double accurateRate,
            double top1Accuracy,
            double conflictDetectionRate,
            double arbitrationAccuracy,
            int plantedConflicts,
            int detectedConflicts,
            int arbitratedConflicts,
            int correctArbitrations,
            int totalMemories,
            int activeMemories,
            int chainMemories,
            List<String> staleCaseIds,
            List<String> staleDetails,
            Map<String, Double> staleByCategory) {

        /** 记忆库中被降级（被取代/被合并）的记忆数。 */
        public int prunedMemories() {
            return totalMemories - activeMemories;
        }

        /** 生效记忆占比。 */
        public double activeRatio() {
            return totalMemories == 0 ? 0 : (double) activeMemories / totalMemories;
        }
    }

    private MemoryEvaluator() {
    }

    /**
     * 跑完整的三场景对照评测。
     *
     * @param records 时序语料
     * @param cases   评测用例
     */
    public static List<ScenarioResult> evaluateAll(List<CorpusLoader.Record> records,
                                                   List<CorpusLoader.Case> cases) {
        return List.of(
                runScenario("基线 · 仅按重要度排序", "recency 权重置零，模拟没有遗忘机制的记忆库",
                        records, cases, DecayScorer.Weights.defaultWeights(), false,
                        ArbitrationPolicy.KEEP_BOTH),
                runScenario("仅衰减 · 指数衰减排序", "不做写入时裁决，只靠时间衰减在召回时排序",
                        records, cases, DecayScorer.Weights.defaultWeights(), true,
                        ArbitrationPolicy.KEEP_BOTH),
                runScenario("完整系统 · 衰减 + 冲突裁决", "写入时检测矛盾并自动裁决，召回时再叠加衰减",
                        records, cases, DecayScorer.Weights.defaultWeights(), true,
                        ArbitrationPolicy.SCORE));
    }

    /**
     * 跑单个场景。
     *
     * @param useDecay 是否启用 recency 分量
     */
    public static ScenarioResult runScenario(
            String label,
            String description,
            List<CorpusLoader.Record> records,
            List<CorpusLoader.Case> cases,
            DecayScorer.Weights weights,
            boolean useDecay,
            ArbitrationPolicy policy) {

        // 1) 统计语料中植入的冲突数（同一主体、值不同的记忆对）
        int planted = countPlantedConflicts(records);

        // 关闭衰减的方式是让 recency 分量权重为 0 —— 分数里不再含任何时间信息，
        // 等价于「记忆库只有增删改，没有遗忘」
        DecayScorer.Weights effective = useDecay
                ? weights
                : new DecayScorer.Weights(0.0, weights.importance(), weights.frequency(), weights.type());

        // 2) 全量重放一遍语料，统计冲突检出与裁决情况
        MemoryService fullService = buildService(effective, policy);
        int detected = 0;
        int arbitrated = 0;
        int correct = 0;
        for (CorpusLoader.Record record : records) {
            MemoryService.WriteResult result = fullService.remember(
                    record.content(), record.type(), record.importance(),
                    record.provenance(), record.timestamp());
            if (!result.conflicts().isEmpty()) {
                detected++;
                if (result.arbitration() != null && result.arbitration().resolved()) {
                    arbitrated++;
                    Memory winner = result.arbitration().winner();
                    // 裁决正确 = 保住的是新写入的那条
                    if (winner.id().equals(result.memory().id())) {
                        correct++;
                    }
                }
            }
        }

        // 3) 按评估时间点分别重放语料并召回
        //
        // <p>这里必须<b>为每个时间点单独重放</b>：如果先把全部语料灌进去再按
        // 历史时间点提问，就等于让 Agent 在 2026-02 就能看到 2026-08 写入的记忆，
        // 属于时间穿越泄漏，指标会失真。正确的做法是重放语料到该时间点为止。
        List<String> recalledTop1 = new ArrayList<>();
        List<List<String>> recalls = new ArrayList<>();
        Map<String, Integer> staleByCategory = new LinkedHashMap<>();
        Map<String, Integer> totalByCategory = new LinkedHashMap<>();
        List<String> staleCaseIds = new ArrayList<>();
        List<String> staleDetails = new ArrayList<>();

        // 用例按时间点分组后重放，但结果必须按<b>用例原始顺序</b>回填，
        // 否则召回结果与用例列表错位，指标会算到别的用例头上。
        Map<String, Integer> positionOf = new LinkedHashMap<>();
        for (int i = 0; i < cases.size(); i++) {
            positionOf.put(cases.get(i).id(), i);
        }
        String[] top1ByCase = new String[cases.size()];
        List<String>[] recallsByCase = new List[cases.size()];

        Map<Long, List<CorpusLoader.Case>> byTime = new LinkedHashMap<>();
        for (CorpusLoader.Case evalCase : cases) {
            byTime.computeIfAbsent(evalCase.asOf(), k -> new ArrayList<>()).add(evalCase);
        }

        for (Map.Entry<Long, List<CorpusLoader.Case>> group : byTime.entrySet()) {
            long asOf = group.getKey();
            MemoryService service = buildService(effective, policy);
            for (CorpusLoader.Record record : records) {
                if (record.timestamp() > asOf) {
                    break;
                }
                service.remember(record.content(), record.type(), record.importance(),
                        record.provenance(), record.timestamp());
            }

            for (CorpusLoader.Case evalCase : group.getValue()) {
                List<MemoryService.ScoredMemory> hits = service.recall(
                        evalCase.query(), 5, asOf, false);
                List<String> contents = hits.stream().map(h -> h.memory().content()).toList();
                int pos = positionOf.get(evalCase.id());
                top1ByCase[pos] = contents.isEmpty() ? "" : contents.get(0);
                recallsByCase[pos] = contents;

                boolean stale = !evalCase.expectedValue().isEmpty()
                        && !contents.isEmpty()
                        && !contents.get(0).contains(evalCase.expectedValue());
                totalByCategory.merge(evalCase.category(), 1, Integer::sum);
                if (stale) {
                    staleByCategory.merge(evalCase.category(), 1, Integer::sum);
                    staleCaseIds.add(evalCase.id());
                    staleDetails.add(evalCase.id() + "  期望 " + evalCase.expectedValue()
                            + "  实际召回 " + (contents.isEmpty() ? "(空)" : contents.get(0))
                            + "  [" + evalCase.category() + "]");
                }
            }
        }

        for (int i = 0; i < cases.size(); i++) {
            recalledTop1.add(top1ByCase[i] == null ? "" : top1ByCase[i]);
            recalls.add(recallsByCase[i] == null ? List.of() : recallsByCase[i]);
        }

        Map<String, Double> staleRates = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : totalByCategory.entrySet()) {
            int stale = staleByCategory.getOrDefault(entry.getKey(), 0);
            staleRates.put(entry.getKey(), (double) stale / entry.getValue());
        }

        double staleRate = Metrics.staleAnswerRate(toEvalCases(cases), recalledTop1);

        // 记忆库状态：裁决策略会把矛盾的旧记忆降级，因此生效记忆数会更少。
        // 这是裁决策略的独特价值 —— 它不改变召回排序，而是清理记忆库本身。
        int totalMemories = fullService.store().size();
        int activeMemories = fullService.store().active().size();
        int chainMemories = (int) fullService.store().all().stream()
                .filter(m -> m.supersedes() != null || m.supersededBy() != null)
                .count();

        return new ScenarioResult(label, description, cases.size(),
                staleRate, 1.0 - staleRate, Metrics.top1Accuracy(toEvalCases(cases), recalls),
                Metrics.conflictDetectionRate(planted, detected),
                Metrics.arbitrationAccuracy(arbitrated, correct),
                planted, detected, arbitrated, correct,
                totalMemories, activeMemories, chainMemories,
                List.copyOf(staleCaseIds),
                List.copyOf(staleDetails),
                staleRates);
    }

    /** 构造一个记忆服务实例。 */
    private static MemoryService buildService(DecayScorer.Weights weights, ArbitrationPolicy policy) {
        MemoryStore.InMemory store = new MemoryStore.InMemory();
        DecayScorer scorer = new DecayScorer(weights, 30, 5);
        return new MemoryService(store, scorer, new ConflictDetector(0.20), policy, 0.20);
    }

    /**
     * 统计语料中植入的冲突数。
     *
     * <p>做法：对每条记忆，与所有更早的记忆比对主体与值。
     * 同一主体、值不同 → 植入了一处冲突。
     */
    static int countPlantedConflicts(List<CorpusLoader.Record> records) {
        var extractor = new io.github.memorylayer.core.ClaimExtractor();
        int planted = 0;
        for (int i = 0; i < records.size(); i++) {
            var left = extractor.extract(records.get(i).content());
            boolean conflicted = false;
            for (int j = 0; j < i && !conflicted; j++) {
                var right = extractor.extract(records.get(j).content());
                for (var lc : left.claims()) {
                    for (var rc : right.claims()) {
                        if (lc.exclusivityWith(rc) != null) {
                            planted++;
                            conflicted = true;
                            break;
                        }
                    }
                    if (conflicted) {
                        break;
                    }
                }
            }
        }
        return planted;
    }

    /** 把 IO 层的用例转换成评测层的用例。 */
    static List<EvalCase> toEvalCases(List<CorpusLoader.Case> cases) {
        return cases.stream()
                .map(c -> new EvalCase(c.id(), c.query(), c.subject(),
                        c.expectedValue(), c.asOf(), c.category()))
                .toList();
    }

    /** 列出语料中检出的冲突明细，供报告展示。 */
    public static List<Conflict> listConflicts(List<CorpusLoader.Record> records) {
        var detector = new ConflictDetector(0.20);
        var extractor = new io.github.memorylayer.core.ClaimExtractor();
        List<Conflict> conflicts = new ArrayList<>();
        List<Memory> written = new ArrayList<>();

        for (CorpusLoader.Record record : records) {
            Memory memory = new Memory(record.id(), record.content(), record.type(),
                    record.importance(), record.timestamp(), java.util.Set.of(), record.provenance());
            conflicts.addAll(detector.detect(memory, written));
            written.add(memory);
        }
        return conflicts;
    }
}
