package io.github.memorylayer.eval;

import java.util.List;
import java.util.Set;

/**
 * 记忆系统评测指标。
 *
 * <p>这四个指标共同回答一个问题：<b>记忆系统有没有让 Agent 说出过期的信息</b>。
 */
public final class Metrics {

    private Metrics() {
    }

    /**
     * 陈旧回答率（Stale Answer Rate）。
     *
     * <p>比例 = 召回结果中给出了非期望值的用例数 / 总用例数。
     * 这是最核心的指标 —— 记忆系统的存在意义就是「不要说出旧信息」。
     *
     * <p>越低越好。
     */
    public static double staleAnswerRate(List<EvalCase> cases, List<String> recalledValues) {
        if (cases.isEmpty()) {
            return 0;
        }
        int stale = 0;
        for (int i = 0; i < cases.size(); i++) {
            String recalled = i < recalledValues.size() ? recalledValues.get(i) : null;
            if (!cases.get(i).satisfiedBy(recalled)) {
                stale++;
            }
        }
        return (double) stale / cases.size();
    }

    /**
     * 准确回答率。与陈旧回答率互补，但口径更严格：
     * 期望值必须出现在召回内容中。
     */
    public static double accurateAnswerRate(List<EvalCase> cases, List<String> recalledValues) {
        return 1.0 - staleAnswerRate(cases, recalledValues);
    }

    /**
     * 矛盾检出率：被植入的矛盾中，被检测出来的比例。
     *
     * @param planted 植入的矛盾总数
     * @param detected 检出的矛盾总数
     */
    public static double conflictDetectionRate(int planted, int detected) {
        return planted == 0 ? 1.0 : Math.min(1.0, (double) detected / planted);
    }

    /**
     * 裁决准确率：被自动裁决的矛盾中，裁决结果正确（保留了新值）的比例。
     */
    public static double arbitrationAccuracy(int arbitrated, int correct) {
        return arbitrated == 0 ? 1.0 : (double) correct / arbitrated;
    }

    /**
     * 演化链完整率：能回溯出完整演化过程的记忆占比。
     *
     * <p>衡量「记忆的演化是否可追溯」—— 一次配置变更产生了 N 条记忆，
     * 其中有多少条能沿着 supersedes/supersededBy 串成一条链。
     */
    public static double chainIntegrity(int chainable, int withChain) {
        return chainable == 0 ? 1.0 : (double) withChain / chainable;
    }

    /** 首位命中率：Top-1 召回就包含期望值的比例。 */
    public static double top1Accuracy(List<EvalCase> cases, List<List<String>> recalls) {
        if (cases.isEmpty()) {
            return 0;
        }
        int hit = 0;
        for (int i = 0; i < cases.size(); i++) {
            List<String> recalled = recalls.get(i);
            if (!recalled.isEmpty() && cases.get(i).satisfiedBy(recalled.get(0))) {
                hit++;
            }
        }
        return (double) hit / cases.size();
    }

    /** 格式化百分比。 */
    public static String pct(double value) {
        return String.format("%.1f%%", value * 100);
    }

    /** 判断集合是否包含某值（辅助方法）。 */
    public static boolean contains(Set<String> set, String value) {
        return set.contains(value);
    }
}
