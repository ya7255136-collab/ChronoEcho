package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.server.VideoActions;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 阶段 98：客户端本地没有这个视频文件时，向服务器请求。
 * 服务器把自己的 chronoecho/videos/&lt;name&gt; 分块发过来（VideoFileChunkPacket），客户端拼好后再解码。
 */
public final class VideoFileRequestPacket {
    public final String name;

    public VideoFileRequestPacket(String name) {
        this.name = name == null ? "" : name;
    }

    public static void encode(VideoFileRequestPacket message, FriendlyByteBuf buffer) {
        buffer.writeUtf(message.name, 128);
    }

    public static VideoFileRequestPacket decode(FriendlyByteBuf buffer) {
        return new VideoFileRequestPacket(buffer.readUtf(128));
    }

    public static void handle(VideoFileRequestPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender != null) {
                VideoActions.serveVideoFile(sender, message.name);
            }
        });
        context.setPacketHandled(true);
    }
}
