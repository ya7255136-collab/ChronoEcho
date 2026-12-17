package com.feiyu.chronoecho.snapshot;

import com.feiyu.chronoecho.storage.EventCodec;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 区域快照文件（.chs）读写：头部为固定摘要（可直接列出），主体压缩存放方块调色板/索引、
 * 实体状态与容器状态。
 */
public final class SnapshotStore {
    public static final byte[] MAGIC = {'C', 'H', 'S', '2'};
    public static final int VERSION = 2;

    public record Summary(long regionId, String dimension, long gameTime, int volume, boolean complete,
                          int paletteSize, int entityCount, int containerCount) {
    }

    private SnapshotStore() {
    }

    public static void write(Path root, SnapshotData data) throws IOException {
        Map<Integer, Integer> palette = new LinkedHashMap<>();
        for (int state : data.states) {
            palette.putIfAbsent(state, palette.size());
        }
        ByteArrayOutputStream bodyBytes = new ByteArrayOutputStream();
        DataOutputStream body = new DataOutputStream(bodyBytes);
        body.writeInt(data.minX);
        body.writeInt(data.minY);
        body.writeInt(data.minZ);
        body.writeInt(data.maxX);
        body.writeInt(data.maxY);
        body.writeInt(data.maxZ);
        for (Integer stateId : palette.keySet()) {
            body.writeInt(stateId);
        }
        for (int state : data.states) {
            writeVarInt(body, palette.get(state));
        }
        body.writeInt(data.entities.size());
        for (SnapshotData.EntityState entity : data.entities) {
            body.writeLong(entity.uuid().getMostSignificantBits());
            body.writeLong(entity.uuid().getLeastSignificantBits());
            body.writeUTF(entity.type());
            body.writeDouble(entity.x());
            body.writeDouble(entity.y());
            body.writeDouble(entity.z());
            body.writeFloat(entity.yaw());
            body.writeFloat(entity.pitch());
        }
        body.writeInt(data.containers.size());
        for (SnapshotData.ContainerState container : data.containers) {
            body.writeLong(container.packedPos());
            body.writeInt(container.items().size());
            for (SnapshotData.ItemEntry item : container.items()) {
                body.writeUTF(item.itemId());
                body.writeInt(item.count());
            }
        }
        body.flush();
        byte[] raw = bodyBytes.toByteArray();
        int crc = EventCodec.crc32(raw);
        byte[] compressed = EventCodec.compress(raw);

        Path dir = root.resolve("regions").resolve("region_" + data.regionId).resolve("snapshots");
        Files.createDirectories(dir);
        Path file = dir.resolve("snap_" + data.gameTime + ".chs");
        ByteArrayOutputStream fileBytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(fileBytes);
        out.write(MAGIC);
        out.writeInt(VERSION);
        out.writeLong(data.regionId);
        out.writeUTF(data.dimension);
        out.writeLong(data.gameTime);
        out.writeInt(data.states.length);
        out.writeBoolean(data.complete);
        out.writeInt(palette.size());
        out.writeInt(data.entities.size());
        out.writeInt(data.containers.size());
        out.writeInt(crc);
        out.writeInt(compressed.length);
        out.write(compressed);
        out.flush();

        Path temp = dir.resolve(file.getFileName() + ".tmp");
        Files.write(temp, fileBytes.toByteArray());
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static Summary readSummary(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (!Arrays.equals(magic, MAGIC)) {
                throw new IOException("bad snapshot magic");
            }
            int version = in.readInt();
            if (version != VERSION) {
                throw new IOException("unsupported snapshot version " + version);
            }
            long regionId = in.readLong();
            String dimension = in.readUTF();
            long gameTime = in.readLong();
            int volume = in.readInt();
            boolean complete = in.readBoolean();
            int paletteSize = in.readInt();
            int entityCount = in.readInt();
            int containerCount = in.readInt();
            return new Summary(regionId, dimension, gameTime, volume, complete, paletteSize, entityCount, containerCount);
        }
    }

    public static SnapshotData read(Path file) throws IOException {
        return read(Files.readAllBytes(file));
    }

    /** 完整读取快照文件（客户端从网络收到的字节也走这里）。 */
    public static SnapshotData read(byte[] fileBytes) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(fileBytes))) {
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (!Arrays.equals(magic, MAGIC)) {
                throw new IOException("bad snapshot magic");
            }
            int version = in.readInt();
            if (version != VERSION) {
                throw new IOException("unsupported snapshot version " + version);
            }
            long regionId = in.readLong();
            String dimension = in.readUTF();
            long gameTime = in.readLong();
            int volume = in.readInt();
            boolean complete = in.readBoolean();
            int paletteSize = in.readInt();
            int entityCount = in.readInt();
            int containerCount = in.readInt();
            int expectedCrc = in.readInt();
            int compressedLength = in.readInt();
            byte[] compressed = new byte[compressedLength];
            in.readFully(compressed);
            byte[] raw = EventCodec.decompress(compressed);
            if (EventCodec.crc32(raw) != expectedCrc) {
                throw new IOException("snapshot body CRC mismatch");
            }
            DataInputStream body = new DataInputStream(new ByteArrayInputStream(raw));
            int minX = body.readInt();
            int minY = body.readInt();
            int minZ = body.readInt();
            int maxX = body.readInt();
            int maxY = body.readInt();
            int maxZ = body.readInt();
            int[] palette = new int[paletteSize];
            for (int i = 0; i < paletteSize; i++) {
                palette[i] = body.readInt();
            }
            int[] states = new int[volume];
            for (int i = 0; i < volume; i++) {
                int paletteIndex = readVarInt(body);
                states[i] = paletteIndex >= 0 && paletteIndex < paletteSize ? palette[paletteIndex] : -1;
            }
            int bodyEntityCount = body.readInt();
            List<SnapshotData.EntityState> entities = new ArrayList<>(bodyEntityCount);
            for (int i = 0; i < bodyEntityCount; i++) {
                java.util.UUID uuid = new java.util.UUID(body.readLong(), body.readLong());
                String type = body.readUTF();
                double x = body.readDouble();
                double y = body.readDouble();
                double z = body.readDouble();
                float yaw = body.readFloat();
                float pitch = body.readFloat();
                entities.add(new SnapshotData.EntityState(uuid, type, x, y, z, yaw, pitch));
            }
            int bodyContainerCount = body.readInt();
            List<SnapshotData.ContainerState> containers = new ArrayList<>(bodyContainerCount);
            for (int i = 0; i < bodyContainerCount; i++) {
                long packedPos = body.readLong();
                int itemCount = body.readInt();
                List<SnapshotData.ItemEntry> items = new ArrayList<>(itemCount);
                for (int j = 0; j < itemCount; j++) {
                    items.add(new SnapshotData.ItemEntry(body.readUTF(), body.readInt()));
                }
                containers.add(new SnapshotData.ContainerState(packedPos, items));
            }
            return new SnapshotData(regionId, dimension, gameTime, minX, minY, minZ, maxX, maxY, maxZ,
                    complete, states, entities, containers);
        }
    }

    private static int readVarInt(DataInputStream in) throws IOException {
        int result = 0;
        int shift = 0;
        while (true) {
            int b = in.readUnsignedByte();
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
            shift += 7;
            if (shift > 35) {
                throw new IOException("bad varint");
            }
        }
    }

    public static void writeVarInt(DataOutputStream out, int value) throws IOException {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.writeByte((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.writeByte(v);
    }
}
