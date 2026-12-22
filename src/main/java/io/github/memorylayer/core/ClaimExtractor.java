package io.github.memorylayer.core;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 断言抽取器：从一段自然语言里抽出「主体 → 值」的结构化断言。
 *
 * <p><b>为什么需要它</b>：判断两条记忆是否矛盾，靠字符串相似度是不够的 ——
 * 「端口是 8080」和「端口是 9090」字面相似度很高，但不是矛盾；
 * 「端口是 8080」和「服务已改用 8080」相似度一般，却说的是同一件事。
 * 必须先把自然语言压成「主体 + 值」的结构，才能做可靠的互斥判断。
 *
 * <p><b>抽取策略</b>：
 * <ol>
 *   <li>按标点切成子句</li>
 *   <li>每个子句里找值：数字 / 版本号 / 日期 / 显式引号内容 / 英文枚举词</li>
 *   <li>主体 = 值之前最近的若干实词（去掉常见虚词与连接词）</li>
 *   <li>检测否定标记（「不」「不再」「没有」「取消」「not」「no」）</li>
 * </ol>
 *
 * <p>这是规则驱动而非模型驱动的方法：可解释、可测试、可离线运行，
 * 代价是对句式变化敏感。规则命中的部分足以覆盖「配置项变更」这一核心场景，
 * 未能解析的子句会被安全地忽略，而不是误判为矛盾。
 */
public final class ClaimExtractor {

    /** 中文否定标记。 */
    private static final List<String> NEGATION_MARKERS = List.of(
            "不再", "不是", "没有", "取消", "废弃", "停用", "禁用", "移除", "不再使用", "已放弃");

    /** 英文否定标记。 */
    private static final List<String> EN_NEGATION_MARKERS = List.of(
            "no longer", "not ", "never", "disabled", "removed", "deprecated");

    /** 子句切分符。 */
    private static final Pattern CLAUSE_SPLIT = Pattern.compile("[，,。；;！!？?\\n]+");

    /** 数字（含小数）。 */
    private static final Pattern NUMBER = Pattern.compile("(?<![\\w.])(\\d+(?:\\.\\d+)?)(?![\\w.])");

    /** 版本号，如 1.2.3 / v2.0 / 8.0.1。 */
    private static final Pattern VERSION = Pattern.compile(
            "(?<![\\w])([vV]?\\d+(?:\\.\\d+){1,3})(?![\\w])");

    /** 日期，如 2026-01-15 / 2026/01/15。 */
    private static final Pattern DATE = Pattern.compile(
            "(?<![\\w])(\\d{4}[-/]\\d{1,2}[-/]\\d{1,2})(?![\\w])");

    /** 显式引号或反引号内容。 */
    private static final Pattern QUOTED = Pattern.compile("[`\"“”']([^`\"“”']{1,40})[`\"“”']");

    /** 主体与值之间的连接词。 */
    private static final Pattern CONNECTORS = Pattern.compile(
            "(?:是|为|用|使用|采用|改成|改为|换成|切换到|切换为|调整为|设为|置为|等于|在|位于|指向|"
            + "is|are|was|were|uses|use|to|=|:)");

    /** 主体词尾停用字，这些字不参与主体键构成。 */
    private static final Set<String> SUBJECT_STOP = Set.of(
            "的", "了", "着", "过", "在", "是", "为", "用", "和", "与", "或",
            "the", "a", "an", "of", "to", "for", "and", "or", "is", "are");

    /** 抽取结果。 */
    public record Extraction(List<Claim> claims, List<String> subjectCandidates) {
    }

    /**
     * 从一段文本中抽取断言。
     */
    public Extraction extract(String text) {
        List<Claim> claims = new ArrayList<>();
        Set<String> subjects = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return new Extraction(claims, List.of());
        }

