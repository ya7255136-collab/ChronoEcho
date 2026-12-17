package com.feiyu.chronoecho.client.replay;

import com.feiyu.chronoecho.network.packet.HistoryChunkPacket;
import com.feiyu.chronoecho.network.packet.HistoryMetaPacket;
import com.feiyu.chronoecho.network.packet.ProjectionSettingsPacket;
import com.feiyu.chronoecho.network.packet.ProjectionStatePacket;
import com.feiyu.chronoecho.network.packet.SnapshotDataPacket;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 阶段 75：多投影仪——每个投影仪各自一份被动回放控制器（互不影响），
 * 按投影仪方块坐标区分；同屏可以同时看到多个投影仪各自播放各自区域的历史。
 */
public final class ProjectionClientManager {
    private static final Map<Long, ReplayClientController> BY_POS = new LinkedHashMap<>();
    private static final org.apache.logging.log4j.Logger LOGGER =
            org.apache.logging.log4j.LogManager.getLogger("ChronoEcho");

    private ProjectionClientManager() {
    }

    /** 投影器参数（开启/关闭、半径、透明度）。 */
    public static void onSettings(ProjectionSettingsPacket message) {
        long key = message.pos.asLong();
        if (!message.active) {
            ReplayClientController removed = BY_POS.remove(key);
            if (removed != null) {
                removed.clear();
            }
            LOGGER.info("projection off: pos={} remaining={}", message.pos, BY_POS.size());
            return;
        }
        ReplayClientController controller = BY_POS.get(key);
        if (controller == null) {
            controller = ReplayClientController.createPassive();
            BY_POS.put(key, controller);
            LOGGER.info("projection on: pos={} region={} activeProjections={}", message.pos, message.regionId, BY_POS.size());
        }
        controller.setProjection(true,
                message.pos.getX() + 0.5, message.pos.getY() + 0.5, message.pos.getZ() + 0.5,
                message.radius, message.alphaPercent);
        controller.setProjectionRange(message.rangeMinX, message.rangeMinY, message.rangeMinZ,
                message.rangeMaxX, message.rangeMaxY, message.rangeMaxZ);
        controller.startProjection(message.regionId);
    }

    /** 某个投影仪的播放时间。 */
    public static void onState(ProjectionStatePacket message) {
        ReplayClientController controller = BY_POS.get(message.pos.asLong());
        if (controller != null) {
            controller.onProjectionState(message.regionId, message.playhead,
                    message.centerX, message.centerY, message.centerZ, message.reverse);
        }
    }

    public static void dispatchMeta(HistoryMetaPacket message) {
        for (ReplayClientController controller : BY_POS.values()) {
            if (controller.getRegionId() == message.regionId) {
                controller.onMeta(message);
            }
        }
    }

    public static void dispatchChunk(HistoryChunkPacket message) {
        for (ReplayClientController controller : BY_POS.values()) {
            if (controller.getRegionId() == message.regionId) {
                controller.onChunk(message);
            }
        }
    }

    public static void dispatchSnapshot(SnapshotDataPacket message) {
        for (ReplayClientController controller : BY_POS.values()) {
            if (controller.getRegionId() == message.regionId) {
                controller.onSnapshotData(message);
            }
        }
    }

    public static List<ReplayClientController> all() {
        return new ArrayList<>(BY_POS.values());
    }

    public static void tick() {
        for (ReplayClientController controller : BY_POS.values()) {
            controller.tick();
        }
    }

    public static void clearAll() {
        for (ReplayClientController controller : BY_POS.values()) {
            controller.clear();
        }
        BY_POS.clear();
    }
}
