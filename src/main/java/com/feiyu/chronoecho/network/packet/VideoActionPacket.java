package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.server.ServerState;
import com.feiyu.chronoecho.server.VideoActions;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 阶段 95：视频播放控制（客户端 -> 服务器）。投影仪上的“视频播放”界面：选择/播放/暂停/停止/音量/循环。
 */
public final class VideoActionPacket {
    public static final int PLAY = 0;
    public static final int PAUSE = 1;
    public static final int STOP = 2;
    public static final int VOL_UP = 3;
    public static final int VOL_DOWN = 4;
    public static final int LOOP = 5;
    public static final int SPEED = 6;
    /** 客户端告知片长（name = 毫秒数），服务器用来夹住播放位置、判断“播完了”。 */
    public static final int DURATION = 7;

    public final BlockPos pos;
    public final int action;
    public final String name;

    public VideoActionPacket(BlockPos pos, int action, String name) {
        this.pos = pos;
        this.action = action;
        this.name = name == null ? "" : name;
    }

    public static void encode(VideoActionPacket message, FriendlyByteBuf buffer) {
        buffer.writeBlockPos(message.pos);
        buffer.writeVarInt(message.action);
        buffer.writeUtf(message.name, 128);
    }

    public static VideoActionPacket decode(FriendlyByteBuf buffer) {
        return new VideoActionPacket(buffer.readBlockPos(), buffer.readVarInt(), buffer.readUtf(128));
    }

    public static void handle(VideoActionPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender == null || !(sender.level() instanceof ServerLevel level)) {
                return;
            }
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state == null) {
                return;
            }
            VideoActions.handle(sender, level, state, message);
        });
        context.setPacketHandled(true);
    }
}
