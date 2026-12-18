package com.feiyu.chronoecho.event;

import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;

/**
 * 事件 payload 的二进制编码。每个事件类型独立编解码，不依赖 NBT / Java 序列化。
 */
public final class EventPayloads {
    private EventPayloads() {
    }

    private static byte[] write(Writer writer) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            writer.write(out);
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("payload encode failed", e);
        }
    }

    @FunctionalInterface
    private interface Writer {
        void write(DataOutputStream out) throws IOException;
    }

    private static void writeUuid(DataOutputStream out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeNullableUuid(DataOutputStream out, @Nullable UUID uuid) throws IOException {
        out.writeBoolean(uuid != null);
        if (uuid != null) {
            writeUuid(out, uuid);
        }
    }

    private static @Nullable UUID readNullableUuid(DataInputStream in) throws IOException {
        return in.readBoolean() ? readUuid(in) : null;
    }

    public static byte[] blockSet(int oldStateId, int newStateId, @Nullable UUID actor) {
        return write(out -> {
            out.writeInt(oldStateId);
            out.writeInt(newStateId);
            writeNullableUuid(out, actor);
        });
    }

    public static byte[] entitySample(UUID uuid, String type, double x, double y, double z,
                                      float yaw, float pitch) {
        return write(out -> {
            writeUuid(out, uuid);
            out.writeUTF(type);
            out.writeDouble(x);
            out.writeDouble(y);
            out.writeDouble(z);
            out.writeFloat(yaw);
            out.writeFloat(pitch);
        });
    }

    public static byte[] entityRef(UUID uuid, String type) {
        return write(out -> {
            writeUuid(out, uuid);
            out.writeUTF(type);
        });
    }

    // 阶段 99：方块实体 NBT / 实体 NBT（NbtIo 写出的字节，整体由历史段压缩）
    public static byte[] beSet(long pos, byte[] nbt) {
        return write(out -> {
            out.writeLong(pos);
            out.writeInt(nbt.length);
            out.write(nbt);
        });
    }

    public static byte[] entityNbt(UUID uuid, byte[] nbt) {
        return write(out -> {
            writeUuid(out, uuid);
            out.writeInt(nbt.length);
            out.write(nbt);
        });
    }

    public static byte[] hurt(UUID target, float amount, @Nullable UUID source) {
        return write(out -> {
            writeUuid(out, target);
            out.writeFloat(amount);
            writeNullableUuid(out, source);
        });
    }

    public static byte[] attack(UUID target, @Nullable UUID attacker) {
        return write(out -> {
            writeUuid(out, target);
            writeNullableUuid(out, attacker);
        });
    }

    public static byte[] playerUseItem(UUID player, String item, int count) {
        return write(out -> {
            writeUuid(out, player);
            out.writeUTF(item);
            out.writeInt(count);
        });
    }

    /** 玩家装备事件 payload 的格式标记（含玩家名）；无该标记的旧格式事件仍可兼容解码。 */
    private static final int PLAYER_EQUIPMENT_MAGIC = 0x45515032;
    /** 阶段 43：每个槽位追加 NBT（附魔/自定义名/染色/耐久等），旧 EQP2 仍可解码。 */
    private static final int PLAYER_EQUIPMENT_MAGIC_NBT = 0x45515033;
    public static final int MAX_EQUIPMENT_TAG_BYTES = 8192;

    /**
     * 玩家装备/手持物快照：槽位顺序 HEAD, CHEST, LEGS, FEET, MAINHAND, OFFHAND。
     * items 为物品注册名（空字符串表示空槽），counts 为数量；playerName 用于回放时显示真实玩家名。
     * 旧版本（阶段 26 之前）写入的 payload 没有 magic 与玩家名，由 decodePlayerEquipment 兼容读取。
     */
    public static byte[] playerEquipment(UUID player, String playerName, String[] items, int[] counts) {
        return playerEquipment(player, playerName, items, counts, null);
    }

    public static byte[] playerEquipment(UUID player, String playerName, String[] items, int[] counts,
                                         byte[][] tags) {
        return write(out -> {
            out.writeInt(PLAYER_EQUIPMENT_MAGIC_NBT);
            writeUuid(out, player);
            out.writeUTF(playerName == null ? "" : playerName);
            out.writeByte(items.length);
            for (int i = 0; i < items.length; i++) {
                out.writeUTF(items[i] == null ? "" : items[i]);
                out.writeInt(i < counts.length ? counts[i] : 0);
                byte[] tag = tags == null || i >= tags.length ? null : tags[i];
                if (tag == null || tag.length == 0 || tag.length > MAX_EQUIPMENT_TAG_BYTES) {
                    out.writeInt(0);
                } else {
                    out.writeInt(tag.length);
                    out.write(tag);
                }
            }
        });
    }

    public static PlayerEquipment decodePlayerEquipment(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int magic = in.readInt();
            if (magic == PLAYER_EQUIPMENT_MAGIC_NBT) {
                UUID player = readUuid(in);
                String playerName = in.readUTF();
                int slotCount = in.readUnsignedByte();
                String[] items = new String[slotCount];
                int[] counts = new int[slotCount];
                byte[][] tags = new byte[slotCount][];
                for (int i = 0; i < slotCount; i++) {
                    items[i] = in.readUTF();
                    counts[i] = in.readInt();
                    int tagLength = in.readInt();
                    if (tagLength > 0 && tagLength <= MAX_EQUIPMENT_TAG_BYTES) {
                        byte[] tag = new byte[tagLength];
                        in.readFully(tag);
                        tags[i] = tag;
                    }
                }
                return new PlayerEquipment(player, playerName, items, counts, tags);
            }
            if (magic == PLAYER_EQUIPMENT_MAGIC) {
                UUID player = readUuid(in);
                String playerName = in.readUTF();
                int slotCount = in.readUnsignedByte();
                String[] items = new String[slotCount];
                int[] counts = new int[slotCount];
                for (int i = 0; i < slotCount; i++) {
                    items[i] = in.readUTF();
                    counts[i] = in.readInt();
                }
                return new PlayerEquipment(player, playerName, items, counts, null);
            }
        } catch (IOException e) {
            throw new IllegalStateException("bad player equipment payload", e);
        }
        // 兼容旧格式：uuid + slotCount + slots（无玩家名）。
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            UUID player = readUuid(in);
            int slotCount = in.readUnsignedByte();
            String[] items = new String[slotCount];
            int[] counts = new int[slotCount];
            for (int i = 0; i < slotCount; i++) {
                items[i] = in.readUTF();
                counts[i] = in.readInt();
            }
            return new PlayerEquipment(player, "", items, counts, null);
        } catch (IOException e) {
            throw new IllegalStateException("bad player equipment payload", e);
        }
    }

    /** 姿态标志位：1=潜行 2=奔跑 4=游泳 8=鞘翅滑翔 16=着地。 */
    public static byte[] entityPose(UUID player, int flags) {
        return write(out -> {
            writeUuid(out, player);
            out.writeByte(flags);
        });
    }

    public static EntityPose decodeEntityPose(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return new EntityPose(readUuid(in), in.readUnsignedByte());
        } catch (IOException e) {
            throw new IllegalStateException("bad entity pose payload", e);
        }
    }

    public record EntityPose(UUID player, int flags) {
        public boolean sneaking() { return (flags & 1) != 0; }
        public boolean sprinting() { return (flags & 2) != 0; }
        public boolean swimming() { return (flags & 4) != 0; }
        public boolean fallFlying() { return (flags & 8) != 0; }
        public boolean onGround() { return (flags & 16) != 0; }
    }

    /** 阶段 57：实体附加状态（模组实体适配器）。 */
    public static byte[] entityExtra(UUID entity, String entityType, String extra) {
        String text = extra == null ? "" : extra;
        if (text.length() > 256) {
            text = text.substring(0, 256);
        }
        String type = entityType == null ? "unknown" : entityType;
        final String finalText = text;
        return write(out -> {
            writeUuid(out, entity);
            out.writeUTF(type);
            out.writeUTF(finalText);
        });
    }

    public static EntityExtra decodeEntityExtra(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            UUID entity = readUuid(in);
            String entityType = in.readUTF();
            String extra = in.readUTF();
            return new EntityExtra(entity, entityType, extra);
        } catch (IOException e) {
            throw new IllegalStateException("bad entity extra payload", e);
        }
    }

    public record EntityExtra(UUID entity, String entityType, String extra) {
    }

    /** 阶段 46：玩家背包槽位快照（36 个主背包槽）。 */
    private static final int PLAYER_INVENTORY_MAGIC = 0x494E5632;
    public static final int MAX_INVENTORY_TAG_BYTES = 1024;

    public static byte[] playerInventory(UUID player, String playerName, String[] items, int[] counts,
                                         byte[][] tags) {
        return write(out -> {
            out.writeInt(PLAYER_INVENTORY_MAGIC);
            writeUuid(out, player);
            out.writeUTF(playerName == null ? "" : playerName);
            out.writeByte(items.length);
            for (int i = 0; i < items.length; i++) {
                out.writeUTF(items[i] == null ? "" : items[i]);
                out.writeInt(i < counts.length ? counts[i] : 0);
                byte[] tag = tags == null || i >= tags.length ? null : tags[i];
                if (tag == null || tag.length == 0 || tag.length > MAX_INVENTORY_TAG_BYTES) {
                    out.writeInt(0);
                } else {
                    out.writeInt(tag.length);
                    out.write(tag);
                }
            }
        });
    }

    public static PlayerInventory decodePlayerInventory(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readInt() != PLAYER_INVENTORY_MAGIC) {
                throw new IllegalStateException("bad player inventory payload");
            }
            UUID player = readUuid(in);
            String playerName = in.readUTF();
            int slotCount = in.readUnsignedByte();
            String[] items = new String[slotCount];
            int[] counts = new int[slotCount];
            byte[][] tags = new byte[slotCount][];
            for (int i = 0; i < slotCount; i++) {
                items[i] = in.readUTF();
                counts[i] = in.readInt();
                int tagLength = in.readInt();
                if (tagLength > 0 && tagLength <= MAX_INVENTORY_TAG_BYTES) {
                    byte[] tag = new byte[tagLength];
                    in.readFully(tag);
                    tags[i] = tag;
                }
            }
            return new PlayerInventory(player, playerName, items, counts, tags);
        } catch (IOException e) {
            throw new IllegalStateException("bad player inventory payload", e);
        }
    }

    public record PlayerInventory(UUID player, String playerName, String[] items, int[] counts, byte[][] tags) {
    }

    public static PlayerUseItem decodePlayerUseItem(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return new PlayerUseItem(readUuid(in), in.readUTF(), in.readInt());
        } catch (IOException e) {
            throw new IllegalStateException("bad player use item payload", e);
        }
    }

    public static byte[] playerRegion(UUID player) {
        return write(out -> writeUuid(out, player));
    }

    public static UUID decodePlayerRegion(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return readUuid(in);
        } catch (IOException e) {
            throw new IllegalStateException("bad player region payload", e);
        }
    }

    public static byte[] filterChange(int oldMask, int newMask) {
        return write(out -> {
            out.writeInt(oldMask);
            out.writeInt(newMask);
        });
    }

    public static byte[] coverageGap(long fromGameTime) {
        return write(out -> out.writeLong(fromGameTime));
    }

    public static byte[] itemRef(UUID uuid, String itemId, int count) {
        return write(out -> {
            writeUuid(out, uuid);
            out.writeUTF(itemId);
            out.writeInt(count);
        });
    }

    public static byte[] itemSample(UUID uuid, String itemId, int count, double x, double y, double z) {
        return write(out -> {
            writeUuid(out, uuid);
            out.writeUTF(itemId);
            out.writeInt(count);
            out.writeDouble(x);
            out.writeDouble(y);
            out.writeDouble(z);
        });
    }

    public static byte[] itemCount(UUID uuid, String itemId, int oldCount, int newCount) {
        return write(out -> {
            writeUuid(out, uuid);
            out.writeUTF(itemId);
            out.writeInt(oldCount);
            out.writeInt(newCount);
        });
    }

    public static byte[] itemPickup(UUID player, UUID itemEntity, String itemId, int count) {
        return write(out -> {
            writeUuid(out, player);
            writeUuid(out, itemEntity);
            out.writeUTF(itemId);
            out.writeInt(count);
        });
    }

    public static byte[] containerSlot(String containerType, @Nullable UUID entityId, int slot,
                                       String oldItem, int oldCount, String newItem, int newCount) {
        return write(out -> {
            out.writeUTF(containerType);
            writeNullableUuid(out, entityId);
            out.writeInt(slot);
            out.writeUTF(oldItem);
            out.writeInt(oldCount);
            out.writeUTF(newItem);
            out.writeInt(newCount);
        });
    }

    public static byte[] containerMenu(UUID player, String menuType) {
        return write(out -> {
            writeUuid(out, player);
            out.writeUTF(menuType);
        });
    }

    /** 阶段 69：CONTAINER_SLOT 载荷的槽位变化（容器类型不在内；块容器的坐标取事件坐标）。 */
    public record ContainerSlotChange(@Nullable UUID entityId, int slot, String newItem, int newCount) {
    }

    /** 解码 CONTAINER_SLOT 载荷（供“快照内容”按回放时间应用槽位变化）；失败返回 null。 */
    @Nullable
    public static ContainerSlotChange decodeContainerSlotChange(ChronoEvent event) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.data()));
            in.readUTF();                       // containerType
            UUID entityId = readNullableUuid(in);
            int slot = in.readInt();
            in.readUTF();                       // oldItem
            in.readInt();                       // oldCount
            String newItem = in.readUTF();
            int newCount = in.readInt();
            return new ContainerSlotChange(entityId, slot, newItem, newCount);
        } catch (IOException e) {
            return null;
        }
    }

    public static byte[] explosion(double x, double y, double z, float radius, int affectedCount,
                                   @Nullable UUID source) {
        return write(out -> {
            out.writeDouble(x);
            out.writeDouble(y);
            out.writeDouble(z);
            out.writeFloat(radius);
            out.writeInt(affectedCount);
            writeNullableUuid(out, source);
        });
    }

    public static byte[] lightning(UUID uuid) {
        return write(out -> writeUuid(out, uuid));
    }

    public record EntitySample(UUID uuid, String type, double x, double y, double z, float yaw, float pitch) {
    }

    public record EntityRef(UUID uuid, String type) {
    }

    public record Hurt(UUID target, float amount, @Nullable UUID source) {
    }

    public record Attack(UUID target, @Nullable UUID attacker) {
    }

    public record PlayerUseItem(UUID player, String item, int count) {
    }

    public record PlayerEquipment(UUID player, String playerName, String[] items, int[] counts, byte[][] tags) {
    }

    public record BlockSet(int oldStateId, int newStateId, @Nullable UUID actor) {
    }

    public static BlockSet decodeBlockSet(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return new BlockSet(in.readInt(), in.readInt(), readNullableUuid(in));
        } catch (IOException e) {
            throw new IllegalStateException("bad block set payload", e);
        }
    }

    public record BeSet(long pos, byte[] nbt) {
    }

    public record EntityNbt(UUID uuid, byte[] nbt) {
    }

    public static BeSet decodeBeSet(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            long pos = in.readLong();
            int len = in.readInt();
            return new BeSet(pos, in.readNBytes(len));
        } catch (IOException e) {
            throw new IllegalStateException("bad be set payload", e);
        }
    }

    public static EntityNbt decodeEntityNbt(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            UUID uuid = readUuid(in);
            int len = in.readInt();
            return new EntityNbt(uuid, in.readNBytes(len));
        } catch (IOException e) {
            throw new IllegalStateException("bad entity nbt payload", e);
        }
    }

    public static EntitySample decodeEntitySample(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return new EntitySample(readUuid(in), in.readUTF(), in.readDouble(), in.readDouble(),
                    in.readDouble(), in.readFloat(), in.readFloat());
        } catch (IOException e) {
            throw new IllegalStateException("bad entity sample payload", e);
        }
    }

    public static EntityRef decodeEntityRef(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return new EntityRef(readUuid(in), in.readUTF());
        } catch (IOException e) {
            throw new IllegalStateException("bad entity ref payload", e);
        }
    }

    public static Hurt decodeHurt(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return new Hurt(readUuid(in), in.readFloat(), readNullableUuid(in));
        } catch (IOException e) {
            throw new IllegalStateException("bad hurt payload", e);
        }
    }

    public static Attack decodeAttack(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            return new Attack(readUuid(in), readNullableUuid(in));
        } catch (IOException e) {
            throw new IllegalStateException("bad attack payload", e);
        }
    }

    public static String describe(ChronoEvent event) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(event.data()));
            switch (event.type()) {
                case BLOCK_SET: {
                    int oldId = in.readInt();
                    int newId = in.readInt();
                    UUID actor = readNullableUuid(in);
                    return "old=" + oldId + " new=" + newId + (actor == null ? "" : " actor=" + actor);
                }
                case ENTITY_SAMPLE: {
                    UUID uuid = readUuid(in);
                    String type = in.readUTF();
                    double x = in.readDouble();
                    double y = in.readDouble();
                    double z = in.readDouble();
                    float yaw = in.readFloat();
                    float pitch = in.readFloat();
                    return "entity=" + type + " uuid=" + uuid + " pos=(" + fmt(x) + "," + fmt(y) + "," + fmt(z)
                            + ") yaw=" + fmt(yaw) + " pitch=" + fmt(pitch);
                }
                case ENTITY_SPAWN:
                case ENTITY_REMOVE:
                case ENTITY_DEATH: {
                    UUID uuid = readUuid(in);
                    String type = in.readUTF();
                    return "entity=" + type + " uuid=" + uuid;
                }
                case ENTITY_HURT: {
                    UUID target = readUuid(in);
                    float amount = in.readFloat();
                    UUID source = readNullableUuid(in);
                    return "target=" + target + " amount=" + fmt(amount) + " source=" + source;
                }
                case ENTITY_ATTACK: {
                    UUID target = readUuid(in);
                    UUID attacker = readNullableUuid(in);
                    return "target=" + target + " attacker=" + attacker;
                }
                case PLAYER_USE_ITEM: {
                    UUID player = readUuid(in);
                    String item = in.readUTF();
                    int count = in.readInt();
                    return "player=" + player + " item=" + item + " count=" + count;
                }
                case PLAYER_EQUIPMENT: {
                    EventPayloads.PlayerEquipment equipment = decodePlayerEquipment(event.data());
                    StringBuilder sb = new StringBuilder("player=").append(equipment.player())
                            .append(" name=").append(equipment.playerName()).append(" slots=");
                    for (int i = 0; i < equipment.items().length; i++) {
                        if (i > 0) {
                            sb.append(',');
                        }
                        sb.append(equipment.items()[i].isEmpty() ? "-"
                                : equipment.items()[i] + "x" + equipment.counts()[i]);
                    }
                    return sb.toString();
                }
        case PLAYER_ENTER_REGION:
        case PLAYER_LEAVE_REGION: {
            return "player=" + readUuid(in);
        }
        case ENTITY_POSE: {
            EntityPose pose = decodeEntityPose(event.data());
            StringBuilder flagsText = new StringBuilder();
            if (pose.sneaking()) flagsText.append("sneaking ");
            if (pose.sprinting()) flagsText.append("sprinting ");
            if (pose.swimming()) flagsText.append("swimming ");
            if (pose.fallFlying()) flagsText.append("fall_flying ");
            if (pose.onGround()) flagsText.append("on_ground");
            return "player=" + pose.player() + " flags=" + pose.flags() + " [" + flagsText.toString().trim() + "]";
        }
        case PLAYER_INVENTORY: {
            PlayerInventory inv = decodePlayerInventory(event.data());
            int nonEmpty = 0;
            StringBuilder itemsText = new StringBuilder();
            for (int i = 0; i < inv.items().length; i++) {
                if (inv.items()[i] == null || inv.items()[i].isEmpty()) {
                    continue;
                }
                nonEmpty++;
                if (nonEmpty <= 12) {
                    if (itemsText.length() > 0) {
                        itemsText.append(',');
                    }
                    itemsText.append(i).append(':').append(inv.items()[i]).append('x').append(inv.counts()[i]);
                }
            }
            if (nonEmpty > 12) {
                itemsText.append(",…");
            }
            // 物品摘要放最前面（事件列表单行显示会被截断，玩家最关心背包里有什么）。
            return "nonEmpty=" + nonEmpty + " items=[" + itemsText + "] player=" + inv.player()
                    + " name=" + inv.playerName() + " slots=" + inv.items().length;
        }
        case ENTITY_EXTRA: {
            EntityExtra entityExtra = decodeEntityExtra(event.data());
            return "entity=" + entityExtra.entityType() + " uuid=" + entityExtra.entity()
                    + " extra=" + entityExtra.extra();
        }
                case FILTER_CHANGE: {
                    int oldMask = in.readInt();
                    int newMask = in.readInt();
                    return "oldMask=" + oldMask + " newMask=" + newMask;
                }
                case COVERAGE_GAP: {
                    return "gapStart=" + in.readLong() + " gapEnd=" + event.gameTime();
                }
                case ITEM_SPAWN:
                case ITEM_REMOVE: {
                    UUID uuid = readUuid(in);
                    String itemId = in.readUTF();
                    int count = in.readInt();
                    return "item=" + itemId + " count=" + count + " uuid=" + uuid;
                }
                case ITEM_SAMPLE: {
                    UUID uuid = readUuid(in);
                    String itemId = in.readUTF();
                    int count = in.readInt();
                    double x = in.readDouble();
                    double y = in.readDouble();
                    double z = in.readDouble();
                    return "item=" + itemId + " count=" + count + " uuid=" + uuid
                            + " pos=(" + fmt(x) + "," + fmt(y) + "," + fmt(z) + ")";
                }
                case ITEM_COUNT: {
                    UUID uuid = readUuid(in);
                    String itemId = in.readUTF();
                    int oldCount = in.readInt();
                    int newCount = in.readInt();
                    return "item=" + itemId + " uuid=" + uuid + " count=" + oldCount + "->" + newCount;
                }
                case ITEM_PICKUP: {
                    UUID player = readUuid(in);
                    UUID itemEntity = readUuid(in);
                    String itemId = in.readUTF();
                    int count = in.readInt();
                    return "player=" + player + " itemEntity=" + itemEntity + " item=" + itemId + " count=" + count;
                }
                case CONTAINER_SLOT: {
                    String containerType = in.readUTF();
                    UUID entityId = readNullableUuid(in);
                    int slot = in.readInt();
                    String oldItem = in.readUTF();
                    int oldCount = in.readInt();
                    String newItem = in.readUTF();
                    int newCount = in.readInt();
                    return "container=" + containerType + (entityId == null ? "" : " entity=" + entityId)
                            + " slot=" + slot + " [" + oldItem + " x" + oldCount + "] -> ["
                            + newItem + " x" + newCount + "]";
                }
                case CONTAINER_OPEN:
                case CONTAINER_CLOSE: {
                    UUID player = readUuid(in);
                    String menuType = in.readUTF();
                    return "player=" + player + " menu=" + menuType;
                }
                case EXPLOSION: {
                    double x = in.readDouble();
                    double y = in.readDouble();
                    double z = in.readDouble();
                    float radius = in.readFloat();
                    int affected = in.readInt();
                    UUID source = readNullableUuid(in);
                    return "center=(" + fmt(x) + "," + fmt(y) + "," + fmt(z) + ") radius=" + fmt(radius)
                            + " affected=" + affected + " source=" + source;
                }
                case LIGHTNING: {
                    return "bolt=" + readUuid(in);
                }
                default:
                    return "";
            }
        } catch (IOException e) {
            return "?";
        }
    }

    private static String fmt(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
