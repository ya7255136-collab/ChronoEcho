package com.feiyu.chronoecho.network;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.feiyu.chronoecho.network.packet.AnalysisRequestPacket;
import com.feiyu.chronoecho.network.packet.AnalysisResponsePacket;
import com.feiyu.chronoecho.network.packet.BookmarkActionPacket;
import com.feiyu.chronoecho.network.packet.BookmarkListPacket;
import com.feiyu.chronoecho.network.packet.CoreActionPacket;
import com.feiyu.chronoecho.network.packet.CoreScreenDataPacket;
import com.feiyu.chronoecho.network.packet.DeviceActionPacket;
import com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket;
import com.feiyu.chronoecho.network.packet.ProjectionSettingsPacket;
import com.feiyu.chronoecho.network.packet.ProjectionStatePacket;
import com.feiyu.chronoecho.network.packet.RegionBoundaryPacket;
import com.feiyu.chronoecho.network.packet.RenameRegionPacket;
import com.feiyu.chronoecho.network.packet.ZoneSelectPacket;
import com.feiyu.chronoecho.network.packet.HistoryChunkPacket;
import com.feiyu.chronoecho.network.packet.HistoryMetaPacket;
import com.feiyu.chronoecho.network.packet.HistoryRequestPacket;
import com.feiyu.chronoecho.network.packet.OpenReplayPacket;
import com.feiyu.chronoecho.network.packet.SnapshotDataPacket;
import com.feiyu.chronoecho.network.packet.SnapshotRequestPacket;
import com.feiyu.chronoecho.network.packet.StopReplayPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

public final class NetworkHandler {
    private static final String PROTOCOL_VERSION = "2";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(ChronoEchoMod.MODID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    private static int nextMessageId = 0;

    private NetworkHandler() {
    }

    public static void register() {
        CHANNEL.registerMessage(nextMessageId++, CoreActionPacket.class,
                CoreActionPacket::encode, CoreActionPacket::decode, CoreActionPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, CoreScreenDataPacket.class,
                CoreScreenDataPacket::encode, CoreScreenDataPacket::decode, CoreScreenDataPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, OpenReplayPacket.class,
                OpenReplayPacket::encode, OpenReplayPacket::decode, OpenReplayPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, HistoryRequestPacket.class,
                HistoryRequestPacket::encode, HistoryRequestPacket::decode, HistoryRequestPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, HistoryMetaPacket.class,
                HistoryMetaPacket::encode, HistoryMetaPacket::decode, HistoryMetaPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, HistoryChunkPacket.class,
                HistoryChunkPacket::encode, HistoryChunkPacket::decode, HistoryChunkPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, SnapshotRequestPacket.class,
                SnapshotRequestPacket::encode, SnapshotRequestPacket::decode, SnapshotRequestPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, SnapshotDataPacket.class,
                SnapshotDataPacket::encode, SnapshotDataPacket::decode, SnapshotDataPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, RegionBoundaryPacket.class,
                RegionBoundaryPacket::encode, RegionBoundaryPacket::decode, RegionBoundaryPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, ZoneSelectPacket.class,
                ZoneSelectPacket::encode, ZoneSelectPacket::decode, ZoneSelectPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, RenameRegionPacket.class,
                RenameRegionPacket::encode, RenameRegionPacket::decode, RenameRegionPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, StopReplayPacket.class,
                StopReplayPacket::encode, StopReplayPacket::decode, StopReplayPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, AnalysisRequestPacket.class,
                AnalysisRequestPacket::encode, AnalysisRequestPacket::decode, AnalysisRequestPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, AnalysisResponsePacket.class,
                AnalysisResponsePacket::encode, AnalysisResponsePacket::decode, AnalysisResponsePacket::handle);
        CHANNEL.registerMessage(nextMessageId++, BookmarkActionPacket.class,
                BookmarkActionPacket::encode, BookmarkActionPacket::decode, BookmarkActionPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, BookmarkListPacket.class,
                BookmarkListPacket::encode, BookmarkListPacket::decode, BookmarkListPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, DeviceActionPacket.class,
                DeviceActionPacket::encode, DeviceActionPacket::decode, DeviceActionPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, DeviceScreenDataPacket.class,
                DeviceScreenDataPacket::encode, DeviceScreenDataPacket::decode, DeviceScreenDataPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, ProjectionSettingsPacket.class,
                ProjectionSettingsPacket::encode, ProjectionSettingsPacket::decode, ProjectionSettingsPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, ProjectionStatePacket.class,
                ProjectionStatePacket::encode, ProjectionStatePacket::decode, ProjectionStatePacket::handle);
        // 阶段 95：视频播放（控制/状态）
        CHANNEL.registerMessage(nextMessageId++, com.feiyu.chronoecho.network.packet.VideoActionPacket.class,
                com.feiyu.chronoecho.network.packet.VideoActionPacket::encode,
                com.feiyu.chronoecho.network.packet.VideoActionPacket::decode,
                com.feiyu.chronoecho.network.packet.VideoActionPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, com.feiyu.chronoecho.network.packet.VideoSettingsPacket.class,
                com.feiyu.chronoecho.network.packet.VideoSettingsPacket::encode,
                com.feiyu.chronoecho.network.packet.VideoSettingsPacket::decode,
                com.feiyu.chronoecho.network.packet.VideoSettingsPacket::handle);
        // 阶段 98：服务器 → 客户端传输视频文件（客户端缺文件时请求）
        CHANNEL.registerMessage(nextMessageId++, com.feiyu.chronoecho.network.packet.VideoFileRequestPacket.class,
                com.feiyu.chronoecho.network.packet.VideoFileRequestPacket::encode,
                com.feiyu.chronoecho.network.packet.VideoFileRequestPacket::decode,
                com.feiyu.chronoecho.network.packet.VideoFileRequestPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, com.feiyu.chronoecho.network.packet.VideoFileChunkPacket.class,
                com.feiyu.chronoecho.network.packet.VideoFileChunkPacket::encode,
                com.feiyu.chronoecho.network.packet.VideoFileChunkPacket::decode,
                com.feiyu.chronoecho.network.packet.VideoFileChunkPacket::handle);
        // 阶段 98：玩家本地有、服务器没有的视频 → 玩家上传给服务器，再由服务器发给其他玩家
        CHANNEL.registerMessage(nextMessageId++, com.feiyu.chronoecho.network.packet.VideoFileUploadRequestPacket.class,
                com.feiyu.chronoecho.network.packet.VideoFileUploadRequestPacket::encode,
                com.feiyu.chronoecho.network.packet.VideoFileUploadRequestPacket::decode,
                com.feiyu.chronoecho.network.packet.VideoFileUploadRequestPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, com.feiyu.chronoecho.network.packet.VideoFileUploadChunkPacket.class,
                com.feiyu.chronoecho.network.packet.VideoFileUploadChunkPacket::encode,
                com.feiyu.chronoecho.network.packet.VideoFileUploadChunkPacket::decode,
                com.feiyu.chronoecho.network.packet.VideoFileUploadChunkPacket::handle);
        CHANNEL.registerMessage(nextMessageId++, com.feiyu.chronoecho.network.packet.VideoFileAvailablePacket.class,
                com.feiyu.chronoecho.network.packet.VideoFileAvailablePacket::encode,
                com.feiyu.chronoecho.network.packet.VideoFileAvailablePacket::decode,
                com.feiyu.chronoecho.network.packet.VideoFileAvailablePacket::handle);
    }

    public static void sendToPlayer(ServerPlayer player, Object message) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), message);
    }

    public static void sendToServer(Object message) {
        CHANNEL.sendToServer(message);
    }
}
