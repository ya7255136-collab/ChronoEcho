package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.history.HistoryTypes.CoverageSpan;
import com.feiyu.chronoecho.history.HistoryTypes.BookmarkInfo;
import com.feiyu.chronoecho.history.HistoryTypes.SnapshotInfo;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.snapshot.SnapshotStore;
import com.feiyu.chronoecho.storage.EventLogCache;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 服务器端历史窗口查询：按区域与时间范围读取事件，附带覆盖区间与快照摘要。
 * 阶段 3 为一次性窗口读取；阶段 5 会做分片/缓存/限流优化。
 */
public final class HistoryQueryService {
    public record Window(long regionId, String dimension, long from, long to, boolean truncated,
                         List<ChronoEvent> events, List<CoverageSpan> coverage, List<SnapshotInfo> snapshots,
                         List<BookmarkInfo> bookmarks, List<com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan> chunkCoverage) {
    }

    private static final int MAX_CHUNK_COVERAGE = 600;

    private HistoryQueryService() {
    }

    public static Window build(ServerState state, RegionRecord region, long requestedFrom,
                               long requestedTo, int maxEvents) throws IOException {
        Path root = state.server().getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho");
        List<ChronoEvent> all = EventLogCache.readDimension(root, region.dimension());
        // 先收集“在区域内出现过”的实体 UUID（采样/生成/进出区域），
        // 这样实体走出区域后发出的 REMOVE/DEATH/PLAYER_LEAVE_REGION（坐标已在区域外）
        // 仍能被纳入历史窗口，否则回放里的幽灵永远不消失。
        Set<UUID> knownEntities = new HashSet<>();
        for (ChronoEvent event : all) {
            if (!region.bounds().contains(event.x(), event.y(), event.z())) {
                continue;
            }
            UUID uuid = entityUuid(event);
            if (uuid != null) {
                knownEntities.add(uuid);
            }
        }
        List<ChronoEvent> inRegion = new ArrayList<>();
        long minEventTime = Long.MAX_VALUE;
        long maxEventTime = Long.MIN_VALUE;
        for (ChronoEvent event : all) {
            boolean inBounds = region.bounds().contains(event.x(), event.y(), event.z());
            if (inBounds) {
                inRegion.add(event);
                minEventTime = Math.min(minEventTime, event.gameTime());
                maxEventTime = Math.max(maxEventTime, event.gameTime());
                continue;
            }
            // 区域外的生命周期事件：只有属于区域内出现过的实体才纳入
            if (event.type() == EventType.ENTITY_REMOVE || event.type() == EventType.ENTITY_DEATH
                    || event.type() == EventType.PLAYER_LEAVE_REGION) {
                UUID uuid = entityUuid(event);
                if (uuid != null && knownEntities.contains(uuid)) {
                    inRegion.add(event);
                    minEventTime = Math.min(minEventTime, event.gameTime());
                    maxEventTime = Math.max(maxEventTime, event.gameTime());
                }
            }
        }

        List<CoverageSpan> coverage = new ArrayList<>();
        long minCoverage = Long.MAX_VALUE;
        long maxCoverage = Long.MIN_VALUE;
        for (RegionRecord.CoverageInterval interval : region.coverage()) {
            coverage.add(new CoverageSpan(interval.start(), interval.end(), interval.reason()));
            minCoverage = Math.min(minCoverage, interval.start());
            maxCoverage = Math.max(maxCoverage, interval.end());
        }
        Long open = state.coverage().openStart(region.id());
        if (open != null) {
            long now = state.gameTime();
            coverage.add(new CoverageSpan(open, now, "OPEN"));
            minCoverage = Math.min(minCoverage, open);
            maxCoverage = Math.max(maxCoverage, now);
        }

        List<SnapshotInfo> snapshots = new ArrayList<>();
        long minSnapshot = Long.MAX_VALUE;
        long maxSnapshot = Long.MIN_VALUE;
        Path snapshotDir = root.resolve("regions").resolve("region_" + region.id()).resolve("snapshots");
        if (Files.isDirectory(snapshotDir)) {
            List<Path> files = new ArrayList<>();
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(snapshotDir, "snap_*.chs")) {
                for (Path file : stream) {
                    files.add(file);
                }
            }
            files.sort(Comparator.comparing(path -> path.getFileName().toString()));
            for (Path file : files) {
                try {
                    SnapshotStore.Summary summary = SnapshotStore.readSummary(file);
                    snapshots.add(new SnapshotInfo(summary.gameTime(), summary.complete(),
                            summary.volume(), Files.size(file)));
                    minSnapshot = Math.min(minSnapshot, summary.gameTime());
                    maxSnapshot = Math.max(maxSnapshot, summary.gameTime());
                } catch (IOException ignored) {
                    // 损坏快照跳过，回放时按“无快照”处理
                }
            }
        }

