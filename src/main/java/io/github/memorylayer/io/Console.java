package io.github.memorylayer.io;

/**
 * 终端文本宽度工具。
 *
 * <p>Java 的 {@code String.format("%-30s", s)} 按<b>字符数</b>补空格，
 * 而中文、日文、韩文的全角字符在等宽终端里占 <b>2 列</b>。
 * 这意味着含中文的列宽对齐在真实终端里一定是错位的。
 *
 * <p>本工具按<b>显示宽度</b>而非字符数计算与补齐，让中英混排的表格能真正对齐。
 */
public final class Console {

    private Console() {
    }

    /** 计算字符串在等宽终端里占用的列数。 */
    public static int displayWidth(String text) {
        if (text == null) {
            return 0;
        }
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            width += isWideChar(text.charAt(i)) ? 2 : 1;
        }
        return width;
    }

    /** 判断是否为双宽字符。 */
    public static boolean isWideChar(char c) {
        return (c >= 0x1100 && c <= 0x115F)
                || (c >= 0x2E80 && c <= 0x303E)
                || (c >= 0x3041 && c <= 0x33FF)
                || (c >= 0x3400 && c <= 0x4DBF)
                || (c >= 0x4E00 && c <= 0x9FFF)
                || (c >= 0xA000 && c <= 0xA4CF)
                || (c >= 0xAC00 && c <= 0xD7A3)
                || (c >= 0xF900 && c <= 0xFAFF)
                || (c >= 0xFE10 && c <= 0xFE19)
                || (c >= 0xFE30 && c <= 0xFE6F)
                || (c >= 0xFF00 && c <= 0xFF60)
                || (c >= 0xFFE0 && c <= 0xFFE6)
                || (c >= 0x20000 && c <= 0x3FFFD);
    }

    /** 按显示宽度右侧补空格。 */
    public static String padRight(String text, int width) {
        if (text == null) {
            text = "";
        }
        int pad = width - displayWidth(text);
        return pad > 0 ? text + " ".repeat(pad) : text;
    }

    /** 按显示宽度截断，超出部分用省略号收尾。 */
    public static String truncate(String text, int maxWidth) {
        if (text == null) {
            return "";
        }
        if (displayWidth(text) <= maxWidth) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            int cw = isWideChar(c) ? 2 : 1;
            if (width + cw > maxWidth - 1) {
                break;
            }
            sb.append(c);
            width += cw;
        }
        return sb + "…";
    }

    /** 按显示宽度截断并右侧补齐到固定列宽。 */
    public static String cell(String text, int width) {
        return padRight(truncate(text, width), width);
    }
}
