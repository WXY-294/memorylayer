package io.github.memorylayer.core;

/**
 * 溯源信息：记录一条记忆是从哪里、什么时间、什么位置提取出来的。
 *
 * <p>这是记忆系统区别于「把文本丢进向量库」的关键一环。没有溯源，
 * 用户看到一条记忆说「你的数据库端口是 3306」时无法判断它是否可信。
 * 有了溯源，可以直接回看原文，甚至回看当时的文档版本。
 *
 * @param sourceId     来源标识（文档 id、文件名、会话 id 等）
 * @param sourceTitle  来源标题
 * @param charStart    在来源文本中的起始偏移
 * @param charEnd      在来源文本中的结束偏移
 * @param writer       写入者（哪个 Agent / 哪条流水线）
 * @param extractedAt  提取时间（epoch millis）
 */
public record Provenance(
        String sourceId,
        String sourceTitle,
        int charStart,
        int charEnd,
        String writer,
        long extractedAt) {

    /** 无溯源信息的占位实例。 */
    public static Provenance unknown() {
        return new Provenance("unknown", "unknown", -1, -1, "unknown", 0L);
    }

    /** 溯源是否完整。 */
    public boolean isComplete() {
        return sourceId != null && !sourceId.isBlank() && charStart >= 0;
    }

    /** 简短描述，用于报告展示。 */
    public String describe() {
        if (!isComplete()) {
            return "来源未知";
        }
        String span = charEnd > charStart
                ? "[" + charStart + "," + charEnd + ")"
                : "";
        return sourceTitle + " " + span;
    }
}
