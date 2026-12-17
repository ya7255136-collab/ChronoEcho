package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务器 -> 客户端：全息投影器参数（阶段 42）。
 * active=false 时客户端清除投影限制（半径/透明度倍率恢复默认）。
 */
public final class ProjectionSettingsPacket {
    public final BlockPos pos;
    public final long regionId;
    public final boolean active;
    public final int radius;
    public final int alphaPercent;
    public final boolean persistent;
    /** 阶段 85：投影范围立方体（紫框）；min==max 表示未设置（不限）。 */
    public final int rangeMinX;
    public final int rangeMinY;
    public final int rangeMinZ;
    public final int rangeMaxX;
    public final int rangeMaxY;
    public final int rangeMaxZ;

    public ProjectionSettingsPacket(BlockPos pos, long regionId, boolean active,
                                    int radius, int alphaPercent, boolean persistent) {
        this(pos, regionId, active, radius, alphaPercent, persistent, 0, 0, 0, 0, 0, 0);
    }

    public ProjectionSettingsPacket(BlockPos pos, long regionId, boolean active,
                                    int radius, int alphaPercent, boolean persistent,
                                    int rangeMinX, int rangeMinY, int rangeMinZ,
                                    int rangeMaxX, int rangeMaxY, int rangeMaxZ) {
        this.pos = pos;
        this.regionId = regionId;
        this.active = active;
        this.radius = radius;
        this.alphaPercent = alphaPercent;
        this.persistent = persistent;
        this.rangeMinX = rangeMinX;
        this.rangeMinY = rangeMinY;
        this.rangeMinZ = rangeMinZ;
        this.rangeMaxX = rangeMaxX;
        this.rangeMaxY = rangeMaxY;
        this.rangeMaxZ = rangeMaxZ;
    }

    public static void encode(ProjectionSettingsPacket message, FriendlyByteBuf buffer) {
        buffer.writeBlockPos(message.pos);
        buffer.writeLong(message.regionId);
        buffer.writeBoolean(message.active);
        buffer.writeVarInt(message.radius);
        buffer.writeVarInt(message.alphaPercent);
        buffer.writeBoolean(message.persistent);
        buffer.writeVarInt(message.rangeMinX);
        buffer.writeVarInt(message.rangeMinY);
        buffer.writeVarInt(message.rangeMinZ);
        buffer.writeVarInt(message.rangeMaxX);
        buffer.writeVarInt(message.rangeMaxY);
        buffer.writeVarInt(message.rangeMaxZ);
    }

    public static ProjectionSettingsPacket decode(FriendlyByteBuf buffer) {
        return new ProjectionSettingsPacket(buffer.readBlockPos(), buffer.readLong(), buffer.readBoolean(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt());
    }

    public static void handle(ProjectionSettingsPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onProjectionSettings(message)));
        context.setPacketHandled(true);
    }
}
