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
import java.util.UUID;

/**
 * 阶段 95：视频播放的服务端逻辑（权限校验、状态修改、广播给同维度所有玩家、登录同步）。
 * 视频文件本身在客户端（.minecraft/chronoecho/videos/），服务端只保存“哪个文件、播不播、播到哪、音量、循环、墙范围”。
 */
public final class VideoActions {
    /** 正在播放/暂停（有视频）的设备：维度@pos -> 位置。登录时用来补发状态。 */
    private static final Map<String, BlockPos> ACTIVE = new HashMap<>();
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    /** 阶段 98：玩家上传的分块缓存（key = uuid|文件名 → 字节数组）与已收字节数。 */
    private static final Map<String, byte[]> UPLOAD_BUF = new HashMap<>();
    private static final Map<String, Integer> UPLOAD_GOT = new HashMap<>();

    /** 服务器自己的 chronoecho/videos/ 里有没有这个文件。 */
    public static boolean serverHasFile(String name) {
        String safe = sanitize(name);
        if (safe.isEmpty()) {
            return false;
        }
        return java.nio.file.Files.isRegularFile(net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get()
                .resolve("chronoecho").resolve("videos").resolve(safe));
    }

    /** 阶段 98：接收玩家上传的视频文件分块；收齐后写进服务器 chronoecho/videos/，并通知所有人“文件有了”。 */
    public static void acceptUpload(ServerPlayer player, String rawName, int total, int offset, byte[] data) {
        String name = sanitize(rawName);
        if (name.isEmpty() || total <= 0 || total > 512 * 1024 * 1024 || offset < 0 || data == null
                || offset + data.length > total) {
            return;
        }
        String key = player.getUUID() + "|" + name;
        byte[] done = null;
        synchronized (UPLOAD_BUF) {
            byte[] buf = UPLOAD_BUF.get(key);
            if (buf == null || buf.length != total) {
                buf = new byte[total];
                UPLOAD_BUF.put(key, buf);
                UPLOAD_GOT.put(key, 0);
            }
            System.arraycopy(data, 0, buf, offset, data.length);
            int got = UPLOAD_GOT.getOrDefault(key, 0) + data.length;
            UPLOAD_GOT.put(key, got);
            if (got >= total) {
                done = buf;
                UPLOAD_BUF.remove(key);
                UPLOAD_GOT.remove(key);
            }
        }
        if (done == null) {
            return;
        }
        try {
            java.nio.file.Path dir = net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get()
                    .resolve("chronoecho").resolve("videos");
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Path tmp = dir.resolve(name + ".uploading");
            java.nio.file.Files.write(tmp, done);
            java.nio.file.Files.move(tmp, dir.resolve(name), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable t) {
            LOGGER.error("video file save (upload) failed: {} ({})", name, t.toString());
            return;
        }
        LOGGER.info("video file uploaded by {}: {} ({} bytes)", player.getGameProfile().getName(), name, total);
        com.feiyu.chronoecho.network.packet.VideoFileAvailablePacket packet =
                new com.feiyu.chronoecho.network.packet.VideoFileAvailablePacket(name);
        for (ServerPlayer p : player.getServer().getPlayerList().getPlayers()) {
            NetworkHandler.sendToPlayer(p, packet);
        }
    }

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
                    boolean resume = name.equals(be.getVideoName()) && be.getVideoPlayheadMs() > 0
                        && (be.getVideoDurationMs() <= 0 || be.getVideoPlayheadMs() < be.getVideoDurationMs() - 300);
                    if (!resume) {
                        be.setVideoPlayheadMs(0);
                    }
                    be.setVideoName(name);
                    be.setVideoStartEpochMs(System.currentTimeMillis());
                    be.setVideoPlaying(true);
                    // 阶段 98：服务器自己没有这个文件 → 请操作播放的这位玩家上传（他本地有的话）。
                    if (!serverHasFile(name)) {
                        NetworkHandler.sendToPlayer(player,
                                new com.feiyu.chronoecho.network.packet.VideoFileUploadRequestPacket(name));
                    }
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
            case VideoActionPacket.DURATION -> {
                try {
                    long d = Long.parseLong(msg.name);
                    if (d > 0) {
                        be.setVideoDurationMs(d);
                        if (be.isVideoPlaying() && be.getVideoPlayheadMs() > d) {
                            be.setVideoPlayheadMs(0);
                            be.setVideoStartEpochMs(System.currentTimeMillis());
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            case VideoActionPacket.SPEED -> {
                // 阶段 97（final63）：换速时先把播放位置固定在“此刻”，再改速度，位置保持连续、不会跳。
                if (be.isVideoPlaying()) {
                    be.setVideoPlayheadMs(currentPlayheadMs(be));
                    be.setVideoStartEpochMs(System.currentTimeMillis());
                }
                int req = 0;
                try {
                    req = Integer.parseInt(msg.name);
                } catch (Exception ignored) {
                }
                be.setVideoSpeed(req > 0 ? req : (be.getVideoSpeed() == 75 ? 100 : be.getVideoSpeed() == 100 ? 125 : 75));
            }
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
        long dur = be.getVideoDurationMs();
        long cur;
        if (!be.isVideoPlaying()) {
            cur = base;
        } else {
            long speed = be.getVideoSpeed();
            cur = base + Math.max(0, System.currentTimeMillis() - be.getVideoStartEpochMs()) * speed / 100;
        }
        if (dur > 0 && cur > dur) {
            cur = dur;
        }
        return cur;
    }

    public static VideoSettingsPacket packetFor(ChronoDeviceBlockEntity be) {
        return new VideoSettingsPacket(be.getBlockPos(), be.getVideoName() == null ? "" : be.getVideoName(),
                be.isVideoPlaying(), currentPlayheadMs(be), System.currentTimeMillis(), be.getVideoVolume(),
                be.isVideoLoop(), be.getWallCx(), be.getWallCy(), be.getWallCz(), be.getWallW(), be.getWallH(),
                be.getWallFacing(), be.getVideoSpeed());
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
    /** 阶段 98：把服务器 chronoecho/videos/&lt;name&gt; 读出来，分块发给请求的客户端（客户端拼好后自己解码）。 */
    public static void serveVideoFile(ServerPlayer player, String name) {
        String safe = sanitize(name);
        if (safe.isEmpty()) {
            return;
        }
        java.nio.file.Path dir = net.minecraftforge.fml.loading.FMLPaths.GAMEDIR.get()
                .resolve("chronoecho").resolve("videos");
        java.nio.file.Path file = dir.resolve(safe).normalize();
        if (!file.startsWith(dir) || !java.nio.file.Files.isRegularFile(file)) {
            return;
        }
        try {
            byte[] all = java.nio.file.Files.readAllBytes(file);
            int chunk = 1048576;
            for (int off = 0; off < all.length; off += chunk) {
                int len = Math.min(chunk, all.length - off);
                byte[] part = java.util.Arrays.copyOfRange(all, off, off + len);
                com.feiyu.chronoecho.network.NetworkHandler.sendToPlayer(player,
                        new com.feiyu.chronoecho.network.packet.VideoFileChunkPacket(safe, all.length, off, part));
            }
        } catch (Throwable t) {
            player.displayClientMessage(Component.translatable("chronoecho.msg.video_file_failed", safe), false);
        }
    }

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
