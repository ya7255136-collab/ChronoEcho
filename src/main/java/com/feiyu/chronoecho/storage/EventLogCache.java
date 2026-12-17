package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 历史事件读取缓存（阶段 20）：多个查询复用同一维度已解析的事件列表。
 *
 * 失效策略：以该维度分段目录的“文件名 + 大小 + 修改时间”列表作为签名（读取前计算）。
 * 追加写入、封段/轮转、恢复、归档还原、删除都会改变签名，从而自动重新读取。
 * 返回的列表是共享只读数据，调用方不得修改。
 */
public final class EventLogCache {
    private static final int MAX_ENTRIES = 8;
    private static final Map<String, Entry> CACHE = new LinkedHashMap<>(16, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };
    private static long hits;
    private static long misses;

    private EventLogCache() {
    }

    private record Entry(String signature, List<ChronoEvent> events) {
    }

    /** 读取某维度全部事件；日志未变化时返回缓存的同一列表实例。 */
    public static List<ChronoEvent> readDimension(Path root, ResourceLocation dimension) throws IOException {
        Path dir = root.resolve("streams").resolve(EventLogService.dimensionDirName(dimension));
        String key = dir.toAbsolutePath().normalize().toString();
        String signature = signature(dir);
        synchronized (CACHE) {
            Entry entry = CACHE.get(key);
            if (entry != null && entry.signature.equals(signature)) {
                hits++;
                return entry.events;
            }
        }
        List<ChronoEvent> events = EventLogReader.readDimension(root, dimension);
        synchronized (CACHE) {
            CACHE.put(key, new Entry(signature, events));
            misses++;
        }
        return events;
    }

    /** 按时间范围读取：复用全量缓存后过滤，避免重复解析分段文件。 */
    public static List<ChronoEvent> readDimensionRange(Path root, ResourceLocation dimension,
                                                       long fromTime, long toTime) throws IOException {
        List<ChronoEvent> all = readDimension(root, dimension);
        List<ChronoEvent> result = new ArrayList<>();
        for (ChronoEvent event : all) {
            if (event.gameTime() >= fromTime && event.gameTime() <= toTime) {
                result.add(event);
            }
        }
        return result;
    }

    public static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
            hits = 0;
            misses = 0;
        }
    }

    public static long hits() {
        synchronized (CACHE) {
            return hits;
        }
    }

    public static long misses() {
        synchronized (CACHE) {
            return misses;
        }
    }

    public static int size() {
        synchronized (CACHE) {
            return CACHE.size();
        }
    }

    private static String signature(Path dir) throws IOException {
        List<Path> segments = EventLogReader.listSegments(dir);
        StringBuilder builder = new StringBuilder();
        for (Path file : segments) {
            builder.append(file.getFileName()).append('|')
                    .append(Files.size(file)).append('|')
                    .append(Files.getLastModifiedTime(file).toMillis()).append(';');
        }
        return builder.toString();
    }
}
