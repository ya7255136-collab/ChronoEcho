package com.feiyu.chronoecho.api;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContainerSlotDiffTest {
    private static ContainerSlotDiff.Value v(String item, int count) {
        return new ContainerSlotDiff.Value(item, count);
    }

    @Test
    void detectsPerSlotChanges() {
        List<ContainerSlotDiff.Value> before = List.of(
                ContainerSlotDiff.Value.EMPTY, v("minecraft:dirt", 3), v("minecraft:stone", 1));
        List<ContainerSlotDiff.Value> after = List.of(
                v("minecraft:snowball", 2), v("minecraft:dirt", 3), ContainerSlotDiff.Value.EMPTY, v("minecraft:dirt", 1));
        List<ContainerSlotDiff.Change> changes = ContainerSlotDiff.diff(0, before, after);
        assertEquals(3, changes.size());
        assertEquals(0, changes.get(0).slot());
        assertEquals(ContainerSlotDiff.Value.EMPTY, changes.get(0).before());
        assertEquals(v("minecraft:snowball", 2), changes.get(0).after());
        assertEquals(2, changes.get(1).slot());
        assertEquals(v("minecraft:stone", 1), changes.get(1).before());
        assertEquals(ContainerSlotDiff.Value.EMPTY, changes.get(1).after());
        assertEquals(3, changes.get(2).slot());
        assertEquals(ContainerSlotDiff.Value.EMPTY, changes.get(2).before());
        assertEquals(v("minecraft:dirt", 1), changes.get(2).after());
    }

    @Test
    void respectsFirstSlotOffset() {
        List<ContainerSlotDiff.Change> changes = ContainerSlotDiff.diff(5,
                List.of(v("minecraft:dirt", 1), v("minecraft:dirt", 1)),
                List.of(v("minecraft:dirt", 1), v("minecraft:dirt", 2)));
        assertEquals(1, changes.size());
        assertEquals(6, changes.get(0).slot());
        assertEquals(1, changes.get(0).before().count());
        assertEquals(2, changes.get(0).after().count());
    }

    @Test
    void identicalListsProduceNoChangesAndNullEmptyIsNormalised() {
        assertTrue(ContainerSlotDiff.diff(0,
                List.of(ContainerSlotDiff.Value.EMPTY, v("minecraft:dirt", 2)),
                List.of(new ContainerSlotDiff.Value("", 0), v("minecraft:dirt", 2))).isEmpty());
        assertEquals(ContainerSlotDiff.Value.EMPTY, new ContainerSlotDiff.Value("", 9));
    }
}
