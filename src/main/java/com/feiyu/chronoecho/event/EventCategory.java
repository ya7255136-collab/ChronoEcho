package com.feiyu.chronoecho.event;

/**
 * 事件过滤类别；一个区域用位掩码表示哪些类别允许记录。
 */
public enum EventCategory {
    ENTITY(1),
    BLOCK(2),
    ITEM(4),
    ENVIRONMENT(8),
    CONTAINER(16);

    public static final int ALL = 1 | 2 | 4 | 8 | 16;

    private final int bit;

    EventCategory(int bit) {
        this.bit = bit;
    }

    public int bit() {
        return bit;
    }

    public static EventCategory byName(String name) {
        for (EventCategory category : values()) {
            if (category.name().equalsIgnoreCase(name)) {
                return category;
            }
        }
        return null;
    }
}
