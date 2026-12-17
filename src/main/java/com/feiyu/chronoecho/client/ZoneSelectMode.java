package com.feiyu.chronoecho.client;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.ZoneSelectPacket;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/**
 * 阶段 82：选择记录范围——**走动模式**（不再用全屏界面挡住玩家）：
 * - 玩家可以正常走路/转视角（第一人称）；世界里的蓝框（ZoneSelectionRenderer）每 tick 跟到玩家脚下；
 * - 滚轮上滑 = 扩大 +2、下滑 = 缩小 -2；回车 = 确定；R / 打开任意界面 = 取消；
 * - HUD 显示 半径/范围/中心 与操作提示。
 */
public final class ZoneSelectMode {
    private static final int MAX_RADIUS = 64;
    private static final int MIN_RADIUS = 1;
    private static final int MAX_OFFSET = 96;

    private static boolean active;
    private static long regionId;
    private static BlockPos projectorPos;
    private static int initialCenterX;
    private static int initialCenterY;
    private static int initialCenterZ;
    private static int initialRadius;
    private static int radius;
    private static int wallWidth = 8;
    private static int wallHeight = 5;
    private static int wallFacing = 1;
    private static boolean wallOnBlock;
    private static int centerX;
    private static int centerY;
    private static int centerZ;
    private static int mode;
    private static boolean enterWasDown;
    private static boolean cancelWasDown;

    private ZoneSelectMode() {
    }

    public static boolean isActive() {
        return active;
    }

    public static void start(long regionId, BlockPos projectorPos, int centerX, int centerY, int centerZ, int radius) {
        start(regionId, projectorPos, centerX, centerY, centerZ, radius, 0);
    }

