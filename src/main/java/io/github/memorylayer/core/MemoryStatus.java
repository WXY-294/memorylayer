package io.github.memorylayer.core;

/**
 * 记忆状态。
 *
 * <p>这是本项目与「只做增删改的记忆库」最核心的差别：记忆不是被删掉，而是被
 * <b>降级</b>。被取代的记忆仍然保留在库里，带着指向取代者的引用 ——
 * 这样才能回答「这个配置是什么时候、从什么变成现在的」。
 */
public enum MemoryStatus {

    /** 生效中，会参与召回。 */
    ACTIVE(1.0),
    /** 被更新的版本取代。保留在库中，可追溯演化链。 */
    SUPERSEDED(0.05),
    /** 已合并进另一条记忆（内容互补而非冲突）。 */
    MERGED(0.02),
    /** 已废弃（例如来源被删除）。 */
    DEPRECATED(0.0);

    private final double recallWeight;

    MemoryStatus(double recallWeight) {
        this.recallWeight = recallWeight;
    }

    /** 召回时的权重乘子。 */
    public double recallWeight() {
        return recallWeight;
    }

    /** 是否参与正常召回。 */
    public boolean isRecallable() {
        return this == ACTIVE;
    }
}
