package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

public final class SnapshotDataPacket {
    public final long regionId;
    public final long gameTime;
    public final byte[] data;

    public SnapshotDataPacket(long regionId, long gameTime, byte[] data) {
        this.regionId = regionId;
        this.gameTime = gameTime;
        this.data = data;
    }

    public static void encode(SnapshotDataPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeLong(message.gameTime);
        buffer.writeByteArray(message.data);
    }

    public static SnapshotDataPacket decode(FriendlyByteBuf buffer) {
        return new SnapshotDataPacket(buffer.readLong(), buffer.readLong(), buffer.readByteArray());
    }

    public static void handle(SnapshotDataPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onSnapshotData(message)));
        context.setPacketHandled(true);
    }
}
