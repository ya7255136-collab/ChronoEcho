package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class EventLogCacheTest {
    private static final ResourceLocation DIM = new ResourceLocation("minecraft", "overworld");

    @TempDir
    Path root;
    private Path dir;

    private static ChronoEvent event(long seq) {
        byte[] payload = EventPayloads.blockSet(1, 15, UUID.randomUUID());
        return new ChronoEvent(5000L + seq, seq, EventType.BLOCK_SET, (int) seq, 90, (int) seq, payload);
    }

    private Path writeSegment(String name, long startSeq, int count) throws IOException {
        return writeSegment(name, startSeq, count, true);
    }

    private Path writeSegment(String name, long startSeq, int count, boolean seal) throws IOException {
        Path file = dir.resolve(name);
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(file))) {
            EventCodec.writeHeaderV2(out, "minecraft:overworld");
            for (int i = 0; i < count; i++) {
                EventCodec.writeRecordV2(out, event(startSeq + i));
            }
            if (seal) {
                SegmentFile.writeFooter(out, count, 5000L + startSeq, 5000L + startSeq + count, Files.size(file));
            }
        }
        return file;
    }

    @BeforeEach
    void setUp() throws IOException {
        dir = root.resolve("streams").resolve(EventLogService.dimensionDirName(DIM));
        Files.createDirectories(dir);
        EventLogCache.clear();
    }

    @Test
    void secondReadHitsCacheAndRangeUsesCache() throws IOException {
        writeSegment("seg_00000000.che", 1, 3);

        List<ChronoEvent> first = EventLogCache.readDimension(root, DIM);
        assertEquals(3, first.size());
        assertEquals(0, EventLogCache.hits());
        assertEquals(1, EventLogCache.misses());

        List<ChronoEvent> second = EventLogCache.readDimension(root, DIM);
        assertSame(first, second, "未变化时应返回缓存实例");
        assertEquals(1, EventLogCache.hits());
        assertEquals(1, EventLogCache.misses());

        List<ChronoEvent> range = EventLogCache.readDimensionRange(root, DIM, 5001L, 5002L);
        assertEquals(2, range.size());
        assertEquals(2, EventLogCache.hits(), "范围查询应复用全量缓存");
        assertEquals(1, EventLogCache.misses());
    }

    @Test
    void newSegmentInvalidatesCache() throws IOException {
        writeSegment("seg_00000000.che", 1, 3);
        assertEquals(3, EventLogCache.readDimension(root, DIM).size());
        assertEquals(1, EventLogCache.misses());

        writeSegment("seg_00000001.che", 4, 2);
        List<ChronoEvent> after = EventLogCache.readDimension(root, DIM);
        assertNotSame(null, after);
        assertEquals(5, after.size());
        assertEquals(2, EventLogCache.misses(), "新分段改变签名，应重新读取");
        assertEquals(0, EventLogCache.hits());
    }

    @Test
    void appendedSegmentContentInvalidatesCache() throws IOException {
        Path file = writeSegment("seg_00000000.che", 1, 2, false);
        assertEquals(2, EventLogCache.readDimension(root, DIM).size());

        // 往已有分段追加一条记录（大小变化 → 签名失效）
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(file, java.nio.file.StandardOpenOption.APPEND))) {
            EventCodec.writeRecordV2(out, event(3));
        }
        List<ChronoEvent> after = EventLogCache.readDimension(root, DIM);
        assertEquals(3, after.size());
        assertEquals(2, EventLogCache.misses());
    }
}
