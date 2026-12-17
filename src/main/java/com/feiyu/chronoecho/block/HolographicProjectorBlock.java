package com.feiyu.chronoecho.block;

import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.DeviceActions;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 全息投影器：右键打开设备界面（阶段 42）；界面中可开关投影、设置显示半径/透明度/常驻投影。
 * 开启时复用回放渲染层投射绑定区域历史（只做视觉、不改变世界），关闭时清除客户端显示。
 */
public class HolographicProjectorBlock extends BaseEntityBlock {
    public HolographicProjectorBlock(Properties properties) {
        super(properties);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ChronoDeviceBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (level instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
            // 阶段 75：投影仪与记录核心合并——第一次右键时若附近没有区域，就在投影仪处新建一个区域（核心=投影仪）。
            ServerState serverState = ServerState.getIfPresent(serverLevel.getServer());
            if (serverState != null) {
                RegionRecord region = be(serverLevel, pos, serverState);
                if (region != null) {
                    if (serverLevel.getBlockEntity(pos) instanceof ChronoDeviceBlockEntity device) {
                        device.setRegionId(region.id());
                    }
                }
            }
            DeviceActions.openScreen(serverPlayer, serverLevel, pos);
            return InteractionResult.CONSUME;
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static @Nullable RegionRecord be(ServerLevel level, BlockPos pos, ServerState state) {
        ChronoDeviceBlockEntity device = level.getBlockEntity(pos) instanceof ChronoDeviceBlockEntity d ? d : null;
        RegionRecord region = device != null && device.getRegionId() != 0L
                ? RegionManager.find(state, device.getRegionId()) : null;
        if (region == null) {
            region = RegionManager.findForTerminal(state, level, pos);
        }
        if (region == null) {
            region = RegionManager.createRegion(state, level, pos);
        }
        return region;
    }
}
