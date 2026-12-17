package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionBounds;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.storage.EventCodec;
import com.feiyu.chronoecho.storage.EventLogService;
import com.feiyu.chronoecho.storage.SegmentFile;
import net.minecraft.core.BlockPos;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArchiveManagerTest {
    private static final ResourceLocation DIM = new ResourceLocation("minecraft", "overworld");
    private static final RegionRecord REGION = new RegionRecord(7, DIM, new BlockPos(0, 64, 0),
            RegionBounds.around(new BlockPos(0, 64, 0), 16), 0L, RegionState.STOPPED);

    @TempDir
    Path root;
    private Path streams;
    private Path blobs;

    private static ChronoEvent event(long seq) {
        byte[] payload = EventPayloads.blockSet(1, 15, UUID.randomUUID());
        return new ChronoEvent(5000L + seq, seq, EventType.BLOCK_SET, (int) seq, 64, (int) seq, payload);
    }

    private void writeSegment(String name, long startSeq, int count) throws IOException {
        Path file = streams.resolve(name);
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(file))) {
            EventCodec.writeHeaderV2(out, "minecraft:overworld");
            for (int i = 0; i < count; i++) {
                EventCodec.writeRecordV2(out, event(startSeq + i));
            }
            long dataBytes = Files.size(file);
            SegmentFile.writeFooter(out, count, 5000L + startSeq, 5000L + startSeq + count - 1, dataBytes);
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        streams = root.resolve("streams").resolve(EventLogService.dimensionDirName(DIM));
        Files.createDirectories(streams);
        blobs = root.resolve("archives").resolve("blobs").resolve(EventLogService.dimensionDirName(DIM));
    }

    @Test
    void archiveStoresSegmentsAsSharedBlobsWithRefs() throws IOException {
        writeSegment("seg_00000000.che", 1, 3);
        writeSegment("seg_00000001.che", 4, 2);

        assertEquals(2, ArchiveManager.archive(root, REGION, "a1", 5001, 5005));

        Path archiveDir = root.resolve("archives").resolve("region_7").resolve("a1");
        String manifest = Files.readString(archiveDir.resolve("manifest.txt"));
        assertTrue(manifest.contains("B:seg_00000000.che"));
        assertTrue(manifest.contains("B:seg_00000001.che"));
        assertFalse(manifest.contains("S:"), "新归档不再复制分段文件");
        assertFalse(Files.exists(archiveDir.resolve("seg_00000000.che")));
        assertTrue(Files.isRegularFile(blobs.resolve("seg_00000000.che")));
        assertEquals(1, ArchiveManager.refCount(root, REGION, "seg_00000000.che"));
        assertEquals(List.of("region_7/a1"), ArchiveManager.refs(root, REGION, "seg_00000000.che"));
        assertEquals(List.of("a1"), ArchiveManager.list(root, 7));
    }

    @Test
    void secondArchiveSharesBlobAndDeleteReleasesRefs() throws IOException {
        writeSegment("seg_00000000.che", 1, 3);
        writeSegment("seg_00000001.che", 4, 2);
        assertEquals(2, ArchiveManager.archive(root, REGION, "a1", 5001, 5005));
        byte[] firstBlob = Files.readAllBytes(blobs.resolve("seg_00000000.che"));

        assertEquals(2, ArchiveManager.archive(root, REGION, "a2", 5001, 5005));
        assertEquals(2, ArchiveManager.refCount(root, REGION, "seg_00000000.che"));
        assertTrue(java.util.Arrays.equals(firstBlob, Files.readAllBytes(blobs.resolve("seg_00000000.che"))),
                "共享同一份 blob 内容");
        assertEquals(List.of("region_7/a1", "region_7/a2"), ArchiveManager.refs(root, REGION, "seg_00000000.che"));

        assertEquals(2, ArchiveManager.delete(root, REGION, "a2"));
        assertEquals(1, ArchiveManager.refCount(root, REGION, "seg_00000000.che"));
        assertTrue(Files.isRegularFile(blobs.resolve("seg_00000000.che")), "仍有 a1 引用，blob 保留");
        assertEquals(List.of("a1"), ArchiveManager.list(root, 7));

        assertEquals(2, ArchiveManager.delete(root, REGION, "a1"));
        assertEquals(0, ArchiveManager.refCount(root, REGION, "seg_00000000.che"));
        assertFalse(Files.exists(blobs.resolve("seg_00000000.che")));
        assertFalse(Files.exists(blobs.resolve("seg_00000000.che.refs")));
        assertTrue(ArchiveManager.list(root, 7).isEmpty());
        assertFalse(Files.exists(root.resolve("archives").resolve("region_7").resolve("a1")));
        assertThrows(IOException.class, () -> ArchiveManager.delete(root, REGION, "a1"));
    }

    @Test
    void restoreFromBlobAndSkipsExistingFiles() throws IOException {
        writeSegment("seg_00000000.che", 1, 3);
        writeSegment("seg_00000001.che", 4, 2);
        ArchiveManager.archive(root, REGION, "a1", 5001, 5005);
        byte[] content = Files.readAllBytes(streams.resolve("seg_00000000.che"));

        Files.delete(streams.resolve("seg_00000000.che"));
        Files.delete(streams.resolve("seg_00000001.che"));
        assertEquals(2, ArchiveManager.restore(root, REGION, "a1"));
        assertTrue(Files.isRegularFile(streams.resolve("seg_00000000.che")));
        assertTrue(java.util.Arrays.equals(content, Files.readAllBytes(streams.resolve("seg_00000000.che"))));
        assertEquals(1, ArchiveManager.refCount(root, REGION, "seg_00000000.che"), "恢复复制不改变引用计数");

        assertEquals(0, ArchiveManager.restore(root, REGION, "a1"), "目标已存在则跳过");
    }

    @Test
    void archiveRangeExcludesUnrelatedSegments() throws IOException {
        writeSegment("seg_00000000.che", 1, 3);
        writeSegment("seg_00000001.che", 4, 2);
        writeSegment("seg_00000002.che", 1000, 2); // 时间 6000..6001

        assertEquals(2, ArchiveManager.archive(root, REGION, "a1", 5001, 5005));
        assertFalse(Files.exists(blobs.resolve("seg_00000002.che")));
        assertEquals(0, ArchiveManager.refCount(root, REGION, "seg_00000002.che"));
    }

    @Test
    void legacyArchiveWithSegmentCopiesStillRestoresAndDeletes() throws IOException {
        writeSegment("seg_00000000.che", 1, 3);
        Path legacy = root.resolve("archives").resolve("region_7").resolve("old");
        Files.createDirectories(legacy);
        Files.copy(streams.resolve("seg_00000000.che"), legacy.resolve("seg_00000000.che"));
        Files.writeString(legacy.resolve("manifest.txt"),
                "region=7\ndimension=minecraft:overworld\nfrom=5001\nto=5003\nS:seg_00000000.che\n");
        Files.delete(streams.resolve("seg_00000000.che"));

        assertEquals(List.of("old"), ArchiveManager.list(root, 7));
        assertEquals(1, ArchiveManager.restore(root, REGION, "old"));
        assertTrue(Files.isRegularFile(streams.resolve("seg_00000000.che")));
        assertEquals(0, ArchiveManager.delete(root, REGION, "old"), "旧格式无 blob 引用");
        assertFalse(Files.exists(legacy));
    }
}
