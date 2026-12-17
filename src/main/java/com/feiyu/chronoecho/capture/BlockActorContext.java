package com.feiyu.chronoecho.capture;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Forge 事件（玩家破坏 / 实体放置）与方块变化兜底钩子之间的短生命周期“操作者”提示。
 * 只在服务器线程使用。
 */
public final class BlockActorContext {
    private static final ThreadLocal<Hint> HINT = new ThreadLocal<>();

    private BlockActorContext() {
    }

    private record Hint(ResourceKey<Level> dimension, long packedPos, long gameTime, UUID actor) {
    }

    public static void set(Level level, BlockPos pos, @Nullable UUID actor) {
        if (actor != null) {
            HINT.set(new Hint(level.dimension(), pos.asLong(), level.getGameTime(), actor));
        }
    }

    public static @Nullable UUID consume(ResourceKey<Level> dimension, BlockPos pos, long gameTime) {
        Hint hint = HINT.get();
        if (hint != null && hint.dimension().equals(dimension)
                && hint.packedPos() == pos.asLong() && hint.gameTime() == gameTime) {
            HINT.remove();
            return hint.actor();
        }
        return null;
    }
}
