package io.github.memorylayer.core;

/**
 * 记忆类型。
 *
 * <p>不同类型的记忆应该有不同的衰减行为与冲突判定方式：
 * 用户偏好几乎不会变（高重要度、低衰减）；实体属性（端口、版本号）变化最频繁
 * （低重要度、快衰减）；操作步骤则介于两者之间。
 */
public enum MemoryType {

    /** 客观事实：某系统的当前状态、配置值。 */
    FACT(0.3),
    /** 实体属性：与某个实体绑定的属性，如「数据库端口是 5432」。 */
    ATTRIBUTE(0.3),
    /** 用户偏好：长期稳定的偏好，如「回答用中文」。 */
    PREFERENCE(0.8),
    /** 操作步骤：怎么做某件事。 */
    PROCEDURE(0.5),
    /** 指令：对 Agent 的行为约束。 */
    INSTRUCTION(0.9);

    private final double defaultImportance;

    MemoryType(double defaultImportance) {
        this.defaultImportance = defaultImportance;
    }

    /** 该类型缺省的重要度。 */
    public double defaultImportance() {
        return defaultImportance;
    }

    /**
     * 该类型的基础衰减速率（每天的遗忘比例）。
     *
     * <p>属性与事实变化快，遗忘也快；偏好与指令稳定，遗忘慢。
     * 这是「记忆应当随时间淡出」这一直觉的参数化表达。
     */
    public double baseDecayRate() {
        return switch (this) {
            case FACT -> 0.05;
            case ATTRIBUTE -> 0.08;
            case PROCEDURE -> 0.03;
            case PREFERENCE -> 0.005;
            case INSTRUCTION -> 0.002;
        };
    }
}
