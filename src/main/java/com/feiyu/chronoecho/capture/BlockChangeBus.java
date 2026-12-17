package com.feiyu.chronoecho.capture;

import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 方块变化信号总线（阶段 0 为探针，阶段 1 接入 BlockRecorder）。
 *
 * <p>由 Mixin 调用；这里负责最便宜的服务端判断与转交，不直接接触存储或网络。</p>
 */
public final class BlockChangeBus {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final AtomicLong HOOK_CALLS = new AtomicLong();
    private static final AtomicBoolean FIRST_LOGGED = new AtomicBoolean();

    private BlockChangeBus() {
    }

    /**
     * 在 {@code Level#setBlock} 成功返回后调用。
     */
    public static void onBlockSet(Level level, BlockPos pos, BlockState state) {
        if (level.isClientSide || !(level instanceof ServerLevel serverLevel)) {
            return;
        }
        HOOK_CALLS.incrementAndGet();
        ServerState serverState = ServerState.getIfPresent(serverLevel.getServer());
        if (serverState != null) {
            serverState.blockRecorder().onBlockSet(serverLevel, pos, state);
        }
        if (FIRST_LOGGED.compareAndSet(false, true)) {
            ResourceKey<Level> dim = level.dimension();
            LOGGER.info("[probe] block-change hook active: first change at {} state={} dim={}",
                    pos, state, dim.location());
        }
    }

    public static long hookCalls() {
        return HOOK_CALLS.get();
    }
}
