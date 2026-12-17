package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import com.feiyu.chronoecho.history.HistoryTypes.CoverageSpan;
import com.feiyu.chronoecho.history.HistoryTypes.BookmarkInfo;
import com.feiyu.chronoecho.history.HistoryTypes.ChunkCoverageSpan;
import com.feiyu.chronoecho.history.HistoryTypes.SnapshotInfo;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

public final class HistoryMetaPacket {
    public final long regionId;
    public final String dimension;
    public final long from;
    public final long to;
    public final int eventCount;
    public final boolean truncated;
    public final int totalLength;
    public final int totalChunks;
    public final List<CoverageSpan> coverage;
    public final List<SnapshotInfo> snapshots;
    public final List<BookmarkInfo> bookmarks;
    public final List<ChunkCoverageSpan> chunkCoverage;

    public HistoryMetaPacket(long regionId, String dimension, long from, long to, int eventCount,
                             boolean truncated, int totalLength, int totalChunks,
                             List<CoverageSpan> coverage, List<SnapshotInfo> snapshots,
                             List<BookmarkInfo> bookmarks, List<ChunkCoverageSpan> chunkCoverage) {
        this.regionId = regionId;
        this.dimension = dimension;
        this.from = from;
        this.to = to;
        this.eventCount = eventCount;
        this.truncated = truncated;
        this.totalLength = totalLength;
        this.totalChunks = totalChunks;
        this.coverage = coverage;
        this.snapshots = snapshots;
        this.bookmarks = bookmarks;
        this.chunkCoverage = chunkCoverage;
    }

    public static void encode(HistoryMetaPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeUtf(message.dimension);
        buffer.writeLong(message.from);
        buffer.writeLong(message.to);
        buffer.writeVarInt(message.eventCount);
        buffer.writeBoolean(message.truncated);
        buffer.writeVarInt(message.totalLength);
        buffer.writeVarInt(message.totalChunks);
        buffer.writeVarInt(message.coverage.size());
        for (CoverageSpan span : message.coverage) {
            buffer.writeLong(span.start());
            buffer.writeLong(span.end());
            buffer.writeUtf(span.reason());
        }
        buffer.writeVarInt(message.snapshots.size());
        for (SnapshotInfo snapshot : message.snapshots) {
            buffer.writeLong(snapshot.gameTime());
            buffer.writeBoolean(snapshot.complete());
            buffer.writeVarInt(snapshot.volume());
        }
        buffer.writeVarInt(message.bookmarks.size());
        for (BookmarkInfo bookmark : message.bookmarks) {
            buffer.writeLong(bookmark.time());
            buffer.writeUtf(bookmark.name());
        }
        buffer.writeVarInt(message.chunkCoverage.size());
        for (ChunkCoverageSpan span : message.chunkCoverage) {
            buffer.writeInt(span.chunkX());
            buffer.writeInt(span.chunkZ());
            buffer.writeLong(span.start());
            buffer.writeLong(span.end());
        }
    }

    public static HistoryMetaPacket decode(FriendlyByteBuf buffer) {
        long regionId = buffer.readLong();
        String dimension = buffer.readUtf();
        long from = buffer.readLong();
        long to = buffer.readLong();
        int eventCount = buffer.readVarInt();
        boolean truncated = buffer.readBoolean();
        int totalLength = buffer.readVarInt();
        int totalChunks = buffer.readVarInt();
        int coverageCount = buffer.readVarInt();
        List<CoverageSpan> coverage = new ArrayList<>(coverageCount);
        for (int i = 0; i < coverageCount; i++) {
            coverage.add(new CoverageSpan(buffer.readLong(), buffer.readLong(), buffer.readUtf()));
        }
        int snapshotCount = buffer.readVarInt();
        List<SnapshotInfo> snapshots = new ArrayList<>(snapshotCount);
        for (int i = 0; i < snapshotCount; i++) {
            snapshots.add(new SnapshotInfo(buffer.readLong(), buffer.readBoolean(), buffer.readVarInt(), 0L));
        }
        int bookmarkCount = buffer.readVarInt();
        List<BookmarkInfo> bookmarks = new ArrayList<>(bookmarkCount);
        for (int i = 0; i < bookmarkCount; i++) {
            bookmarks.add(new BookmarkInfo(buffer.readLong(), buffer.readUtf()));
        }
        int chunkCoverageCount = buffer.readVarInt();
        List<ChunkCoverageSpan> chunkCoverage = new ArrayList<>(chunkCoverageCount);
        for (int i = 0; i < chunkCoverageCount; i++) {
            chunkCoverage.add(new ChunkCoverageSpan(buffer.readInt(), buffer.readInt(),
                    buffer.readLong(), buffer.readLong()));
        }
        return new HistoryMetaPacket(regionId, dimension, from, to, eventCount, truncated,
                totalLength, totalChunks, coverage, snapshots, bookmarks, chunkCoverage);
    }

    public static void handle(HistoryMetaPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> ClientPacketHandlers.onHistoryMeta(message)));
        context.setPacketHandled(true);
    }
}