        long from = requestedFrom;
        if (from <= 0) {
            from = region.createdAt();
            if (minEventTime != Long.MAX_VALUE) {
                from = Math.min(from, minEventTime);
            }
            if (minCoverage != Long.MAX_VALUE) {
                from = Math.min(from, minCoverage);
            }
            if (minSnapshot != Long.MAX_VALUE) {
                from = Math.min(from, minSnapshot);
            }
        }
        long to = requestedTo;
        if (to == Long.MAX_VALUE) {
            to = state.gameTime();
            if (maxEventTime != Long.MIN_VALUE) {
                to = Math.max(to, maxEventTime);
            }
            if (maxCoverage != Long.MIN_VALUE) {
                to = Math.max(to, maxCoverage);
            }
            if (maxSnapshot != Long.MIN_VALUE) {
                to = Math.max(to, maxSnapshot);
            }
        }
        if (to < from) {
            to = from;
        }

        List<BookmarkInfo> bookmarks = new ArrayList<>();
        for (RegionRecord.Bookmark bookmark : region.bookmarks()) {
            bookmarks.add(new BookmarkInfo(bookmark.gameTime(), bookmark.name()));
        }

        List<ChronoEvent> filtered = new ArrayList<>();
        for (ChronoEvent event : inRegion) {
            if (event.gameTime() >= from && event.gameTime() <= to) {
                filtered.add(event);
            }
        }
        boolean truncated = filtered.size() > maxEvents;
        if (truncated) {
            filtered = new ArrayList<>(filtered.subList(0, maxEvents));
        }
        // 阶段 69：按区块的覆盖区间（回放时按区块判断缺口用）；只发与窗口相交的区间，超量截断（客户端看到空列表则退回区域级）。
        List<com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan> chunkCoverage = new ArrayList<>();
        for (java.util.Map.Entry<Long, List<RegionRecord.CoverageInterval>> entry : region.chunkCoverage().entrySet()) {
            int cx = RegionRecord.chunkKeyX(entry.getKey());
            int cz = RegionRecord.chunkKeyZ(entry.getKey());
            for (RegionRecord.CoverageInterval interval : entry.getValue()) {
                if (chunkCoverage.size() >= MAX_CHUNK_COVERAGE) {
                    break;
                }
                if (interval.end() < from || interval.start() > to) {
                    continue;
                }
                chunkCoverage.add(new com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan(
                        cx, cz, interval.start(), interval.end()));
            }
            if (chunkCoverage.size() >= MAX_CHUNK_COVERAGE) {
                break;
            }
        }
        long openNow = state.gameTime();
        for (java.util.Map.Entry<Long, Long> entry : state.coverage().chunkOpenStarts(region.id()).entrySet()) {
            if (chunkCoverage.size() >= MAX_CHUNK_COVERAGE) {
                break;
            }
            long start = entry.getValue();
            if (openNow < from || start > to) {
                continue;
            }
            chunkCoverage.add(new com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan(
                    RegionRecord.chunkKeyX(entry.getKey()), RegionRecord.chunkKeyZ(entry.getKey()), start, openNow));
        }
        return new Window(region.id(), region.dimension().toString(), from, to, truncated,
                filtered, coverage, snapshots, bookmarks, chunkCoverage);
    }

    /** 解码事件所携带的实体/玩家 UUID；不携带或损坏时返回 null。 */
    private static UUID entityUuid(ChronoEvent event) {
        try {
            return switch (event.type()) {
                case ENTITY_SAMPLE -> EventPayloads.decodeEntitySample(event.data()).uuid();
                case ENTITY_SPAWN, ENTITY_REMOVE, ENTITY_DEATH ->
                        EventPayloads.decodeEntityRef(event.data()).uuid();
                case PLAYER_ENTER_REGION, PLAYER_LEAVE_REGION ->
                        EventPayloads.decodePlayerRegion(event.data());
                case PLAYER_EQUIPMENT ->
                        EventPayloads.decodePlayerEquipment(event.data()).player();
                default -> null;
            };
        } catch (RuntimeException e) {
            return null;
        }
    }
}
