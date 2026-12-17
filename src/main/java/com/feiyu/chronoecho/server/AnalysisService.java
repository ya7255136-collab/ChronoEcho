package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.snapshot.SnapshotData;
import com.feiyu.chronoecho.snapshot.SnapshotStore;
import com.feiyu.chronoecho.storage.EventLogCache;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 建筑变化对照与事件热力图（服务端、只读历史）。
 */
public final class AnalysisService {
    public record DiffResult(int added, int removed, int changed, boolean coverageGapRisk,
                             boolean incomplete, List<String> samples, List<BlockPos> positions) {
    }

    public record HeatCell(int chunkX, int chunkZ, int count) {
    }

    private AnalysisService() {
    }

    public static DiffResult diff(ServerState state, RegionRecord region, long timeA, long timeB) throws IOException {
        long from = Math.min(timeA, timeB);
        long to = Math.max(timeA, timeB);
        Path root = state.server().getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho");
        SnapshotData base = null;
        Path snapDir = root.resolve("regions").resolve("region_" + region.id()).resolve("snapshots");
        if (Files.isDirectory(snapDir)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(snapDir, "snap_*.chs")) {
                for (Path file : stream) {
                    try {
                        SnapshotStore.Summary summary = SnapshotStore.readSummary(file);
                        if (summary.gameTime() <= from && (base == null || summary.gameTime() > base.gameTime)) {
                            base = SnapshotStore.read(file);
                        }
                    } catch (IOException ignored) {
                        // 坏快照跳过
                    }
                }
            }
        }
        if (base == null) {
            return new DiffResult(0, 0, 0, hasGap(region, from, to), true,
                    List.of("该时间点之前没有基线快照：" + from), List.of());
        }
        int[] statesA = reconstruct(base, root, region, timeA);
        int[] statesB = reconstruct(base, root, region, timeB);
        int sizeY = base.maxY - base.minY + 1;
        int sizeZ = base.maxZ - base.minZ + 1;
        int added = 0;
        int removed = 0;
        int changed = 0;
        List<String> samples = new ArrayList<>();
        List<BlockPos> positions = new ArrayList<>();
        for (int i = 0; i < statesA.length; i++) {
            int a = statesA[i];
            int b = statesB[i];
            if (a < 0 || b < 0 || a == b) {
                continue;
            }
            if (a == 0) {
                added++;
            } else if (b == 0) {
                removed++;
            } else {
                changed++;
            }
            if (samples.size() < 20) {
                int yLocal = i % sizeY;
                int rest = i / sizeY;
                int zLocal = rest % sizeZ;
                int xLocal = rest / sizeZ;
                BlockPos pos = new BlockPos(base.minX + xLocal, base.minY + yLocal, base.minZ + zLocal);
                if (positions.size() < 1024) {
                    positions.add(pos);
                }
                samples.add(pos.toShortString() + " " + a + "->" + b);
            } else if (positions.size() < 1024) {
                int yLocal = i % sizeY;
                int rest = i / sizeY;
                int zLocal = rest % sizeZ;
                int xLocal = rest / sizeZ;
                positions.add(new BlockPos(base.minX + xLocal, base.minY + yLocal, base.minZ + zLocal));
            }
        }
        boolean gapRisk = hasGap(region, from, to);
        return new DiffResult(added, removed, changed, gapRisk, !base.complete, samples, positions);
    }

    private static int[] reconstruct(SnapshotData base, Path root, RegionRecord region, long time) throws IOException {
        int[] states = base.states.clone();
        int sizeX = base.maxX - base.minX + 1;
        int sizeY = base.maxY - base.minY + 1;
        int sizeZ = base.maxZ - base.minZ + 1;
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) {
            return states;
        }
        for (ChronoEvent event : EventLogCache.readDimensionRange(root, region.dimension(),
                base.gameTime + 1, time)) {
            if (event.type() != EventType.BLOCK_SET) {
                continue;
            }
            EventPayloads.BlockSet change;
            try {
                change = EventPayloads.decodeBlockSet(event.data());
            } catch (RuntimeException e) {
                continue;
            }
            int lx = event.x() - base.minX;
            int ly = event.y() - base.minY;
            int lz = event.z() - base.minZ;
            if (lx < 0 || lx >= sizeX || ly < 0 || ly >= sizeY || lz < 0 || lz >= sizeZ) {
                continue;
            }
            int index = (lx * sizeZ + lz) * sizeY + ly;
            if (index >= 0 && index < states.length) {
                states[index] = change.newStateId();
            }
        }
        return states;
    }

    private static boolean hasGap(RegionRecord region, long from, long to) {
        if (to <= from) {
            return false;
        }
        List<RegionRecord.CoverageInterval> intervals = new ArrayList<>(region.coverage());
        intervals.sort(Comparator.comparingLong(RegionRecord.CoverageInterval::start));
        long cursor = from;
        for (RegionRecord.CoverageInterval interval : intervals) {
            if (interval.end() < cursor) {
                continue;
            }
            if (interval.start() > cursor) {
                return true;
            }
            cursor = Math.max(cursor, interval.end());
            if (cursor >= to) {
                return false;
            }
        }
        return cursor < to;
    }

    public static List<HeatCell> heatmap(ServerState state, RegionRecord region, long from, long to,
                                         String category) throws IOException {
        Path root = state.server().getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho");
        List<ChronoEvent> events = EventLogCache.readDimensionRange(root, region.dimension(), from, to);
        Map<Long, Integer> cells = new LinkedHashMap<>();
        for (ChronoEvent event : events) {
            if (!region.bounds().contains(event.x(), event.y(), event.z())) {
                continue;
            }
            if (!matchesCategory(event.type(), category)) {
                continue;
            }
            int cx = event.x() >> 4;
            int cz = event.z() >> 4;
            long key = (((long) cx) << 32) | (cz & 0xFFFFFFFFL);
            cells.merge(key, 1, Integer::sum);
        }
        List<HeatCell> result = new ArrayList<>();
        for (Map.Entry<Long, Integer> entry : cells.entrySet()) {
            int cx = (int) (entry.getKey() >> 32);
            int cz = (int) (long) entry.getKey();
            result.add(new HeatCell(cx, cz, entry.getValue()));
        }
        result.sort((a, b) -> Integer.compare(b.count(), a.count()));
        if (result.size() > 20) {
            return new ArrayList<>(result.subList(0, 20));
        }
        return result;
    }

    private static boolean matchesCategory(EventType type, String category) {
        return switch (category) {
            case "combat" -> type == EventType.ENTITY_ATTACK || type == EventType.ENTITY_HURT
                    || type == EventType.ENTITY_DEATH;
            case "explosion" -> type == EventType.EXPLOSION;
            case "blocks" -> type == EventType.BLOCK_SET;
            case "entities" -> type == EventType.ENTITY_SAMPLE || type == EventType.ENTITY_SPAWN
                    || type == EventType.ENTITY_REMOVE || type == EventType.PLAYER_EQUIPMENT;
            default -> false;
        };
    }
}
