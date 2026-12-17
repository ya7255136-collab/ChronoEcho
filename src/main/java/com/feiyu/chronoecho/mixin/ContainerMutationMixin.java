package com.feiyu.chronoecho.mixin;

import com.feiyu.chronoecho.capture.ContainerChangeBus;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * M2：容器 setItem / removeItem 的观察钩子（服务端）。
 * 只把 before/after 信号交给 ContainerChangeBus，不修改容器原有逻辑。
 * 覆盖：箱子/木桶/潜影盒/发射器/投掷器所在的 RandomizableContainerBlockEntity、漏斗（重写）、熔炉、酿造台、
 * 雕纹书架、运输类容器。
 */
@Mixin(targets = {
        "net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity",
        "net.minecraft.world.level.block.entity.HopperBlockEntity",
        "net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity",
        "net.minecraft.world.level.block.entity.BrewingStandBlockEntity",
        "net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity",
        "net.minecraft.world.entity.vehicle.AbstractMinecartContainer"
})
public abstract class ContainerMutationMixin {
    @Inject(method = "setItem(ILnet/minecraft/world/item/ItemStack;)V", at = @At("HEAD"))
    private void chronoecho$beforeSetItem(int slot, ItemStack stack, CallbackInfo ci) {
        ContainerChangeBus.before((Container) (Object) this, slot);
    }

    @Inject(method = "setItem(ILnet/minecraft/world/item/ItemStack;)V", at = @At("RETURN"))
    private void chronoecho$afterSetItem(int slot, ItemStack stack, CallbackInfo ci) {
        ContainerChangeBus.after((Container) (Object) this, slot);
    }

    @Inject(method = "removeItem(II)Lnet/minecraft/world/item/ItemStack;", at = @At("HEAD"))
    private void chronoecho$beforeRemoveItem(int slot, int amount, CallbackInfoReturnable<ItemStack> cir) {
        ContainerChangeBus.before((Container) (Object) this, slot);
    }

    @Inject(method = "removeItem(II)Lnet/minecraft/world/item/ItemStack;", at = @At("RETURN"))
    private void chronoecho$afterRemoveItem(int slot, int amount, CallbackInfoReturnable<ItemStack> cir) {
        ContainerChangeBus.after((Container) (Object) this, slot);
    }
}
