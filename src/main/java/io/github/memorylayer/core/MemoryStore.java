package io.github.memorylayer.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 记忆存储：内存实现。
 *
 * <p>接口刻意做得很窄（增删改查），这样可以轻易替换成文件存储、数据库存储
 * 或向量库后端，而上层的衰减打分、冲突检测、仲裁逻辑完全不受影响。
 */
public interface MemoryStore {

    /** 存入一条记忆。 */
    void put(Memory memory);

    /** 按 id 取出。 */
    Optional<Memory> get(String id);

    /** 全部记忆。 */
    Collection<Memory> all();

    /** 全部生效中的记忆。 */
    default List<Memory> active() {
        return all().stream().filter(m -> m.status().isRecallable()).toList();
    }

    /** 移除。 */
    void remove(String id);

    /** 记忆总数。 */
    default int size() {
        return all().size();
    }

    /** 内存实现。 */
    final class InMemory implements MemoryStore {

        private final Map<String, Memory> memories = new LinkedHashMap<>();
        private final AtomicLong sequence = new AtomicLong();

        @Override
        public void put(Memory memory) {
            memories.put(memory.id(), memory);
        }

        @Override
        public Optional<Memory> get(String id) {
            return Optional.ofNullable(memories.get(id));
        }

        @Override
        public Collection<Memory> all() {
            return new ArrayList<>(memories.values());
        }

        @Override
        public void remove(String id) {
            memories.remove(id);
        }

        /** 生成下一个自增 id。 */
        public String nextId(String prefix) {
            return prefix + "-" + String.format("%04d", sequence.incrementAndGet());
        }

        /** 当前序号。 */
        public long sequence() {
            return sequence.get();
        }

        /** 恢复序号（用于从持久化存储加载后继续自增）。 */
        public void setSequence(long value) {
            sequence.set(value);
        }
    }
}
