package com.feiyu.chronoecho.network.packet;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/** 阶段 98：服务器告诉客户端“这个视频文件现在服务器有了”（其他人可以来下）。 */
public final class VideoFileAvailablePacket {
    public final String name;

    public VideoFileAvailablePacket(String name) {
        this.name = name == null ? "" : name;
    }

    public static void encode(VideoFileAvailablePacket message, FriendlyByteBuf buffer) {
        buffer.writeUtf(message.name, 128);
    }

    public static VideoFileAvailablePacket decode(FriendlyByteBuf buffer) {
        return new VideoFileAvailablePacket(buffer.readUtf(128));
    }

    public static void handle(VideoFileAvailablePacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> com.feiyu.chronoecho.client.ClientPacketHandlers.onVideoFileAvailable(message));
        context.setPacketHandled(true);
    }
}
