package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务器 -> 客户端：请求显示某区域边界（阶段 74）。
 * 客户端用淡蓝色线条在世界里画边界线框（30 秒），替代原来又短又不明显的 END_ROD 粒子。
 */
public final class RegionBoundaryPacket {
    public final int minX;
    public final int minY;
    public final int minZ;
    public final int maxX;
    public final int maxY;
    public final int maxZ;
    /** 阶段 78：true=显示边界（无时间限制，直到关闭）；false=关闭边界。 */
    public final boolean show;

    public RegionBoundaryPacket(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this(minX, minY, minZ, maxX, maxY, maxZ, true);
    }

    public RegionBoundaryPacket(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean show) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.show = show;
    }

    public static void encode(RegionBoundaryPacket message, FriendlyByteBuf buffer) {
        buffer.writeInt(message.minX);
        buffer.writeInt(message.minY);
        buffer.writeInt(message.minZ);
        buffer.writeInt(message.maxX);
        buffer.writeInt(message.maxY);
        buffer.writeInt(message.maxZ);
        buffer.writeBoolean(message.show);
    }

    public static RegionBoundaryPacket decode(FriendlyByteBuf buffer) {
        return new RegionBoundaryPacket(buffer.readInt(), buffer.readInt(), buffer.readInt(),
                buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readBoolean());
    }

    public static void handle(RegionBoundaryPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onRegionBoundary(message)));
        context.setPacketHandled(true);
    }
}
