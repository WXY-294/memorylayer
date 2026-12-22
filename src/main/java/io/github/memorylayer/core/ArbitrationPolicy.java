package io.github.memorylayer.core;

/**
 * 冲突裁决策略。
 *
 * <p>检测到矛盾之后必须做决定：旧记忆怎么办？不同业务场景的答案不同，
 * 所以策略是可配置的，而不是写死的。
 */
public enum ArbitrationPolicy {

    /**
     * 保留最新。写入时间晚者胜出，旧者标记为 SUPERSEDED。
     *
     * <p>适用于「配置项随时间变化」的场景 —— 新配置自然覆盖旧配置。
     */
    RECENCY {
        @Override
        public ArbitrationResult arbitrate(Conflict conflict, DecayScorer scorer, long now) {
            Memory older = conflict.left().createdAt() <= conflict.right().createdAt()
                    ? conflict.left() : conflict.right();
            Memory newer = older == conflict.left() ? conflict.right() : conflict.left();
            return ArbitrationResult.supersede(newer, older);
        }
    },

    /**
     * 保留重要度更高者。与时间无关 —— 「用户明确说过要用 X」比「系统里目前是 X」更重要。
     */
    IMPORTANCE {
        @Override
        public ArbitrationResult arbitrate(Conflict conflict, DecayScorer scorer, long now) {
            if (conflict.right().importance() > conflict.left().importance()) {
                return ArbitrationResult.supersede(conflict.right(), conflict.left());
            }
            if (conflict.left().importance() > conflict.right().importance()) {
                return ArbitrationResult.supersede(conflict.left(), conflict.right());
            }
            return ArbitrationResult.keepBoth(conflict);
        }
    },

    /**
     * 保留综合得分更高者。得分由衰减打分器给出，同时考虑时间、重要度与使用频次。
     *
     * <p>这是默认策略，因为它不偏袒任何单一维度。
     */
    SCORE {
        @Override
        public ArbitrationResult arbitrate(Conflict conflict, DecayScorer scorer, long now) {
            double leftScore = scorer.score(conflict.left(), now);
            double rightScore = scorer.score(conflict.right(), now);
            if (rightScore >= leftScore) {
                return ArbitrationResult.supersede(conflict.right(), conflict.left());
            }
            return ArbitrationResult.supersede(conflict.left(), conflict.right());
        }
    },

    /**
     * 都不自动裁决。两条记忆都标记为冲突态，交给上层（人或更高层 Agent）处理。
     *
     * <p>适用于冲突本身说明模型出了问题的情况 —— 此时自动裁决会掩盖真正的缺陷。
     */
    KEEP_BOTH {
        @Override
        public ArbitrationResult arbitrate(Conflict conflict, DecayScorer scorer, long now) {
            return ArbitrationResult.keepBoth(conflict);
        }
    };

    /**
     * 执行裁决。
     */
    public abstract ArbitrationResult arbitrate(Conflict conflict, DecayScorer scorer, long now);

    /** 裁决结果。 */
    public record ArbitrationResult(
            Memory winner,
            Memory loser,
            boolean resolved,
            String reason) {

        static ArbitrationResult supersede(Memory winner, Memory loser) {
            return new ArbitrationResult(winner, loser, true,
                    "策略裁决：" + loser.id() + " 被 " + winner.id() + " 取代");
        }

        static ArbitrationResult keepBoth(Conflict conflict) {
            return new ArbitrationResult(null, null, false,
                    "冲突未自动裁决：" + conflict.describe() + "，两条记忆均标记为冲突态");
        }
    }
}
