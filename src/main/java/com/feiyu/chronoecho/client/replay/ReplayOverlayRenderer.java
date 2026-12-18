package com.feiyu.chronoecho.client.replay;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.feiyu.chronoecho.network.packet.AnalysisResponsePacket;
import com.feiyu.chronoecho.registry.ChronoBlocks;
import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 回放渲染（阶段 4，阶段 26 增强视觉）：
 * - 历史方块层：以最近快照 + 后续 BLOCK_SET 重建，与当前客户端世界比较后叠加渲染；
 *   半透明时把方块模型强制渲染到原版 translucent 渲染类型（保留贴图/光照/顶点格式），
 *   逐批以 shaderColor 的 alpha 混合绘制，避免修改真实世界方块或全局渲染状态。
 * - 历史实体：用不加入世界的临时实体实例交给原版 EntityRenderer 渲染；实体透明度通过
 *   全局混合 + shaderColor alpha 实现（实体渲染层为 NO_TRANSPARENCY，不主动关闭混合）。
 * - 历史玩家：独立的全息人形轮廓（默认青蓝、科技风角标；被追踪时更亮/多一层外扩轮廓）。
 * - 分析高亮：世界内线框盒。
 * 只读渲染，不生成真实实体、不修改世界，所有代码仅客户端加载。
 */
