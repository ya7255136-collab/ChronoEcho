package com.feiyu.chronoecho.snapshot;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnapshotStoreTest {
    @TempDir
    Path tempDir;

    @Test
    void snapshotRoundTripKeepsBlocksEntitiesAndContainers() throws IOException {
        int[] states = {-1, 0, 1, 15, 15, 519, 0, 1};
        UUID uuid = UUID.randomUUID();
        List<SnapshotData.EntityState> entities = List.of(
                new SnapshotData.EntityState(uuid, "minecraft:zombie", 1.5, 2.0, 3.5, 45.0F, 10.0F));
        List<SnapshotData.ContainerState> containers = List.of(
                new SnapshotData.ContainerState(123456789L, List.of(
                        new SnapshotData.ItemEntry("minecraft:diamond", 3),
                        new SnapshotData.ItemEntry("", 0))));
        SnapshotData data = new SnapshotData(7L, "minecraft:overworld", 4242L,
                0, 0, 0, 1, 1, 3, true, states, entities, containers);

        SnapshotStore.write(tempDir, data);
        Path file = tempDir.resolve("regions/region_7/snapshots/snap_4242.chs");
        assertTrue(Files.isRegularFile(file));

        SnapshotStore.Summary summary = SnapshotStore.readSummary(file);
        assertEquals(4242L, summary.gameTime());
        assertEquals(states.length, summary.volume());
        assertTrue(summary.complete());
        assertEquals(1, summary.entityCount());
        assertEquals(1, summary.containerCount());

        SnapshotData read = SnapshotStore.read(file);
        assertEquals(7L, read.regionId);
        assertEquals("minecraft:overworld", read.dimension);
        assertEquals(4242L, read.gameTime);
        assertTrue(read.complete);
        assertArrayEquals(states, read.states);
        assertEquals(1, read.entities.size());
        assertEquals(uuid, read.entities.get(0).uuid());
        assertEquals("minecraft:zombie", read.entities.get(0).type());
        assertEquals(1, read.containers.size());
        assertEquals("minecraft:diamond", read.containers.get(0).items().get(0).itemId());
        assertEquals(3, read.containers.get(0).items().get(0).count());

        // 走字节路径（客户端网络收到的数据走这里）
        SnapshotData fromBytes = SnapshotStore.read(Files.readAllBytes(file));
        assertArrayEquals(states, fromBytes.states);
    }
}
