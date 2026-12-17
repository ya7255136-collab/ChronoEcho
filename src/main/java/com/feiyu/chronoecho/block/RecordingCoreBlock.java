package com.feiyu.chronoecho.block;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.CoreScreenDataPacket;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 时空记录核心：每个核心方块绑定一个独立记录区域，放置时创建区域。
 */
public class RecordingCoreBlock extends BaseEntityBlock {
    public RecordingCoreBlock(Properties properties) {
        super(properties);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new RecordingCoreBlockEntity(pos, state);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel serverLevel
                && level.getBlockEntity(pos) instanceof RecordingCoreBlockEntity be
                && be.getRegionId() == 0L) {
            ServerState serverState = ServerState.get(serverLevel.getServer());
            RegionRecord region = RegionManager.createRegion(serverState, serverLevel, pos);
            be.setRegionId(region.id());
        }
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (level instanceof ServerLevel serverLevel
                && level.getBlockEntity(pos) instanceof RecordingCoreBlockEntity be) {
            ServerState serverState = ServerState.get(serverLevel.getServer());
            if (be.getRegionId() == 0L) {
                RegionRecord created = RegionManager.createRegion(serverState, serverLevel, pos);
                be.setRegionId(created.id());
            }
            RegionRecord region = RegionManager.find(serverState, be.getRegionId());
            if (region != null && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
                NetworkHandler.sendToPlayer(serverPlayer, CoreScreenDataPacket.from(region));
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!level.isClientSide && !state.is(newState.getBlock())
                && level.getBlockEntity(pos) instanceof RecordingCoreBlockEntity be) {
            long regionId = be.getRegionId();
            if (regionId != 0L && level instanceof ServerLevel serverLevel) {
                ServerState serverState = ServerState.getIfPresent(serverLevel.getServer());
                if (serverState != null) {
                    RegionManager.stopForCore(serverState, regionId);
                }
            }
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
