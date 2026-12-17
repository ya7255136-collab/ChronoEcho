package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.network.NetworkEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Supplier;

public final class SnapshotRequestPacket {
    private final long regionId;
    private final long gameTime;

    public SnapshotRequestPacket(long regionId, long gameTime) {
        this.regionId = regionId;
        this.gameTime = gameTime;
    }

    public long regionId() { return regionId; }
    public long gameTime() { return gameTime; }

    public static void encode(SnapshotRequestPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeLong(message.gameTime);
    }

    public static SnapshotRequestPacket decode(FriendlyByteBuf buffer) {
        return new SnapshotRequestPacket(buffer.readLong(), buffer.readLong());
    }

    public static void handle(SnapshotRequestPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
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
            if (!PermissionManager.canViewHistory(sender)) {
                return;
            }
            if (!state.allowHistoryRequest(sender)) {
                sender.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "chronoecho.msg.rate_limited"), false);
                return;
            }
            RegionRecord region = RegionManager.find(state, message.regionId);
            if (region == null) {
                return;
            }
            Path file = state.server().getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho")
                    .resolve("regions").resolve("region_" + region.id()).resolve("snapshots")
                    .resolve("snap_" + message.gameTime + ".chs");
            byte[] bytes = new byte[0];
            try {
                if (Files.isRegularFile(file)) {
                    bytes = Files.readAllBytes(file);
                }
            } catch (Exception ignored) {
                bytes = new byte[0];
            }
            NetworkHandler.sendToPlayer(sender, new SnapshotDataPacket(message.regionId, message.gameTime, bytes));
        });
        context.setPacketHandled(true);
    }
}
