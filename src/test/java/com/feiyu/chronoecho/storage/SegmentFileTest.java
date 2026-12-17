package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SegmentFileTest {
    @TempDir
    Path tempDir;

    private static ChronoEvent event(int seq) {
        byte[] payload = EventPayloads.blockSet(1, 15, UUID.randomUUID());
        return new ChronoEvent(5000L + seq, seq, EventType.BLOCK_SET, seq, 90, seq, payload);
    }

    private Path writeSegment(String name, int count, boolean footer) throws IOException {
        Path file = tempDir.resolve(name);
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(file))) {
            EventCodec.writeHeaderV2(out, "minecraft:overworld");
            for (int i = 1; i <= count; i++) {
                EventCodec.writeRecordV2(out, event(i));
            }
            if (footer) {
                long dataBytes = Files.size(file); // approximation not used by readers
                SegmentFile.writeFooter(out, count, 5001L, 5000L + count, dataBytes);
            }
        }
        return file;
    }

    @Test
    void sealedSegmentReadsBack() throws IOException {
        Path file = writeSegment("seg_00000000.che", 50, true);
        assertNotNull(SegmentFile.readFooter(file));
        SegmentFile.ReadResult result = SegmentFile.readAll(file);
        assertTrue(result.footerValid());
        assertEquals(50, result.events().size());
        assertEquals(50, result.events().get(49).seq());
    }

    @Test
    void unsealedSegmentRecoversPrefixAndRefooters() throws IOException {
        Path file = writeSegment("seg_00000000.che", 20, false);
        assertNull(SegmentFile.readFooter(file));
        Path quarantine = tempDir.resolve("quarantine");

        int recovered = SegmentFile.recover(file, quarantine);
        assertEquals(20, recovered);
        assertNotNull(SegmentFile.readFooter(file));
        SegmentFile.ReadResult result = SegmentFile.readAll(file);
        assertTrue(result.footerValid());
        assertEquals(20, result.events().size());
    }

    @Test
    void truncatedTailRecoversValidPrefix() throws IOException {
        Path file = writeSegment("seg_00000000.che", 10, false);
        // 模拟写到一半崩溃：截掉最后 5 条记录的一部分
        byte[] original = Files.readAllBytes(file);
        Files.write(file, java.util.Arrays.copyOf(original, original.length - 15));

        Path quarantine = tempDir.resolve("quarantine");
        int recovered = SegmentFile.recover(file, quarantine);
        assertTrue(recovered >= 8 && recovered <= 10, "recovered=" + recovered);
        assertEquals(recovered, SegmentFile.readAll(file).events().size());
    }

    @Test
    void garbageOnlySegmentIsQuarantined() throws IOException {
        Path file = tempDir.resolve("seg_00000000.che");
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(file))) {
            EventCodec.writeHeaderV2(out, "minecraft:overworld");
            out.writeInt(999); // 非法记录头
            out.write(new byte[]{1, 2, 3});
        }
        Path quarantine = tempDir.resolve("quarantine");
        int recovered = SegmentFile.recover(file, quarantine);
        assertEquals(0, recovered);
        assertTrue(Files.notExists(file));
        try (var files = Files.list(quarantine)) {
            assertTrue(files.findAny().isPresent());
        }
    }

    @Test
    void legacyV1SegmentStillReads() throws IOException {
        Path file = tempDir.resolve("seg_00000000.che");
        List<ChronoEvent> events = new ArrayList<>();
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(file))) {
            EventCodec.writeHeaderV1(out, "minecraft:overworld");
            for (int i = 1; i <= 3; i++) {
                ChronoEvent e = event(i);
                events.add(e);
                EventCodec.writeRecordV1(out, e);
            }
        }
        SegmentFile.ReadResult result = SegmentFile.readAll(file);
        assertEquals(3, result.events().size());
        assertEquals(1, result.version());
    }
}
