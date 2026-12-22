package io.github.memorylayer.core;

import java.util.List;

/**
 * 一处检测到的矛盾。
 *
 * @param type       矛盾类型
 * @param left       旧记忆
 * @param right      新记忆
 * @param claimLeft  旧记忆中冲突的断言
 * @param claimRight 新记忆中冲突的断言
 * @param similarity 两条记忆的主题相似度
 */
public record Conflict(
        ConflictType type,
        Memory left,
        Memory right,
        Claim claimLeft,
        Claim claimRight,
        double similarity) {

    /** 矛盾类型。 */
    public enum ConflictType {
        /** 值不同：端口 8080 vs 9090。 */
        VALUE_MISMATCH,
        /** 否定冲突：「仍在用 A」vs「不再使用 A」。 */
        NEGATION,
        /** 类型不同、可能互斥：需要人工确认。 */
        POSSIBLE_MISMATCH
    }

    /** 是否可自动裁决。 */
    public boolean autoResolvable() {
        return type != ConflictType.POSSIBLE_MISMATCH;
    }

    /** 简短描述。断言可能为空（例如手工构造的冲突），因此做空值保护。 */
    public String describe() {
        String leftText = claimLeft == null ? left.content() : claimLeft.describe();
        String rightText = claimRight == null ? right.content() : claimRight.describe();
        return switch (type) {
            case VALUE_MISMATCH -> "值冲突：" + leftText + "  vs  " + rightText;
            case NEGATION -> "否定冲突：" + leftText + "  vs  " + rightText;
            case POSSIBLE_MISMATCH -> "疑似冲突：" + leftText + "  vs  " + rightText;
        };
    }

    /** 取冲突涉及的断言对。 */
    public List<Claim> claims() {
        return List.of(claimLeft, claimRight);
    }
}
