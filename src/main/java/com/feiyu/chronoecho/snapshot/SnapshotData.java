package com.feiyu.chronoecho.snapshot;

import java.util.List;
import java.util.UUID;

public final class SnapshotData {
    public final long regionId;
    public final String dimension;
    public final long gameTime;
    public final int minX;
    public final int minY;
    public final int minZ;
    public final int maxX;
    public final int maxY;
    public final int maxZ;
    public final boolean complete;
    /** 按 (x-minX, z-minZ, y-minY) 的 x,z,y 顺序存放；-1 表示该位置未知。 */
    public final int[] states;
    public final List<EntityState> entities;
    public final List<ContainerState> containers;

    public SnapshotData(long regionId, String dimension, long gameTime,
                        int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
                        boolean complete, int[] states,
                        List<EntityState> entities, List<ContainerState> containers) {
        this.regionId = regionId;
        this.dimension = dimension;
        this.gameTime = gameTime;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.complete = complete;
        this.states = states;
        this.entities = entities;
        this.containers = containers;
    }

    public record EntityState(UUID uuid, String type, double x, double y, double z, float yaw, float pitch) {
    }

    public record ItemEntry(String itemId, int count) {
    }

    public record ContainerState(long packedPos, List<ItemEntry> items) {
    }
}
