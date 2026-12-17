package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 -> 服务器：对记录核心执行操作（开始/暂停/恢复/停止/显示边界/刷新）。
 */
public final class CoreActionPacket {
    private final long regionId;
    private final int action;

    public CoreActionPacket(long regionId, int action) {
        this.regionId = regionId;
        this.action = action;
    }

    public static void encode(CoreActionPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeVarInt(message.action);
    }

    public static CoreActionPacket decode(FriendlyByteBuf buffer) {
        return new CoreActionPacket(buffer.readLong(), buffer.readVarInt());
    }

    public static void handle(CoreActionPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender == null) {
                return;
            }
            ServerState state = ServerState.getIfPresent(sender.serverLevel().getServer());
            if (state == null) {
                return;
            }
            RegionRecord region = RegionManager.find(state, message.regionId);
            if (region == null) {
                return;
            }
            RegionManager.Action action = RegionManager.Action.byId(message.action);
            if (action == null) {
                return;
            }
            boolean needsManage = action == RegionManager.Action.START || action == RegionManager.Action.PAUSE
                    || action == RegionManager.Action.RESUME || action == RegionManager.Action.STOP;
            if (needsManage && !PermissionManager.canManageRegions(sender)) {
                return;
            }
            if (!needsManage && !PermissionManager.canViewHistory(sender)) {
                return;
            }
            RegionManager.onAction(state, region, action, sender);
            NetworkHandler.sendToPlayer(sender, CoreScreenDataPacket.from(region));
        });
        context.setPacketHandled(true);
    }
}
