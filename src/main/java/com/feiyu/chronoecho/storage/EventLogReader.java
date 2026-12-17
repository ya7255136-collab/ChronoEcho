package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;
import net.minecraft.resources.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 读取分段事件日志；支持旧 v1 与新 v2 格式；按维度/时间段读取时跳过明显不相交的分段。
 */
public final class EventLogReader {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");

    private EventLogReader() {
    }

    public static List<ChronoEvent> readSegment(Path file) throws IOException {
        return SegmentFile.readAll(file).events();
    }

    public static List<ChronoEvent> readDimension(Path root, ResourceLocation dimension) throws IOException {
        Path dir = root.resolve("streams").resolve(EventLogService.dimensionDirName(dimension));
        List<ChronoEvent> events = new ArrayList<>();
        for (Path file : listSegments(dir)) {
            try {
                events.addAll(SegmentFile.readAll(file).events());
            } catch (IOException e) {
                LOGGER.warn("Skipping unreadable segment {}", file, e);
            }
        }
        return events;
    }

    /**
     * 按游戏时间范围读取。v2 分段先读尾部时间范围，不相交的整段跳过。
     */
    public static List<ChronoEvent> readDimensionRange(Path root, ResourceLocation dimension,
                                                       long fromTime, long toTime) throws IOException {
        Path dir = root.resolve("streams").resolve(EventLogService.dimensionDirName(dimension));
        List<ChronoEvent> events = new ArrayList<>();
        for (Path file : listSegments(dir)) {
            EventCodec.Footer footer = null;
            try {
                footer = SegmentFile.readFooter(file);
            } catch (IOException e) {
                LOGGER.warn("Failed to read footer of {}", file, e);
            }
            if (footer != null && (footer.lastGameTime() < fromTime || footer.firstGameTime() > toTime)) {
                continue;
            }
            try {
                for (ChronoEvent event : SegmentFile.readAll(file).events()) {
                    if (event.gameTime() >= fromTime && event.gameTime() <= toTime) {
                        events.add(event);
                    }
                }
            } catch (IOException e) {
                LOGGER.warn("Skipping unreadable segment {}", file, e);
            }
        }
        return events;
    }

    public static List<Path> listSegments(Path dir) throws IOException {
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "seg_*.che")) {
                for (Path file : stream) {
                    files.add(file);
                }
            }
        }
        files.sort(Comparator.comparing(path -> path.getFileName().toString()));
        return files;
    }
}
