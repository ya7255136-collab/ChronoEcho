package com.feiyu.chronoecho.capture;

import com.feiyu.chronoecho.event.EventPayloads;
import com.feiyu.chronoecho.event.EventType;
import com.feiyu.chronoecho.event.EventCategory;
import com.feiyu.chronoecho.region.RegionManager;
import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.region.RegionState;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 实体位置采样 + 玩家进出区域检测。每 SAMPLE_INTERVAL_TICKS 刻对每个实体错峰采样一次。
 */
public final class EntitySampler {
    public static final int SAMPLE_INTERVAL_TICKS = 4;
    private static final EquipmentSlot[] EQUIPMENT_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND
    };

    private final ServerState state;
    /** 每个维度内，实体上一次是否处于“正在记录的区域”内。用于补发跨区域边界的 SPAWN/REMOVE。 */
    private final Map<ResourceLocation, Map<UUID, Boolean>> knownInside = new HashMap<>();
    /** 每个玩家上一次记录的装备/手持物快照签名，用于只在变化时发出 PLAYER_EQUIPMENT。 */
    private final Map<UUID, String> lastEquipment = new HashMap<>();
    /** 每个玩家上一次记录的姿态标志（阶段 44），用于只在变化时发出 ENTITY_POSE。 */
    private final Map<UUID, Integer> lastPose = new HashMap<>();
    /** 每个玩家上一次记录的背包槽位签名（阶段 46），用于只在变化时发出 PLAYER_INVENTORY。 */
    private final Map<UUID, String> lastInventory = new HashMap<>();
    /** 阶段 99：每个实体上一次记录的 NBT 字节哈希（位置/运动等已去掉），用于只在变化时发出 ENTITY_NBT。 */
    private final Map<UUID, Integer> lastEntityNbt = new HashMap<>();
    private static final String[] VOLATILE_NBT_KEYS = { "Pos", "Motion", "Rotation", "UUID", "FallDistance", "Fire",
            "Air", "OnGround", "PortalCooldown", "HurtTime", "DeathTime", "TicksFrozen", "HurtByTimestamp", "Brain",
            "Passengers", "Sleeping", "SleepingX", "SleepingY", "SleepingZ", "Leash" };

    public EntitySampler(ServerState state) {
        this.state = state;
    }

    public void tick() {
        MinecraftServer server = state.server();
        for (ServerLevel level : server.getAllLevels()) {
            List<RegionRecord> regions = state.regions().forDimension(level.dimension().location());
            boolean anyRecording = false;
            for (RegionRecord region : regions) {
                if (region.state() == RegionState.RECORDING) {
                    anyRecording = true;
                    if (!state.blockTracker().isSeeded(region.id())) {
                        state.blockTracker().seedIfLoaded(level, region);
                    }
                }
            }
            if (!anyRecording) {
                continue;
            }
            Map<UUID, Boolean> known = knownInside.computeIfAbsent(level.dimension().location(), key -> new HashMap<>());
            Set<UUID> seenEntities = new HashSet<>();
            long gameTime = level.getGameTime();
            int sampleInterval = Math.max(1,
                    com.feiyu.chronoecho.config.ChronoConfig.SERVER.entitySampleIntervalTicks.get());
            int itemSampleInterval = Math.max(1,
                    com.feiyu.chronoecho.config.ChronoConfig.SERVER.itemSampleIntervalTicks.get());
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof ItemEntity item) {
                    if ((gameTime + item.getId()) % itemSampleInterval == 0) {
                        state.itemRecorder().sample(level, item, gameTime);
                    }
                    continue;
                }
                boolean insideRegion = RegionManager.hasRecordingRegionAt(state, level,
                        entity.getX(), entity.getY(), entity.getZ(), EventCategory.ENTITY);
                seenEntities.add(entity.getUUID());
                Boolean previous = known.put(entity.getUUID(), insideRegion);
                if (previous != null && previous != insideRegion) {
                    if (insideRegion) {
                        state.entityRecorder().recordSpawn(level, entity);
                    } else {
                        state.entityRecorder().recordRemove(level, entity);
                    }
                }
                if (!entity.isAlive()) {
                    continue;
                }
                if ((gameTime + entity.getId()) % sampleInterval != 0) {
                    continue;
                }
                if (!insideRegion) {
                    continue;
                }
                ResourceLocation type = ForgeRegistries.ENTITY_TYPES.getKey(entity.getType());
                if (type == null) {
                    continue;
                }
                byte[] payload = EventPayloads.entitySample(entity.getUUID(), type.toString(),
                        entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(), entity.getXRot());
                state.emit(level.dimension(), gameTime, EventType.ENTITY_SAMPLE,
                        Mth.floor(entity.getX()), Mth.floor(entity.getY()), Mth.floor(entity.getZ()), payload);
                // 阶段 99：同时采样实体 NBT（去位置/运动等易变字段）——模组实体的自定义状态（缩放、充能、动画……）
                // 靠它带给回放幽灵；只在 NBT 变化时记一条 ENTITY_NBT。
                try {
                    CompoundTag nbt = entity.saveWithoutId(new CompoundTag());
                    for (String volatileKey : VOLATILE_NBT_KEYS) {
                        nbt.remove(volatileKey);
                    }
                    if (entity instanceof ServerPlayer) {
                        nbt.remove("Inventory");
                        nbt.remove("EnderItems");
                        nbt.remove("recipeBook");
                    }
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    try (DataOutputStream out = new DataOutputStream(bos)) {
                        NbtIo.write(nbt, out);
                    }
                    byte[] bytes = bos.toByteArray();
                    int hash = Arrays.hashCode(bytes);
                    Integer previousNbt = lastEntityNbt.get(entity.getUUID());
                    if (previousNbt == null || previousNbt != hash) {
                        lastEntityNbt.put(entity.getUUID(), hash);
                        state.emit(level.dimension(), gameTime, EventType.ENTITY_NBT,
                                Mth.floor(entity.getX()), Mth.floor(entity.getY()), Mth.floor(entity.getZ()),
                                EventPayloads.entityNbt(entity.getUUID(), bytes));
                    }
                } catch (Throwable ignored) {
                }
            }
            // 已从世界消失的实体由 EntityLeaveLevelEvent 负责；这里只清理字典，避免无限增长。
            known.keySet().removeIf(uuid -> !seenEntities.contains(uuid));
        }
        handlePlayers(server);
    }

    private void handlePlayers(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerLevel level = player.serverLevel();
            Set<Long> current = new HashSet<>();
            for (RegionRecord region : state.regions().forDimension(level.dimension().location())) {
                if (region.state() == RegionState.RECORDING
                        && (region.filterMask() & EventCategory.ENTITY.bit()) != 0
                        && region.bounds().contains(player.getX(), player.getY(), player.getZ())) {
                    current.add(region.id());
                }
            }
            Set<Long> previous = state.playerRegions().computeIfAbsent(player.getUUID(), key -> new HashSet<>());
            for (Long regionId : current) {
                if (previous.add(regionId)) {
                    emitPlayerRegion(level, player, EventType.PLAYER_ENTER_REGION);
                }
            }
            Iterator<Long> iterator = previous.iterator();
            while (iterator.hasNext()) {
                long regionId = iterator.next();
                if (!current.contains(regionId)) {
                    iterator.remove();
                    emitPlayerRegion(level, player, EventType.PLAYER_LEAVE_REGION);
                }
            }
            recordEquipmentIfChanged(level, player, !current.isEmpty());
            recordPoseIfChanged(level, player, !current.isEmpty());
            recordInventoryIfChanged(level, player, !current.isEmpty());
        }
    }

    /**
     * 阶段 46：记录玩家 36 个主背包槽位（物品注册名/数量/NBT ≤1KB/槽），只在变化时写 PLAYER_INVENTORY；
     * 便于回放/事件列表查看某时刻的背包内容（幽灵渲染仍用装备槽的 PLAYER_EQUIPMENT）。
     */
    private void recordInventoryIfChanged(ServerLevel level, ServerPlayer player, boolean inEntityRegion) {
        if (!inEntityRegion) {
            lastInventory.remove(player.getUUID());
            return;
        }
        int slotCount = player.getInventory().getContainerSize();
        String[] items = new String[slotCount];
        int[] counts = new int[slotCount];
        byte[][] tags = new byte[slotCount][];
        StringBuilder signature = new StringBuilder();
        for (int i = 0; i < slotCount; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) {
                items[i] = "";
                counts[i] = 0;
            } else {
                ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
                items[i] = key == null ? "" : key.toString();
                counts[i] = stack.getCount();
                if (stack.hasTag() && stack.getTag() != null) {
                    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                         DataOutputStream out = new DataOutputStream(bytes)) {
                        net.minecraft.nbt.NbtIo.write(stack.getTag(), out);
                        out.flush();
                        byte[] tag = bytes.toByteArray();
                        if (tag.length <= EventPayloads.MAX_INVENTORY_TAG_BYTES) {
                            tags[i] = tag;
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
            signature.append(items[i]).append('x').append(counts[i]).append('#')
                    .append(tags[i] == null ? 0 : Arrays.hashCode(tags[i])).append('|');
        }
        String current = signature.toString();
        if (current.equals(lastInventory.get(player.getUUID()))) {
            return;
        }
        lastInventory.put(player.getUUID(), current);
        state.emit(level.dimension(), level.getGameTime(), EventType.PLAYER_INVENTORY,
                Mth.floor(player.getX()), Mth.floor(player.getY()), Mth.floor(player.getZ()),
                EventPayloads.playerInventory(player.getUUID(), player.getGameProfile().getName(), items, counts, tags));
    }

    /**
     * 阶段 44：记录玩家姿态/动作标志（潜行/奔跑/游泳/鞘翅/着地），只在变化时写 ENTITY_POSE；
     * 回放时用于驱动玩家幽灵的潜行/游泳/滑翔姿态与奔跑摆动。
     */
    private void recordPoseIfChanged(ServerLevel level, ServerPlayer player, boolean inEntityRegion) {
        if (!inEntityRegion) {
            lastPose.remove(player.getUUID());
            return;
        }
        int flags = 0;
        if (player.isCrouching() || player.getPose() == Pose.CROUCHING) {
            flags |= 1;
        }
        if (player.isSprinting()) {
            flags |= 2;
        }
        if (player.getPose() == Pose.SWIMMING || player.isSwimming()) {
            flags |= 4;
        }
        if (player.isFallFlying()) {
            flags |= 8;
        }
        if (player.onGround()) {
            flags |= 16;
        }
        // 阶段 94：使用物品的“举起”状态（原版 LivingEntity 的 using-item 标志位）——
        // 32 = 主手正在使用（吃东西/喝药/拉弓/举盾…），64 = 副手正在使用。
        if (player.isUsingItem()) {
            if (player.getUsedItemHand() == net.minecraft.world.InteractionHand.MAIN_HAND) {
                flags |= 32;
            } else if (player.getUsedItemHand() == net.minecraft.world.InteractionHand.OFF_HAND) {
                flags |= 64;
            }
        }
        Integer previous = lastPose.put(player.getUUID(), flags);
        if (previous != null && previous == flags) {
            return;
        }
        state.emit(level.dimension(), level.getGameTime(), EventType.ENTITY_POSE,
                Mth.floor(player.getX()), Mth.floor(player.getY()), Mth.floor(player.getZ()),
                EventPayloads.entityPose(player.getUUID(), flags));
    }

    private void recordEquipmentIfChanged(ServerLevel level, ServerPlayer player, boolean inEntityRegion) {
        if (!inEntityRegion) {
            lastEquipment.remove(player.getUUID());
            return;
        }
        String[] items = new String[EQUIPMENT_SLOTS.length];
        int[] counts = new int[EQUIPMENT_SLOTS.length];
        byte[][] tags = new byte[EQUIPMENT_SLOTS.length][];
        StringBuilder signature = new StringBuilder();
        for (int i = 0; i < EQUIPMENT_SLOTS.length; i++) {
            ItemStack stack = player.getItemBySlot(EQUIPMENT_SLOTS[i]);
            if (stack.isEmpty()) {
                items[i] = "";
                counts[i] = 0;
            } else {
                ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
                items[i] = key == null ? "" : key.toString();
                counts[i] = stack.getCount();
                // 阶段 43：记录物品 NBT（附魔/自定义名/染色/耐久/药水等），超出 8KB 的 NBT 不记录（只留物品+数量）。
                if (stack.hasTag() && stack.getTag() != null) {
                    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                         DataOutputStream out = new DataOutputStream(bytes)) {
                        net.minecraft.nbt.NbtIo.write(stack.getTag(), out);
                        out.flush();
                        byte[] tag = bytes.toByteArray();
                        if (tag.length <= EventPayloads.MAX_EQUIPMENT_TAG_BYTES) {
                            tags[i] = tag;
                        }
                    } catch (IOException ignored) {
                    }
                }
            }
            signature.append(items[i]).append('x').append(counts[i]).append('#')
                    .append(tags[i] == null ? 0 : Arrays.hashCode(tags[i])).append('|');
        }
        String current = signature.toString();
        if (current.equals(lastEquipment.get(player.getUUID()))) {
            return;
        }
        lastEquipment.put(player.getUUID(), current);
        state.emit(level.dimension(), level.getGameTime(), EventType.PLAYER_EQUIPMENT,
                Mth.floor(player.getX()), Mth.floor(player.getY()), Mth.floor(player.getZ()),
                EventPayloads.playerEquipment(player.getUUID(), player.getGameProfile().getName(), items, counts, tags));
    }

    public void onPlayerLoggedOut(ServerPlayer player) {
        lastEquipment.remove(player.getUUID());
        lastPose.remove(player.getUUID());
        lastInventory.remove(player.getUUID());
        Set<Long> previous = state.playerRegions().remove(player.getUUID());
        if (previous == null || previous.isEmpty()) {
            return;
        }
        ServerLevel level = player.serverLevel();
        for (int i = 0; i < previous.size(); i++) {
            emitPlayerRegion(level, player, EventType.PLAYER_LEAVE_REGION);
        }
    }

    private void emitPlayerRegion(ServerLevel level, ServerPlayer player, EventType type) {
        state.emit(level.dimension(), level.getGameTime(), type,
                Mth.floor(player.getX()), Mth.floor(player.getY()), Mth.floor(player.getZ()),
                EventPayloads.playerRegion(player.getUUID()));
    }
}