@Mod.EventBusSubscriber(modid = ChronoEchoMod.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ReplayOverlayRenderer {
    // 阶段 75：多投影——幽灵实体缓存/动画时钟按控制器分开（key 前缀 = 控制器身份），互不干扰。
    private static final Map<String, Entity> GHOST_ENTITIES = new HashMap<>();
    /** 阶段 99：每个幽灵已应用过的实体 NBT 哈希（变化时才重新 load）。 */
    private static final Map<String, Integer> GHOST_NBT_HASH = new HashMap<>();
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final Set<String> LOGGED_RENDER_FAILURES = new HashSet<>();
    private static final Map<Integer, double[]> ANIM_STATE = new HashMap<>();
    private static final Set<String> LOGGED_HOLOGRAM = new HashSet<>();
    private static final Set<String> LOGGED_GHOSTS = new HashSet<>();

    private static String controllerKey(ReplayClientController controller) {
        return Integer.toHexString(System.identityHashCode(controller));
    }

    private ReplayOverlayRenderer() {
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        ReplayClientController single = ReplayClientController.get();
        renderController(event, single);
        Set<String> activeKeys = new HashSet<>();
        if (single.isActive() && single.isMetaReceived()) {
            activeKeys.add(controllerKey(single));
        }
        for (ReplayClientController projection : ProjectionClientManager.all()) {
            renderController(event, projection);
            if (projection.isActive() && projection.isMetaReceived()) {
                activeKeys.add(controllerKey(projection));
            }
        }
        GHOST_ENTITIES.keySet().removeIf(key -> {
            int sep = key.indexOf(':');
            return sep < 0 || !activeKeys.contains(key.substring(0, sep));
        });
        ANIM_STATE.keySet().removeIf(id -> !activeKeys.contains(Integer.toHexString(id)));
    }

    private static void renderController(RenderLevelStageEvent event, ReplayClientController controller) {
        if (!controller.isActive() || !controller.isMetaReceived()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        if (!controller.getDimension().equals(mc.level.dimension().location().toString())) {
            return;
        }
        // 阶段 69：按区块覆盖——区域级缺口时，若旧数据没有按区块信息才整段隐藏；
        // 有按区块信息时继续渲染，由 renderGhosts/renderHistoricalBlocks/renderPlayerOutlines 逐区块过滤。
        if (!controller.isTimeCovered(controller.getPlayhead()) && !controller.hasChunkCoverage()) {
            return;
        }
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            // 阶段 97：被动投影永远显示实体/方块——不要被回放终端的“方块/实体”开关（会被 ReplayResumeState 记住）影响。
            if (controller.isProjectionOnly() || ReplayCameraController.get().isEntitiesEnabled()) {
                // 阶段 82：被动投影默认按“原样”显示（投影透明度 100% = 不透明实体）；投影透明度调低才半透明。
                float entityAlpha = controller.isProjectionOnly()
                        ? Math.max(0.05F, controller.getProjectionAlphaScale())
                        : Math.max(0.05F, controller.getEntityAlpha() * controller.getProjectionAlphaScale());
                renderWithAlpha(entityAlpha, () -> renderGhosts(event, mc, controller));
            }
            if (controller.isPlayerOutlineEnabled()) {
                renderPlayerOutlines(event, mc, controller);
            }
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            if (controller.isProjectionOnly() || ReplayCameraController.get().isBlocksEnabled()) {
                if (controller.isProjectionOnly()) {
                    // 阶段 80/82：投影按录制时的“原样”显示整个区域（包括没变化的环境）；差异方块再补一遍（内部变化也能看到）。
                    renderProjectionHologram(event, mc, controller);
                }
                renderHistoricalBlocks(event, mc, controller);
            }
            if (controller.isHighlightEnabled()) {
                renderHighlights(event, mc, controller);
            }
        }
    }

    /**
     * 历史方块叠加。透明度 <100% 时不再使用原版方块自身的 RenderType（solid/cutout 不混合），
     * 而是把模型统一绘制到原版 translucent 渲染类型：通过包装 MultiBufferSource 把模型请求的
     * 任意 RenderType 改为 RenderType.translucent()（保留方块贴图图集/光照/顶点格式），
     * 再在 endBatch 前设置 shaderColor alpha；结束后立刻恢复（不改真实方块、不改渲染状态）。
     * 原版 translucent 自带正确混合；叠放顺序为写入顺序（未按距离排序），重叠透明方块可能有排序瑕疵。
     */
    /**
     * 阶段 80/85：投影——整区（所有方块，包括被遮住的内部方块，不只是表面一层；阶段 82 起按原样不透明），
     * 包括没有变化的“环境”。区域超过 40 万格时不做整区（只画差异，避免卡顿）；单帧最多 20000 块。
     */
    private static void renderProjectionHologram(RenderLevelStageEvent event, Minecraft mc,
                                                 ReplayClientController controller) {
        int[] states = controller.getFullStates();
        int sizeX = controller.fullSizeX();
        int sizeY = controller.fullSizeY();
        int sizeZ = controller.fullSizeZ();
        if (states == null || sizeX <= 0 || sizeY <= 0 || sizeZ <= 0
                || (long) sizeX * sizeY * sizeZ > 400_000L) {
            return;
        }
        int minX = controller.fullMinX();
        int minY = controller.fullMinY();
        int minZ = controller.fullMinZ();
        // 阶段 81：以投影仪为中心（区域中心 → 投影仪中心）。
        double[] offset = controller.projectionOffset();
        int offX = (int) Math.round(offset[0]);
        int offY = (int) Math.round(offset[1]);
        int offZ = (int) Math.round(offset[2]);
        // 阶段 82：环境/未变化方块按“原本的样子”显示——投影透明度 100%（默认）时不透明、用方块原本的渲染类型；
        // 只有把投影透明度调低时才切成半透明幽灵。
        float alpha = Math.max(0.05F, controller.getProjectionAlphaScale());
        boolean translucent = alpha < 0.999F;
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        MultiBufferSource source = translucent
                ? new ForcedRenderTypeSource(buffers, RenderType.translucent()) : buffers;
        BlockRenderDispatcher blockRenderer = mc.getBlockRenderer();
        if (translucent) {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
        }
        int emitted = 0;
        outer:
        for (int x = 0; x < sizeX; x++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int y = 0; y < sizeY; y++) {
                    int index = (x * sizeZ + z) * sizeY + y;
                    int id = states[index];
                    if (id <= 0) {
                        continue;
                    }
                    // 阶段 85：被遮住的方块也投影（不再只画表面一层）。
                    int wx = minX + x + offX;
                    int wy = minY + y + offY;
                    int wz = minZ + z + offZ;
                    if (!controller.isWithinProjection(wx + 0.5, wy + 0.5, wz + 0.5)) {
                        continue;
                    }
                    BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
                    if (state == null || state.isAir()) {
                        continue;
                    }
                    // 阶段 83：记录的投影里不要出现“投影仪本身”（真实投影仪方块仍在原地，只是不参与投影画面）。
                    if (state.is(ChronoBlocks.HOLOGRAPHIC_PROJECTOR.get())) {
                        continue;
                    }
                    poseStack.pushPose();
                    poseStack.translate(wx - camera.x, wy - camera.y, wz - camera.z);
                    growProjectedBlock(poseStack);
                    int light = LevelRenderer.getLightColor(mc.level, new BlockPos(wx, wy, wz));
                    blockRenderer.renderSingleBlock(state, poseStack, source, light, OverlayTexture.NO_OVERLAY);
                    poseStack.popPose();
                    if (++emitted >= 20000) {
                        break outer;
                    }
                }
            }
        }
        if (translucent) {
            buffers.endBatch(RenderType.translucent());
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        } else {
            buffers.endBatch();
        }
        if (LOGGED_HOLOGRAM.add(controllerKey(controller) + ":" + (int) (controller.getPlayhead() / 400.0))) {
            int nonAir = 0;
            int unknown = 0;
            for (int id : states) {
                if (id < 0) {
                    unknown++;
                } else if (id > 0) {
                    nonAir++;
                }
            }
            LOGGER.info("projection hologram: region={} emitted={} off=({},{},{}) playhead={} size={}x{}x{} nonAir={} unknown={}",
                    controller.getRegionId(), emitted, offX, offY, offZ, controller.getPlayhead(),
                    sizeX, sizeY, sizeZ, nonAir, unknown);
        }
    }

    /** 阶段 84：把项目方块略微放大 0.4%（绕方块中心），与真实方块重合时优先显示投影方块（不被真实方块面盖住/不闪烁）。 */
    private static void growProjectedBlock(PoseStack poseStack) {
        poseStack.translate(0.5, 0.5, 0.5);
        poseStack.scale(1.004F, 1.004F, 1.004F);
        poseStack.translate(-0.5, -0.5, -0.5);
    }

    /** 表面判定：区域内有至少一个相邻格是空气/未知（-1）。区域外视为不暴露（避免把底层和侧壁全画出来）。 */
    private static boolean isExposed(int[] states, int x, int y, int z, int sizeX, int sizeY, int sizeZ) {
        int base = (x * sizeZ + z) * sizeY;
        return (x > 0 && states[((x - 1) * sizeZ + z) * sizeY + y] <= 0)
                || (x < sizeX - 1 && states[((x + 1) * sizeZ + z) * sizeY + y] <= 0)
                || (z > 0 && states[(x * sizeZ + (z - 1)) * sizeY + y] <= 0)
                || (z < sizeZ - 1 && states[(x * sizeZ + (z + 1)) * sizeY + y] <= 0)
                || (y > 0 && states[base + y - 1] <= 0)
                || (y < sizeY - 1 && states[base + y + 1] <= 0);
    }

    private static void renderHistoricalBlocks(RenderLevelStageEvent event, Minecraft mc,
                                               ReplayClientController controller) {
        List<ReplayClientController.BlockDiff> diffs = controller.getBlockDiffs();
        // 阶段 81：被动投影的内容一律平移到投影仪中心；回放终端仍按记录原地（偏移 0）。
        double[] off = controller.isProjectionOnly() ? controller.projectionOffset() : new double[]{0.0, 0.0, 0.0};
        int offX = (int) Math.round(off[0]);
        int offY = (int) Math.round(off[1]);
        int offZ = (int) Math.round(off[2]);
        if (diffs.isEmpty()) {
            return;
        }
        double blockPlayhead = controller.getPlayhead();
        boolean blockRegionCovered = controller.isTimeCovered(blockPlayhead);
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        float alpha = controller.isProjectionOnly()
                ? Math.max(0.05F, controller.getProjectionAlphaScale())
                : Math.max(0.05F, controller.getBlockAlpha() * controller.getProjectionAlphaScale());
        boolean translucent = alpha < 0.999F;
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        MultiBufferSource source = translucent
                ? new ForcedRenderTypeSource(buffers, RenderType.translucent())
                : buffers;
        BlockRenderDispatcher blockRenderer = mc.getBlockRenderer();
        List<ReplayClientController.BlockDiff> ordered = diffs;
        if (translucent) {
            // 阶段 69：半透明方块按到镜头的距离从远到近绘制，改善重叠透明方块的混合顺序。
            ordered = new ArrayList<>(diffs);
            ordered.sort((a, b) -> Double.compare(
                    b.pos().distToCenterSqr(camera.x, camera.y, camera.z),
                    a.pos().distToCenterSqr(camera.x, camera.y, camera.z)));
        }
        for (ReplayClientController.BlockDiff diff : ordered) {
            BlockPos pos = diff.pos();
            if (diff.state().is(ChronoBlocks.HOLOGRAPHIC_PROJECTOR.get())) {
                // 阶段 83：投影画面里也不画投影仪方块。
                continue;
            }
            int tx = pos.getX() + offX;
            int ty = pos.getY() + offY;
            int tz = pos.getZ() + offZ;
            if (!controller.isWithinProjection(tx + 0.5, ty + 0.5, tz + 0.5)) {
                continue;
            }
            if (!blockRegionCovered && !controller.isChunkCovered(pos.getX() + 0.5, pos.getZ() + 0.5, blockPlayhead)) {
                continue;
            }
            poseStack.pushPose();
            poseStack.translate(tx - camera.x, ty - camera.y, tz - camera.z);
            growProjectedBlock(poseStack);
            int packedLight = LevelRenderer.getLightColor(mc.level, new BlockPos(tx, ty, tz));
            blockRenderer.renderSingleBlock(diff.state(), poseStack, source, packedLight,
                    OverlayTexture.NO_OVERLAY);
            poseStack.popPose();
        }

        // 阶段 99：按记录还原方块实体，交给它自己的渲染器（BER）画——模组机器/箱子的内容（能量、流体、物品、机器状态）。
        Map<BlockPos, byte[]> beMap = controller.blockEntitiesAt(blockPlayhead);
        if (!beMap.isEmpty()) {
            Map<BlockPos, BlockState> stateByPos = new HashMap<>();
            for (ReplayClientController.BlockDiff diff : diffs) {
                stateByPos.put(diff.pos(), diff.state());
            }
            BlockEntityRenderDispatcher beDispatcher = mc.getBlockEntityRenderDispatcher();
            for (Map.Entry<BlockPos, byte[]> entry : beMap.entrySet()) {
                BlockPos pos = entry.getKey();
                BlockState state = stateByPos.get(pos);
                if (state == null || state.isAir() || !state.hasBlockEntity()) {
                    continue;
                }
                int tx = pos.getX() + offX;
                int ty = pos.getY() + offY;
                int tz = pos.getZ() + offZ;
                if (!controller.isWithinProjection(tx + 0.5, ty + 0.5, tz + 0.5)) {
                    continue;
                }
                if (!blockRegionCovered && !controller.isChunkCovered(pos.getX() + 0.5, pos.getZ() + 0.5, blockPlayhead)) {
                    continue;
                }
                BlockEntity be = BlockEntityCache.get(pos, state, entry.getValue());
                if (be == null) {
                    continue;
                }
                BlockEntityRenderer<BlockEntity> beRenderer = beDispatcher.getRenderer(be);
                if (beRenderer == null) {
                    continue;
                }
                try {
                    be.setLevel(mc.level);
                    poseStack.pushPose();
                    poseStack.translate(tx - camera.x, ty - camera.y, tz - camera.z);
                    growProjectedBlock(poseStack);
                    int packedLight = LevelRenderer.getLightColor(mc.level, new BlockPos(tx, ty, tz));
                    beRenderer.render(be, event.getPartialTick(), poseStack, buffers, packedLight, OverlayTexture.NO_OVERLAY);
                    poseStack.popPose();
                } catch (Throwable ignored) {
                    poseStack.popPose();
                }
            }
        }
        if (translucent) {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
            buffers.endBatch(RenderType.translucent());
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        } else {
            buffers.endBatch();
        }
    }

    /** 把模型原本请求的 RenderType 统一改到指定（半透明）渲染类型。 */
    private static final class ForcedRenderTypeSource implements MultiBufferSource {
        private final MultiBufferSource.BufferSource delegate;
        private final RenderType forced;

        private ForcedRenderTypeSource(MultiBufferSource.BufferSource delegate, RenderType forced) {
            this.delegate = delegate;
            this.forced = forced;
        }

        @Override
        public VertexConsumer getBuffer(RenderType requested) {
            return this.delegate.getBuffer(this.forced);
        }
    }

    /** 分析结果的世界内高亮框（对比差异为橙色，热力图为黄→红热度色）。只读绘制。 */
    private static void renderHighlights(RenderLevelStageEvent event, Minecraft mc,
                                         ReplayClientController controller) {
        List<AnalysisResponsePacket.HighlightBox> boxes = controller.getHighlights();
        if (boxes.isEmpty()) {
            return;
        }
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        VertexConsumer lines = mc.renderBuffers().bufferSource().getBuffer(RenderType.lines());
        for (AnalysisResponsePacket.HighlightBox box : boxes) {
            LevelRenderer.renderLineBox(poseStack, lines,
                    box.minX() - camera.x, box.minY() - camera.y, box.minZ() - camera.z,
                    box.maxX() - camera.x, box.maxY() - camera.y, box.maxZ() - camera.z,
                    box.red(), box.green(), box.blue(), 1.0F);
        }
        mc.renderBuffers().bufferSource().endBatch();
    }

    /**
     * 历史实体透明度：原版实体渲染类型（entityCutout/solid 等）透明状态为 NO_TRANSPARENCY，
     * 不主动关闭混合；这里在批量绘制期间启用混合、关闭深度写入并设置 shaderColor alpha，
     * 结束后恢复不透明、深度写入与混合状态。只影响本段历史幽灵绘制。
     */
    private static void renderWithAlpha(float alpha, Runnable action) {
        if (alpha >= 0.999F) {
            action.run();
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(false);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, alpha);
        try {
            action.run();
        } finally {
            RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
        }
    }

    private static void renderGhosts(RenderLevelStageEvent event, Minecraft mc,
                                     ReplayClientController controller) {
        List<ReplayClientController.GhostState> ghosts = controller.ghostsForRender(event.getPartialTick());
        if (controller.isProjectionOnly() && LOGGED_GHOSTS.add(controllerKey(controller) + ":" + (int) (controller.getPlayhead() / 400.0))) {
            LOGGER.info("projection ghosts: region={} count={} playhead={}", controller.getRegionId(), ghosts.size(),
                    controller.getPlayhead());
        }
        double ghostPlayhead = controller.getPlayhead();
        boolean ghostRegionCovered = controller.isTimeCovered(ghostPlayhead);
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        String ck = controllerKey(controller);
        Set<String> seen = new HashSet<>();
        VertexConsumer lines = null;
        int animSteps = advanceAnimationClock(controller.getPlayhead(), System.identityHashCode(controller));
        // 阶段 81：被动投影的实体幽灵也平移到投影仪中心。
        double[] off = controller.isProjectionOnly() ? controller.projectionOffset() : new double[]{0.0, 0.0, 0.0};
        for (ReplayClientController.GhostState ghost : ghosts) {
            double gx = ghost.x() + off[0];
            double gy = ghost.y() + off[1];
            double gz = ghost.z() + off[2];
            double dx = gx - camera.x;
            double dy = gy - camera.y;
            double dz = gz - camera.z;
            if (dx * dx + dy * dy + dz * dz > 128.0 * 128.0) {
                continue;
            }
            if (!controller.isWithinProjection(gx, gy, gz)) {
                continue;
            }
            if (!ghostRegionCovered && !controller.isChunkCovered(ghost.x(), ghost.z(), ghostPlayhead)) {
                continue;
            }
            // 阶段 59：第一人称镜头位于被追踪幽灵的眼睛处——此时不渲染它自己的模型（否则整个头部糊在镜头前），
            // 也不要让它的轮廓框挡住画面；真实玩家的第一人称手/手持物由 ClientReplayHandMixin 隐藏。
            String gk = ck + ":" + ghost.uuid();
            if (ReplayCameraController.get().getMode() == ReplayCameraController.Mode.FIRST_PERSON
                    && ghost.uuid().equals(ReplayCameraController.get().getTracked())) {
                seen.add(gk);
                continue;
            }
            seen.add(gk);
            Entity entity = GHOST_ENTITIES.get(gk);
            if (entity == null) {
                entity = createGhostEntity(mc, ghost);
                if (entity != null) {
                    GHOST_ENTITIES.put(gk, entity);
                }
            }
            boolean rendered = false;
            if (entity != null) {
                try {
                    entity.setPos(gx, gy, gz);
                    entity.setYRot(ghost.yaw());
                    entity.setXRot(ghost.pitch());
                    entity.setYBodyRot(ghost.yaw());
                    entity.setYHeadRot(ghost.yaw());
                    entity.setOldPosAndRot();
                    if (entity instanceof RemotePlayer ghostPlayer) {
                        applyPlayerGear(ghostPlayer, ghost.gear());
                    }
                    // 阶段 99：把实体 NBT（模组实体的自定义状态）还原到幽灵上（只在变化时 load）。
                    byte[] ghostNbt = controller.ghostNbtAt(ghost.uuid(), ghostPlayhead);
                    if (ghostNbt != null) {
                        int nbtHash = Arrays.hashCode(ghostNbt);
                        Integer appliedHash = GHOST_NBT_HASH.get(gk);
                        if (appliedHash == null || appliedHash != nbtHash) {
                            try {
                                CompoundTag tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(ghostNbt)));
                                if (tag != null) {
                                    entity.load(tag);
                                    GHOST_NBT_HASH.put(gk, nbtHash);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    if (entity instanceof LivingEntity living) {
                        living.yBodyRotO = ghost.yaw();
                        living.yHeadRotO = ghost.yaw();
                        living.hurtTime = ghost.hurtTicks();
                        living.deathTime = ghost.deathTicks();
                        applyPose(living, ghost.poseFlags());
                        // 阶段 94：吃东西/喝药/拉弓/举盾等“使用物品”姿势——由 ENTITY_POSE 的 32/64 位精确驱动：
                        // 记录里玩家真的在 isUsingItem 才举起手，停下/换手都会及时变；旧日志没有这两位时退回 useTicks 近似。
                        int useBits = ghost.poseFlags() & 96;
                        if (useBits != 0) {
                            net.minecraft.world.InteractionHand useHand =
                                    (useBits & 32) != 0 ? net.minecraft.world.InteractionHand.MAIN_HAND
                                            : net.minecraft.world.InteractionHand.OFF_HAND;
                            if (!living.isUsingItem() || living.getUsedItemHand() != useHand) {
                                living.startUsingItem(useHand);
                            }
                        } else if (ghost.useTicks() > 0) {
                            if (!living.isUsingItem() || living.getUseItem().isEmpty()) {
                                living.startUsingItem(net.minecraft.world.InteractionHand.MAIN_HAND);
                            }
                        } else if (living.isUsingItem()) {
                            living.stopUsingItem();
                        }
                        for (int step = 0; step < animSteps; step++) {
                            living.walkAnimation.update(ghost.moving() ? 1.0F : 0.0F, 0.4F);
                        }
                        // 攻击/使用物品挥臂：attackTicks 从 8 递减到 1，换算成 0..1 的挥动进度，
                        // 并让 oAttackAnim 略微滞后，使原版 HumanoidModel 的挥臂/身体扭转动起来。
                        float swing = 0.0F;
                        float previousSwing = 0.0F;
                        if (ghost.attackTicks() > 0) {
                            swing = Math.min(1.0F, (8 - ghost.attackTicks()) / 8.0F);
                            if (swing < 0.1F) {
                                swing = 0.1F;
                            }
                            previousSwing = Math.max(0.0F, swing - 0.2F);
                        }
                        living.attackAnim = swing;
                        living.oAttackAnim = previousSwing;
                    }
                    BlockPos lightPos = BlockPos.containing(gx, gy, gz);
                    int packedLight = LevelRenderer.getLightColor(mc.level, lightPos);
                    dispatcher.render(entity, dx, dy, dz, 0.0F, event.getPartialTick(),
                            poseStack, buffers, packedLight);
                    rendered = true;
                } catch (RuntimeException ex) {
                    if (LOGGED_RENDER_FAILURES.add(gk)) {
                        LOGGER.warn("ChronoEcho ghost entity render failed: type={} uuid={} error={}",
                                ghost.type(), ghost.uuid(), ex.toString());
                    }
                    GHOST_ENTITIES.remove(gk);
                }
            }
            if (!rendered) {
                if (lines == null) {
                    lines = buffers.getBuffer(RenderType.lines());
                }
                // 无法创建渲染实体的类型（如被关闭轮廓的玩家）降级为线框标记，与真实实体隔离。
                LevelRenderer.renderLineBox(poseStack, lines,
                        dx - 0.35, dy, dz - 0.35,
                        dx + 0.35, dy + 1.8, dz + 0.35,
                        0.2F, 0.9F, 1.0F, 0.9F);
            }
        }
        GHOST_ENTITIES.keySet().removeIf(key -> key.startsWith(ck + ":") && !seen.contains(key));
        GHOST_NBT_HASH.keySet().removeIf(key -> key.startsWith(ck + ":") && !seen.contains(key));
        buffers.endBatch();
    }

    /**
     * 创建不入世界的临时幽灵实体：玩家用 RemotePlayer（原版 PlayerRenderer 渲染：皮肤/披风/
     * 盔甲/手持物全部由原版层完成；当前在线的玩家使用真实皮肤，离线/未知玩家用 DefaultPlayerSkin）。
     */
    private static Entity createGhostEntity(Minecraft mc, ReplayClientController.GhostState ghost) {
        try {
            if ("minecraft:player".equals(ghost.type())) {
                String name = "ghost";
                if (ghost.gear() != null && ghost.gear().name() != null && !ghost.gear().name().isEmpty()) {
                    name = ghost.gear().name();
                } else if (mc.getConnection() != null) {
                    net.minecraft.client.multiplayer.PlayerInfo info = mc.getConnection().getPlayerInfo(ghost.uuid());
                    if (info != null) {
                        name = info.getProfile().getName();
                    }
                }
                return new RemotePlayer(mc.level, new GameProfile(ghost.uuid(), name));
            }
            ResourceLocation typeKey = ResourceLocation.tryParse(ghost.type());
            EntityType<?> type = typeKey == null ? null : ForgeRegistries.ENTITY_TYPES.getValue(typeKey);
            if (type != null) {
                return type.create(mc.level);
            }
        } catch (RuntimeException ex) {
            if (LOGGED_RENDER_FAILURES.add("outline:" + ghost.uuid())) {
                LOGGER.warn("ChronoEcho ghost entity create failed: type={} uuid={} error={}",
                        ghost.type(), ghost.uuid(), ex.toString());
            }
        }
        return null;
    }

    /**
     * 把 PLAYER_EQUIPMENT 事件记录的 6 个槽位（头/胸/腿/脚/主手/副手）写到临时玩家上，
     * 让 PlayerRenderer 的盔甲层与手持物层显示历史装备。只在内容变化时设置，避免每帧触发装备事件。
     */
    private static void applyPlayerGear(RemotePlayer player, ReplayClientController.PlayerGear gear) {
        EquipmentSlot[] slots = {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
                EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND
        };
        for (int i = 0; i < slots.length; i++) {
            ItemStack wanted = ItemStack.EMPTY;
            if (gear != null && i < gear.items().length && gear.items()[i] != null && !gear.items()[i].isEmpty()) {
                ResourceLocation itemKey = ResourceLocation.tryParse(gear.items()[i]);
                Item item = itemKey == null ? null : ForgeRegistries.ITEMS.getValue(itemKey);
                if (item != null) {
                    int count = i < gear.counts().length ? gear.counts()[i] : 1;
                    wanted = new ItemStack(item, Math.max(1, count));
                    // 阶段 43：把记录的物品 NBT（附魔光效/自定义名/染色/耐久等）写回临时物品。
                    if (gear.tags() != null && i < gear.tags().length && gear.tags()[i] != null) {
                        try {
                            net.minecraft.nbt.CompoundTag tag = net.minecraft.nbt.NbtIo.read(
                                    new java.io.DataInputStream(new java.io.ByteArrayInputStream(gear.tags()[i])));
                            if (tag != null) {
                                wanted.setTag(tag);
                            }
                        } catch (java.io.IOException ignored) {
                        }
                    }
                }
            }
            ItemStack current = player.getItemBySlot(slots[i]);
            if (!ItemStack.matches(current, wanted)) {
                player.setItemSlot(slots[i], wanted);
            }
        }
    }

    /** 阶段 66：按记录的装备槽构建临时物品（含 NBT）；供幽灵模型与第一人称手持物 HUD 共用。 */
    public static ItemStack gearItem(ReplayClientController.PlayerGear gear, int slot) {
        if (gear == null || gear.items() == null || slot < 0 || slot >= gear.items().length
                || gear.items()[slot] == null || gear.items()[slot].isEmpty()) {
            return ItemStack.EMPTY;
        }
        ResourceLocation itemKey = ResourceLocation.tryParse(gear.items()[slot]);
        Item item = itemKey == null ? null : ForgeRegistries.ITEMS.getValue(itemKey);
        if (item == null) {
            return ItemStack.EMPTY;
        }
        int count = slot < gear.counts().length ? gear.counts()[slot] : 1;
        ItemStack wanted = new ItemStack(item, Math.max(1, count));
        if (gear.tags() != null && slot < gear.tags().length && gear.tags()[slot] != null) {
            try {
                net.minecraft.nbt.CompoundTag tag = net.minecraft.nbt.NbtIo.read(
                        new java.io.DataInputStream(new java.io.ByteArrayInputStream(gear.tags()[slot])));
                if (tag != null) {
                    wanted.setTag(tag);
                }
            } catch (java.io.IOException ignored) {
            }
        }
        return wanted;
    }


    /**
     * 阶段 44：把 ENTITY_POSE 记录的姿态标志应用到回放实体：
     * 潜行（SNEAKING + shift 按下）、奔跑（sprinting，加快四肢摆动）、游泳（SWIMMING）、
     * 鞘翅滑翔（FALL_FLYING 姿态）；标志恢复为 0 时回到站立。
     */
    private static void applyPose(LivingEntity living, int flags) {
        boolean sneaking = (flags & 1) != 0;
        boolean sprinting = (flags & 2) != 0;
        boolean swimming = (flags & 4) != 0;
        boolean fallFlying = (flags & 8) != 0;
        living.setSprinting(sprinting);
        living.setShiftKeyDown(sneaking);
        // 阶段 94：着地标志（原版 onGround，影响滑翔/跳跃相关动画判断）。
        living.setOnGround((flags & 16) != 0);
        // 阶段 94：鞘翅滑翔——原版 PlayerRenderer 用 isFallFlying()（共享标志 7）/
        // getFallFlyingTicks()（模型判断 >4 才切滑翔姿态）决定姿态，临时实体不会 tick，
        // 这里直接设共享标志并反射写 fallFlyingTicks。
        try {
            if (SET_SHARED_FLAG != null) {
                SET_SHARED_FLAG.invoke(living, 7, fallFlying);
            }
        } catch (Throwable ignored) {
        }
        try {
            if (FALL_FLYING_TICKS != null) {
                FALL_FLYING_TICKS.setInt(living, fallFlying ? 10 : 0);
            }
        } catch (Throwable ignored) {
        }
        if (swimming) {
            living.setPose(Pose.SWIMMING);
        } else if (fallFlying) {
            living.setPose(Pose.FALL_FLYING);
        } else if (sneaking) {
            living.setPose(Pose.CROUCHING);
        } else {
            living.setPose(Pose.STANDING);
        }
        // 阶段 54：游泳/鞘翅的水平姿态由原版 PlayerRenderer.setupTransforms 读取
        // LivingEntity.getSwimAmount(partialTicks) 决定；临时实体不会 tick，swimAmount 永远是 0，
        // 只设 Pose 的话幽灵仍会直立。这里直接写 swimAmount/swimAmountO（反射，字段名用官方映射名）。
        float swim = swimming || fallFlying ? 1.0F : 0.0F;
        try {
            SWIM_AMOUNT.setFloat(living, swim);
            SWIM_AMOUNT_O.setFloat(living, swim);
        } catch (Throwable ignored) {
        }
    }

    private static final java.lang.reflect.Field SWIM_AMOUNT = findField("swimAmount");
    private static final java.lang.reflect.Field FALL_FLYING_TICKS = findField("fallFlyingTicks");
    private static final java.lang.reflect.Method SET_SHARED_FLAG =
            findEntityMethod("setSharedFlag", int.class, boolean.class);

    private static java.lang.reflect.Method findEntityMethod(String name, Class<?>... params) {
        try {
            java.lang.reflect.Method method = net.minecraft.world.entity.Entity.class.getDeclaredMethod(name, params);
            method.setAccessible(true);
            return method;
        } catch (Throwable t) {
            return null;
        }
    }
    private static final java.lang.reflect.Field SWIM_AMOUNT_O = findField("swimAmountO");

    private static java.lang.reflect.Field findField(String name) {
        try {
            java.lang.reflect.Field field = LivingEntity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 历史玩家全息轮廓（阶段 26）：不使用实体发光标记，而是独立的线框人形 + 科技风角标：
     * - 人形：包围盒 + 头/躯干/双臂/双腿 线框；
     * - 颜色/强度来自回放界面配置（开关、4 色循环、强度 1-3）；
     * - 被跟踪（ReplayCameraController.tracked == 该玩家）时：颜色更亮、额外一层外扩轮廓与更大角标；
     * - 只由本渲染器绘制，与真实玩家实体无关（真实玩家不读取这些状态）。
     */
    private static void renderPlayerOutlines(RenderLevelStageEvent event, Minecraft mc,
                                             ReplayClientController controller) {
        List<ReplayClientController.GhostState> ghosts = controller.ghostsForRender(event.getPartialTick());
        double outlinePlayhead = controller.getPlayhead();
        boolean outlineRegionCovered = controller.isTimeCovered(outlinePlayhead);
        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        UUID tracked = ReplayCameraController.get().getTracked();
        float[] color = controller.getOutlineColor();
        int baseRings = Math.max(1, Math.min(3, controller.getOutlineIntensity()));
        VertexConsumer lines = null;
        double[] off = controller.isProjectionOnly() ? controller.projectionOffset() : new double[]{0.0, 0.0, 0.0};
        for (ReplayClientController.GhostState ghost : ghosts) {
            if (!"minecraft:player".equals(ghost.type())) {
                continue;
            }
            if (!outlineRegionCovered && !controller.isChunkCovered(ghost.x(), ghost.z(), outlinePlayhead)) {
                continue;
            }
            if (ReplayCameraController.get().getMode() == ReplayCameraController.Mode.FIRST_PERSON
                    && ghost.uuid().equals(tracked)) {
                continue;
            }
            double dx = ghost.x() + off[0] - camera.x;
            double dy = ghost.y() + off[1] - camera.y;
            double dz = ghost.z() + off[2] - camera.z;
            if (dx * dx + dy * dy + dz * dz > 128.0 * 128.0) {
                continue;
            }
            if (lines == null) {
                lines = mc.renderBuffers().bufferSource().getBuffer(RenderType.lines());
            }
            boolean selected = tracked != null && tracked.equals(ghost.uuid());
            float r = color[0];
            float g = color[1];
            float b = color[2];
            if (selected) {
                r = Math.min(1.0F, r * 0.6F + 0.4F);
                g = Math.min(1.0F, g * 0.6F + 0.4F);
                b = Math.min(1.0F, b * 0.6F + 0.4F);
            }
            int rings = baseRings + (selected ? 1 : 0);
            for (int ring = 0; ring < rings; ring++) {
                drawPlayerHologram(poseStack, lines, dx, dy, dz, ring * 0.035, r, g, b, selected);
            }
        }
        if (lines != null) {
            mc.renderBuffers().bufferSource().endBatch();
        }
    }

    private static void drawPlayerHologram(PoseStack poseStack, VertexConsumer lines,
                                           double x, double y, double z, double grow,
                                           float r, float g, float b, boolean selected) {
        double half = 0.35 + grow;
        double top = y + 1.8 + grow;
        // 整体包围盒
        LevelRenderer.renderLineBox(poseStack, lines,
                x - half, y - grow, z - half, x + half, top, z + half, r, g, b, 1.0F);
        // 玩家本体由原版 PlayerRenderer 渲染（皮肤/盔甲/手持物），这里只画外框与角标；
        // 模型无法创建/渲染时 renderGhosts 的失败分支会退回细线框，保证仍然可见。
        // 科技风角标（8 个角的小方块/短线）；选中时角标更大
        double corner = (selected ? 0.12 : 0.07) + grow;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sz = -1; sz <= 1; sz += 2) {
                for (int sy = 0; sy <= 1; sy++) {
                    double cx = x + sx * half;
                    double cy = sy == 0 ? y - grow : top;
                    double cz = z + sz * half;
                    LevelRenderer.renderLineBox(poseStack, lines,
                            cx - corner, cy - corner, cz - corner,
                            cx + corner, cy + corner, cz + corner, r, g, b, 1.0F);
                }
            }
        }
    }

    private static void box(PoseStack poseStack, VertexConsumer lines,
                            double x1, double y1, double z1, double x2, double y2, double z2,
                            float r, float g, float b) {
        LevelRenderer.renderLineBox(poseStack, lines, x1, y1, z1, x2, y2, z2, r, g, b, 1.0F);
    }

    /**
     * 动画时钟：按回放时间推进（不是按现实帧率），暂停时冻结；
     * 每个回放 tick 让每个存活幽灵的 walkAnimation 前进一步（与 LivingEntity.updateWalkAnimation 的 update(1.0,0.4) 对应）。
     */
    private static int advanceAnimationClock(double playhead, int controllerId) {
        double[] state = ANIM_STATE.computeIfAbsent(controllerId, id -> new double[]{Double.NaN, 0.0});
        int steps = 0;
        if (!Double.isNaN(state[0])) {
            double delta = playhead - state[0];
            if (delta < 0.0) {
                state[1] = 0.0;
            } else if (delta > 0.0 && delta < 40.0) {
                state[1] += delta;
                steps = (int) Math.min(3.0, Math.floor(state[1]));
                state[1] -= steps;
            }
        }
        state[0] = playhead;
        return steps;
    }

    /** 阶段 99：方块实体 NBT → BlockEntity 实例缓存（按 pos + NBT 哈希 + 当前方块状态）。 */
    private static final class BlockEntityCache {
        private static final Map<Long, Object[]> CACHE = new HashMap<>();

        static BlockEntity get(BlockPos pos, BlockState state, byte[] nbt) {
            int hash = Arrays.hashCode(nbt);
            Object[] old = CACHE.get(pos.asLong());
            if (old != null && (Integer) old[0] == hash && old[1] == state) {
                return (BlockEntity) old[2];
            }
            BlockEntity be = null;
            try {
                CompoundTag tag = NbtIo.read(new DataInputStream(new ByteArrayInputStream(nbt)));
                if (tag != null) {
                    be = BlockEntity.loadStatic(pos, state, tag);
                }
            } catch (Throwable ignored) {
            }
            if (CACHE.size() > 4096) {
                CACHE.clear();
            }
            CACHE.put(pos.asLong(), new Object[]{hash, state, be});
            return be;
        }
    }
}
