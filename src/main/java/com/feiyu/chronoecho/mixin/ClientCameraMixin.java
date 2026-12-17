package com.feiyu.chronoecho.mixin;

import com.feiyu.chronoecho.client.replay.ReplayCameraController;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * M3（仅客户端）：回放镜头激活时覆盖 Camera 的位置与旋转，不影响真实玩家实体。
 * 未激活时完全走原版逻辑。
 */
@Mixin(Camera.class)
public abstract class ClientCameraMixin {
    @Shadow
    protected abstract void setRotation(float yRot, float xRot);

    @Shadow
    protected abstract void setPosition(Vec3 position);

    @Inject(
            method = "setup(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
            at = @At("RETURN")
    )
    private void chronoecho$applyReplayCamera(BlockGetter level, Entity entity, boolean detached,
                                              boolean thirdPersonReverse, float partialTick, CallbackInfo ci) {
        // 阶段 80：选择记录范围改为玩家第一人称视角（不再改相机）。
        ReplayCameraController controller = ReplayCameraController.get();
        if (!controller.isActive()) {
            return;
        }
        // 阶段 71：被动投影不接管镜头（真实玩家照常移动/转视角，投影像世界里的“3D 屏幕”自己播放）。
        if (com.feiyu.chronoecho.client.replay.ReplayClientController.get().isProjectionOnly()) {
            return;
        }
        // 阶段 73：回放终端界面关掉后（按 ESC）回放继续播放，但镜头还给真实玩家——可以边走边看。
        if (!com.feiyu.chronoecho.client.replay.ReplayClientController.isReplayTerminalScreenOpen()) {
            return;
        }
        this.setRotation(controller.getYaw(), controller.getPitch());
        this.setPosition(new Vec3(controller.getX(), controller.getY(), controller.getZ()));
    }
}
