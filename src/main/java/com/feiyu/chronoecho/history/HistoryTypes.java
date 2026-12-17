package com.feiyu.chronoecho.history;

public final class HistoryTypes {
    private HistoryTypes() {
    }

    public record CoverageSpan(long start, long end, String reason) {
    }

    /** 阶段 69：按区块的覆盖区间（该区块在此区间内处于已加载/被观察状态）。 */
    public record ChunkCoverageSpan(int chunkX, int chunkZ, long start, long end) {
    }

    public record SnapshotInfo(long gameTime, boolean complete, int volume, long bytes) {
    }

    public record BookmarkInfo(long time, String name) {
    }
}
