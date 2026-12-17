package com.feiyu.chronoecho.network.packet;

import com.feiyu.chronoecho.history.HistoryTypes;
import com.feiyu.chronoecho.network.NetworkHandler;
import com.feiyu.chronoecho.permission.PermissionManager;
import com.feiyu.chronoecho.region.BookmarkOps;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 客户端 -> 服务器：书签操作（添加/改名/删除）。
 * 权限：需要可查看历史（与 /chronoecho bookmark 命令的根权限一致）。
 * 成功后服务器把最新的书签列表以 BookmarkListPacket 回发给操作者。
 */
public final class BookmarkActionPacket {
    public static final int ADD = 0;
    public static final int RENAME = 1;
    public static final int DELETE = 2;
    /** 阶段 64：拖拽排序——index=from、time=to（书签列表内的目标下标）。 */
    public static final int MOVE = 3;

    private final long regionId;
    private final int action;
    private final int index;
    private final long time;
    private final String name;

    public BookmarkActionPacket(long regionId, int action, int index, long time, String name) {
        this.regionId = regionId;
        this.action = action;
        this.index = index;
        this.time = time;
        this.name = name == null ? "" : name;
    }

    public long regionId() { return regionId; }
    public int action() { return action; }
    public int index() { return index; }
    public long time() { return time; }
    public String name() { return name; }

    public static void encode(BookmarkActionPacket message, FriendlyByteBuf buffer) {
        buffer.writeLong(message.regionId);
        buffer.writeVarInt(message.action);
        buffer.writeVarInt(message.index);
        buffer.writeLong(message.time);
        buffer.writeUtf(message.name, 64);
    }

    public static BookmarkActionPacket decode(FriendlyByteBuf buffer) {
        return new BookmarkActionPacket(buffer.readLong(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readLong(), buffer.readUtf(64));
    }

    public static void handle(BookmarkActionPacket message, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        context.enqueueWork(() -> {
            ServerPlayer sender = context.getSender();
            if (sender == null) {
                return;
            }
            ServerState state = ServerState.getIfPresent(sender.serverLevel().getServer());
            if (state == null || !PermissionManager.canViewHistory(sender)) {
                return;
            }
            RegionRecord region = RegionManager.find(state, message.regionId);
            if (region == null) {
                return;
            }
            switch (message.action) {
                case ADD -> {
                    long time = Math.max(0L, message.time);
                    BookmarkOps.add(region.bookmarks(), sender.getUUID(), time, message.name, state.gameTime());
                    state.regions().setDirty();
                }
                case RENAME -> {
                    if (BookmarkOps.rename(region.bookmarks(), message.index, message.name)) {
                        state.regions().setDirty();
                    }
                }
                case DELETE -> {
                    if (BookmarkOps.remove(region.bookmarks(), message.index)) {
                        state.regions().setDirty();
                    }
                }
                case MOVE -> {
                    if (BookmarkOps.move(region.bookmarks(), message.index, (int) message.time)) {
                        state.regions().setDirty();
                    }
                }
                default -> {
                }
            }
            List<HistoryTypes.BookmarkInfo> list = new ArrayList<>();
            for (RegionRecord.Bookmark bookmark : region.bookmarks()) {
                list.add(new HistoryTypes.BookmarkInfo(bookmark.gameTime(), bookmark.name()));
            }
            // 变更广播给所有在线且有查看权限的玩家（各客户端仅在自己正查看该区域时应用），
            // 这样同区域的其他回放/书签界面也能同步刷新（阶段 41）。
            broadcastList(sender.serverLevel().getServer(), region);
        });
        context.setPacketHandled(true);
    }

    /** 阶段 66：把某区域的最新书签列表广播给所有在线且有查看权限的玩家（命令侧变更后也调用）。 */
    public static void broadcastList(net.minecraft.server.MinecraftServer server, RegionRecord region) {
        List<HistoryTypes.BookmarkInfo> list = new ArrayList<>();
        for (RegionRecord.Bookmark bookmark : region.bookmarks()) {
            list.add(new HistoryTypes.BookmarkInfo(bookmark.gameTime(), bookmark.name()));
        }
        BookmarkListPacket packet = new BookmarkListPacket(region.id(), list);
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            if (PermissionManager.canViewHistory(online)) {
                NetworkHandler.sendToPlayer(online, packet);
            }
        }
    }

}
