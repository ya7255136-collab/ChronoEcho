package com.feiyu.chronoecho.region;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookmarkOpsTest {
    private static final UUID CREATOR = UUID.fromString("11111111-2222-3333-4444-555555555555");

    @Test
    void addBookmarkSanitizesNameAndClampsTime() {
        List<RegionRecord.Bookmark> list = new ArrayList<>();
        RegionRecord.Bookmark added = BookmarkOps.add(list, CREATOR, -5L, "  hello\u0007world  ", 700L);
        assertEquals(1, list.size());
        assertEquals(0L, added.gameTime());
        assertEquals("helloworld", added.name());
        assertEquals("", added.description());
        assertEquals(CREATOR, added.creator());
        assertEquals(700L, added.createdTick());
    }

    @Test
    void addBookmarkUsesFallbackNameWhenEmptyAndTruncatesLongNames() {
        List<RegionRecord.Bookmark> list = new ArrayList<>();
        BookmarkOps.add(list, CREATOR, 1234L, "   ", 1L);
        assertEquals("t=1234", list.get(0).name());
        StringBuilder longName = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            longName.append('a');
        }
        BookmarkOps.add(list, CREATOR, 2000L, longName.toString(), 2L);
        assertEquals(BookmarkOps.MAX_NAME_LENGTH, list.get(1).name().length());
        assertEquals(32, BookmarkOps.MAX_NAME_LENGTH);
    }

    @Test
    void renamePreservesIdentityAndRejectsInvalidInput() {
        List<RegionRecord.Bookmark> list = new ArrayList<>();
        BookmarkOps.add(list, CREATOR, 100L, "old", 10L);
        assertTrue(BookmarkOps.rename(list, 0, " new\u0001name "));
        RegionRecord.Bookmark renamed = list.get(0);
        assertEquals("newname", renamed.name());
        assertEquals(100L, renamed.gameTime());
        assertEquals(CREATOR, renamed.creator());
        assertEquals(10L, renamed.createdTick());
        assertFalse(BookmarkOps.rename(list, 0, "   "));
        assertFalse(BookmarkOps.rename(list, 5, "x"));
        assertFalse(BookmarkOps.rename(list, -1, "x"));
        assertEquals("newname", list.get(0).name());
    }

    @Test
    void removeOnlyAcceptsValidIndices() {
        List<RegionRecord.Bookmark> list = new ArrayList<>();
        BookmarkOps.add(list, CREATOR, 1L, "a", 1L);
        BookmarkOps.add(list, CREATOR, 2L, "b", 2L);
        assertFalse(BookmarkOps.remove(list, 2));
        assertFalse(BookmarkOps.remove(list, -1));
        assertTrue(BookmarkOps.remove(list, 0));
        assertEquals(1, list.size());
        assertEquals("b", list.get(0).name());
        assertTrue(BookmarkOps.remove(list, 0));
        assertTrue(list.isEmpty());
    }

    @Test
    void cleanNameHandlesNullAndControlCharacters() {
        assertEquals("fallback", BookmarkOps.cleanName(null, "fallback"));
        assertEquals("fallback", BookmarkOps.cleanName("\u0001\u0002", "fallback"));
        assertEquals("t=5", BookmarkOps.cleanName("  t=5 ", null));
    }

    @Test
    void moveReordersBookmarks() {
        List<RegionRecord.Bookmark> list = new ArrayList<>();
        BookmarkOps.add(list, CREATOR, 1L, "a", 1L);
        BookmarkOps.add(list, CREATOR, 2L, "b", 2L);
        BookmarkOps.add(list, CREATOR, 3L, "c", 3L);
        assertTrue(BookmarkOps.move(list, 0, 2));
        assertEquals(List.of("b", "c", "a"), list.stream().map(RegionRecord.Bookmark::name).toList());
        assertTrue(BookmarkOps.move(list, 2, 0));
        assertEquals(List.of("a", "b", "c"), list.stream().map(RegionRecord.Bookmark::name).toList());
        assertFalse(BookmarkOps.move(list, 1, 1));
        assertFalse(BookmarkOps.move(list, -1, 0));
        assertFalse(BookmarkOps.move(list, 0, 3));
        assertEquals(3, list.size());
    }
}
