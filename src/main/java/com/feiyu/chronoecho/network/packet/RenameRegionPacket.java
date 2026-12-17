package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 -> 服务器：给一次记录的投影命名（阶段 79；点“停止”时弹出命名界面）。
 */
public final class RenameRegionPacket {
    public final long regionId;
    public final String name;

    public RenameRegionPacket(long regionId, String name) {
        this.regionId = regionId;
        this.name = name == null ? "" : name;
    }

    public static void encode(RenameRegionPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeUtf(message.name, 64);
    }

    public static RenameRegionPacket decode(FriendlyByteBuf buffer) {
        return new RenameRegionPacket(buffer.readLong(), buffer.readUtf(64));
    }

    public static void handle(RenameRegionPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender == null || !(sender.level() instanceof ServerLevel level)) {
                return;
            }
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state == null) {
                return;
            }
            RegionRecord region = RegionManager.find(state, message.regionId);
            if (region == null) {
                return;
            }
            if (!PermissionManager.canManageRegions(sender)) {
                sender.displayClientMessage(Component.translatable("chronoecho.msg.no_permission"), false);
                return;
            }
            String name = message.name == null ? "" : message.name.trim();
            if (name.length() > 32) {
                name = name.substring(0, 32);
            }
            region.setName(name);
            state.regions().setDirty();
            if (name.isEmpty()) {
                sender.displayClientMessage(Component.translatable("chronoecho.msg.region_unnamed", region.id()), false);
            } else {
                sender.displayClientMessage(Component.translatable("chronoecho.msg.region_named", region.id(), name), false);
            }
        });
        context.setPacketHandled(true);
    }
}
