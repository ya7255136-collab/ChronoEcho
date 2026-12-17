package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;
import com.feiyu.chronoecho.event.EventType;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 事件记录与分段头的编解码。v2 为当前格式：每条记录独立压缩（zlib）并带 CRC32。
 * v1 为阶段 1 的未压缩格式，仅保留读取能力以便升级旧数据。
 */
public final class EventCodec {
    public static final byte[] MAGIC_V1 = {'C', 'H', 'E', '1'};
    public static final byte[] MAGIC_V2 = {'C', 'H', 'E', '2'};
    public static final int LEGACY_VERSION = 1;
    public static final int FORMAT_VERSION = 2;
    public static final int MAX_RECORD_BYTES = 16 * 1024 * 1024;

    private EventCodec() {
    }

    public record Header(int version, String dimension) {
    }

    public record Footer(int count, long firstGameTime, long lastGameTime, long dataBytes) {
    }

    // ---------- v1（仅读，兼容阶段 1 数据） ----------

    public static void writeHeaderV1(DataOutputStream out, String dimension) throws IOException {
        out.write(MAGIC_V1);
        out.writeInt(LEGACY_VERSION);
        out.writeUTF(dimension);
    }

    public static void writeRecordV1(DataOutputStream out, ChronoEvent event) throws IOException {
        out.writeInt(event.type().id());
        out.writeLong(event.gameTime());
        out.writeLong(event.seq());
        out.writeInt(event.x());
        out.writeInt(event.y());
        out.writeInt(event.z());
        out.writeInt(event.data().length);
        out.write(event.data());
    }

    public static ChronoEvent readRecordV1(DataInputStream in) throws IOException {
        int typeId = in.readInt();
        EventType type = EventType.byId(typeId);
        if (type == null) {
            throw new IOException("unknown event type " + typeId);
        }
        long gameTime = in.readLong();
        long seq = in.readLong();
        int x = in.readInt();
        int y = in.readInt();
        int z = in.readInt();
        int length = in.readInt();
        if (length < 0 || length > MAX_RECORD_BYTES) {
            throw new IOException("bad payload length " + length);
        }
        byte[] data = new byte[length];
        in.readFully(data);
        return new ChronoEvent(gameTime, seq, type, x, y, z, data);
    }

    // ---------- v2（当前格式） ----------

    public static void writeHeaderV2(DataOutputStream out, String dimension) throws IOException {
        out.write(MAGIC_V2);
        out.writeInt(FORMAT_VERSION);
        out.writeUTF(dimension);
    }

    public static Header readHeader(DataInputStream in) throws IOException {
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (Arrays.equals(magic, MAGIC_V1)) {
            int version = in.readInt();
            if (version != LEGACY_VERSION) {
                throw new IOException("unsupported legacy segment version " + version);
            }
            return new Header(LEGACY_VERSION, in.readUTF());
        }
        if (Arrays.equals(magic, MAGIC_V2)) {
            int version = in.readInt();
            if (version != FORMAT_VERSION) {
                throw new IOException("unsupported segment version " + version);
            }
            return new Header(FORMAT_VERSION, in.readUTF());
        }
        throw new IOException("bad segment magic");
    }

    /** 记录体（未压缩）：typeId, gameTime, seq, x, y, z, payloadLen, payload。 */
    public static byte[] encodeRecord(ChronoEvent event) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 + event.data().length);
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(event.type().id());
        out.writeLong(event.gameTime());
        out.writeLong(event.seq());
        out.writeInt(event.x());
        out.writeInt(event.y());
        out.writeInt(event.z());
        out.writeInt(event.data().length);
        out.write(event.data());
        out.flush();
        return bytes.toByteArray();
    }

    public static ChronoEvent decodeRecord(byte[] raw) throws IOException {
        DataInputStream in = new DataInputStream(new java.io.ByteArrayInputStream(raw));
        int typeId = in.readInt();
        EventType type = EventType.byId(typeId);
        if (type == null) {
            throw new IOException("unknown event type " + typeId);
        }
        long gameTime = in.readLong();
        long seq = in.readLong();
        int x = in.readInt();
        int y = in.readInt();
        int z = in.readInt();
        int length = in.readInt();
        if (length < 0 || length > MAX_RECORD_BYTES) {
            throw new IOException("bad payload length " + length);
        }
        byte[] data = new byte[length];
        in.readFully(data);
        return new ChronoEvent(gameTime, seq, type, x, y, z, data);
    }

    public static void writeRecordV2(DataOutputStream out, ChronoEvent event) throws IOException {
        byte[] raw = encodeRecord(event);
        int crc = crc32(raw);
        byte[] compressed = compress(raw);
        out.writeInt(compressed.length);
        out.writeInt(raw.length);
        out.writeInt(crc);
        out.write(compressed);
    }

    public static ChronoEvent readRecordV2(DataInputStream in) throws IOException {
        int compressedLength = in.readInt();
        int rawLength = in.readInt();
        int expectedCrc = in.readInt();
        if (compressedLength < 0 || compressedLength > MAX_RECORD_BYTES
                || rawLength < 0 || rawLength > MAX_RECORD_BYTES) {
            throw new IOException("bad record lengths: compressed=" + compressedLength + " raw=" + rawLength);
        }
        byte[] compressed = new byte[compressedLength];
        in.readFully(compressed);
        byte[] raw = decompress(compressed, rawLength);
        if (crc32(raw) != expectedCrc) {
            throw new IOException("record CRC mismatch");
        }
        return decodeRecord(raw);
    }

    public static byte[] compress(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length);
            byte[] buffer = new byte[4096];
            while (!deflater.finished()) {
                int n = deflater.deflate(buffer);
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }

    public static byte[] decompress(byte[] compressed, int rawLength) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            byte[] out = new byte[rawLength];
            int offset = 0;
            while (offset < rawLength && !inflater.finished()) {
                int n = inflater.inflate(out, offset, rawLength - offset);
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                offset += n;
            }
            if (offset != rawLength) {
                throw new IOException("inflate size mismatch: " + offset + "/" + rawLength);
            }
            return out;
        } catch (DataFormatException e) {
            throw new IOException("bad deflate data", e);
        } finally {
            inflater.end();
        }
    }

    /** 不预先知道解压后长度的解压（用于 body 长度未单独记录的旧快照文件）。 */
    public static byte[] decompress(byte[] compressed) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(compressed);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            while (!inflater.finished()) {
                int n = inflater.inflate(buffer);
                if (n > 0) {
                    out.write(buffer, 0, n);
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break;
                }
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("bad deflate data", e);
        } finally {
            inflater.end();
        }
    }

    public static int crc32(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return (int) crc.getValue();
    }
}
