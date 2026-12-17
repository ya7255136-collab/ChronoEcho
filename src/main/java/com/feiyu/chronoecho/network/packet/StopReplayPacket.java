package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** 服务器 -> 客户端：停止当前回放/投影显示。 */
public final class StopReplayPacket {
    public static void encode(StopReplayPacket message, FriendlyByteBuf buffer) {
    }

    public static StopReplayPacket decode(FriendlyByteBuf buffer) {
        return new StopReplayPacket();
    }

    public static void handle(StopReplayPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onStopReplay()));
        context.setPacketHandled(true);
    }
}
