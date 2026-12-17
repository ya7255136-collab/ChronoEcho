package com.feiyu.chronoecho.region;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class RegionSavedData extends SavedData {
    private static final String DATA_NAME = "chronoecho_regions";

    private final Map<Long, RegionRecord> regions = new LinkedHashMap<>();
    private long nextId = 1L;

    public static RegionSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage()
                .computeIfAbsent(RegionSavedData::load, RegionSavedData::new, DATA_NAME);
    }

    public static RegionSavedData load(CompoundTag tag) {
        RegionSavedData data = new RegionSavedData();
        data.nextId = Math.max(1L, tag.getLong("NextId"));
        ListTag list = tag.getList("Regions", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag c = list.getCompound(i);
            ResourceLocation dim = ResourceLocation.tryParse(c.getString("Dim"));
            if (dim == null) {
                continue;
            }
            long id = c.getLong("Id");
            BlockPos core = BlockPos.of(c.getLong("Core"));
            BlockPos min = BlockPos.of(c.getLong("Min"));
            BlockPos max = BlockPos.of(c.getLong("Max"));
            RegionState state;
            try {
                state = RegionState.valueOf(c.getString("State"));
            } catch (IllegalArgumentException ex) {
                state = RegionState.NOT_STARTED;
            }
            RegionBounds bounds = new RegionBounds(min.getX(), min.getY(), min.getZ(),
                    max.getX(), max.getY(), max.getZ());
            RegionRecord record = new RegionRecord(id, dim, core, bounds, c.getLong("Created"), state);
        record.setName(c.getString("Name"));
        record.setLastRecordedAt(c.getLong("LastRecorded"));
            record.setFilterMask(c.contains("Filter")
                    ? c.getInt("Filter")
                    : com.feiyu.chronoecho.event.EventCategory.ALL);
            ListTag coverage = c.getList("Coverage", Tag.TAG_COMPOUND);
            for (int j = 0; j < coverage.size(); j++) {
                CompoundTag cc = coverage.getCompound(j);
                record.coverage().add(new RegionRecord.CoverageInterval(
                        cc.getLong("Start"), cc.getLong("End"), cc.getString("Reason")));
            }
            ListTag chunkCoverage = c.getList("ChunkCoverage", Tag.TAG_COMPOUND);
            for (int j = 0; j < chunkCoverage.size(); j++) {
                CompoundTag cc = chunkCoverage.getCompound(j);
                long chunkKey = cc.getLong("Chunk");
                List<RegionRecord.CoverageInterval> chunkList =
                        record.chunkCoverage().computeIfAbsent(chunkKey, k -> new ArrayList<>());
                ListTag intervals = cc.getList("Intervals", Tag.TAG_COMPOUND);
                for (int k = 0; k < intervals.size(); k++) {
                    CompoundTag ic = intervals.getCompound(k);
                    chunkList.add(new RegionRecord.CoverageInterval(
                            ic.getLong("Start"), ic.getLong("End"), ic.getString("Reason")));
                }
            }
            ListTag locks = c.getList("Locks", Tag.TAG_COMPOUND);
            for (int j = 0; j < locks.size(); j++) {
                CompoundTag lc = locks.getCompound(j);
                record.locks().add(new long[]{lc.getLong("Start"), lc.getLong("End")});
            }
            ListTag bookmarks = c.getList("Bookmarks", Tag.TAG_COMPOUND);
            for (int j = 0; j < bookmarks.size(); j++) {
                CompoundTag bc = bookmarks.getCompound(j);
                java.util.UUID creator = new java.util.UUID(bc.getLong("CreatorMSB"), bc.getLong("CreatorLSB"));
                record.bookmarks().add(new RegionRecord.Bookmark(bc.getLong("Time"), bc.getString("Name"),
                        bc.getString("Desc"), creator, bc.getLong("Created")));
            }
            data.regions.put(id, record);
            data.nextId = Math.max(data.nextId, id + 1);
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putLong("NextId", nextId);
        ListTag list = new ListTag();
        for (RegionRecord r : regions.values()) {
            CompoundTag c = new CompoundTag();
            c.putLong("Id", r.id());
            c.putString("Dim", r.dimension().toString());
            c.putLong("Core", r.core().asLong());
            c.putLong("Min", new BlockPos(r.bounds().minX(), r.bounds().minY(), r.bounds().minZ()).asLong());
            c.putLong("Max", new BlockPos(r.bounds().maxX(), r.bounds().maxY(), r.bounds().maxZ()).asLong());
            c.putString("State", r.state().name());
            c.putLong("Created", r.createdAt());
        c.putString("Name", r.name());
        c.putLong("LastRecorded", r.lastRecordedAt());
            c.putInt("Filter", r.filterMask());
            ListTag coverage = new ListTag();
            for (RegionRecord.CoverageInterval interval : r.coverage()) {
                CompoundTag cc = new CompoundTag();
                cc.putLong("Start", interval.start());
                cc.putLong("End", interval.end());
                cc.putString("Reason", interval.reason());
                coverage.add(cc);
            }
            c.put("Coverage", coverage);
            ListTag chunkCoverage = new ListTag();
            for (java.util.Map.Entry<Long, List<RegionRecord.CoverageInterval>> entry
                    : r.chunkCoverage().entrySet()) {
                if (entry.getValue().isEmpty()) {
                    continue;
                }
                CompoundTag cc = new CompoundTag();
                cc.putLong("Chunk", entry.getKey());
                ListTag intervals = new ListTag();
                for (RegionRecord.CoverageInterval interval : entry.getValue()) {
                    CompoundTag ic = new CompoundTag();
                    ic.putLong("Start", interval.start());
                    ic.putLong("End", interval.end());
                    ic.putString("Reason", interval.reason());
                    intervals.add(ic);
                }
                cc.put("Intervals", intervals);
                chunkCoverage.add(cc);
            }
            c.put("ChunkCoverage", chunkCoverage);
            ListTag locks = new ListTag();
            for (long[] lock : r.locks()) {
                CompoundTag lc = new CompoundTag();
                lc.putLong("Start", lock[0]);
                lc.putLong("End", lock[1]);
                locks.add(lc);
            }
            c.put("Locks", locks);
            ListTag bookmarks = new ListTag();
            for (RegionRecord.Bookmark bookmark : r.bookmarks()) {
                CompoundTag bc = new CompoundTag();
                bc.putLong("Time", bookmark.gameTime());
                bc.putString("Name", bookmark.name());
                bc.putString("Desc", bookmark.description());
                bc.putLong("CreatorMSB", bookmark.creator().getMostSignificantBits());
                bc.putLong("CreatorLSB", bookmark.creator().getLeastSignificantBits());
                bc.putLong("Created", bookmark.createdTick());
                bookmarks.add(bc);
            }
            c.put("Bookmarks", bookmarks);
            list.add(c);
        }
        tag.put("Regions", list);
        return tag;
    }

    public RegionRecord create(ResourceLocation dimension, BlockPos core, RegionBounds bounds, long createdAt) {
        long id = nextId++;
        RegionRecord record = new RegionRecord(id, dimension, core, bounds, createdAt, RegionState.NOT_STARTED);
        regions.put(id, record);
        setDirty();
        return record;
    }

    /** 阶段 77：删除区域记录（调用方负责清理快照目录/投影绑定等）。 */
    public RegionRecord remove(long id) {
        RegionRecord removed = this.regions.remove(id);
        if (removed != null) {
            this.setDirty();
        }
        return removed;
    }

    public RegionRecord find(long id) {
        return regions.get(id);
    }

    public Collection<RegionRecord> all() {
        return regions.values();
    }

    public List<RegionRecord> forDimension(ResourceLocation dimension) {
        List<RegionRecord> result = new ArrayList<>();
        for (RegionRecord r : regions.values()) {
            if (r.dimension().equals(dimension)) {
                result.add(r);
            }
        }
        return result;
    }
}
