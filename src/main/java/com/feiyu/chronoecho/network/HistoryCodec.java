package com.feiyu.chronoecho.network;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.storage.EventCodec;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * 历史事件窗的传输编码：记录体二进制 + zlib 压缩。首 4 字节为解压后的长度。
 */
public final class HistoryCodec {
    private HistoryCodec() {
    }

    public static byte[] encodeEvents(List<ChronoEvent> events) throws IOException {
        ByteArrayOutputStream bodyBytes = new ByteArrayOutputStream();
        DataOutputStream body = new DataOutputStream(bodyBytes);
        body.writeInt(events.size());
        for (ChronoEvent event : events) {
            byte[] raw = EventCodec.encodeRecord(event);
            body.writeInt(raw.length);
            body.write(raw);
        }
        body.flush();
        byte[] raw = bodyBytes.toByteArray();
        byte[] compressed = EventCodec.compress(raw);
        ByteArrayOutputStream out = new ByteArrayOutputStream(4 + compressed.length);
        DataOutputStream header = new DataOutputStream(out);
        header.writeInt(raw.length);
        header.write(compressed);
        header.flush();
        return out.toByteArray();
    }

    public static List<ChronoEvent> decodeEvents(byte[] encoded) throws IOException {
        DataInputStream header = new DataInputStream(new ByteArrayInputStream(encoded));
        int rawLength = header.readInt();
        byte[] compressed = new byte[encoded.length - 4];
        header.readFully(compressed);
        byte[] raw = EventCodec.decompress(compressed, rawLength);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));
        int count = in.readInt();
        List<ChronoEvent> events = new ArrayList<>(Math.max(0, count));
        for (int i = 0; i < count; i++) {
            int length = in.readInt();
            byte[] record = new byte[length];
            in.readFully(record);
            events.add(EventCodec.decodeRecord(record));
        }
        return events;
    }
}
