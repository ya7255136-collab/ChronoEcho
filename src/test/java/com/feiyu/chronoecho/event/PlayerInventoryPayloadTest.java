package com.feiyu.chronoecho.event;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerInventoryPayloadTest {
    private static final UUID PLAYER = UUID.fromString("380df991-f603-344c-a090-369bad2a924a");

    @Test
    void roundTripPayload() {
        String[] items = {"", "minecraft:dirt", "minecraft:diamond_sword"};
        int[] counts = {0, 12, 1};
        byte[][] tags = {null, null, new byte[]{1, 2, 3}};
        byte[] payload = EventPayloads.playerInventory(PLAYER, "Dev", items, counts, tags);
        EventPayloads.PlayerInventory inv = EventPayloads.decodePlayerInventory(payload);
        assertEquals(PLAYER, inv.player());
        assertEquals("Dev", inv.playerName());
        assertArrayEquals(items, inv.items());
        assertArrayEquals(counts, inv.counts());
        assertNull(inv.tags()[0]);
        assertNull(inv.tags()[1]);
        assertArrayEquals(new byte[]{1, 2, 3}, inv.tags()[2]);
    }

    @Test
    void describeSummarisesItems() {
        String[] items = {"", "minecraft:dirt", "", "minecraft:snowball"};
        int[] counts = {0, 12, 0, 7};
        byte[] payload = EventPayloads.playerInventory(PLAYER, "Dev", items, counts, null);
        ChronoEvent event = new ChronoEvent(100L, 1L, EventType.PLAYER_INVENTORY, 1, 2, 3, payload);
        String text = EventPayloads.describe(event);
        assertTrue(text.contains("name=Dev"));
        assertTrue(text.contains("1:minecraft:dirtx12"));
        assertTrue(text.contains("3:minecraft:snowballx7"));
        assertTrue(text.contains("nonEmpty=2"));
    }
}
