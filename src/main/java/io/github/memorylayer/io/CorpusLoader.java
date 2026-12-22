package io.github.memorylayer.io;

import io.github.memorylayer.core.MemoryType;
import io.github.memorylayer.core.Provenance;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 时序语料加载器。
 *
 * <p>语料用 TSV 格式（竖线分隔），不引入 JSON 依赖 —— 与本项目「零第三方依赖」
 * 的一贯做法一致。
 */
public final class CorpusLoader {

    /** 一条语料记录。 */
    public record Record(
            String id,
            LocalDate date,
            MemoryType type,
            double importance,
            String content,
            String source) {

        /** 该记录的时间戳。 */
        public long timestamp() {
            return date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        }

        /** 构造溯源信息。 */
        public Provenance provenance() {
            return new Provenance(source, source, -1, -1, "corpus-loader", timestamp());
        }
    }

    private CorpusLoader() {
    }

    /**
     * 加载时序语料。
     *
     * @param file TSV 文件
     */
    public static List<Record> load(Path file) throws IOException {
        List<Record> records = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("\\|", -1);
            if (parts.length < 6) {
                continue;
            }
            records.add(new Record(
                    parts[0].strip(),
                    LocalDate.parse(parts[1].strip()),
                    MemoryType.valueOf(parts[2].strip().toUpperCase()),
                    Double.parseDouble(parts[3].strip()),
                    parts[4].strip(),
                    parts[5].strip()));
        }
        return records;
    }

    /**
     * 加载评测用例。
     *
     * @param file TSV 文件
     */
    public static List<Case> loadCases(Path file) throws IOException {
        List<Case> cases = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("\\|", -1);
            if (parts.length < 6) {
                continue;
            }
            cases.add(new Case(
                    parts[0].strip(),
                    parts[1].strip(),
                    parts[2].strip(),
                    parts[3].strip(),
                    LocalDate.parse(parts[4].strip()).atStartOfDay(ZoneId.systemDefault())
                            .toInstant().toEpochMilli(),
                    parts[5].strip()));
        }
        return cases;
    }

    /** 评测用例。 */
    public record Case(
            String id,
            String query,
            String subject,
            String expectedValue,
            long asOf,
            String category) {
    }
}
