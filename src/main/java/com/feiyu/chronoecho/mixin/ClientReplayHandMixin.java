package com.feiyu.chronoecho.mixin;

import com.feiyu.chronoecho.client.replay.ReplayCameraController;
import com.feiyu.chronoecho.client.replay.ReplayClientController;
import com.feiyu.chronoecho.client.replay.ReplayOverlayRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 阶段 59/69（仅客户端）：回放第一人称的手部。
 * - 没有追踪目标/没有装备记录/非第一人称：隐藏真实玩家的第一人称手（避免显示真实玩家自己的手）。
 * - 第一人称有追踪实体且有记录的装备时：把真实玩家的主/副手临时换成幽灵记录的物品、把 attackAnim 设成幽灵的挥动进度，
 *   让原版 ItemInHandRenderer 画出“原版手臂 + 历史手持物 + 挥动”。
 * - 替换在**下一帧的 HEAD** 还原（先还原上一帧的替换，再决定本帧替换/隐藏）。
 *   为什么不在 TAIL 还原：实测在 TAIL 还原时（renderItemInHand 返回后）手里的物品已经变回真实物品——
 *   原版手的物品是在渲染批次里延迟取用的，必须让替换跨过这一帧的渲染。
 */
@Mixin(GameRenderer.class)
public abstract class ClientReplayHandMixin {
    private static String chronoecho$lastDbg;
    private static ItemStack chronoecho$savedMain;
    private static ItemStack chronoecho$savedOff;
    private static float chronoecho$savedAttack;
    private static float chronoecho$savedOAttack;

    @Inject(
            method = "renderItemInHand(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/Camera;F)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void chronoecho$applyReplayHand(PoseStack poseStack, Camera camera, float partialTick, CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        // 先还原上一帧对真实玩家的临时替换（如果有）。
        if (chronoecho$savedMain != null && player != null) {
            player.setItemSlot(EquipmentSlot.MAINHAND, chronoecho$savedMain);
            player.setItemSlot(EquipmentSlot.OFFHAND, chronoecho$savedOff == null ? ItemStack.EMPTY : chronoecho$savedOff);
            player.attackAnim = chronoecho$savedAttack;
            player.oAttackAnim = chronoecho$savedOAttack;
        }
        chronoecho$savedMain = null;
        chronoecho$savedOff = null;

        ReplayClientController controller = ReplayClientController.get();
        StringBuilder dbg = new StringBuilder("active=").append(controller.isActive())
                .append(" meta=").append(controller.isMetaReceived())
                .append(" mode=").append(ReplayCameraController.get().getMode())
                .append(" tracked=").append(ReplayCameraController.get().getTracked());
        if (!controller.isActive()) {
            chronoecho$log(dbg.toString());
            return;
        }
        // 阶段 73：回放终端界面关掉后（按 ESC）回放继续播放，但第一人称手还给真实玩家。
        if (!ReplayClientController.isReplayTerminalScreenOpen()) {
            chronoecho$log(dbg.toString());
            return;
        }
        if (ReplayCameraController.get().getMode() != ReplayCameraController.Mode.FIRST_PERSON) {
            chronoecho$log(dbg.toString());
            return;
        }
        java.util.UUID tracked = ReplayCameraController.get().getTracked();
        if (tracked == null || player == null) {
            chronoecho$log(dbg.toString());
            ci.cancel();
            return;
        }
        ReplayClientController.GhostState target = null;
        for (ReplayClientController.GhostState ghost : controller.ghostsAt(controller.getPlayhead())) {
            if (ghost.uuid().equals(tracked)) {
                target = ghost;
                break;
            }
        }
        dbg.append(" ghost=").append(target != null)
                .append(" gear=").append(target != null && target.gear() != null);
        if (target == null || target.gear() == null) {
            chronoecho$log(dbg.toString());
            ci.cancel();
            return;
        }
        ItemStack main = ReplayOverlayRenderer.gearItem(target.gear(), 4);
        ItemStack off = ReplayOverlayRenderer.gearItem(target.gear(), 5);
        dbg.append(" main=").append(main).append(" real=").append(player.getMainHandItem());
        chronoecho$log(dbg.toString());
        chronoecho$savedMain = player.getMainHandItem();
        chronoecho$savedOff = player.getOffhandItem();
        chronoecho$savedAttack = player.attackAnim;
        chronoecho$savedOAttack = player.oAttackAnim;
        player.setItemSlot(EquipmentSlot.MAINHAND, main);
        player.setItemSlot(EquipmentSlot.OFFHAND, off);
        float swing = 0.0F;
        float previousSwing = 0.0F;
        if (target.attackTicks() > 0) {
            swing = Math.min(1.0F, (8 - target.attackTicks()) / 8.0F);
            if (swing < 0.1F) {
                swing = 0.1F;
            }
            previousSwing = Math.max(0.0F, swing - 0.2F);
        }
        player.attackAnim = swing;
        player.oAttackAnim = previousSwing;
    }

    private static void chronoecho$log(String state) {
        if (!state.equals(chronoecho$lastDbg)) {
            chronoecho$lastDbg = state;
            org.apache.logging.log4j.LogManager.getLogger("ChronoEcho")
                    .info("replay first-person hand: {}", state);
        }
    }
}