        for (String clause : CLAUSE_SPLIT.split(text)) {
            String trimmed = clause.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            Claim claim = extractFromClause(trimmed);
            if (claim != null) {
                claims.add(claim);
                subjects.add(claim.subject());
            }
        }
        return new Extraction(claims, List.copyOf(subjects));
    }

    /** 从单个子句抽取断言。 */
    private Claim extractFromClause(String clause) {
        boolean negated = isNegated(clause);

        // 优先按「主体连接词值」的结构抽取
        Matcher connector = CONNECTORS.matcher(clause);
        int bestSplit = -1;
        int bestLength = 0;
        while (connector.find()) {
            if (connector.end() > bestSplit && connector.end() - connector.start() > bestLength) {
                bestSplit = connector.start();
                bestLength = connector.end() - connector.start();
            }
        }

        String subjectPart = bestSplit >= 0 ? clause.substring(0, bestSplit) : "";
        String valuePart = bestSplit >= 0 ? clause.substring(bestSplit + bestLength) : clause;

        String subject = normalizeSubject(subjectPart);
        if (subject.isEmpty()) {
            return null;
        }

        String value = extractValue(valuePart);
        if (value == null) {
            return null;
        }

        return new Claim(subject, valuePart.trim(), value, kindOf(valuePart, value),
                negated, clause.trim());
    }

    /** 判断子句是否为否定陈述。 */
    private boolean isNegated(String clause) {
        String lower = clause.toLowerCase(Locale.ROOT);
        for (String marker : NEGATION_MARKERS) {
            if (clause.contains(marker)) {
                return true;
            }
        }
        for (String marker : EN_NEGATION_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 从值部分抽取可比较的值。
     *
     * <p>抽取顺序：日期 → 版本 → 数字 → 引号内容 → 兜底术语。
     * 日期和版本必须排在数字前面，否则「2026-01-15」会被拆成「2026」。
     *
     * <p>兜底术语处理「值是一个词」的情况，如「部署方式是 Docker Compose」。
     * 这类值没有数字特征，只能取连接词之后的尾部词组。
     */
    private String extractValue(String valuePart) {
        Matcher date = DATE.matcher(valuePart);
        if (date.find()) {
            return date.group(1);
        }
        Matcher version = VERSION.matcher(valuePart);
        if (version.find()) {
            return version.group(1).toLowerCase(Locale.ROOT);
        }
        Matcher quoted = QUOTED.matcher(valuePart);
        if (quoted.find()) {
            return quoted.group(1).trim().toLowerCase(Locale.ROOT);
        }
        Matcher number = NUMBER.matcher(valuePart);
        if (number.find()) {
            return number.group(1);
        }
        String term = extractTrailingTerm(valuePart);
        return term;
    }

    /**
     * 兜底抽取术语值：取尾部连续的字母/数字词组。
     *
     * <p>限制在 2~32 个字符之间，且不能是常见虚词，否则会把
     * 「数据库是生产环境用的」这种句尾虚词误当成值。
     */
    private String extractTrailingTerm(String valuePart) {
        String trimmed = valuePart.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        Matcher m = Pattern.compile("([A-Za-z][A-Za-z0-9 ._\\-]{1,31})$").matcher(trimmed);
        if (!m.find()) {
            return null;
        }
        String term = m.group(1).trim().toLowerCase(Locale.ROOT);
        if (term.length() < 2 || SUBJECT_STOP.contains(term)) {
            return null;
        }
        // 去掉尾部多余空格
        while (term.endsWith(" ") || term.endsWith("-") || term.endsWith("_")) {
            term = term.substring(0, term.length() - 1);
        }
        return term.isEmpty() ? null : term;
    }

    /** 判定值的类型。 */
    private Claim.ValueKind kindOf(String rawValue, String value) {
        if (DATE.matcher(rawValue).find()) {
            return Claim.ValueKind.DATE;
        }
        if (VERSION.matcher(rawValue).find()) {
            return Claim.ValueKind.VERSION;
        }
        if (NUMBER.matcher(rawValue).find()) {
            return Claim.ValueKind.NUMBER;
        }
        if (QUOTED.matcher(rawValue).find()) {
            return Claim.ValueKind.TERM;
        }
        return Claim.ValueKind.UNKNOWN;
    }

    /**
     * 抽取「主题签名」：把文本中所有断言的<b>值</b>去掉后的剩余部分。
     *
     * <p><b>为什么需要它</b>：召回时的相关性计算如果用原文，会出现一个隐蔽的偏差 ——
     * 「部署方式是 "Docker Compose"」比「部署方式是 "Kubernetes"」多出一个词，
     * 于是两段文本的 shingle 集合大小不同，Jaccard 相似度也就不同。
     * 结果是：查询问的是「部署方式是什么」（并不关心具体值），
     * 值短的那条反而更「相关」，陈旧值就赢了。
     *
     * <p>去掉值之后，同一主体的不同取值得到完全相同的主题签名 ——
     * 「谁是最新的」这件事交给衰减打分与仲裁去决定，
     * 相关性只负责回答「这条记忆讲的是不是这个主题」。职责分离后行为可预测。
     */
    public String topicSignature(String text) {
        Extraction extraction = extract(text);
        String result = text == null ? "" : text;
        for (Claim claim : extraction.claims()) {
            String raw = claim.rawValue() == null ? "" : claim.rawValue().trim();
            if (raw.isEmpty()) {
                continue;
            }
            result = result.replace(raw, " ");
        }
        return result;
    }

    /**
     * 归一化主体键。
     *
     * <p>取主体部分末尾的 1~2 个实词作为主体键。之所以取末尾而不是开头，
     * 是因为中文里「我们的生产环境的数据库端口」真正的主体是「端口」；
     * 而取末尾几个词能同时兼容「端口是 8080」和「数据库端口是 8080」。
     *
     * <p>同时剥离尾部的否定/时态标记（不再、已、曾），否则
     * 「数据库端口不再使用 5432」的主体会变成「数据库端口不再」，
     * 与「数据库端口」的断言无法配对，否定冲突就检测不出来。
     */
    private String normalizeSubject(String subjectPart) {
        if (subjectPart == null || subjectPart.isBlank()) {
            return "";
        }
        // 去掉连接词之后的部分
        String cleaned = subjectPart.replaceAll("[，,。；;：:\\s]+", " ");
        String[] tokens = cleaned.split("[\\s]+");
        List<String> kept = new ArrayList<>();
        for (String token : tokens) {
            if (token.isBlank() || SUBJECT_STOP.contains(token.toLowerCase(Locale.ROOT))) {
                continue;
            }
            // 去掉尾部的「的」「了」等虚字
            String t = token.replaceAll("[的了着过]$", "");
            if (!t.isBlank()) {
                kept.add(t.toLowerCase(Locale.ROOT));
            }
        }
        if (kept.isEmpty()) {
            return "";
        }
        // 剥离尾部的否定/时态标记
        String last = kept.get(kept.size() - 1);
        for (String suffix : new String[]{"不再", "不再使用", "已", "曾", "曾经"}) {
            if (last.endsWith(suffix) && last.length() > suffix.length()) {
                last = last.substring(0, last.length() - suffix.length());
                kept.set(kept.size() - 1, last);
                break;
            }
        }
        if (kept.isEmpty() || kept.get(kept.size() - 1).isBlank()) {
            return "";
        }
        // 取末尾 1~2 个词
        int take = Math.min(2, kept.size());
        return String.join("", kept.subList(kept.size() - take, kept.size()));
    }
}
