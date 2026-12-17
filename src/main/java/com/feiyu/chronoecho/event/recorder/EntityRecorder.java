package com.feiyu.chronoecho.event.recorder;

import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;
import org.jetbrains.annotations.Nullable;

public final class EntityRecorder {
    private final ServerState state;

    public EntityRecorder(ServerState state) {
        this.state = state;
    }

    private boolean inRecordingRegion(ServerLevel level, Entity entity) {
        return RegionManager.hasRecordingRegionAt(state, level, entity.getX(), entity.getY(), entity.getZ(),
                EventCategory.ENTITY);
    }

    private void emitEntityEvent(ServerLevel level, EventType type, Entity entity) {
        ResourceLocation typeKey = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
        if (typeKey == null) {
            return;
        }
        byte[] payload = EventPayloads.entityRef(entity.getUUID(), typeKey.toString());
        state.emit(level.dimension(), level.getGameTime(), type,
                entity.blockPosition().getX(), entity.blockPosition().getY(), entity.blockPosition().getZ(),
                payload);
    }

    public void onEntityJoin(ServerLevel level, Entity entity) {
        if (entity instanceof ItemEntity || !inRecordingRegion(level, entity)) {
            return;
        }
        emitEntityEvent(level, EventType.ENTITY_SPAWN, entity);
    }

    /** 供采样器在实体“从区域外进入/走出记录区域”时补发生命周期事件（调用方已确认区域状态）。 */
    public void recordSpawn(ServerLevel level, Entity entity) {
        if (!(entity instanceof ItemEntity)) {
            emitEntityEvent(level, EventType.ENTITY_SPAWN, entity);
        }
    }

    /** 实体走出记录区域时补发 ENTITY_REMOVE（不依赖实体离开世界）。 */
    public void recordRemove(ServerLevel level, Entity entity) {
        if (!(entity instanceof ItemEntity)) {
            emitEntityEvent(level, EventType.ENTITY_REMOVE, entity);
        }
    }

    public void onEntityLeave(ServerLevel level, Entity entity) {
        if (entity instanceof ItemEntity || !inRecordingRegion(level, entity)) {
            return;
        }
        emitEntityEvent(level, EventType.ENTITY_REMOVE, entity);
    }

    public void onDeath(ServerLevel level, LivingEntity entity) {
        if (!inRecordingRegion(level, entity)) {
            return;
        }
        emitEntityEvent(level, EventType.ENTITY_DEATH, entity);
    }

    public void onHurt(ServerLevel level, LivingEntity entity, float amount, @Nullable Entity source) {
        if (!inRecordingRegion(level, entity)) {
            return;
        }
        byte[] payload = EventPayloads.hurt(entity.getUUID(), amount,
                source == null ? null : source.getUUID());
        state.emit(level.dimension(), level.getGameTime(), EventType.ENTITY_HURT,
                entity.blockPosition().getX(), entity.blockPosition().getY(), entity.blockPosition().getZ(),
                payload);
    }

    public void onAttack(ServerLevel level, LivingEntity target, @Nullable Entity attacker) {
        // 环境伤害（窒息、溺水、摔落等）没有攻击者，只记 ENTITY_HURT，不伪造成攻击行为。
        if (attacker == null || !inRecordingRegion(level, target)) {
            return;
        }
        byte[] payload = EventPayloads.attack(target.getUUID(), attacker.getUUID());
        state.emit(level.dimension(), level.getGameTime(), EventType.ENTITY_ATTACK,
                target.blockPosition().getX(), target.blockPosition().getY(), target.blockPosition().getZ(),
                payload);
    }

    public void onUseItem(ServerLevel level, ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty() || !inRecordingRegion(level, player)) {
            return;
        }
        ResourceLocation itemKey = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (itemKey == null) {
            return;
        }
        byte[] payload = EventPayloads.playerUseItem(player.getUUID(), itemKey.toString(), stack.getCount());
        state.emit(level.dimension(), level.getGameTime(), EventType.PLAYER_USE_ITEM,
                player.blockPosition().getX(), player.blockPosition().getY(), player.blockPosition().getZ(),
                payload);
    }
}
