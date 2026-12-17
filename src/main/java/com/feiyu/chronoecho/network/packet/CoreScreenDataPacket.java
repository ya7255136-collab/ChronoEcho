package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import com.feiyu.chronoecho.region.RegionRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务器 -> 客户端：打开/刷新记录核心界面。
 */
public final class CoreScreenDataPacket {
    public final long regionId;
    public final int state;
    public final BlockPos core;
    public final int minX;
    public final int minY;
    public final int minZ;
    public final int maxX;
    public final int maxY;
    public final int maxZ;
    public final long createdAt;

    public CoreScreenDataPacket(long regionId, int state, BlockPos core,
                                int minX, int minY, int minZ, int maxX, int maxY, int maxZ, long createdAt) {
        this.regionId = regionId;
        this.state = state;
        this.core = core;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.createdAt = createdAt;
    }

    public static CoreScreenDataPacket from(RegionRecord region) {
        return new CoreScreenDataPacket(region.id(), region.state().ordinal(), region.core(),
                region.bounds().minX(), region.bounds().minY(), region.bounds().minZ(),
                region.bounds().maxX(), region.bounds().maxY(), region.bounds().maxZ(),
                region.createdAt());
    }

    public static void encode(CoreScreenDataPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeVarInt(message.state);
        buffer.writeBlockPos(message.core);
        buffer.writeVarInt(message.minX);
        buffer.writeVarInt(message.minY);
        buffer.writeVarInt(message.minZ);
        buffer.writeVarInt(message.maxX);
        buffer.writeVarInt(message.maxY);
        buffer.writeVarInt(message.maxZ);
        buffer.writeLong(message.createdAt);
    }

    public static CoreScreenDataPacket decode(FriendlyByteBuf buffer) {
        return new CoreScreenDataPacket(buffer.readLong(), buffer.readVarInt(), buffer.readBlockPos(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readLong());
    }

    public static void handle(CoreScreenDataPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.openCoreScreen(message)));
        context.setPacketHandled(true);
    }
}
