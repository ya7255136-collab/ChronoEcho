package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 服务器 -> 客户端：全息投影的自动播放进度（阶段 71）。
 * 投影器自己按 1× 速度循环播放区域历史；服务器每 10 tick 把当前播放时间广播给范围内玩家，
 * 客户端在两次广播之间本地平滑推进（见 ReplayClientController.onProjectionState）。
 */
public final class ProjectionStatePacket {
    public final BlockPos pos;
    public final long regionId;
    public final double playhead;
    /** 阶段 86：区域中心（记录范围的当前中心）——投影内容按它重新居中；Integer.MIN_VALUE = 未知。 */
    public final int centerX;
    public final int centerY;
    public final int centerZ;
    /** 阶段 92：true = 倒放（播放时间往回走）。 */
    public final boolean reverse;

    public ProjectionStatePacket(BlockPos pos, long regionId, double playhead) {
        this(pos, regionId, playhead, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, false);
    }

    public ProjectionStatePacket(BlockPos pos, long regionId, double playhead, int centerX, int centerY,
                                 int centerZ) {
        this(pos, regionId, playhead, centerX, centerY, centerZ, false);
    }

    public ProjectionStatePacket(BlockPos pos, long regionId, double playhead, int centerX, int centerY,
                                 int centerZ, boolean reverse) {
        this.pos = pos;
        this.regionId = regionId;
        this.playhead = playhead;
        this.centerX = centerX;
        this.centerY = centerY;
        this.centerZ = centerZ;
        this.reverse = reverse;
    }

    public static void encode(ProjectionStatePacket message, FriendlyByteBuf buffer) {
        buffer.writeBlockPos(message.pos);
        buffer.writeLong(message.regionId);
        buffer.writeDouble(message.playhead);
        buffer.writeInt(message.centerX);
        buffer.writeInt(message.centerY);
        buffer.writeInt(message.centerZ);
        buffer.writeBoolean(message.reverse);
    }

    public static ProjectionStatePacket decode(FriendlyByteBuf buffer) {
        return new ProjectionStatePacket(buffer.readBlockPos(), buffer.readLong(), buffer.readDouble(),
                buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readBoolean());
    }

    public static void handle(ProjectionStatePacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onProjectionState(message)));
        context.setPacketHandled(true);
    }
}
