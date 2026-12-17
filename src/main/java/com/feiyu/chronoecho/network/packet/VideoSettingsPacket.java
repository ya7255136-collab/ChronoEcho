package com.feiyu.chronoecho.network.packet;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 阶段 95：视频播放状态（服务器 -> 客户端）。服务端权威：哪个视频、是否播放、播放位置、音量、循环、播放范围（墙）。
 * 客户端据此在本地解码（FFmpeg/JavaCV）并在播放范围里画出来；所有玩家都能看到。
 */
public final class VideoSettingsPacket {
    public final BlockPos pos;
    public final String name;
    public final boolean playing;
    /** 发送时刻的播放位置（毫秒）。 */
    public final long playheadMs;
    /** 发送时刻的服务器系统时间（毫秒），用于客户端估算当前播放位置。 */
    public final long epochMs;
    public final int volume;
    public final boolean loop;
    public final int wallCx;
    public final int wallCy;
    public final int wallCz;
    public final int wallW;
    public final int wallH;
    /** 面向的方向：0 = 南(+Z)，1 = 北(-Z)，2 = 东(+X)，3 = 西(-X)。 */
    public final int wallFacing;
    /** 阶段 97：倍速（百分比 75/100/125）。 */
    public final int speed;

    public VideoSettingsPacket(BlockPos pos, String name, boolean playing, long playheadMs, long epochMs, int volume,
                               boolean loop, int wallCx, int wallCy, int wallCz, int wallW, int wallH, int wallFacing, int speed) {
        this.pos = pos;
        this.name = name == null ? "" : name;
        this.playing = playing;
        this.playheadMs = playheadMs;
        this.epochMs = epochMs;
        this.volume = volume;
        this.loop = loop;
        this.wallCx = wallCx;
        this.wallCy = wallCy;
        this.wallCz = wallCz;
        this.wallW = wallW;
        this.wallH = wallH;
        this.wallFacing = wallFacing;
        this.speed = speed <= 0 ? 100 : speed;
    }

    public static void encode(VideoSettingsPacket message, FriendlyByteBuf buffer) {
        buffer.writeBlockPos(message.pos);
        buffer.writeUtf(message.name, 128);
        buffer.writeBoolean(message.playing);
        buffer.writeLong(message.playheadMs);
        buffer.writeLong(message.epochMs);
        buffer.writeVarInt(message.volume);
        buffer.writeBoolean(message.loop);
        buffer.writeVarInt(message.wallCx);
        buffer.writeVarInt(message.wallCy);
        buffer.writeVarInt(message.wallCz);
        buffer.writeVarInt(message.wallW);
        buffer.writeVarInt(message.wallH);
        buffer.writeVarInt(message.wallFacing);
        buffer.writeVarInt(message.speed);
    }

    public static VideoSettingsPacket decode(FriendlyByteBuf buffer) {
        return new VideoSettingsPacket(buffer.readBlockPos(), buffer.readUtf(128), buffer.readBoolean(),
                buffer.readLong(), buffer.readLong(), buffer.readVarInt(), buffer.readBoolean(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt());
    }

    public static void handle(VideoSettingsPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> com.feiyu.chronoecho.client.ClientPacketHandlers.onVideoSettings(message));
        context.setPacketHandled(true);
    }
}
