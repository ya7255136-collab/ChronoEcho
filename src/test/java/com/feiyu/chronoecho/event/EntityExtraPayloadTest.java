package com.feiyu.chronoecho.event;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityExtraPayloadTest {
    private static final UUID ENTITY = UUID.fromString("380df991-f603-344c-a090-369bad2a924a");

    @Test
    void roundTrip() {
        byte[] payload = EventPayloads.entityExtra(ENTITY, "minecraft:zombie", "charge=3;state=awake");
        EventPayloads.EntityExtra extra = EventPayloads.decodeEntityExtra(payload);
        assertEquals(ENTITY, extra.entity());
        assertEquals("minecraft:zombie", extra.entityType());
        assertEquals("charge=3;state=awake", extra.extra());
    }

    @Test
    void describeContainsTypeUuidAndText() {
        byte[] payload = EventPayloads.entityExtra(ENTITY, "chronoecho:shrine", "energy=7");
        ChronoEvent event = new ChronoEvent(100L, 1L, EventType.ENTITY_EXTRA, 1, 2, 3, payload);
        String text = EventPayloads.describe(event);
        assertTrue(text.contains("entity=chronoecho:shrine"));
        assertTrue(text.contains("uuid=" + ENTITY));
        assertTrue(text.contains("extra=energy=7"));
    }

    @Test
    void truncatesOverlongText() {
        String longText = "x".repeat(400);
        byte[] payload = EventPayloads.entityExtra(ENTITY, "minecraft:pig", longText);
        assertEquals(256, EventPayloads.decodeEntityExtra(payload).extra().length());
    }
}
