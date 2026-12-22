package io.github.memorylayer.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 记忆服务：记忆系统的门面。
 *
 * <p>对外只暴露四个动作 —— 写入、召回、遗忘、回溯演化链。
 * 内部的衰减打分、矛盾检测、冲突裁决都封装在这里，
 * 让调用方（Agent 或流水线）不必关心记忆是怎么被管理的。
 *
 * <p><b>与普通「向量库 + LLM 抽取」方案的关键差异</b>：
 * <ol>
 *   <li>写入时就检测矛盾并自动裁决，而不是等到召回时才发现两条矛盾记忆</li>
 *   <li>召回分数包含时间衰减，旧记忆会自然淡出而非一直抢占上下文</li>
 *   <li>被取代的记忆保留在库中并记录演化链，可以完整回放变化过程</li>
 * </ol>
 */
public final class MemoryService {

    /** 召回结果。 */
    public record ScoredMemory(Memory memory, double score, double recency) {
    }

    /** 写入结果。 */
    public record WriteResult(
            Memory memory,
            List<Conflict> conflicts,
            ArbitrationPolicy.ArbitrationResult arbitration) {
    }

    private final MemoryStore store;
    private final DecayScorer scorer;
    private final ConflictDetector detector;
    private final ArbitrationPolicy policy;
    private final double similarityThreshold;
    private final AtomicLong idSeq = new AtomicLong();

    public MemoryService(MemoryStore store, DecayScorer scorer,
                         ConflictDetector detector, ArbitrationPolicy policy,
                         double similarityThreshold) {
        this.store = store;
        this.scorer = scorer;
        this.detector = detector;
        this.policy = policy;
        this.similarityThreshold = similarityThreshold;
    }

    /** 使用默认参数的便捷构造。 */
    public static MemoryService withDefaults(MemoryStore store) {
        return new MemoryService(store,
                new DecayScorer(30, 5),
                new ConflictDetector(0.25),
                ArbitrationPolicy.SCORE,
                0.25);
    }

    /**
     * 写入一条记忆，并自动检测与仲裁冲突。
     *
     * @param content     记忆内容
     * @param type        记忆类型
     * @param importance  重要度（0~1），传 {@code null} 用类型默认值
     * @param provenance  溯源信息
     * @param now         写入时间
     */
    public WriteResult remember(String content, MemoryType type, Double importance,
                                Provenance provenance, long now) {
        String id = "mem-" + String.format("%05d", idSeq.incrementAndGet());
        double imp = importance != null ? importance : type.defaultImportance();
        Memory memory = new Memory(id, content, type, imp, now, Set.of(), provenance);

        // 只与主题相近的候选比对，避免 O(n²) 全量比较
        List<Memory> candidates = store.active().stream()
                .filter(m -> ConflictDetector.similarity(m.content(), content) >= similarityThreshold)
                .toList();

        List<Conflict> conflicts = detector.detect(memory, candidates);

        ArbitrationPolicy.ArbitrationResult arbitration = null;
        if (!conflicts.isEmpty()) {
            // 取与新记忆冲突最确定的一条作为裁决依据
            Conflict primary = conflicts.stream()
                    .filter(Conflict::autoResolvable)
                    .findFirst()
                    .orElse(conflicts.get(0));
            arbitration = policy.arbitrate(primary, scorer, now);
            applyArbitration(arbitration, conflicts);
        }

        store.put(memory);
        return new WriteResult(memory, conflicts, arbitration);
    }

    /** 应用裁决结果到记忆状态上。 */
    private void applyArbitration(ArbitrationPolicy.ArbitrationResult arbitration,
                                  List<Conflict> conflicts) {
        if (arbitration == null) {
            return;
        }
        if (arbitration.resolved()) {
            Memory winner = arbitration.winner();
            // 新记忆可能同时与<b>多条</b>旧记忆冲突 —— 比如同一主题被重复记录过，
            // 值相同的那条不算冲突，但值不同的多条都算。只降级其中一条，
            // 其余的旧记忆会继续留在库里参与召回，陈旧值就还可能被选中。
            // 因此这里要把所有与之冲突的旧记忆一并降级。
            Set<String> superseded = new LinkedHashSet<>();
            for (Conflict conflict : conflicts) {
                if (conflict.autoResolvable() && conflict.left() != winner) {
                    superseded.add(conflict.left().id());
                }
            }
            for (String id : superseded) {
                store.get(id).ifPresent(memory -> {
                    memory.markSupersededBy(winner.id());
                    store.put(memory);
                });
            }
            winner.markSupersedes(
                    superseded.isEmpty() ? arbitration.loser().id()
                            : String.join(",", superseded));
            store.put(winner);
        } else {
            // 未自动裁决：把冲突涉及的双方都标记出来，交给上层处理
            for (Conflict conflict : conflicts) {
                conflict.left().markConflicted(true);
                conflict.right().markConflicted(true);
                store.put(conflict.left());
                store.put(conflict.right());
            }
        }
    }

