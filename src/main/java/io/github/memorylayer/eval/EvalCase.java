package io.github.memorylayer.eval;

import java.util.List;

/**
 * 一条时效敏感评测用例。
 *
 * @param id           用例编号
 * @param query        查询串
 * @param expectedValue 期望的「当前」值
 * @param subject      期望的主体键
 * @param asOf         评估的时间点
 * @param category     分类
 */
public record EvalCase(
        String id,
        String query,
        String subject,
        String expectedValue,
        long asOf,
        String category) {

    /** 判断召回结果是否给出了期望值。 */
    public boolean satisfiedBy(String recalledContent) {
        return recalledContent != null && recalledContent.contains(expectedValue);
    }

    /** 便捷构造。 */
    public static EvalCase of(String id, String query, String subject,
                              String expectedValue, long asOf, String category) {
        return new EvalCase(id, query, subject, expectedValue, asOf, category);
    }

    /** 分类别统计用的集合。 */
    public static List<String> categories(List<EvalCase> cases) {
        return cases.stream().map(EvalCase::category).distinct().toList();
    }
}
