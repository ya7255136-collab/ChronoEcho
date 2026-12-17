package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 服务器 -> 客户端：打开/刷新高级设备界面（阶段 42）。
 * type: 0=全息投影器, 1=时空存储器, 2=区域扩展器。
 */
public final class DeviceScreenDataPacket {
    public static final int TYPE_PROJECTOR = 0;
    public static final int TYPE_STORAGE = 1;
    public static final int TYPE_EXPANDER = 2;

    public final BlockPos pos;
    public final int type;
    public final long regionId;
    public final boolean active;
    public final int radius;
    public final int alphaPercent;
    public final boolean persistent;
    public final int step;
    public final int uses;
    public final int maxUses;
    public final long usedBytes;
    public final long maxBytes;
    public final long dropped;
    public final long written;
    public final boolean autoCleanup;
    public final int minX;
    public final int minY;
    public final int minZ;
    public final int maxX;
    public final int maxY;
    public final int maxZ;
    public final boolean hasRegion;
    /** 阶段 75：绑定区域的记录状态（RegionState 序号；-1 = 无区域）。 */
    public final int regionState;
    /** 阶段 77：存储器界面列出的所有记录区域（每条带 id/范围/状态/快照数/占用）。 */
    public final List<RegionEntry> regions;
    /** 阶段 79：绑定区域的名字（空=未命名）。 */
    public final String regionName;
    /** 阶段 85：投影范围立方体（未设置时全为 0）。 */
    public final int projRangeMinX;
    public final int projRangeMinY;
    public final int projRangeMinZ;
    public final int projRangeMaxX;
    public final int projRangeMaxY;
    public final int projRangeMaxZ;
    /** 阶段 92：投影倒放开关。 */
    public final boolean projectionReverse;

    public static final class RegionEntry {
        public final long id;
        public final String name;
        public final int minX, minY, minZ, maxX, maxY, maxZ;
        public final int state;
        public final int snapshots;
        public final long bytes;

        public RegionEntry(long id, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                           int state, int snapshots, long bytes, String name) {
            this.id = id;
            this.name = name == null ? "" : name;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.state = state;
            this.snapshots = snapshots;
            this.bytes = bytes;
        }
    }

    public DeviceScreenDataPacket(BlockPos pos, int type, long regionId, boolean active,
                                  int radius, int alphaPercent, boolean persistent,
                                  int step, int uses, int maxUses,
                                  long usedBytes, long maxBytes, long dropped, long written, boolean autoCleanup,
                                  boolean hasRegion, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                                  int regionState, List<RegionEntry> regions, String regionName,
                                  int projRangeMinX, int projRangeMinY, int projRangeMinZ,
                                  int projRangeMaxX, int projRangeMaxY, int projRangeMaxZ,
                                  boolean projectionReverse) {
        this.pos = pos;
        this.type = type;
        this.regionId = regionId;
        this.active = active;
        this.radius = radius;
        this.alphaPercent = alphaPercent;
        this.persistent = persistent;
        this.step = step;
        this.uses = uses;
        this.maxUses = maxUses;
        this.usedBytes = usedBytes;
        this.maxBytes = maxBytes;
        this.dropped = dropped;
        this.written = written;
        this.autoCleanup = autoCleanup;
        this.hasRegion = hasRegion;
        this.regionState = regionState;
        this.regions = regions == null ? List.of() : regions;
        this.regionName = regionName == null ? "" : regionName;
        this.projRangeMinX = projRangeMinX;
        this.projRangeMinY = projRangeMinY;
        this.projRangeMinZ = projRangeMinZ;
        this.projRangeMaxX = projRangeMaxX;
        this.projRangeMaxY = projRangeMaxY;
        this.projRangeMaxZ = projRangeMaxZ;
        this.projectionReverse = projectionReverse;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    public static void encode(DeviceScreenDataPacket message, FriendlyByteBuf buffer) {
        buffer.writeBlockPos(message.pos);
        buffer.writeVarInt(message.type);
        buffer.writeLong(message.regionId);
        buffer.writeBoolean(message.active);
        buffer.writeVarInt(message.radius);
        buffer.writeVarInt(message.alphaPercent);
        buffer.writeBoolean(message.persistent);
        buffer.writeVarInt(message.step);
        buffer.writeVarInt(message.uses);
        buffer.writeVarInt(message.maxUses);
        buffer.writeLong(message.usedBytes);
        buffer.writeLong(message.maxBytes);
        buffer.writeLong(message.dropped);
        buffer.writeLong(message.written);
        buffer.writeBoolean(message.autoCleanup);
        buffer.writeBoolean(message.hasRegion);
        buffer.writeVarInt(message.minX);
        buffer.writeVarInt(message.minY);
        buffer.writeVarInt(message.minZ);
        buffer.writeVarInt(message.maxX);
        buffer.writeVarInt(message.maxY);
        buffer.writeVarInt(message.maxZ);
        buffer.writeVarInt(message.regionState);
        buffer.writeVarInt(message.regions.size());
        for (RegionEntry entry : message.regions) {
            buffer.writeLong(entry.id);
            buffer.writeVarInt(entry.minX);
            buffer.writeVarInt(entry.minY);
            buffer.writeVarInt(entry.minZ);
            buffer.writeVarInt(entry.maxX);
            buffer.writeVarInt(entry.maxY);
            buffer.writeVarInt(entry.maxZ);
            buffer.writeVarInt(entry.state);
            buffer.writeVarInt(entry.snapshots);
            buffer.writeLong(entry.bytes);
            buffer.writeUtf(entry.name, 64);
        }
        buffer.writeUtf(message.regionName, 64);
        buffer.writeVarInt(message.projRangeMinX);
        buffer.writeVarInt(message.projRangeMinY);
        buffer.writeVarInt(message.projRangeMinZ);
        buffer.writeVarInt(message.projRangeMaxX);
        buffer.writeVarInt(message.projRangeMaxY);
        buffer.writeVarInt(message.projRangeMaxZ);
        buffer.writeBoolean(message.projectionReverse);
    }

    public static DeviceScreenDataPacket decode(FriendlyByteBuf buffer) {
        DeviceScreenDataPacket base = new DeviceScreenDataPacket(buffer.readBlockPos(), buffer.readVarInt(),
                buffer.readLong(), buffer.readBoolean(), buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readLong(), buffer.readLong(), buffer.readLong(), buffer.readLong(), buffer.readBoolean(),
                buffer.readBoolean(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), List.of(), "",
                0, 0, 0, 0, 0, 0, false);
        int count = buffer.readVarInt();
        List<RegionEntry> entries = new ArrayList<>(Math.max(0, Math.min(count, 256)));
        for (int i = 0; i < count; i++) {
            entries.add(new RegionEntry(buffer.readLong(), buffer.readVarInt(), buffer.readVarInt(),
                    buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                    buffer.readVarInt(), buffer.readVarInt(), buffer.readLong(), buffer.readUtf(64)));
        }
        String regionName = buffer.readUtf(64);
        return new DeviceScreenDataPacket(base.pos, base.type, base.regionId, base.active, base.radius,
                base.alphaPercent, base.persistent, base.step, base.uses, base.maxUses,
                base.usedBytes, base.maxBytes, base.dropped, base.written, base.autoCleanup,
                base.hasRegion, base.minX, base.minY, base.minZ, base.maxX, base.maxY, base.maxZ,
                base.regionState, entries, regionName,
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean());
    }

    public static void handle(DeviceScreenDataPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.openDeviceScreen(message)));
        context.setPacketHandled(true);
    }
}
