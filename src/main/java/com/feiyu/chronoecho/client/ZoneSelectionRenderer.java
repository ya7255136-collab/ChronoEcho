package com.feiyu.chronoecho.client;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 阶段 78：“选择记录范围”的天空俯视界面——在世界里画出**当前选择的范围**（亮蓝 3D 线框）与原范围（暗蓝细框）。
 * 由 ZoneSelectScreen 在打开/移动/滚轮时更新，关闭时清除。
 */
@Mod.EventBusSubscriber(modid = ChronoEchoMod.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ZoneSelectionRenderer {
    private static boolean shown;
    private static boolean purple;
    private static boolean wall;
    private static double selMinX;
    private static double selMinY;
    private static double selMinZ;
    private static double selMaxX;
    private static double selMaxY;
    private static double selMaxZ;

    private ZoneSelectionRenderer() {
    }

    /** 阶段 85：走动模式只画这一个“当前选择”的方框（不再画原范围框）；purple=true 为投影范围的紫色框。 */
    public static void set(int centerX, int centerY, int centerZ, int radius, boolean purple) {
        selMinX = centerX - radius;
        selMinY = centerY - radius;
        selMinZ = centerZ - radius;
        selMaxX = centerX + radius + 1;
        selMaxY = centerY + radius + 1;
        selMaxZ = centerZ + radius + 1;
        ZoneSelectionRenderer.purple = purple;
        ZoneSelectionRenderer.wall = false;
        shown = true;
    }

    /** 阶段 95：视频播放范围（一面墙）——按中心/宽高/面向算出一个很薄的方框。 */
    public static void setWall(int cx, int cy, int cz, int w, int h, int facing) {
        double x = cx + 0.5;
        double y = cy + 0.5;
        double z = cz + 0.5;
        double halfW = w / 2.0;
        double halfH = h / 2.0;
        // 阶段 97：墙贴在中心方块的那一面（方块表面）。
        if ((facing & 3) == 0 || (facing & 3) == 1) {
            double planeZ = (facing & 3) == 0 ? cz + 1.0 : cz;
            selMinX = x - halfW;
            selMaxX = x + halfW;
            selMinZ = planeZ - 0.03;
            selMaxZ = planeZ + 0.03;
        } else {
            double planeX = (facing & 3) == 2 ? cx + 1.0 : cx;
            selMinZ = z - halfW;
            selMaxZ = z + halfW;
            selMinX = planeX - 0.03;
            selMaxX = planeX + 0.03;
        }
        selMinY = y - halfH;
        selMaxY = y + halfH;
        ZoneSelectionRenderer.purple = false;
        ZoneSelectionRenderer.wall = true;
        shown = true;
    }

    public static void clear() {
        shown = false;
        wall = false;
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (!shown || event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.renderBuffers() == null) {
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        VertexConsumer lines = mc.renderBuffers().bufferSource().getBuffer(RenderType.lines());
        RenderSystem.lineWidth(2.0F);
        if (wall) {
            LevelRenderer.renderLineBox(event.getPoseStack(), lines,
                    selMinX - camera.x, selMinY - camera.y, selMinZ - camera.z,
                    selMaxX - camera.x, selMaxY - camera.y, selMaxZ - camera.z,
                    0.35F, 0.95F, 1.0F, 1.0F);
        } else if (purple) {
            LevelRenderer.renderLineBox(event.getPoseStack(), lines,
                    selMinX - camera.x, selMinY - camera.y, selMinZ - camera.z,
                    selMaxX - camera.x, selMaxY - camera.y, selMaxZ - camera.z,
                    0.72F, 0.30F, 1.0F, 1.0F);
        } else {
            LevelRenderer.renderLineBox(event.getPoseStack(), lines,
                    selMinX - camera.x, selMinY - camera.y, selMinZ - camera.z,
                    selMaxX - camera.x, selMaxY - camera.y, selMaxZ - camera.z,
                    0.30F, 0.85F, 1.0F, 1.0F);
        }
        mc.renderBuffers().bufferSource().endBatch();
        RenderSystem.lineWidth(1.0F);
    }
}
