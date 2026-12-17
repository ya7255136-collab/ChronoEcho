package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionBounds;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 记录覆盖区间：
 * - 区域级（原有）：区域处于 RECORDING 且其覆盖的所有区块已加载时视为“被持续观察”，否则记缺口；
 * - 按区块（阶段 62）：RECORDING 期间每个区块独立记录“已加载区间”，区块卸载/暂停时单独闭合区间，
 *   持久化到 RegionSavedData（ChunkCoverage），`chronoecho coverage <id>` 可查。
 *   注意：回放查询与客户端缺口提示目前仍按区域级 coverage 判断（事件级按区块过滤未做）。
 */
public final class CoverageTracker {
    /** 阶段 69：区块瞬时加载抖动（加载/卸载过渡）的容忍 tick 数，避免 1-tick 的假缺口区间。 */
    private static final int UNLOAD_DEBOUNCE_TICKS = 10;
    private final ServerState state;
    private final Map<Long, Long> openStart = new HashMap<>();
    /** 阶段 62：regionId -> (chunkKey -> 该区块当前已加载区间起点)。 */
    private final Map<Long, Map<Long, Long>> chunkOpenStart = new HashMap<>();
    private final Map<Long, Integer> regionUnloadedStreak = new HashMap<>();
    private final Map<Long, Map<Long, Integer>> chunkUnloadedStreak = new HashMap<>();

    public CoverageTracker(ServerState state) {
        this.state = state;
    }

    public void tick() {
        long now = state.gameTime();
        for (RegionRecord region : state.regions().all()) {
            ServerLevel level = state.server().getLevel(
                    ResourceKey.create(Registries.DIMENSION, region.dimension()));
            boolean recording = region.state() == RegionState.RECORDING;
            if (recording) {
                region.setLastRecordedAt(now);
                if (now % 20L == 0L) {
                    state.regions().setDirty();
                }
            }
            boolean covered = level != null && recording && allChunksLoaded(level, region.bounds());
            Long open = openStart.get(region.id());
            if (covered && open == null) {
                regionUnloadedStreak.remove(region.id());
                openStart.put(region.id(), now);
                List<RegionRecord.CoverageInterval> coverage = region.coverage();
                if (!coverage.isEmpty()) {
                    long previousEnd = coverage.get(coverage.size() - 1).end();
                    if (previousEnd < now) {
                        state.emit(level.dimension(), now, EventType.COVERAGE_GAP,
                                region.core().getX(), region.core().getY(), region.core().getZ(),
                                EventPayloads.coverageGap(previousEnd));
                    }
                }
            } else if (covered) {
                regionUnloadedStreak.remove(region.id());
            } else if (open != null) {
                if (level != null && recording) {
                    // 仅“区块未全部加载”：等连续 UNLOAD_DEBOUNCE_TICKS 才闭合，滤掉瞬时抖动。
                    int miss = regionUnloadedStreak.merge(region.id(), 1, Integer::sum);
                    if (miss >= UNLOAD_DEBOUNCE_TICKS) {
                        regionUnloadedStreak.remove(region.id());
                        openStart.remove(region.id());
                        region.coverage().add(new RegionRecord.CoverageInterval(open, now, "UNLOADED_CHUNKS"));
                        state.regions().setDirty();
                    }
                } else {
                    regionUnloadedStreak.remove(region.id());
                    openStart.remove(region.id());
                    String reason = level == null || !recording
                            ? region.state().name()
                            : "UNLOADED_CHUNKS";
                    region.coverage().add(new RegionRecord.CoverageInterval(open, now, reason));
                    state.regions().setDirty();
                }
            }
            tickChunks(region, level, recording, now);
        }
    }

