package io.github.memorylayer.core;

import java.util.List;

/**
 * 从记忆中抽取出的「断言」：某个主体在某个值上的陈述。
 *
 * @param subject  主体键（归一化后用于匹配），如「端口」「数据库」
 * @param rawValue 原始值文本
 * @param value    归一化值（数字/版本/日期归一化后的可比较形式）
 * @param valueKind 值类型
 * @param negated  是否为否定陈述
 * @param clause   来源子句
 */
public record Claim(
        String subject,
        String rawValue,
        String value,
        ValueKind valueKind,
        boolean negated,
        String clause) {

    /** 值的类型。不同类型的值有不同的可比性规则。 */
    public enum ValueKind {
        /** 数字。 */
        NUMBER,
        /** 版本号。 */
        VERSION,
        /** 日期。 */
        DATE,
        /** 标识符/单词（枚举值、名称）。 */
        TERM,
        /** 无法识别。 */
        UNKNOWN
    }

    /**
     * 判断两个断言是否互斥。
     *
     * <p>规则分三档：
     * <ol>
     *   <li><b>直接互斥</b>：同主体、同类型、值不同 —— 端口 8080 vs 9090</li>
     *   <li><b>否定互斥</b>：同主体、值相同、一方被否定 —— 「用 A」vs「不再用 A」</li>
     *   <li><b>可能互斥</b>：同主体、值类型不同 —— 需要人工确认，不自动裁决</li>
     * </ol>
     */
    public boolean exclusiveWith(Claim other) {
        if (!subject.equals(other.subject)) {
            return false;
        }
        if (negated != other.negated) {
            // 一方否定一方不否定，且值相同 —— 典型的「已废弃/仍在用」冲突
            return value.equals(other.value);
        }
        if (negated && other.negated) {
            return false;
        }
        if (valueKind != other.valueKind) {
            return false;
        }
        return !value.equals(other.value);
    }

    /** 互斥程度。 */
    public enum Exclusivity {
        /** 确定互斥：值不同。 */
        DEFINITE,
        /** 否定互斥：一正一反。 */
        NEGATION,
        /** 可能互斥：值类型不同。 */
        POSSIBLE
    }

    /** 判定与另一条断言的互斥程度。 */
    public Exclusivity exclusivityWith(Claim other) {
        if (!subject.equals(other.subject)) {
            return null;
        }
        if (negated != other.negated && value.equals(other.value)) {
            return Exclusivity.NEGATION;
        }
        if (negated && other.negated) {
            return null;
        }
        if (valueKind != other.valueKind) {
            return Exclusivity.POSSIBLE;
        }
        return value.equals(other.value) ? null : Exclusivity.DEFINITE;
    }

    /** 便于展示。 */
    public String describe() {
        return subject + " = " + value + (negated ? "（否定）" : "");
    }

    /** 从子句列表中取第一个非空断言。 */
    public static Claim firstOf(List<Claim> claims) {
        return claims.isEmpty() ? null : claims.get(0);
    }
}