    public static void start(long regionId, BlockPos projectorPos, int centerX, int centerY, int centerZ, int radius,
                             int mode) {
        ZoneSelectMode.mode = mode;
        ZoneSelectMode.regionId = regionId;
        ZoneSelectMode.projectorPos = projectorPos;
        ZoneSelectMode.initialCenterX = centerX;
        ZoneSelectMode.initialCenterY = centerY;
        ZoneSelectMode.initialCenterZ = centerZ;
        ZoneSelectMode.initialRadius = radius;
        ZoneSelectMode.radius = Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, radius));
        ZoneSelectMode.centerX = centerX;
        ZoneSelectMode.centerY = centerY;
        ZoneSelectMode.centerZ = centerZ;
        ZoneSelectMode.enterWasDown = false;
        ZoneSelectMode.cancelWasDown = false;
        ZoneSelectMode.active = true;
        // 阶段 84：进入选范围时只显示当前投影仪的范围——把别的投影仪“显示边界”的框关掉。
        RegionBoundaryRenderer.hide();
        push();
    }

    /** 阶段 95：开始选“视频播放范围”（一面竖直的墙）。 */
    public static void startWall(BlockPos projectorPos, int cx, int cy, int cz, int width, int height, int facing) {
        start(0, projectorPos, cx, cy, cz, 1, 2);
        ZoneSelectMode.wallWidth = Math.max(2, Math.min(32, width));
        ZoneSelectMode.wallHeight = Math.max(2, Math.min(24, height));
        ZoneSelectMode.wallFacing = facing & 3;
        push();
    }

    private static void push() {
        if (mode == 2) {
            ZoneSelectionRenderer.setWall(centerX, centerY, centerZ, wallWidth, wallHeight, wallFacing);
        } else {
            ZoneSelectionRenderer.set(centerX, centerY, centerZ, radius, mode == 1);
        }
    }

    private static void clampCenter(Minecraft mc) {
        centerX = Math.max(projectorPos.getX() - MAX_OFFSET, Math.min(projectorPos.getX() + MAX_OFFSET, centerX));
        centerZ = Math.max(projectorPos.getZ() - MAX_OFFSET, Math.min(projectorPos.getZ() + MAX_OFFSET, centerZ));
        // 阶段 84：垂直方向也限制在世界的可建造高度内。
        int lo = mc.level.getMinBuildHeight() + radius;
        int hi = mc.level.getMaxBuildHeight() - 1 - radius;
        centerY = Math.max(lo, Math.min(hi, centerY));
    }

    public static void tick(Minecraft mc) {
        if (!active) {
            return;
        }
        if (mc.player == null || mc.level == null || mc.screen != null) {
            cancel();
            return;
        }
        if (mode == 2) {
            // 阶段 97：视频播放范围（墙）必须贴着一面“墙”——准星对着方块表面：中心 = 被指着的方块，朝向 = 那面墙的外法线。
            net.minecraft.world.phys.Vec3 eye = mc.player.getEyePosition(1.0F);
            net.minecraft.world.phys.Vec3 look = mc.player.getViewVector(1.0F);
            net.minecraft.world.phys.Vec3 end = eye.add(look.scale(16.0));
            net.minecraft.world.phys.BlockHitResult hit = mc.level.clip(new net.minecraft.world.level.ClipContext(eye, end,
                    net.minecraft.world.level.ClipContext.Block.OUTLINE,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, mc.player));
            wallOnBlock = hit != null && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK;
            if (wallOnBlock) {
                centerX = hit.getBlockPos().getX();
                centerY = hit.getBlockPos().getY();
                centerZ = hit.getBlockPos().getZ();
                wallFacing = switch (hit.getDirection()) {
                    case SOUTH -> 0;
                    case NORTH -> 1;
                    case EAST -> 2;
                    case WEST -> 3;
                    default -> 1;
                };
            }
            push();
        } else {
            // 阶段 83/84/85：正方体默认在玩家前方（留 4 格间隙）、跟随玩家走位与视角（yaw + pitch）；底边在视线落点。
            double yaw = Math.toRadians(mc.player.getYRot());
            double pitch = Math.toRadians(mc.player.getXRot());
            double dirX = -Math.sin(yaw) * Math.cos(pitch);
            double dirY = -Math.sin(pitch);
            double dirZ = Math.cos(yaw) * Math.cos(pitch);
            double ahead = radius + 4;
            // 阶段 85：玩家眼前（视线落点）= 正方体最下面 → 中心 = 落点 + (0, 半径, 0)。
            double bottomX = mc.player.getX() + dirX * ahead;
            double bottomY = mc.player.getEyeY() + dirY * ahead;
            double bottomZ = mc.player.getZ() + dirZ * ahead;
            centerX = (int) Math.floor(bottomX);
            centerY = (int) Math.floor(bottomY) + radius;
            centerZ = (int) Math.floor(bottomZ);
            clampCenter(mc);
            push();
        }
        long window = mc.getWindow().getWindow();
        boolean enter = InputConstants.isKeyDown(window, GLFW.GLFW_KEY_ENTER)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_KP_ENTER);
        if (enter && !enterWasDown) {
            confirm();
            return;
        }
        enterWasDown = enter;
        boolean cancelKey = InputConstants.isKeyDown(window, GLFW.GLFW_KEY_R);
        if (cancelKey && !cancelWasDown) {
            cancel();
            return;
        }
        cancelWasDown = cancelKey;
    }

    /** 滚轮：上滑扩大 +2 / 下滑缩小 -2；返回 true 表示这次滚轮被本模式吃掉。 */
    public static boolean onScroll(double delta) {
        if (!active) {
            return false;
        }
        if (mode == 2) {
            // 阶段 95：滚轮 = 宽 ±2；Shift + 滚轮 = 高 ±2。
            boolean shift = net.minecraft.client.gui.screens.Screen.hasShiftDown();
            if (shift) {
                wallHeight = Math.max(2, Math.min(24, wallHeight + (delta > 0 ? 2 : -2)));
            } else {
                wallWidth = Math.max(2, Math.min(32, wallWidth + (delta > 0 ? 2 : -2)));
            }
            push();
            return true;
        }
        if (delta > 0) {
            radius = Math.min(MAX_RADIUS, radius + 2);
        } else if (delta < 0) {
            radius = Math.max(MIN_RADIUS, radius - 2);
        }
        push();
        return true;
    }

    public static void confirm() {
        if (!active) {
            return;
        }
        if (mode == 2 && !wallOnBlock) {
            // 阶段 97：没对着方块（空中）不能确定——视频墙要贴在方块表面。
            return;
        }
        active = false;
        ZoneSelectionRenderer.clear();
        if (mode == 2) {
            NetworkHandler.sendToServer(new ZoneSelectPacket(regionId, projectorPos, centerX, centerY, centerZ, 0,
                    mode, wallWidth, wallHeight, wallFacing));
        } else {
            NetworkHandler.sendToServer(new ZoneSelectPacket(regionId, projectorPos, centerX, centerY, centerZ, radius,
                    mode));
        }
    }

    public static void cancel() {
        active = false;
        ZoneSelectionRenderer.clear();
    }

    public static void renderHud(GuiGraphics graphics, Minecraft mc) {
        if (!active || mc.player == null) {
            return;
        }
        int w = graphics.guiWidth();
        int h = graphics.guiHeight();
        Component title = Component.translatable(mode == 1 ? "chronoecho.gui.zone_mode_title_proj"
                : mode == 2 ? "chronoecho.gui.zone_mode_title_wall" : "chronoecho.gui.zone_mode_title");
        graphics.drawString(mc.font, title, w / 2 - mc.font.width(title) / 2, 6, mode == 1 ? 0xC070FF : 0x66E0FF);
        int x = 8;
        int y = 22;
        if (mode == 2) {
            if (!wallOnBlock) {
                graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_wall_block_needed"), x, y, 0xFF7070);
                y += 11;
            }
            String dir = Component.translatable("chronoecho.gui.dir_" + switch (wallFacing & 3) {
                case 0 -> "south";
                case 1 -> "north";
                case 2 -> "east";
                default -> "west";
            }).getString();
            graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_wall_size", wallWidth, wallHeight), x, y, 0xFFFFFF);
            y += 11;
            graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_wall_facing", dir), x, y, 0xC0C0C0);
            y += 11;
            graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_wall_center", centerX, centerY, centerZ), x, y, 0xC0C0C0);
            graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_wall_hint1"), x, h - 31, 0xC0C0C0);
            graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_wall_hint2"), x, h - 20, 0xA0A0A8);
            return;
        }
        graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_radius", radius), x, y, 0xFFFFFF);
        y += 11;
        graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_size",
                radius * 2 + 1, radius * 2 + 1, radius * 2 + 1), x, y, 0xC0C0C0);
        y += 11;
        graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_center", centerX, centerY, centerZ),
                x, y, 0xC0C0C0);
        y += 11;
        graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_core",
                initialCenterX, initialCenterY, initialCenterZ), x, y, 0x8090A0);
        graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_mode_line1"), x, h - 31, 0xC0C0C0);
        graphics.drawString(mc.font, Component.translatable("chronoecho.gui.zone_mode_line2"), x, h - 20, 0xA0A0A8);
    }
}
