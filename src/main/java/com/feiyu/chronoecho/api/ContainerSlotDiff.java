package com.feiyu.chronoecho.api;

import java.util.ArrayList;
import java.util.List;

/**
 * 阶段 57：容器槽位差异计算（纯 Java，无 Minecraft 依赖，可单测）。
 * 适配器轮询与推送共用：before/after 为按槽位顺序排列的 (物品 id, 数量)，空槽为 ("", 0)。
 */
public final class ContainerSlotDiff {
    public record Value(String itemId, int count) {
        public static final Value EMPTY = new Value("", 0);

        public Value {
            itemId = itemId == null ? "" : itemId;
            if (itemId.isEmpty()) {
                count = 0;
            }
        }
    }

    public record Change(int slot, Value before, Value after) {
    }

    private ContainerSlotDiff() {
    }

    public static List<Change> diff(int firstSlot, List<Value> before, List<Value> after) {
        int size = Math.max(before.size(), after.size());
        List<Change> changes = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            Value oldValue = i < before.size() ? normalize(before.get(i)) : Value.EMPTY;
            Value newValue = i < after.size() ? normalize(after.get(i)) : Value.EMPTY;
            if (!oldValue.equals(newValue)) {
                changes.add(new Change(firstSlot + i, oldValue, newValue));
            }
        }
        return changes;
    }

    private static Value normalize(Value value) {
        return value == null ? Value.EMPTY : value;
    }
}
