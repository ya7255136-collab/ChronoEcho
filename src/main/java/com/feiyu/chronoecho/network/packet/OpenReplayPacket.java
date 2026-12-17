package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务器 -> 客户端：打开回放终端界面。
 */
public final class OpenReplayPacket {
    public final long regionId;
    public final String dimension;

    public OpenReplayPacket(long regionId, String dimension) {
        this.regionId = regionId;
        this.dimension = dimension;
    }

    public static void encode(OpenReplayPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeUtf(message.dimension);
    }

    public static OpenReplayPacket decode(FriendlyByteBuf buffer) {
        return new OpenReplayPacket(buffer.readLong(), buffer.readUtf());
    }

    public static void handle(OpenReplayPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.openReplayScreen(message)));
        context.setPacketHandled(true);
    }
}
