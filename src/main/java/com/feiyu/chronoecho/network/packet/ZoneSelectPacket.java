package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.DeviceActions;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 -> 服务器：选择记录范围（阶段 76）——把区域中心移到 (centerX, centerZ) 并设半径（±2 步进由客户端控制）。
 */
public final class ZoneSelectPacket {
    public final long regionId;
    public final BlockPos projectorPos;
    public final int centerX;
    public final int centerY;
    public final int centerZ;
    public final int radius;
    /** 0 = 设置记录范围（区域）；1 = 设置投影范围（投影仪上的紫色立方体）；2 = 设置视频播放范围（一面墙）。 */
    public final int mode;
    /** 阶段 95：播放范围（墙）的宽/高（格）与面向（0 南 / 1 北 / 2 东 / 3 西）。 */
    public final int width;
    public final int height;
    public final int facing;

    public ZoneSelectPacket(long regionId, BlockPos projectorPos, int centerX, int centerY, int centerZ, int radius) {
        this(regionId, projectorPos, centerX, centerY, centerZ, radius, 0, 0, 0, 0);
    }

    public ZoneSelectPacket(long regionId, BlockPos projectorPos, int centerX, int centerY, int centerZ, int radius,
                            int mode) {
        this(regionId, projectorPos, centerX, centerY, centerZ, radius, mode, 0, 0, 0);
    }

    public ZoneSelectPacket(long regionId, BlockPos projectorPos, int centerX, int centerY, int centerZ, int radius,
                            int mode, int width, int height, int facing) {
        this.mode = mode;
        this.regionId = regionId;
        this.projectorPos = projectorPos;
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.radius = radius;
        this.width = width;
        this.height = height;
        this.facing = facing;
    }

    public static void encode(ZoneSelectPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeBlockPos(message.projectorPos);
        buffer.writeInt(message.centerX);
        buffer.writeInt(message.centerY);
        buffer.writeInt(message.centerZ);
        buffer.writeInt(message.radius);
        buffer.writeInt(message.mode);
        buffer.writeInt(message.width);
        buffer.writeInt(message.height);
        buffer.writeInt(message.facing);
    }

    public static ZoneSelectPacket decode(FriendlyByteBuf buffer) {
        return new ZoneSelectPacket(buffer.readLong(), buffer.readBlockPos(), buffer.readInt(), buffer.readInt(),
                buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readInt(),
                buffer.readInt());
    }

    public static void handle(ZoneSelectPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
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
            if (message.mode == 2) {
                // 阶段 95：设置视频播放范围（一面竖直的墙）——只改投影仪上的播放范围，不动记录/投影范围。
                if (!PermissionManager.canManageRegions(sender)) {
                    sender.displayClientMessage(Component.translatable("chronoecho.msg.no_permission"), false);
                    return;
                }
                if (!(level.getBlockEntity(message.projectorPos)
                        instanceof com.feiyu.chronoecho.block.ChronoDeviceBlockEntity be)) {
                    return;
                }
                if (!level.getBlockState(new net.minecraft.core.BlockPos(message.centerX, message.centerY,
                        message.centerZ)).isSolid()) {
                    // 阶段 97：视频墙必须贴在一面墙（实心方块表面）上，不能悬空。
                    sender.displayClientMessage(Component.translatable("chronoecho.msg.video_wall_no_block"), false);
                    return;
                }
                int w = Math.max(2, Math.min(32, message.width));
                int h = Math.max(2, Math.min(24, message.height));
                be.setVideoWall(message.centerX, message.centerY, message.centerZ, w, h, message.facing & 3);
                com.feiyu.chronoecho.server.VideoActions.broadcast(level, state, be);
                String dir = Component.translatable("chronoecho.gui.dir_" + switch (message.facing & 3) {
                    case 0 -> "south";
                    case 1 -> "north";
                    case 2 -> "east";
                    default -> "west";
                }).getString();
                sender.displayClientMessage(Component.translatable("chronoecho.msg.video_wall_set", w, h, dir), false);
                DeviceScreenDataPacket data = DeviceActions.buildData(level, message.projectorPos, state);
                if (data != null) {
                    com.feiyu.chronoecho.network.NetworkHandler.sendToPlayer(sender, data);
                }
                return;
            }
            if (message.mode == 1) {
                // 阶段 85：设置投影范围立方体（紫色）——只改投影仪上的投影范围，不动记录区域。
                if (!PermissionManager.canManageRegions(sender)) {
                    sender.displayClientMessage(Component.translatable("chronoecho.msg.no_permission"), false);
                    return;
                }
                if (!(level.getBlockEntity(message.projectorPos)
                        instanceof com.feiyu.chronoecho.block.ChronoDeviceBlockEntity be)) {
                    return;
                }
                int r = Math.max(1, message.radius);
                be.setProjectionRange(message.centerX - r, message.centerY - r, message.centerZ - r,
                        message.centerX + r, message.centerY + r, message.centerZ + r);
                state.projections().refresh(level, message.projectorPos, be);
                sender.displayClientMessage(Component.translatable("chronoecho.msg.proj_range_set",
                        "[" + (message.centerX - r) + "," + (message.centerY - r) + "," + (message.centerZ - r)
                                + "]..[" + (message.centerX + r) + "," + (message.centerY + r) + ","
                                + (message.centerZ + r) + "]"), false);
                DeviceScreenDataPacket data = DeviceActions.buildData(level, message.projectorPos, state);
                if (data != null) {
                    com.feiyu.chronoecho.network.NetworkHandler.sendToPlayer(sender, data);
                }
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
            RegionManager.setZone(state, region, message.centerX, message.centerY, message.centerZ, message.radius);
            // 阶段 86：记录范围变了 → 正在播放这个区域的投影重播一轮（位置跟着新范围走）。
            state.projections().restartForRegion(region.id());
            sender.displayClientMessage(Component.translatable("chronoecho.msg.zone_set",
                    region.bounds().toString(), region.core().getX(), region.core().getY(), region.core().getZ(),
                    (region.bounds().maxX() - region.bounds().minX()) / 2), false);
            DeviceScreenDataPacket data = DeviceActions.buildData(level, message.projectorPos, state);
            if (data != null) {
                com.feiyu.chronoecho.network.NetworkHandler.sendToPlayer(sender, data);
            }
        });
        context.setPacketHandled(true);
    }
}
