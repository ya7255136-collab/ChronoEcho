package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public final class HistoryChunkPacket {
    public final long regionId;
    public final int index;
    public final byte[] data;

    public HistoryChunkPacket(long regionId, int index, byte[] data) {
        this.regionId = regionId;
        this.index = index;
        this.data = data;
    }

    public static void encode(HistoryChunkPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeVarInt(message.index);
        buffer.writeByteArray(message.data);
    }

    public static HistoryChunkPacket decode(FriendlyByteBuf buffer) {
        return new HistoryChunkPacket(buffer.readLong(), buffer.readVarInt(), buffer.readByteArray());
    }

    public static void handle(HistoryChunkPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onHistoryChunk(message)));
        context.setPacketHandled(true);
    }
}
