package com.feiyu.chronoecho.mixin;

import com.feiyu.chronoecho.capture.BlockChangeBus;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * M1：方块变化兜底钩子。
 *
 * <p>Forge 1.20.1 没有覆盖全部修改路径的方块变化事件；活塞、液体、爆炸、红石与多数模组修改
 * 最终都会经过 {@code Level#setBlock(BlockPos, BlockState, int, int)}（3 参数重载与
 * {@code setBlockAndUpdate} 均委托给它）。这里只在服务端、且调用确实改变了方块时，
 * 把“位置 + 最终状态”交给 {@link BlockChangeBus}；本类不取消原方法、不做存储/网络逻辑。</p>
 */
@Mixin(Level.class)
public abstract class ServerLevelBlockMixin {

    @Inject(
            method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
            at = @At("RETURN")
    )
    private void chronoecho$afterSetBlock(BlockPos pos, BlockState state, int flags, int recursionLeft,
                                          CallbackInfoReturnable<Boolean> cir) {
        if (!Boolean.TRUE.equals(cir.getReturnValue())) {
            return;
        }
        Level self = (Level) (Object) this;
        BlockChangeBus.onBlockSet(self, pos, state);
    }
}
