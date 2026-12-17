package com.feiyu.chronoecho.region;

import java.util.List;
import java.util.UUID;

/**
 * 书签纯逻辑（不依赖 Minecraft 类）：名称清洗/截断、添加、改名、删除。
 * 网络包（BookmarkActionPacket）、命令（/chronoecho bookmark）与单元测试共用同一份实现。
 */
public final class BookmarkOps {
    public static final int MAX_NAME_LENGTH = 32;

    private BookmarkOps() {
    }

    /** 去除首尾空白与控制字符；为空时返回 fallback；超过 32 字符截断。 */
    public static String cleanName(String raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String s = raw.trim().replaceAll("[\\p{Cntrl}]", "");
        if (s.isEmpty()) {
            return fallback;
        }
        return s.length() > MAX_NAME_LENGTH ? s.substring(0, MAX_NAME_LENGTH) : s;
    }

    /** 追加一个书签：时间不得为负（负值按 0），名称为空时用 "t=<time>"。返回创建的书签。 */
    public static RegionRecord.Bookmark add(List<RegionRecord.Bookmark> bookmarks, UUID creator,
                                            long time, String rawName, long createdTick) {
        long t = Math.max(0L, time);
        String name = cleanName(rawName, "t=" + t);
        RegionRecord.Bookmark bookmark = new RegionRecord.Bookmark(t, name, "", creator, createdTick);
        bookmarks.add(bookmark);
        return bookmark;
    }

    /** 改名：保留原时间/描述/创建者/创建刻；序号越界或名称为空时返回 false。 */
    public static boolean rename(List<RegionRecord.Bookmark> bookmarks, int index, String rawName) {
        if (index < 0 || index >= bookmarks.size()) {
            return false;
        }
        String name = cleanName(rawName, null);
        if (name == null) {
            return false;
        }
        RegionRecord.Bookmark old = bookmarks.get(index);
        bookmarks.set(index, new RegionRecord.Bookmark(old.gameTime(), name, old.description(),
                old.creator(), old.createdTick()));
        return true;
    }

    /** 删除：序号越界返回 false。 */
    public static boolean remove(List<RegionRecord.Bookmark> bookmarks, int index) {
        if (index < 0 || index >= bookmarks.size()) {
            return false;
        }
        bookmarks.remove(index);
        return true;
    }

    /** 移动书签位置（阶段 64：拖拽排序）：from/to 越界或相同返回 false；成功移动返回 true。 */
    public static boolean move(List<RegionRecord.Bookmark> bookmarks, int from, int to) {
        if (from < 0 || from >= bookmarks.size() || to < 0 || to >= bookmarks.size() || from == to) {
            return false;
        }
        RegionRecord.Bookmark moved = bookmarks.remove(from);
        bookmarks.add(to, moved);
        return true;
    }
}
