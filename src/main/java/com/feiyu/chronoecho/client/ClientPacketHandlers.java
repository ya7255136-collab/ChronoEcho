package com.feiyu.chronoecho.client;

import com.feiyu.chronoecho.client.screen.CoreScreen;
import com.feiyu.chronoecho.client.screen.AnalysisScreen;
import com.feiyu.chronoecho.client.screen.DeviceScreen;
import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.client.screen.ReplayScreen;
import com.feiyu.chronoecho.network.packet.DeviceScreenDataPacket;
import com.feiyu.chronoecho.network.packet.ProjectionSettingsPacket;
import com.feiyu.chronoecho.network.packet.ProjectionStatePacket;
import com.feiyu.chronoecho.network.packet.RegionBoundaryPacket;
import com.feiyu.chronoecho.network.packet.CoreScreenDataPacket;
import com.feiyu.chronoecho.network.packet.BookmarkListPacket;
import com.feiyu.chronoecho.network.packet.AnalysisResponsePacket;
import com.feiyu.chronoecho.network.packet.HistoryChunkPacket;
import com.feiyu.chronoecho.network.packet.HistoryMetaPacket;
import com.feiyu.chronoecho.network.packet.OpenReplayPacket;
import com.feiyu.chronoecho.network.packet.SnapshotDataPacket;
import net.minecraft.client.Minecraft;

public final class ClientPacketHandlers {
    private ClientPacketHandlers() {
    }

    public static void openCoreScreen(CoreScreenDataPacket message) {
        Minecraft.getInstance().setScreen(new CoreScreen(message));
    }

    public static void openReplayScreen(OpenReplayPacket message) {
        // 打开回放终端（命令/同步房间）：镜头交给回放控制，不再是被动投影。
        ReplayClientController.get().setProjectionOnly(false);
        // 阶段 73：重新打开终端时自由镜头从真实玩家当前位置/朝向起步（ESC 关界面后玩家可能已经走开）。
        com.feiyu.chronoecho.client.replay.ReplayCameraController.get().reinitAtPlayer();
        Minecraft.getInstance().setScreen(new ReplayScreen(message.regionId));
    }

    public static void openDeviceScreen(DeviceScreenDataPacket message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof DeviceScreen screen && screen.data().pos.equals(message.pos)) {
            screen.updateData(message);
        } else if (mc.screen instanceof com.feiyu.chronoecho.client.screen.StorageScreen storage
                && storage.pos().equals(message.pos)) {
            storage.updateData(message);
        } else {
            mc.setScreen(new DeviceScreen(message));
        }
    }

    public static void onProjectionSettings(ProjectionSettingsPacket message) {
        // 阶段 75：每个投影仪一份独立控制器（多投影互不影响、各自播放自己的区域）。
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.onSettings(message);
        // 阶段 90：投影一轮结束（active=false）时，若正开着这个投影仪的界面，刷新一次让“投影状态”变回 关。
        if (!message.active) {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc.screen instanceof com.feiyu.chronoecho.client.screen.DeviceScreen screen
                    && screen.data().pos.equals(message.pos)) {
                com.feiyu.chronoecho.network.NetworkHandler.sendToServer(
                        new com.feiyu.chronoecho.network.packet.DeviceActionPacket(message.pos,
                                com.feiyu.chronoecho.network.packet.DeviceActionPacket.STORAGE_REFRESH));
            }
        }
    }

    public static void onProjectionState(ProjectionStatePacket message) {
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.onState(message);
    }

    public static void onRegionBoundary(RegionBoundaryPacket message) {
        if (message.show) {
            com.feiyu.chronoecho.client.RegionBoundaryRenderer.show(message.minX, message.minY, message.minZ,
                    message.maxX, message.maxY, message.maxZ);
        } else {
            com.feiyu.chronoecho.client.RegionBoundaryRenderer.hide();
        }
    }

    public static void onHistoryMeta(HistoryMetaPacket message) {
        ReplayClientController.get().onMeta(message);
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.dispatchMeta(message);
    }

    public static void onHistoryChunk(HistoryChunkPacket message) {
        ReplayClientController.get().onChunk(message);
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.dispatchChunk(message);
    }

    public static void onSnapshotData(SnapshotDataPacket message) {
        ReplayClientController.get().onSnapshotData(message);
        com.feiyu.chronoecho.client.replay.ProjectionClientManager.dispatchSnapshot(message);
    }

    public static void onStopReplay() {
        ReplayClientController.get().clear();
        com.feiyu.chronoecho.client.replay.ReplayCameraController.get().reset();
        // 阶段 68：投影器停止（离开范围/关闭/破坏）时，把停留在回放相关界面上的玩家退回世界，
        // 否则 ReplayScreen 会留在“正在加载历史……”并重新请求历史（常驻投影离开 40 格后实测到的粗糙点）。
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null
                && mc.screen.getClass().getName().startsWith("com.feiyu.chronoecho.client.screen.")
                && !(mc.screen instanceof com.feiyu.chronoecho.client.screen.CoreScreen)
                && !(mc.screen instanceof com.feiyu.chronoecho.client.screen.DeviceScreen)) {
            mc.setScreen(null);
        }
    }

    public static void onAnalysis(AnalysisResponsePacket message) {
        ReplayClientController.get().setAnalysis(message.kind, message.regionId, message.lines,
                message.highlights);
        Minecraft.getInstance().setScreen(new AnalysisScreen(message.regionId));
    }

    public static void onBookmarkList(BookmarkListPacket message) {
        ReplayClientController controller = ReplayClientController.get();
        if (controller.isActive() && controller.getRegionId() == message.regionId) {
            controller.setBookmarks(message.bookmarks);
        }
    }

    /** 阶段 95：视频播放状态（服务器广播）。 */
    public static void onVideoSettings(com.feiyu.chronoecho.network.packet.VideoSettingsPacket message) {
        com.feiyu.chronoecho.client.video.VideoClientManager.onSettings(message);
    }

    public static void onVideoFileChunk(com.feiyu.chronoecho.network.packet.VideoFileChunkPacket message) {
        com.feiyu.chronoecho.client.video.VideoClientManager.onFileChunk(message.name, message.total, message.offset,
                message.data);
    }

    public static void onVideoFileUploadRequest(com.feiyu.chronoecho.network.packet.VideoFileUploadRequestPacket message) {
        com.feiyu.chronoecho.client.video.VideoClientManager.onUploadRequest(message.name);
    }

    public static void onVideoFileAvailable(com.feiyu.chronoecho.network.packet.VideoFileAvailablePacket message) {
        com.feiyu.chronoecho.client.video.VideoClientManager.onFileAvailable(message.name);
    }
}
