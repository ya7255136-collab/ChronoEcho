package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.AnalysisService;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;

/**
 * 客户端 -> 服务器：请求建筑变化对比或事件热力图（回放界面的“分析”页使用）。
 */
public final class AnalysisRequestPacket {
    public static final int KIND_DIFF = 0;
    public static final int KIND_HEATMAP = 1;

    public final int kind;
    public final long regionId;
    public final long a;
    public final long b;
    public final String category;

    public AnalysisRequestPacket(int kind, long regionId, long a, long b, String category) {
        this.kind = kind;
        this.regionId = regionId;
        this.a = a;
        this.b = b;
        this.category = category == null ? "" : category;
    }

    public static void encode(AnalysisRequestPacket message, FriendlyByteBuf buffer) {
        buffer.writeVarInt(message.kind);
        buffer.writeLong(message.regionId);
        buffer.writeLong(message.a);
        buffer.writeLong(message.b);
        buffer.writeUtf(message.category);
    }

    public static AnalysisRequestPacket decode(FriendlyByteBuf buffer) {
        return new AnalysisRequestPacket(buffer.readVarInt(), buffer.readLong(), buffer.readLong(),
                buffer.readLong(), buffer.readUtf());
    }

    public static void handle(AnalysisRequestPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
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
                sender.displayClientMessage(Component.translatable("chronoecho.msg.no_permission"), false);
                return;
            }
            RegionRecord region = RegionManager.find(state, message.regionId);
            List<String> lines = new ArrayList<>();
            List<AnalysisResponsePacket.HighlightBox> highlights = new ArrayList<>();
            if (region == null) {
                lines.add("未找到区域 #" + message.regionId);
            } else {
                try {
                    if (message.kind == KIND_DIFF) {
                        AnalysisService.DiffResult result = AnalysisService.diff(state, region, message.a, message.b);
                        lines.add("对比 " + message.a + ".." + message.b + "：新增=" + result.added()
                                + " 移除=" + result.removed() + " 变更=" + result.changed()
                                + " 缺口风险=" + result.coverageGapRisk() + " 不完整=" + result.incomplete());
                        int limit = Math.min(result.samples().size(), 12);
                        for (int i = 0; i < limit; i++) {
                            lines.add("  " + result.samples().get(i));
                        }
                        if (result.samples().isEmpty()) {
                            lines.add("  （没有差异样本）");
                        }
                        for (BlockPos pos : result.positions()) {
                            highlights.add(new AnalysisResponsePacket.HighlightBox(
                                    pos.getX(), pos.getY(), pos.getZ(),
                                    pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0,
                                    1.0F, 0.55F, 0.15F));
                        }
                    } else {
                        List<AnalysisService.HeatCell> cells = AnalysisService.heatmap(state, region,
                                message.a, message.b, message.category);
                        lines.add("热力图 " + message.a + ".." + message.b + " 分类=" + message.category
                                + " 区块数=" + cells.size());
                        int limit = Math.min(cells.size(), 12);
                        for (int i = 0; i < limit; i++) {
                            AnalysisService.HeatCell cell = cells.get(i);
                            lines.add("  区块 (" + cell.chunkX() + "," + cell.chunkZ() + ") 次数=" + cell.count());
                        }
                        if (cells.isEmpty()) {
                            lines.add("  （该时间范围内没有匹配事件）");
                        }
                        int maxCount = 1;
                        for (AnalysisService.HeatCell cell : cells) {
                            maxCount = Math.max(maxCount, cell.count());
                        }
                        for (AnalysisService.HeatCell cell : cells) {
                            double minX = Math.max(region.bounds().minX(), cell.chunkX() * 16.0);
                            double minZ = Math.max(region.bounds().minZ(), cell.chunkZ() * 16.0);
                            double maxX = Math.min(region.bounds().maxX() + 1.0, (cell.chunkX() + 1) * 16.0);
                            double maxZ = Math.min(region.bounds().maxZ() + 1.0, (cell.chunkZ() + 1) * 16.0);
                            if (maxX <= minX || maxZ <= minZ) {
                                continue;
                            }
                            float weight = (float) cell.count() / (float) maxCount;
                            highlights.add(new AnalysisResponsePacket.HighlightBox(
                                    minX, region.bounds().minY(), minZ, maxX, region.bounds().maxY() + 1.0, maxZ,
                                    1.0F, 0.9F - 0.7F * weight, 0.15F));
                        }
                    }
                } catch (Exception e) {
                    lines.add("分析失败：" + e);
                }
            }
            NetworkHandler.sendToPlayer(sender,
                    new AnalysisResponsePacket(message.kind, message.regionId, lines, highlights));
        });
        context.setPacketHandled(true);
    }
}
