package com.feiyu.chronoecho.mixin;

import com.feiyu.chronoecho.capture.ContainerChangeBus;
import net.minecraft.world.Container;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * M2（continue）：clearContent 的观察钩子（服务端）。使用 slot=-1 表示整容器对比。
 */
@Mixin(targets = {
        "net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity",
        "net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity",
        "net.minecraft.world.level.block.entity.BrewingStandBlockEntity",
        "net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity",
        "net.minecraft.world.entity.vehicle.AbstractMinecartContainer"
})
public abstract class ContainerClearMixin {
    @Inject(method = "clearContent()V", at = @At("HEAD"))
    private void chronoecho$beforeClear(CallbackInfo ci) {
        ContainerChangeBus.before((Container) (Object) this, -1);
    }

    @Inject(method = "clearContent()V", at = @At("RETURN"))
    private void chronoecho$afterClear(CallbackInfo ci) {
        ContainerChangeBus.after((Container) (Object) this, -1);
    }
}
