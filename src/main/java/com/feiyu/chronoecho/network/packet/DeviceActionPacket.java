package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.server.DeviceActions;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 -> 服务器：高级设备界面上的操作（阶段 42）。
 */
public final class DeviceActionPacket {
    public static final int PROJECTOR_TOGGLE = 0;
    public static final int PROJECTOR_NEXT_RADIUS = 1;
    public static final int PROJECTOR_NEXT_ALPHA = 2;
    public static final int PROJECTOR_TOGGLE_PERSISTENT = 3;
    public static final int STORAGE_REFRESH = 4;
    public static final int EXPANDER_EXPAND = 5;
    /** 阶段 75：投影仪（合并记录核心）上的记录控制。 */
    public static final int RECORD_START = 6;
    public static final int RECORD_PAUSE = 7;
    public static final int RECORD_RESUME = 8;
    public static final int RECORD_STOP = 9;
    public static final int SHOW_BOUNDARY = 10;
    /** 阶段 76：投影仪上扩大/缩小半径（每次 ±2 格）；存储器手动清理。 */
    public static final int PROJECTOR_RADIUS_UP = 11;
    public static final int PROJECTOR_RADIUS_DOWN = 12;
    public static final int STORAGE_CLEAN_ONE = 13;
    public static final int STORAGE_CLEAN_TO_80 = 14;
    /** 阶段 77：投影仪上打开回放终端；存储器列表里删除某条记录（带 regionId）。 */
    public static final int OPEN_REPLAY_TERMINAL = 15;
    public static final int STORAGE_DELETE_REGION = 16;
    /** 阶段 78：关闭边界显示。 */
    public static final int HIDE_BOUNDARY = 17;
    /** 阶段 79：选择并播放某一条记录的投影（带 regionId）。 */
    public static final int PLAY_RECORDING = 18;
    /** 阶段 92：切换投影倒放。 */
    public static final int PROJECTOR_TOGGLE_REVERSE = 19;

    private final BlockPos pos;
    private final int action;
    /** 阶段 77：针对某个区域的附加参数（存储器“删除记录”用；其他操作为 0）。 */
    private final long regionId;

    public DeviceActionPacket(BlockPos pos, int action) {
        this(pos, action, 0L);
    }

    public DeviceActionPacket(BlockPos pos, int action, long regionId) {
        this.pos = pos;
        this.action = action;
        this.regionId = regionId;
    }

    public BlockPos pos() { return pos; }
    public int action() { return action; }
    public long regionId() { return regionId; }

    public static void encode(DeviceActionPacket message, FriendlyByteBuf buffer) {
        buffer.writeBlockPos(message.pos);
        buffer.writeVarInt(message.action);
        buffer.writeLong(message.regionId);
    }

    public static DeviceActionPacket decode(FriendlyByteBuf buffer) {
        return new DeviceActionPacket(buffer.readBlockPos(), buffer.readVarInt(), buffer.readLong());
    }

    public static void handle(DeviceActionPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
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
            DeviceActions.handle(sender, level, state, message.pos, message.action, message.regionId);
        });
        context.setPacketHandled(true);
    }
}
