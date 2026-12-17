package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EventCodecTest {
    private static ChronoEvent event(int seq) {
        byte[] payload = EventPayloads.blockSet(1, 15, UUID.fromString("00000000-0000-0000-0000-00000000000" + seq));
        return new ChronoEvent(1000L + seq, seq, EventType.BLOCK_SET, 3, 90, 3, payload);
    }

    @Test
    void recordV2RoundTrip() throws IOException {
        ChronoEvent original = event(1);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        EventCodec.writeRecordV2(new DataOutputStream(bytes), original);

        ChronoEvent decoded = EventCodec.readRecordV2(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(original.gameTime(), decoded.gameTime());
        assertEquals(original.seq(), decoded.seq());
        assertEquals(original.type(), decoded.type());
        assertEquals(original.x(), decoded.x());
        assertEquals(original.y(), decoded.y());
        assertEquals(original.z(), decoded.z());
        assertEquals(EventPayloads.describe(original), EventPayloads.describe(decoded));
    }

    @Test
    void corruptRecordFailsCrc() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        EventCodec.writeRecordV2(new DataOutputStream(bytes), event(2));
        byte[] data = bytes.toByteArray();
        data[data.length - 1] ^= 0x01;
        assertThrows(IOException.class, () ->
                EventCodec.readRecordV2(new DataInputStream(new ByteArrayInputStream(data))));
    }

    @Test
    void legacyRecordV1RoundTrip() throws IOException {
        ChronoEvent original = event(3);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        EventCodec.writeRecordV1(new DataOutputStream(bytes), original);
        ChronoEvent decoded = EventCodec.readRecordV1(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(original.seq(), decoded.seq());
        assertEquals(original.type(), decoded.type());
    }

    @Test
    void headerRoundTripSupportsLegacyMagic() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        EventCodec.writeHeaderV2(new DataOutputStream(bytes), "minecraft:overworld");
        EventCodec.Header header = EventCodec.readHeader(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(EventCodec.FORMAT_VERSION, header.version());
        assertEquals("minecraft:overworld", header.dimension());
    }

    @Test
    void playerEquipmentRoundTripKeepsNameAndSlots() {
        UUID uuid = UUID.fromString("11111111-2222-3333-4444-555555555555");
        String[] items = {"minecraft:iron_helmet", "", "minecraft:iron_leggings", "minecraft:diamond_boots",
                "minecraft:diamond_sword", "minecraft:shield"};
        int[] counts = {1, 0, 1, 1, 1, 1};
        byte[] payload = EventPayloads.playerEquipment(uuid, "Dev", items, counts);
        EventPayloads.PlayerEquipment decoded = EventPayloads.decodePlayerEquipment(payload);
        assertEquals(uuid, decoded.player());
        assertEquals("Dev", decoded.playerName());
        assertArrayEquals(items, decoded.items());
        assertArrayEquals(counts, decoded.counts());
        ChronoEvent event = new ChronoEvent(9000L, 1L, EventType.PLAYER_EQUIPMENT, 1, 2, 3, payload);
        assertTrue(EventPayloads.describe(event).contains("name=Dev"));
        assertTrue(EventPayloads.describe(event).contains("minecraft:diamond_sword"));
    }

    @Test
    void legacyPlayerEquipmentPayloadWithoutNameStillDecodes() throws IOException {
        UUID uuid = UUID.fromString("11111111-2222-3333-4444-555555555555");
        String[] items = {"minecraft:iron_helmet", "", "", "", "minecraft:diamond_sword", ""};
        int[] counts = {1, 0, 0, 0, 1, 0};
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
        out.writeByte(items.length);
        for (int i = 0; i < items.length; i++) {
            out.writeUTF(items[i]);
            out.writeInt(counts[i]);
        }
        out.flush();
        EventPayloads.PlayerEquipment decoded = EventPayloads.decodePlayerEquipment(bytes.toByteArray());
        assertEquals(uuid, decoded.player());
        assertEquals("", decoded.playerName());
        assertArrayEquals(items, decoded.items());
        assertArrayEquals(counts, decoded.counts());
    }
}