    private void tickChunks(RegionRecord region, ServerLevel level, boolean recording, long now) {
        Map<Long, Long> chunkStarts = chunkOpenStart.computeIfAbsent(region.id(), id -> new HashMap<>());
        Map<Long, Integer> streaks = chunkUnloadedStreak.computeIfAbsent(region.id(), id -> new HashMap<>());
        if (level == null || !recording) {
            if (!chunkStarts.isEmpty()) {
                streaks.clear();
                String reason = region.state().name();
                closeAllChunks(region, chunkStarts, now, reason);
            }
            return;
        }
        RegionBounds bounds = region.bounds();
        for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
            for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                long key = RegionRecord.chunkKey(cx, cz);
                boolean loaded = level.getChunkSource().getChunkNow(cx, cz) != null;
                if (loaded) {
                    streaks.remove(key);
                    chunkStarts.putIfAbsent(key, now);
                } else {
                    Long start = chunkStarts.get(key);
                    if (start == null) {
                        continue;
                    }
                    int miss = streaks.merge(key, 1, Integer::sum);
                    if (miss >= UNLOAD_DEBOUNCE_TICKS) {
                        chunkStarts.remove(key);
                        streaks.remove(key);
                        region.chunkCoverage().computeIfAbsent(key, k -> new ArrayList<>())
                                .add(new RegionRecord.CoverageInterval(start, now, "UNLOADED_CHUNKS"));
                        state.regions().setDirty();
                    }
                }
            }
        }
    }

    private void closeAllChunks(RegionRecord region, Map<Long, Long> chunkStarts, long now, String reason) {
        for (Map.Entry<Long, Long> entry : chunkStarts.entrySet()) {
            region.chunkCoverage().computeIfAbsent(entry.getKey(), k -> new ArrayList<>())
                    .add(new RegionRecord.CoverageInterval(entry.getValue(), now, reason));
        }
        chunkStarts.clear();
        state.regions().setDirty();
    }

    public void onServerStopping() {
        long now = state.gameTime();
        boolean changed = false;
        for (Map.Entry<Long, Long> entry : openStart.entrySet()) {
            RegionRecord region = state.regions().find(entry.getKey());
            if (region != null) {
                region.coverage().add(new RegionRecord.CoverageInterval(entry.getValue(), now, "SERVER_OFFLINE"));
                changed = true;
            }
        }
        openStart.clear();
        for (Map.Entry<Long, Map<Long, Long>> entry : chunkOpenStart.entrySet()) {
            RegionRecord region = state.regions().find(entry.getKey());
            if (region == null || entry.getValue().isEmpty()) {
                continue;
            }
            for (Map.Entry<Long, Long> chunk : entry.getValue().entrySet()) {
                region.chunkCoverage().computeIfAbsent(chunk.getKey(), k -> new ArrayList<>())
                        .add(new RegionRecord.CoverageInterval(chunk.getValue(), now, "SERVER_OFFLINE"));
                changed = true;
            }
        }
        chunkOpenStart.clear();
        if (changed) {
            state.regions().setDirty();
        }
    }

    /** 当前正在覆盖中的区域级区间起点；null 表示此刻未在覆盖。 */
    public Long openStart(long regionId) {
        return openStart.get(regionId);
    }

    /** 阶段 62：当前处于已加载覆盖中的区块数量（按区块记录的“进行中”区间）。 */
    public int openChunkCount(long regionId) {
        Map<Long, Long> starts = chunkOpenStart.get(regionId);
        return starts == null ? 0 : starts.size();
    }

    /** 阶段 69：当前处于“已加载覆盖中”的区块起点（chunkKey → start），供历史窗口下发按区块覆盖。 */
    public Map<Long, Long> chunkOpenStarts(long regionId) {
        Map<Long, Long> starts = chunkOpenStart.get(regionId);
        return starts == null ? java.util.Collections.emptyMap() : new HashMap<>(starts);
    }

    public static boolean allChunksLoaded(ServerLevel level, RegionBounds bounds) {
        for (int cx = bounds.minX() >> 4; cx <= bounds.maxX() >> 4; cx++) {
            for (int cz = bounds.minZ() >> 4; cz <= bounds.maxZ() >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) {
                    return false;
                }
            }
        }
        return true;
    }
}
