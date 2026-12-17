package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.config.ChronoConfig;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * 容量管理（阶段 2）：超过上限时清理最旧的未锁定分段；仍超限则进入 STORAGE_ERROR 并告警。
 * 锁定/归档引用计数在阶段 6 接入，这里保留 canDelete 判断点。
 */
public final class StorageQuota {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final long MAX_FILE_SIZE = 1024L * 1024 * 1024;

    private final ServerState state;
    private int counter;

    public StorageQuota(ServerState state) {
        this.state = state;
    }

    public void tick() {
        int interval = ChronoConfig.SERVER.storageCheckIntervalTicks.get();
        if (++counter < interval) {
            return;
        }
        counter = 0;
        enforce();
    }

    public Path root() {
        return state.server().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)
                .resolve("data").resolve("chronoecho");
    }

    public long usedBytes() {
        Path root = root();
        if (!Files.isDirectory(root)) {
            return 0L;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile).mapToLong(path -> {
                try {
                    return Files.size(path);
                } catch (IOException e) {
                    return 0L;
                }
            }).sum();
        } catch (IOException e) {
            return 0L;
        }
    }

    public long maxBytes() {
        return (long) ChronoConfig.SERVER.maxStorageMb.get() * 1024L * 1024L;
    }

    public boolean hasSpace() {
        return usedBytes() < maxBytes();
    }

    public void enforce() {
        long maxBytes = maxBytes();
        long used = usedBytes();
        if (used <= maxBytes) {
            return;
        }
        if (ChronoConfig.SERVER.autoCleanup.get()) {
            long target = maxBytes * 9 / 10;
            for (Path segment : oldestSegmentsFirst()) {
                if (used <= target) {
                    break;
                }
                if (!canDelete(segment)) {
                    continue;
                }
                try {
                    long size = Files.size(segment);
                    Files.deleteIfExists(segment);
                    used -= size;
                    LOGGER.warn("Auto-cleaned old segment {} ({} bytes) to stay under capacity", segment, size);
                } catch (IOException e) {
                    LOGGER.warn("Failed to delete old segment {}", segment, e);
                }
            }
        }
        if (used > maxBytes) {
            boolean any = false;
            long now = state.gameTime();
            for (RegionRecord region : state.regions().all()) {
                if (region.state() == RegionState.RECORDING) {
                    region.setState(RegionState.STORAGE_ERROR);
                    any = true;
                    state.emit(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, region.dimension()),
                            now, EventType.COVERAGE_GAP, region.core().getX(), region.core().getY(),
                            region.core().getZ(), EventPayloads.coverageGap(now));
                }
            }
            if (any) {
                state.regions().setDirty();
                LOGGER.error("ChronoEcho storage full: {} / {} bytes, no cleanable data; recording paused (STORAGE_ERROR)",
                        used, maxBytes);
            }
        }
    }

    /**
     * 阶段 76：手动清理——删除最旧的至多 count 个可删除分段（跳过锁定/正在写入的）。
     * 返回 {删除分段数, 释放字节数}。
     */
    public long[] cleanupManual(int count) {
        int deleted = 0;
        long freed = 0;
        for (Path segment : oldestSegmentsFirst()) {
            if (deleted >= count) {
                break;
            }
            if (!canDelete(segment)) {
                continue;
            }
            try {
                long size = Files.size(segment);
                if (Files.deleteIfExists(segment)) {
                    deleted++;
                    freed += size;
                    LOGGER.info("Manual-cleaned old segment {} ({} bytes)", segment, size);
                }
            } catch (IOException e) {
                LOGGER.warn("Failed to delete old segment {}", segment, e);
            }
        }
        return new long[]{deleted, freed};
    }

    /** 阶段 76：手动清理旧数据直到占用不超过上限的 percent%（跳过锁定/正在写入的）。 */
    public long[] cleanupToPercent(int percent) {
        long maxBytes = maxBytes();
        long target = maxBytes * percent / 100L;
        long used = usedBytes();
        int deleted = 0;
        long freed = 0;
        for (Path segment : oldestSegmentsFirst()) {
            if (used <= target) {
                break;
            }
            if (!canDelete(segment)) {
                continue;
            }
            try {
                long size = Files.size(segment);
                if (Files.deleteIfExists(segment)) {
                    deleted++;
                    freed += size;
                    used -= size;
                    LOGGER.info("Manual-cleaned old segment {} ({} bytes)", segment, size);
                }
            } catch (IOException e) {
                LOGGER.warn("Failed to delete old segment {}", segment, e);
            }
        }
        return new long[]{deleted, freed};
    }

    /**
     * 锁定片段/归档引用在阶段 6 接入；当前版本全部未锁定。
     */
    protected boolean canDelete(Path segment) {
        try {
            EventCodec.Footer footer = SegmentFile.readFooter(segment);
            if (footer == null) {
                return false;
            }
            String dimension;
            try (java.io.DataInputStream in = new java.io.DataInputStream(
                    new java.io.BufferedInputStream(Files.newInputStream(segment)))) {
                dimension = EventCodec.readHeader(in).dimension();
            }
            for (RegionRecord region : state.regions().all()) {
                if (!region.dimension().toString().equals(dimension)) {
                    continue;
                }
                for (long[] lock : region.locks()) {
                    if (footer.lastGameTime() >= lock[0] && footer.firstGameTime() <= lock[1]) {
                        return false;
                    }
                }
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private List<Path> oldestSegmentsFirst() {
        List<Path> segments = new ArrayList<>();
        Path streams = root().resolve("streams");
        if (!Files.isDirectory(streams)) {
            return segments;
        }
        try (Stream<Path> walk = Files.walk(streams, 2)) {
            walk.filter(path -> path.getFileName().toString().matches("seg_\\d+\\.che")).forEach(segments::add);
        } catch (IOException e) {
            return segments;
        }
        List<Path> sorted = new ArrayList<>(segments);
        sorted.sort(Comparator.comparingLong(this::firstGameTime).thenComparing(path -> path.getFileName().toString()));
        // 每个维度最后一个分段可能正在写入，本次跳过
        if (!sorted.isEmpty()) {
            sorted.remove(sorted.size() - 1);
        }
        return sorted;
    }

    private long firstGameTime(Path segment) {
        try {
            com.feiyu.chronoecho.storage.EventCodec.Footer footer = SegmentFile.readFooter(segment);
            return footer == null ? Long.MAX_VALUE : footer.firstGameTime();
        } catch (IOException e) {
            return Long.MAX_VALUE;
        }
    }
}
