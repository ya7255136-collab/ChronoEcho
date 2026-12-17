package com.feiyu.chronoecho.block;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.network.packet.OpenReplayPacket;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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
 * 回放终端：右键打开历史回放界面；未绑定区域时绑定到覆盖自己/最近的区域记录。
 */
public class ReplayTerminalBlock extends BaseEntityBlock {
    public ReplayTerminalBlock(Properties properties) {
        super(properties);
    }

    @Override
    public RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ReplayTerminalBlockEntity(pos, state);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (level instanceof ServerLevel serverLevel
                && level.getBlockEntity(pos) instanceof ReplayTerminalBlockEntity be) {
            ServerState serverState = ServerState.get(serverLevel.getServer());
            RegionRecord region = be.getRegionId() != 0L
                    ? RegionManager.find(serverState, be.getRegionId()) : null;
            if (region == null) {
                region = RegionManager.findForTerminal(serverState, serverLevel, pos);
                if (region != null) {
                    be.setRegionId(region.id());
                }
            }
            if (region == null) {
                player.displayClientMessage(Component.translatable("chronoecho.msg.no_region"), false);
                return InteractionResult.CONSUME;
            }
            if (player instanceof ServerPlayer serverPlayer) {
                if (!PermissionManager.canViewHistory(serverPlayer)) {
                    serverPlayer.displayClientMessage(Component.translatable("chronoecho.msg.no_permission"), false);
                    return InteractionResult.CONSUME;
                }
                NetworkHandler.sendToPlayer(serverPlayer,
                        new OpenReplayPacket(region.id(), region.dimension().toString()));
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
