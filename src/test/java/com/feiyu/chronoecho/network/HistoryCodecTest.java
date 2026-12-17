package com.feiyu.chronoecho.network;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HistoryCodecTest {
    @Test
    void eventsRoundTripThroughCompressedWindow() throws IOException {
        List<ChronoEvent> events = new ArrayList<>();
        UUID entity = UUID.randomUUID();
        for (int i = 1; i <= 30; i++) {
            byte[] payload = EventPayloads.entitySample(entity, "minecraft:zombie",
                    10.0 + i, 64.0, 5.0, i, 0.0F);
            events.add(new ChronoEvent(1000L + i, i, EventType.ENTITY_SAMPLE, 10, 64, 5, payload));
        }
        events.add(new ChronoEvent(2000L, 31, EventType.START, 0, 100, 0, new byte[0]));

        byte[] encoded = HistoryCodec.encodeEvents(events);
        List<ChronoEvent> decoded = HistoryCodec.decodeEvents(encoded);

        assertEquals(events.size(), decoded.size());
        for (int i = 0; i < events.size(); i++) {
            ChronoEvent a = events.get(i);
            ChronoEvent b = decoded.get(i);
            assertEquals(a.gameTime(), b.gameTime());
            assertEquals(a.seq(), b.seq());
            assertEquals(a.type(), b.type());
            assertEquals(EventPayloads.describe(a), EventPayloads.describe(b));
        }
    }
}