    /**
     * 召回记忆。
     *
     * @param query 查询
     * @param topK  返回条数
     * @param now   当前时间
     * @param includeInactive 是否包含已失效的记忆（用于取证/审计）
     */
    public List<ScoredMemory> recall(String query, int topK, long now, boolean includeInactive) {
        List<Memory> pool = includeInactive ? new ArrayList<>(store.all()) : store.active();
        List<ScoredMemory> scored = new ArrayList<>();
        boolean hasQuery = query != null && !query.isBlank();

        for (Memory memory : pool) {
            // 相关性按<b>主题签名</b>计算：去掉断言的值，只比较主题。
            // 这样「同一主体的不同取值」相关性相同，谁更新完全交给衰减与仲裁决定。
            double relevance = hasQuery
                    ? ConflictDetector.similarity(query, topicSignature(memory))
                    : 0;
            if (hasQuery && relevance <= 0 && !includeInactive) {
                continue;
            }
            double base = scorer.score(memory, now);
            // 主题相关度与记忆得分相乘：既相关又新鲜的排在前面
            double combined = relevance * base;
            scored.add(new ScoredMemory(memory, combined, scorer.recencyScore(memory, now)));
        }

        scored.sort(Comparator.comparingDouble(ScoredMemory::score).reversed());
        return scored.size() > topK ? scored.subList(0, topK) : scored;
    }

    /** 记忆的主题签名缓存。抽取有成本，同一条记忆在一次召回中只算一次。 */
    private final Map<String, String> topicCache = new java.util.concurrent.ConcurrentHashMap<>();

    private String topicSignature(Memory memory) {
        return topicCache.computeIfAbsent(memory.id(),
                id -> new ClaimExtractor().topicSignature(memory.content()));
    }

    /** 便捷重载：只召回生效记忆。 */
    public List<ScoredMemory> recall(String query, int topK, long now) {
        return recall(query, topK, now, false);
    }

    /** 按主题键召回（不依赖自然语言查询）。 */
    public List<ScoredMemory> recallBySubject(String subject, int topK, long now) {
        ClaimExtractor extractor = new ClaimExtractor();
        List<ScoredMemory> scored = new ArrayList<>();
        for (Memory memory : store.active()) {
            var extraction = extractor.extract(memory.content());
            boolean hit = extraction.claims().stream()
                    .anyMatch(c -> c.subject().contains(subject) || subject.contains(c.subject()));
            if (!hit) {
                continue;
            }
            scored.add(new ScoredMemory(memory, scorer.score(memory, now),
                    scorer.recencyScore(memory, now)));
        }
        scored.sort(Comparator.comparingDouble(ScoredMemory::score).reversed());
        return scored.size() > topK ? scored.subList(0, topK) : scored;
    }

    /** 显式遗忘一条记忆。 */
    public boolean forget(String id, String reason) {
        Optional<Memory> found = store.get(id);
        if (found.isEmpty()) {
            return false;
        }
        Memory memory = found.get();
        memory.markDeprecated();
        store.put(memory);
        return true;
    }

    /**
     * 回溯某条记忆的演化链：从它开始，沿着「谁取代了我」向前追溯。
     *
     * @param id 记忆 id
     * @return 按时间正序排列的演化链
     */
    public List<Memory> history(String id) {
        Map<String, Memory> chain = new LinkedHashMap<>();
        Optional<Memory> current = store.get(id);
        if (current.isEmpty()) {
            return List.of();
        }
        // 向前追溯到最初
        Memory cursor = current.get();
        while (cursor.supersededBy() != null) {
            chain.put(cursor.id(), cursor);
            Optional<Memory> next = store.get(cursor.supersededBy());
            if (next.isEmpty()) {
                break;
            }
            cursor = next.get();
        }
        chain.put(cursor.id(), cursor);
        List<Memory> result = new ArrayList<>(chain.values());
        result.sort(Comparator.comparingLong(Memory::createdAt));
        return result;
    }

    /** 找出与某条记忆存在冲突的所有记忆。 */
    public List<Conflict> conflictsOf(String id) {
        Optional<Memory> target = store.get(id);
        if (target.isEmpty()) {
            return List.of();
        }
        return detector.detect(target.get(), new ArrayList<>(store.all()));
    }

    public MemoryStore store() {
        return store;
    }

    public DecayScorer scorer() {
        return scorer;
    }

    public ConflictDetector detector() {
        return detector;
    }

    public ArbitrationPolicy policy() {
        return policy;
    }

    /** 设置 id 序号（从持久化存储恢复时使用）。 */
    public void setIdSequence(long value) {
        idSeq.set(value);
    }

    /** 当前 id 序号。 */
    public long idSequence() {
        return idSeq.get();
    }
}
