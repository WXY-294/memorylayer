package io.github.memorylayer.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.memorylayer.core.ClaimExtractor.Extraction;
import io.github.memorylayer.core.Conflict.ConflictType;

/**
 * 矛盾检测器：判断两条记忆是否互斥。
 *
 * <p>检测分两级：
 * <ol>
 *   <li><b>主题相关</b>：两条记忆必须有足够的内容重叠，否则没必要比</li>
 *   <li><b>断言互斥</b>：抽取出的断言对必须构成互斥关系</li>
 * </ol>
 *
 * <p>第 1 级是必要的性能与精度优化：记忆库里有成千上万条记忆，
 * 每写入一条都跟全部记忆比对断言既慢又容易误判。
 */
public final class ConflictDetector {

    /** 主题相似度阈值。 */
    private final double similarityThreshold;

    /** 断言互斥强度阈值。 */
    private final ClaimExtractor extractor;

    public ConflictDetector(double similarityThreshold) {
        this(similarityThreshold, new ClaimExtractor());
    }

    public ConflictDetector(double similarityThreshold, ClaimExtractor extractor) {
        this.similarityThreshold = similarityThreshold;
        this.extractor = extractor;
    }

    /**
     * 检测新记忆与候选记忆之间的矛盾。
     *
     * @param candidate 新写入的记忆
     * @param existing  已有的记忆（通常只传同主题的候选）
     * @return 检测到的矛盾列表
     */
    public List<Conflict> detect(Memory candidate, List<Memory> existing) {
        List<Conflict> conflicts = new ArrayList<>();
        Extraction left = extractor.extract(candidate.content());

        for (Memory other : existing) {
            if (other.id().equals(candidate.id())) {
                continue;
            }
            double similarity = similarity(candidate.content(), other.content());
            if (similarity < similarityThreshold) {
                continue;
            }
            Extraction right = extractor.extract(other.content());
            for (Claim lc : left.claims()) {
                for (Claim rc : right.claims()) {
                    Claim.Exclusivity exclusivity = lc.exclusivityWith(rc);
                    if (exclusivity == null) {
                        continue;
                    }
                    ConflictType type = switch (exclusivity) {
                        case DEFINITE -> Conflict.ConflictType.VALUE_MISMATCH;
                        case NEGATION -> Conflict.ConflictType.NEGATION;
                        case POSSIBLE -> Conflict.ConflictType.POSSIBLE_MISMATCH;
                    };
                    conflicts.add(new Conflict(type, other, candidate, rc, lc, similarity));
                    break;
                }
                if (!conflicts.isEmpty() && conflicts.get(conflicts.size() - 1).left() == other) {
                    break;
                }
            }
        }
        return conflicts;
    }

    /**
     * 计算两段文本的 Jaccard 相似度（基于字符 bigram + 拉丁词）。
     *
     * <p>用 bigram 而不是分词，是为了对中文有效 —— 中文没有空格，
     * 词级切分需要额外依赖。
     */
    public static double similarity(String a, String b) {
        Set<String> setA = shingles(a);
        Set<String> setB = shingles(b);
        if (setA.isEmpty() || setB.isEmpty()) {
            return 0.0;
        }
        Set<String> intersection = new HashSet<>(setA);
        intersection.retainAll(setB);
        Set<String> union = new HashSet<>(setA);
        union.addAll(setB);
        return (double) intersection.size() / union.size();
    }

    /** 把文本切成用于比较的 shingle 集合。 */
    private static Set<String> shingles(String text) {
        Set<String> result = new HashSet<>();
        if (text == null || text.isBlank()) {
            return result;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        // 拉丁词
        StringBuilder word = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                word.append(c);
            } else {
                if (word.length() >= 2) {
                    result.add("w:" + word);
                }
                word.setLength(0);
            }
        }
        if (word.length() >= 2) {
            result.add("w:" + word);
        }
        // 汉字 bigram
        StringBuilder cjk = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                cjk.append(c);
            } else {
                flushCjk(cjk, result);
            }
        }
        flushCjk(cjk, result);
        return result;
    }

    private static void flushCjk(StringBuilder buf, Set<String> out) {
        if (buf.length() == 1) {
            out.add("c:" + buf);
        }
        for (int i = 0; i + 1 < buf.length(); i++) {
            out.add("c:" + buf.substring(i, i + 2));
        }
        buf.setLength(0);
    }
}
