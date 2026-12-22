package io.github.memorylayer.core;

/**
 * 记忆衰减打分器。
 *
 * <p><b>要解决的问题</b>：记忆库如果只做「加」，上下文会越攒越脏 ——
 * 三个月前的端口号和今天的端口号同时躺在上下文里，模型看到两个都合理的值，
 * 往往会答出旧的。这不是模型能力问题，是记忆系统缺少<b>遗忘</b>的机制。
 *
 * <p><b>打分公式</b>：
 * <pre>
 *   score = w_recency   * exp(-λ · ageDays)
 *         + w_importance * importance
 *         + w_frequency * log1p(accessCount) / log1p(refAccess)
 *         + w_type      * typeWeight
 * </pre>
 *
 * <p>其中 λ 是衰减率，与 {@link MemoryType#baseDecayRate()} 相乘后再被重要度调制：
 * 重要的记忆衰减得慢，不重要的衰减得快。
 *
 * <p><b>为什么用指数衰减</b>：指数衰减对应「遗忘曲线」的经验形状 ——
 * 遗忘在初期最快，随后趋于平缓。用线性衰减会让记忆要么瞬间消失、要么永不消失，
 * 都不符合直觉。
 *
 * <p><b>为什么保留访问频次</b>：一条被反复使用过的记忆说明它确实有用，
 * 不应该仅仅因为时间久就淡出。这让打分不只是「时间函数」，
 * 而是时间 × 重要度 × 使用频率的组合。
 */
public final class DecayScorer {

    /** 权重配置。 */
    public record Weights(
            double recency,
            double importance,
            double frequency,
            double type) {

        public static Weights defaultWeights() {
            return new Weights(0.45, 0.30, 0.15, 0.10);
        }
    }

    private final Weights weights;
    private final double halfLifeDays;
    private final int referenceAccess;

    /**
     * @param halfLifeDays    半衰期（天）。过了这么多天，recency 项衰减一半。
     * @param referenceAccess 频次归一化参照值
     */
    public DecayScorer(double halfLifeDays, int referenceAccess) {
        this(Weights.defaultWeights(), halfLifeDays, referenceAccess);
    }

    public DecayScorer(Weights weights, double halfLifeDays, int referenceAccess) {
        if (halfLifeDays <= 0) {
            throw new IllegalArgumentException("halfLifeDays must be positive");
        }
        this.weights = weights;
        this.halfLifeDays = halfLifeDays;
        this.referenceAccess = Math.max(1, referenceAccess);
    }

    public DecayScorer withWeights(Weights newWeights) {
        return new DecayScorer(newWeights, halfLifeDays, referenceAccess);
    }

    public DecayScorer withHalfLife(double newHalfLifeDays) {
        return new DecayScorer(weights, newHalfLifeDays, referenceAccess);
    }

    /**
     * 计算记忆在当前时刻的召回分数。
     *
     * @param memory 记忆
     * @param now    当前时间（epoch millis）
     */
    public double score(Memory memory, long now) {
        double age = memory.ageDays(now);
        // λ = ln2 / halfLife，使 recency 项在 halfLifeDays 时恰好衰减一半
        double lambda = Math.log(2) / halfLifeDays;
        // 重要度越高，衰减越慢：把衰减率按重要度线性压缩
        double typeWeight = memory.type().baseDecayRate();
        double effectiveLambda = lambda * typeWeight * (1.6 - memory.importance());

        double recency = Math.exp(-effectiveLambda * age);
        double importance = memory.importance();
        double frequency = Math.log1p(memory.accessCount()) / Math.log1p(referenceAccess);
        double typeBonus = 1.0 - memory.type().baseDecayRate();

        double raw = weights.recency() * recency
                + weights.importance() * importance
                + weights.frequency() * Math.min(1.0, frequency)
                + weights.type() * typeBonus;

        return raw * memory.status().recallWeight();
    }

    /** 只计算 recency 分量，便于单独观察时间效应。 */
    public double recencyScore(Memory memory, long now) {
        double age = memory.ageDays(now);
        double lambda = Math.log(2) / halfLifeDays;
        double effectiveLambda = lambda * memory.type().baseDecayRate() * (1.6 - memory.importance());
        return Math.exp(-effectiveLambda * age);
    }

    public double halfLifeDays() {
        return halfLifeDays;
    }

    public Weights weights() {
        return weights;
    }
}
