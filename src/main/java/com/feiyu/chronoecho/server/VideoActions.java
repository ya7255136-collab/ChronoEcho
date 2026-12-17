package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.block.ChronoDeviceBlockEntity;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.VideoActionPacket;
import com.feiyu.chronoecho.network.packet.VideoSettingsPacket;
import com.feiyu.chronoecho.permission.PermissionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * 阶段 95：视频播放的服务端逻辑（权限校验、状态修改、广播给同维度所有玩家、登录同步）。
 * 视频文件本身在客户端（.minecraft/chronoecho/videos/），服务端只保存“哪个文件、播不播、播到哪、音量、循环、墙范围”。
 */
public final class VideoActions {
    /** 正在播放/暂停（有视频）的设备：维度@pos -> 位置。登录时用来补发状态。 */
    private static final Map<String, BlockPos> ACTIVE = new HashMap<>();

    private VideoActions() {
    }

    public static void handle(ServerPlayer player, ServerLevel level, ServerState state, VideoActionPacket msg) {
        if (!PermissionManager.canManageRegions(player)) {
            player.displayClientMessage(Component.translatable("chronoecho.msg.no_permission"), false);
            return;
        }
        if (!(level.getBlockEntity(msg.pos) instanceof ChronoDeviceBlockEntity be)) {
            return;
        }
        switch (msg.action) {
            case VideoActionPacket.PLAY -> {
                String name = sanitize(msg.name);
                if (name.isEmpty()) {
                    be.setVideoName("");
                    be.setVideoPlaying(false);
                    be.setVideoPlayheadMs(0);
                } else {
                    boolean resume = name.equals(be.getVideoName()) && be.getVideoPlayheadMs() > 0;
                    if (!resume) {
                        be.setVideoPlayheadMs(0);
                    }
                    be.setVideoName(name);
                    be.setVideoStartEpochMs(System.currentTimeMillis());
                    be.setVideoPlaying(true);
                }
            }
            case VideoActionPacket.PAUSE -> {
                if (be.isVideoPlaying()) {
                    be.setVideoPlayheadMs(currentPlayheadMs(be));
                    be.setVideoPlaying(false);
                }
            }
            case VideoActionPacket.STOP -> {
                be.setVideoPlaying(false);
                be.setVideoPlayheadMs(0);
                be.setVideoName("");
            }
            case VideoActionPacket.VOL_UP -> be.setVideoVolume(Math.min(100, be.getVideoVolume() + 10));
            case VideoActionPacket.VOL_DOWN -> be.setVideoVolume(Math.max(0, be.getVideoVolume() - 10));
            case VideoActionPacket.LOOP -> be.setVideoLoop(!be.isVideoLoop());
            default -> {
                return;
            }
        }
        broadcast(level, state, be);
    }

    /** 只允许简单文件名（不能带路径/..），防止越出视频目录。 */
    public static String sanitize(String raw) {
        if (raw == null) {
            return "";
        }
        String name = raw.trim();
        if (name.isEmpty() || name.length() > 96 || name.startsWith(".") || name.contains("..")) {
            return "";
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.' || c == ' ' || c == '(' || c == ')' || c == '['
                    || c == ']' || c == '+' || c == '#' || c == '@';
            if (!ok) {
                return "";
            }
        }
        return name;
    }

    public static long currentPlayheadMs(ChronoDeviceBlockEntity be) {
        long base = Math.max(0, be.getVideoPlayheadMs());
        if (!be.isVideoPlaying()) {
            return base;
        }
        return base + Math.max(0, System.currentTimeMillis() - be.getVideoStartEpochMs());
    }

    public static VideoSettingsPacket packetFor(ChronoDeviceBlockEntity be) {
        return new VideoSettingsPacket(be.getBlockPos(), be.getVideoName() == null ? "" : be.getVideoName(),
                be.isVideoPlaying(), currentPlayheadMs(be), System.currentTimeMillis(), be.getVideoVolume(),
                be.isVideoLoop(), be.getWallCx(), be.getWallCy(), be.getWallCz(), be.getWallW(), be.getWallH(),
                be.getWallFacing());
    }

    public static void broadcast(ServerLevel level, ServerState state, ChronoDeviceBlockEntity be) {
        VideoSettingsPacket packet = packetFor(be);
        String key = key(level, be.getBlockPos());
        if (packet.name.isEmpty() && !packet.playing) {
            ACTIVE.remove(key);
        } else {
            ACTIVE.put(key, be.getBlockPos());
        }
        for (ServerPlayer p : new ArrayList<>(level.getServer().getPlayerList().getPlayers())) {
            if (p.level() == level) {
                NetworkHandler.sendToPlayer(p, packet);
            }
        }
    }

    /** 玩家登录/换维度时补发当前正在播放的视频状态。 */
    public static void syncOnLogin(ServerPlayer player, ServerState state) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        String prefix = level.dimension().location() + "@";
        for (Map.Entry<String, BlockPos> entry : new ArrayList<>(ACTIVE.entrySet())) {
            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }
            if (level.getBlockEntity(entry.getValue()) instanceof ChronoDeviceBlockEntity be
                    && (!be.getVideoName().isEmpty() || be.isVideoPlaying())) {
                NetworkHandler.sendToPlayer(player, packetFor(be));
            }
        }
    }

    /** 阶段 96：该维度最后一个玩家退出时暂停视频（把播放位置存进方块实体，等有人回来再继续/保持画面）。 */
    public static void onPlayerLoggedOut(ServerPlayer player, ServerState state) {
        if (!(player.level() instanceof ServerLevel level)) {
            return;
        }
        for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) {
            if (p != player && p.level() == level) {
                return;
            }
        }
        pauseActiveIn(level);
    }

    /** 阶段 96：服务器停止前暂停所有正在播放的视频，让存档记住播放位置（下次进来不会跳播）。 */
    public static void pauseAll(ServerState state) {
        for (Map.Entry<String, BlockPos> entry : new ArrayList<>(ACTIVE.entrySet())) {
            String key = entry.getKey();
            int at = key.lastIndexOf('@');
            if (at <= 0) {
                continue;
            }
            String dimKey = key.substring(0, at);
            try {
                ServerLevel level = state.server().getLevel(net.minecraft.resources.ResourceKey.create(
                        net.minecraft.core.registries.Registries.DIMENSION,
                        new net.minecraft.resources.ResourceLocation(dimKey)));
                if (level == null) {
                    continue;
                }
                if (level.getBlockEntity(entry.getValue()) instanceof ChronoDeviceBlockEntity be
                        && be.isVideoPlaying()) {
                    be.setVideoPlayheadMs(currentPlayheadMs(be));
                    be.setVideoPlaying(false);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static void pauseActiveIn(ServerLevel level) {
        String prefix = level.dimension().location() + "@";
        for (Map.Entry<String, BlockPos> entry : new ArrayList<>(ACTIVE.entrySet())) {
            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }
            if (level.getBlockEntity(entry.getValue()) instanceof ChronoDeviceBlockEntity be
                    && be.isVideoPlaying()) {
                be.setVideoPlayheadMs(currentPlayheadMs(be));
                be.setVideoPlaying(false);
            }
        }
    }

    /** 服务器停止时清空（录音/播放状态都在方块实体里，由世界存档保存）。 */
    public static void clear() {
        ACTIVE.clear();
    }

    private static String key(ServerLevel level, BlockPos pos) {
        return level.dimension().location() + "@" + pos.asLong();
    }
}
