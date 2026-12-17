package com.feiyu.chronoecho.event.recorder;

import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class EnvironmentRecorder {
    private final ServerState state;

    public EnvironmentRecorder(ServerState state) {
        this.state = state;
    }

    /**
     * 爆炸：只记录受影响列表中落在记录中区域（ENVIRONMENT 过滤开启）的部分，并据此估算中心与半径。
     */
    public void onExplosion(ServerLevel level, List<BlockPos> affected, @Nullable Entity source) {
        List<BlockPos> inRegion = new ArrayList<>();
        for (BlockPos pos : affected) {
            if (RegionManager.hasRecordingRegionAt(state, level, pos.getX(), pos.getY(), pos.getZ(),
                    EventCategory.ENVIRONMENT)) {
                inRegion.add(pos);
            }
        }
        if (inRegion.isEmpty()) {
            return;
        }
        double cx = 0.0;
        double cy = 0.0;
        double cz = 0.0;
        for (BlockPos pos : inRegion) {
            cx += pos.getX() + 0.5;
            cy += pos.getY() + 0.5;
            cz += pos.getZ() + 0.5;
        }
        cx /= inRegion.size();
        cy /= inRegion.size();
        cz /= inRegion.size();
        double radius = 0.0;
        for (BlockPos pos : inRegion) {
            double dx = pos.getX() + 0.5 - cx;
            double dy = pos.getY() + 0.5 - cy;
            double dz = pos.getZ() + 0.5 - cz;
            radius = Math.max(radius, Math.sqrt(dx * dx + dy * dy + dz * dz));
        }
        state.emit(level.dimension(), level.getGameTime(), EventType.EXPLOSION,
                Mth.floor(cx), Mth.floor(cy), Mth.floor(cz),
                EventPayloads.explosion(cx, cy, cz, (float) radius, inRegion.size(),
                        source == null ? null : source.getUUID()));
    }

    public void onLightning(ServerLevel level, LightningBolt bolt) {
        if (!RegionManager.hasRecordingRegionAt(state, level, bolt.getX(), bolt.getY(), bolt.getZ(),
                EventCategory.ENVIRONMENT)) {
            return;
        }
        BlockPos pos = bolt.blockPosition();
        state.emit(level.dimension(), level.getGameTime(), EventType.LIGHTNING,
                pos.getX(), pos.getY(), pos.getZ(), EventPayloads.lightning(bolt.getUUID()));
    }
}
