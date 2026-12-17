package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.network.HistoryCodec;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.HistoryQueryService;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.function.Supplier;

/**
 * 客户端 -> 服务器：请求某区域某个时间范围的历史窗口。
 */
public final class HistoryRequestPacket {
    private static final int CHUNK_BYTES = 32 * 1024;
    public static final int MAX_EVENTS = 50_000;

    private final long regionId;
    private final long from;
    private final long to;

    public HistoryRequestPacket(long regionId, long from, long to) {
        this.regionId = regionId;
        this.from = from;
        this.to = to;
    }

    public long regionId() { return regionId; }
    public long from() { return from; }
    public long to() { return to; }

    public static void encode(HistoryRequestPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeLong(message.from);
        buffer.writeLong(message.to);
    }

    public static HistoryRequestPacket decode(FriendlyByteBuf buffer) {
        return new HistoryRequestPacket(buffer.readLong(), buffer.readLong(), buffer.readLong());
    }

    public static void handle(HistoryRequestPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender == null) {
                return;
            }
            ServerState state = ServerState.getIfPresent(sender.serverLevel().getServer());
            if (state == null) {
                return;
            }
            if (!PermissionManager.canViewHistory(sender)) {
                return;
            }
            if (!state.allowHistoryRequest(sender)) {
                // 阶段 69：限流不再静默丢弃——给请求者一条提示（默认 10 秒内最多 20 次历史/快照请求）。
                sender.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "chronoecho.msg.rate_limited"), false);
                return;
            }
            RegionRecord region = RegionManager.find(state, message.regionId);
            if (region == null) {
                return;
            }
            try {
                HistoryQueryService.Window window = HistoryQueryService.build(state, region,
                        message.from, message.to, MAX_EVENTS);
                byte[] payload = HistoryCodec.encodeEvents(window.events());
                int totalChunks = (payload.length + CHUNK_BYTES - 1) / CHUNK_BYTES;
                NetworkHandler.sendToPlayer(sender, new HistoryMetaPacket(
                        window.regionId(), window.dimension(), window.from(), window.to(),
                        window.events().size(), window.truncated(), payload.length, totalChunks,
                        window.coverage(), window.snapshots(), window.bookmarks(), window.chunkCoverage()));
                for (int i = 0; i < totalChunks; i++) {
                    int start = i * CHUNK_BYTES;
                    int end = Math.min(payload.length, start + CHUNK_BYTES);
                    byte[] chunk = new byte[end - start];
                    System.arraycopy(payload, start, chunk, 0, chunk.length);
                    NetworkHandler.sendToPlayer(sender, new HistoryChunkPacket(window.regionId(), i, chunk));
                }
            } catch (Exception e) {
                // 查询失败时不向客户端发送伪造数据；记录到服务器日志由上层观测
                com.mojang.logging.LogUtils.getLogger().warn("ChronoEcho history query failed: {}", e.toString());
            }
        });
        context.setPacketHandled(true);
    }
}
