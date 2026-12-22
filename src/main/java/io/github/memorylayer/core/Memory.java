package io.github.memorylayer.core;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 一条记忆。
 *
 * <p>采用可变类而非 record，原因有三：
 * <ul>
 *   <li>{@code accessCount} 与 {@code lastAccessedAt} 在每次召回时都要更新</li>
 *   <li>{@code status} 会在仲裁时被改写（ACTIVE → SUPERSEDED）</li>
 *   <li>记忆之间存在演化链引用（谁取代了谁），需要双向维护</li>
 * </ul>
 *
 * <p>演化链是这个项目区别于普通记忆库的关键设计：一条记忆被取代时，
 * 旧记忆不会被删除，而是标记为 {@link MemoryStatus#SUPERSEDED} 并记录
 * {@link #supersededBy}，新记忆记录 {@link #supersedes}。
 * 这样「这个值是什么时候变的、之前是什么」可以被完整回放。
 */
public final class Memory {

    private final String id;
    private final String content;
    private final MemoryType type;
    private final double importance;
    private final long createdAt;
    private final Set<String> tags;
    private final Provenance provenance;

    private long lastAccessedAt;
    private int accessCount;
    private MemoryStatus status;
    private String supersededBy;
    private String supersedes;
    private String mergedInto;
    private boolean conflicted;

    public Memory(String id, String content, MemoryType type, double importance,
                  long createdAt, Set<String> tags, Provenance provenance) {
        this.id = id;
        this.content = content;
        this.type = type;
        this.importance = Math.max(0.0, Math.min(1.0, importance));
        this.createdAt = createdAt;
        this.lastAccessedAt = createdAt;
        this.tags = Collections.unmodifiableSet(new LinkedHashSet<>(tags == null ? Set.of() : tags));
        this.provenance = provenance == null ? Provenance.unknown() : provenance;
        this.status = MemoryStatus.ACTIVE;
    }

    public String id() {
        return id;
    }

    public String content() {
        return content;
    }

    public MemoryType type() {
        return type;
    }

    public double importance() {
        return importance;
    }

    public long createdAt() {
        return createdAt;
    }

    public long lastAccessedAt() {
        return lastAccessedAt;
    }

    public int accessCount() {
        return accessCount;
    }

    public MemoryStatus status() {
        return status;
    }

    public Set<String> tags() {
        return tags;
    }

    public Provenance provenance() {
        return provenance;
    }

    /** 被哪条记忆取代（若已失效）。 */
    public String supersededBy() {
        return supersededBy;
    }

    /** 取代了哪条记忆（若存在）。 */
    public String supersedes() {
        return supersedes;
    }

    /** 被合并进哪条记忆（若存在）。 */
    public String mergedInto() {
        return mergedInto;
    }

    /** 是否处于已检测到但未自动裁决的冲突状态。 */
    public boolean conflicted() {
        return conflicted;
    }

    /** 记录一次访问。 */
    public void touch(long at) {
        this.lastAccessedAt = at;
        this.accessCount++;
    }

    /** 标记为被 other 取代。 */
    public void markSupersededBy(String otherId) {
        this.status = MemoryStatus.SUPERSEDED;
        this.supersededBy = otherId;
    }

    /** 标记为取代了 other。 */
    public void markSupersedes(String otherId) {
        this.supersedes = otherId;
    }

    /** 标记为已合并进 other。 */
    public void markMergedInto(String otherId) {
        this.status = MemoryStatus.MERGED;
        this.mergedInto = otherId;
    }

    /** 标记为废弃。 */
    public void markDeprecated() {
        this.status = MemoryStatus.DEPRECATED;
    }

    /** 标记冲突状态。 */
    public void markConflicted(boolean value) {
        this.conflicted = value;
    }

    /** 记忆年龄（天）。 */
    public double ageDays(long now) {
        return Math.max(0, now - createdAt) / 86_400_000.0;
    }

    @Override
    public String toString() {
        return "Memory{" + id + ", " + type + ", " + status + ", " + content + "}";
    }
}
