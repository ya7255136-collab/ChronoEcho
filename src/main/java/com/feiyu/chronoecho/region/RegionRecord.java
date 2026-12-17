package com.feiyu.chronoecho.region;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RegionRecord {
    private final long id;
    private final ResourceLocation dimension;
    private BlockPos core;
    private RegionBounds bounds;
    private final long createdAt;
    private RegionState state;
    /** 阶段 79：这次记录的投影的名字（点“停止”时命名；空=未命名）。 */
    private String name = "";
    private int filterMask = com.feiyu.chronoecho.event.EventCategory.ALL;
    private final List<CoverageInterval> coverage = new ArrayList<>();
    /** 阶段 62：按区块的覆盖区间（键 = chunkKey(cx,cz)）；与区域级 coverage 并行记录。 */
    private final Map<Long, List<CoverageInterval>> chunkCoverage = new LinkedHashMap<>();
    private final List<long[]> locks = new ArrayList<>();
    private final List<Bookmark> bookmarks = new ArrayList<>();

    public RegionRecord(long id, ResourceLocation dimension, BlockPos core, RegionBounds bounds,
                        long createdAt, RegionState state) {
        this.id = id;
        this.dimension = dimension;
        this.core = core;
        this.bounds = bounds;
        this.createdAt = createdAt;
        this.state = state;
    }

    public long id() { return id; }
    public ResourceLocation dimension() { return dimension; }
    public BlockPos core() { return core; }

    /** 阶段 76：选择记录范围时允许移动区域中心。 */
    public void setCore(BlockPos core) { this.core = core; }
    public RegionBounds bounds() { return bounds; }
    public void setBounds(RegionBounds bounds) { this.bounds = bounds; }
    public long createdAt() { return createdAt; }
    public RegionState state() { return state; }
    public String name() { return name == null ? "" : name; }
    /** 阶段 91：最后一次“录到数据”的游戏时间（记录中=最近 tick；停录/暂停后=停下的时刻），投影一轮播到这里为止。 */
    private long lastRecordedAt;
    public long lastRecordedAt() { return lastRecordedAt; }
    public void setLastRecordedAt(long t) { this.lastRecordedAt = t; }
    public void setName(String name) { this.name = name == null ? "" : name; }
    public void setState(RegionState state) { this.state = state; }
    public int filterMask() { return filterMask; }
    public void setFilterMask(int filterMask) { this.filterMask = filterMask; }
    public List<CoverageInterval> coverage() { return coverage; }
    public Map<Long, List<CoverageInterval>> chunkCoverage() { return chunkCoverage; }
    public List<long[]> locks() { return locks; }
    public List<Bookmark> bookmarks() { return bookmarks; }

    /** 已确认被持续观察的时间区间；区间之外即为覆盖缺口。 */
    public record CoverageInterval(long start, long end, String reason) {
    }

    public static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }

    public static int chunkKeyX(long key) {
        return (int) (key >> 32);
    }

    public static int chunkKeyZ(long key) {
        return (int) key;
    }

    public record Bookmark(long gameTime, String name, String description, UUID creator, long createdTick) {
    }
}
