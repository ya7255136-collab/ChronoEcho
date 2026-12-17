package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.client.ClientPacketHandlers;
import com.feiyu.chronoecho.history.HistoryTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** 服务器 -> 客户端：书签变更后的最新书签列表（只发给操作者）。 */
public final class BookmarkListPacket {
    public final long regionId;
    public final List<HistoryTypes.BookmarkInfo> bookmarks;

    public BookmarkListPacket(long regionId, List<HistoryTypes.BookmarkInfo> bookmarks) {
        this.regionId = regionId;
        this.bookmarks = bookmarks;
    }

    public static void encode(BookmarkListPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeVarInt(message.bookmarks.size());
        for (HistoryTypes.BookmarkInfo bookmark : message.bookmarks) {
            buffer.writeLong(bookmark.time());
            buffer.writeUtf(bookmark.name(), 64);
        }
    }

    public static BookmarkListPacket decode(FriendlyByteBuf buffer) {
        long regionId = buffer.readLong();
        int count = buffer.readVarInt();
        List<HistoryTypes.BookmarkInfo> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(new HistoryTypes.BookmarkInfo(buffer.readLong(), buffer.readUtf(64)));
        }
        return new BookmarkListPacket(regionId, list);
    }

    public static void handle(BookmarkListPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> ClientPacketHandlers.onBookmarkList(message));
        context.setPacketHandled(true);
    }
}
