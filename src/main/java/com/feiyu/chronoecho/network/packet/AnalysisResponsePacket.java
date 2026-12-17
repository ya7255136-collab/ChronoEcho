package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 服务器 -> 客户端：分析结果（逐行文本）。只发给发起请求的玩家。
 */
public final class AnalysisResponsePacket {
    /** 世界内高亮框（世界坐标，含颜色），用于对比差异或热力图的回放叠加显示。 */
    public record HighlightBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ,
                               float red, float green, float blue) {
    }

    public final int kind;
    public final long regionId;
    public final List<String> lines;
    public final List<HighlightBox> highlights;

    public AnalysisResponsePacket(int kind, long regionId, List<String> lines, List<HighlightBox> highlights) {
        this.kind = kind;
        this.regionId = regionId;
        this.lines = lines;
        this.highlights = highlights;
    }

    public static void encode(AnalysisResponsePacket message, FriendlyByteBuf buffer) {
        buffer.writeVarInt(message.kind);
        buffer.writeLong(message.regionId);
        buffer.writeVarInt(message.lines.size());
        for (String line : message.lines) {
            buffer.writeUtf(line, 1024);
        }
        buffer.writeVarInt(message.highlights.size());
        for (HighlightBox box : message.highlights) {
            buffer.writeDouble(box.minX());
            buffer.writeDouble(box.minY());
            buffer.writeDouble(box.minZ());
            buffer.writeDouble(box.maxX());
            buffer.writeDouble(box.maxY());
            buffer.writeDouble(box.maxZ());
            buffer.writeFloat(box.red());
            buffer.writeFloat(box.green());
            buffer.writeFloat(box.blue());
        }
    }

    public static AnalysisResponsePacket decode(FriendlyByteBuf buffer) {
        int kind = buffer.readVarInt();
        long regionId = buffer.readLong();
        int count = buffer.readVarInt();
        List<String> lines = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            lines.add(buffer.readUtf(1024));
        }
        int highlightCount = buffer.readVarInt();
        List<HighlightBox> highlights = new ArrayList<>(highlightCount);
        for (int i = 0; i < highlightCount; i++) {
            highlights.add(new HighlightBox(buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
                    buffer.readDouble(), buffer.readDouble(), buffer.readDouble(),
                    buffer.readFloat(), buffer.readFloat(), buffer.readFloat()));
        }
        return new AnalysisResponsePacket(kind, regionId, lines, highlights);
    }

    public static void handle(AnalysisResponsePacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onAnalysis(message)));
        context.setPacketHandled(true);
    }
}
