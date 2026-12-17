package com.feiyu.chronoecho.network.packet;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** 阶段 98：服务器缺少这个视频文件时，请“正在操作的那位玩家”把他本地的那份传上来。 */
public final class VideoFileUploadRequestPacket {
    public final String name;

    public VideoFileUploadRequestPacket(String name) {
        this.name = name == null ? "" : name;
    }

    public static void encode(VideoFileUploadRequestPacket message, FriendlyByteBuf buffer) {
        buffer.writeUtf(message.name, 128);
    }

    public static VideoFileUploadRequestPacket decode(FriendlyByteBuf buffer) {
        return new VideoFileUploadRequestPacket(buffer.readUtf(128));
    }

    public static void handle(VideoFileUploadRequestPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> com.feiyu.chronoecho.client.ClientPacketHandlers.onVideoFileUploadRequest(message));
        context.setPacketHandled(true);
    }
}
