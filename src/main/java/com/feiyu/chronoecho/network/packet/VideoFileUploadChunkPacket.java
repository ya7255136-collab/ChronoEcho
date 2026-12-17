package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.server.VideoActions;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** 阶段 98：客户端 -> 服务器，上传视频文件的一块。 */
public final class VideoFileUploadChunkPacket {
    public final String name;
    public final int total;
    public final int offset;
    public final byte[] data;

    public VideoFileUploadChunkPacket(String name, int total, int offset, byte[] data) {
        this.name = name == null ? "" : name;
        this.total = total;
        this.offset = offset;
        this.data = data == null ? new byte[0] : data;
    }

    public static void encode(VideoFileUploadChunkPacket message, FriendlyByteBuf buffer) {
        buffer.writeUtf(message.name, 128);
        buffer.writeVarInt(message.total);
        buffer.writeVarInt(message.offset);
        buffer.writeByteArray(message.data);
    }

    public static VideoFileUploadChunkPacket decode(FriendlyByteBuf buffer) {
        return new VideoFileUploadChunkPacket(buffer.readUtf(128), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readByteArray());
    }

    public static void handle(VideoFileUploadChunkPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender != null) {
                VideoActions.acceptUpload(sender, message.name, message.total, message.offset, message.data);
            }
        });
        context.setPacketHandled(true);
    }
}
