package io.github.memorylayer.render;

import io.github.memorylayer.core.Conflict;
import io.github.memorylayer.eval.MemoryEvaluator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * HTML 报告生成器：把评测结果渲染成一份可分享的静态页面。
 *
 * <p>产出的 HTML 完全自包含（内联 CSS，无外部资源、无 JavaScript），
 * 可直接作为 GitHub Pages 站点发布，也可离线打开。
 */
public final class HtmlReport {

    private HtmlReport() {
    }

    /**
     * 生成报告。
     *
     * @param title     标题
     * @param results   三场景评测结果
     * @param conflicts 检出的冲突明细
     * @param meta      配置信息
     */
    public static String render(String title,
                                List<MemoryEvaluator.ScenarioResult> results,
                                List<Conflict> conflicts,
                                List<String> meta) {
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n");
        sb.append("<meta charset=\"UTF-8\">\n");
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n");
        sb.append("<title>").append(escape(title)).append("</title>\n");
        sb.append("<style>\n").append(css()).append("</style>\n");
        sb.append("</head>\n<body>\n");

        sb.append("<header class=\"hero\">\n");
        sb.append("  <div class=\"badge\">MemoryLayer</div>\n");
        sb.append("  <h1>").append(escape(title)).append("</h1>\n");
        sb.append("  <p class=\"subtitle\">带遗忘机制与冲突消解的 Agent 记忆层</p>\n");
        sb.append("</header>\n");

        sb.append("<main>\n");

        if (!meta.isEmpty()) {
            sb.append("<section class=\"card\">\n  <h2>评测配置</h2>\n  <div class=\"meta-grid\">\n");
            for (String item : meta) {
                sb.append("    <div class=\"meta-item\">").append(escape(item)).append("</div>\n");
            }
            sb.append("  </div>\n</section>\n");
        }

        // 三场景对比
        sb.append("<section class=\"card\">\n  <h2>三场景对照评测</h2>\n");
        sb.append("  <table>\n    <thead>\n      <tr>");
        sb.append("<th>场景</th><th>陈旧回答率</th><th>准确率</th><th>Top1 准确率</th>");
        sb.append("<th>冲突检出率</th><th>裁决准确率</th></tr>\n    </thead>\n    <tbody>\n");
        double bestStale = results.stream()
                .mapToDouble(MemoryEvaluator.ScenarioResult::staleAnswerRate).min().orElse(1);
        for (MemoryEvaluator.ScenarioResult r : results) {
            sb.append("      <tr>");
            sb.append("<td class=\"label\">").append(escape(r.label())).append("</td>");
            sb.append(cell(r.staleAnswerRate(), bestStale, true));
            sb.append(cell(r.accurateRate(), 1 - bestStale, true));
            sb.append(cell(r.top1Accuracy(), 1, true));
            sb.append("<td class=\"num\">")
                    .append(r.plantedConflicts() == 0 ? "—" : pct(r.conflictDetectionRate()))
                    .append("</td>");
            sb.append("<td class=\"num\">")
                    .append(r.arbitratedConflicts() == 0 ? "—" : pct(r.arbitrationAccuracy()))
                    .append("</td>");
            sb.append("</tr>\n");
        }
        sb.append("    </tbody>\n  </table>\n");
        sb.append("  <p class=\"note\">「陈旧回答率」比例越高，说明 Agent 越容易说出过期的信息；"
                + "「冲突检出率」是植入矛盾中被检出的比例；「裁决准确率」是自动裁决中保住正确一方的比例。</p>\n");
        sb.append("</section>\n");

        // 场景说明
        sb.append("<section class=\"card\">\n  <h2>场景说明</h2>\n  <ul class=\"scenarios\">\n");
        for (MemoryEvaluator.ScenarioResult r : results) {
            sb.append("    <li><strong>").append(escape(r.label())).append("</strong> —— ")
                    .append(escape(r.description())).append("</li>\n");
        }
        sb.append("  </ul>\n</section>\n");

        // 分类别
        MemoryEvaluator.ScenarioResult best = results.get(results.size() - 1);
        if (!best.staleByCategory().isEmpty()) {
            sb.append("<section class=\"card\">\n  <h2>分类别陈旧回答率（完整系统）</h2>\n");
            sb.append("  <table>\n    <thead>\n      <tr><th>类别</th><th>陈旧回答率</th><th>示意</th></tr>\n    </thead>\n    <tbody>\n");
            for (Map.Entry<String, Double> entry : best.staleByCategory().entrySet()) {
                int bars = (int) Math.round(entry.getValue() * 20);
                sb.append("      <tr><td class=\"label\">").append(escape(entry.getKey())).append("</td>");
                sb.append("<td class=\"num\">").append(pct(entry.getValue())).append("</td>");
                sb.append("<td class=\"bar\">").append("█".repeat(Math.max(0, bars))).append("</td></tr>\n");
            }
            sb.append("    </tbody>\n  </table>\n</section>\n");
        }

        // 冲突明细
        sb.append("<section class=\"card\">\n  <h2>检出的冲突</h2>\n");
        sb.append("  <p class=\"note\">共 ").append(conflicts.size()).append(" 处。</p>\n");
        sb.append("  <ul class=\"conflicts\">\n");
        for (Conflict conflict : conflicts) {
            sb.append("    <li><span class=\"tag\">").append(escape(conflict.type().name()))
                    .append("</span>").append(escape(conflict.describe())).append("</li>\n");
        }
        sb.append("  </ul>\n</section>\n");

        sb.append("</main>\n");
        sb.append("<footer>\n  <p>由 <strong>MemoryLayer</strong> 生成 · 纯 Java 零依赖实现</p>\n</footer>\n");
        sb.append("</body>\n</html>\n");
        return sb.toString();
    }

