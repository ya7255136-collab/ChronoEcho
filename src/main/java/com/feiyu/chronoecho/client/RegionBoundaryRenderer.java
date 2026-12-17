package com.feiyu.chronoecho.client;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 阶段 74：记录核心“显示边界”——客户端用**淡蓝色线条**在世界里画区域边界线框（30 秒）。
 * 服务端收到 SHOW_BOUNDARY 后发 RegionBoundaryPacket（区域边界坐标）给该玩家；这里只读绘制，不改世界。
 */
@Mod.EventBusSubscriber(modid = ChronoEchoMod.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RegionBoundaryRenderer {
    private static final float RED = 0.55F;
    private static final float GREEN = 0.85F;
    private static final float BLUE = 1.0F;

    private static boolean shown;
    private static String dimension = "";
    private static int minX;
    private static int minY;
    private static int minZ;
    private static int maxX;
    private static int maxY;
    private static int maxZ;
    private RegionBoundaryRenderer() {
    }

    /** 阶段 78：显示边界——不再限时（一直显示，直到“关闭边界”或离开当前维度）。 */
    public static void show(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        RegionBoundaryRenderer.minX = minX;
        RegionBoundaryRenderer.minY = minY;
        RegionBoundaryRenderer.minZ = minZ;
        RegionBoundaryRenderer.maxX = maxX;
        RegionBoundaryRenderer.maxY = maxY;
        RegionBoundaryRenderer.maxZ = maxZ;
        Minecraft mc = Minecraft.getInstance();
        RegionBoundaryRenderer.dimension = mc.level == null ? ""
                : mc.level.dimension().location().toString();
        RegionBoundaryRenderer.shown = true;
    }

    public static void hide() {
        RegionBoundaryRenderer.shown = false;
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
        if (!dimension.equals(mc.level.dimension().location().toString())) {
            shown = false;
            return;
        }
        Vec3 camera = event.getCamera().getPosition();
        VertexConsumer lines = mc.renderBuffers().bufferSource().getBuffer(RenderType.lines());
        com.mojang.blaze3d.systems.RenderSystem.lineWidth(2.0F);
        LevelRenderer.renderLineBox(event.getPoseStack(), lines,
                minX - camera.x, minY - camera.y, minZ - camera.z,
                maxX + 1 - camera.x, maxY + 1 - camera.y, maxZ + 1 - camera.z,
                RED, GREEN, BLUE, 1.0F);
        mc.renderBuffers().bufferSource().endBatch();
        com.mojang.blaze3d.systems.RenderSystem.lineWidth(1.0F);
    }
}
