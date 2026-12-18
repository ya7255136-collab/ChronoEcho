package com.feiyu.chronoecho.event;

public enum EventType {
    START(1),
    PAUSE(2),
    RESUME(3),
    STOP(4),
    COVERAGE_GAP(5),
    FILTER_CHANGE(6),
    BLOCK_SET(10),
    ENTITY_SAMPLE(20),
    ENTITY_SPAWN(21),
    ENTITY_REMOVE(22),
    ENTITY_DEATH(23),
    ENTITY_HURT(24),
    ENTITY_ATTACK(25),
    PLAYER_USE_ITEM(30),
    PLAYER_ENTER_REGION(31),
    PLAYER_LEAVE_REGION(32),
    PLAYER_EQUIPMENT(33),
    /** 阶段 44：玩家姿态/动作标志（潜行/奔跑/游泳/鞘翅/落地），变化时记录。 */
    ENTITY_POSE(34),
    /** 阶段 46：玩家主背包 36 槽位快照（物品/数量/NBT），变化时记录。 */
    PLAYER_INVENTORY(35),
    /** 阶段 57：模组实体适配器报告的附加状态文本（变化时记录）。 */
    ENTITY_EXTRA(36),
    /** 阶段 99：实体 NBT（去掉位置/运动等易变字段）：把模组实体的自定义状态（缩放/充能/动画……）带进回放幽灵。 */
    ENTITY_NBT(37),
    ITEM_SPAWN(40),
    ITEM_SAMPLE(41),
    ITEM_COUNT(42),
    ITEM_PICKUP(43),
    ITEM_REMOVE(44),
    CONTAINER_SLOT(50),
    CONTAINER_OPEN(51),
    CONTAINER_CLOSE(52),
    /** 阶段 99：方块实体（BlockEntity）NBT 变化：模组机器/箱子等的数据；回放/投影端还原给它的渲染器。 */
    BE_SET(70),
    EXPLOSION(60),
    LIGHTNING(61);

    private final int id;

    EventType(int id) {
        this.id = id;
    }

    public int id() {
        return id;
    }

    public static EventType byId(int id) {
        for (EventType type : values()) {
            if (type.id == id) {
                return type;
            }
        }
        return null;
    }
}
