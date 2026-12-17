package com.feiyu.chronoecho.permission;

import com.feiyu.chronoecho.config.ChronoConfig;
import net.minecraft.server.level.ServerPlayer;

/**
 * 服务端权限判定：OP 一律允许；普通玩家按服务端配置（默认全允许）。
 * 客户端按钮隐藏只是体验，不作为安全边界。
 */
public final class PermissionManager {
    private PermissionManager() {
    }

    public static boolean isAdmin(ServerPlayer player) {
        return player.getServer() != null
                && player.getServer().getPlayerList().isOp(player.getGameProfile());
    }

    public static boolean canManageRegions(ServerPlayer player) {
        return isAdmin(player) || ChronoConfig.SERVER.playerCanManageRegions.get();
    }

    public static boolean canViewHistory(ServerPlayer player) {
        return isAdmin(player) || ChronoConfig.SERVER.playerCanViewHistory.get();
    }

}