    /** 写入文件。 */
    public static void write(Path path, String html) throws IOException {
        Path parent = path.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(path, html, StandardCharsets.UTF_8);
    }

    private static String cell(double value, double best, boolean highlightBest) {
        String cls = highlightBest && value >= best - 1e-9 ? "num good" : "num";
        return "<td class=\"" + cls + "\">" + String.format("%.3f", value) + "</td>";
    }

    private static String pct(double value) {
        return String.format("%.1f%%", value * 100);
    }

    private static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    private static String css() {
        return """
                :root {
                  --bg: #0d1117;
                  --surface: #161b22;
                  --border: #30363d;
                  --text: #e6edf3;
                  --muted: #8b949e;
                  --accent: #58a6ff;
                  --good: #3fb950;
                  --warn: #d29922;
                }
                * { box-sizing: border-box; }
                body {
                  margin: 0; background: var(--bg); color: var(--text);
                  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC",
                               "Hiragino Sans GB", "Microsoft YaHei", sans-serif;
                  line-height: 1.65;
                }
                .hero {
                  padding: 48px 32px 36px; border-bottom: 1px solid var(--border);
                  background: linear-gradient(180deg, #161b22 0%, #0d1117 100%);
                }
                .badge {
                  display: inline-block; padding: 3px 12px; border: 1px solid var(--border);
                  border-radius: 999px; font-size: 13px; color: var(--accent); margin-bottom: 14px;
                }
                .hero h1 { margin: 0 0 8px; font-size: 30px; letter-spacing: .2px; }
                .subtitle { margin: 0; color: var(--muted); font-size: 15px; }
                main { max-width: 1080px; margin: 0 auto; padding: 28px 32px 56px; }
                .card {
                  background: var(--surface); border: 1px solid var(--border);
                  border-radius: 10px; padding: 22px 24px; margin-bottom: 22px;
                }
                .card h2 { margin: 0 0 16px; font-size: 18px; }
                .meta-grid { display: flex; flex-wrap: wrap; gap: 10px; }
                .meta-item {
                  background: #0d1117; border: 1px solid var(--border); border-radius: 6px;
                  padding: 6px 12px; font-size: 13px; color: var(--muted);
                }
                table { width: 100%; border-collapse: collapse; font-size: 14px; }
                th, td { padding: 10px 12px; text-align: right; border-bottom: 1px solid var(--border); }
                th { color: var(--muted); font-weight: 600; font-size: 13px; text-align: right; }
                th:first-child, td:first-child { text-align: left; }
                tbody tr:last-child td { border-bottom: none; }
                td.num { font-variant-numeric: tabular-nums;
                         font-family: ui-monospace, "SF Mono", Menlo, Consolas, monospace; }
                td.good { color: var(--good); font-weight: 600; }
                td.label { font-weight: 600; }
                td.bar { color: var(--warn); font-family: ui-monospace, monospace; }
                .note { margin: 14px 0 0; font-size: 13px; color: var(--muted); }
                .scenarios, .conflicts { margin: 0; padding-left: 22px; }
                .scenarios li, .conflicts li { margin-bottom: 10px; }
                .tag {
                  display: inline-block; margin-right: 8px; padding: 1px 8px; border-radius: 4px;
                  background: #0d1117; border: 1px solid var(--border);
                  color: var(--warn); font-size: 11px; font-family: ui-monospace, monospace;
                }
                footer { border-top: 1px solid var(--border); padding: 22px 32px;
                         text-align: center; color: var(--muted); font-size: 13px; }
                footer strong { color: var(--accent); }
                @media (max-width: 720px) {
                  main { padding: 20px 16px 40px; }
                  .hero { padding: 34px 18px 26px; }
                  .hero h1 { font-size: 23px; }
                  table { font-size: 12px; }
                  th, td { padding: 8px 6px; }
                }
                """;
    }
}
