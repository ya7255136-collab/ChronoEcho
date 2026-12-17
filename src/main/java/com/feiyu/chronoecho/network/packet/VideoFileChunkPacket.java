package com.feiyu.chronoecho.network.packet;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** 阶段 98：服务器 → 客户端，视频文件的一块（1.5KB~16KB 一块）。 */
public final class VideoFileChunkPacket {
    public final String name;
    public final int total;
    public final int offset;
    public final byte[] data;

    public VideoFileChunkPacket(String name, int total, int offset, byte[] data) {
        this.name = name == null ? "" : name;
        this.total = total;
        this.offset = offset;
        this.data = data == null ? new byte[0] : data;
    }

    public static void encode(VideoFileChunkPacket message, FriendlyByteBuf buffer) {
        buffer.writeUtf(message.name, 128);
        buffer.writeVarInt(message.total);
        buffer.writeVarInt(message.offset);
        buffer.writeByteArray(message.data);
    }

    public static VideoFileChunkPacket decode(FriendlyByteBuf buffer) {
        return new VideoFileChunkPacket(buffer.readUtf(128), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readByteArray());
    }

    public static void handle(VideoFileChunkPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> com.feiyu.chronoecho.client.ClientPacketHandlers.onVideoFileChunk(message));
        context.setPacketHandled(true);
    }
}
