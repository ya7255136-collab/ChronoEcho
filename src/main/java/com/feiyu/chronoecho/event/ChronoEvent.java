package com.feiyu.chronoecho.event;

public final class ChronoEvent {
    private static final byte[] EMPTY = new byte[0];

    private final long gameTime;
    private final long seq;
    private final EventType type;
    private final int x;
    private final int y;
    private final int z;
    private final byte[] data;

    public ChronoEvent(long gameTime, long seq, EventType type, int x, int y, int z, byte[] data) {
        this.gameTime = gameTime;
        this.seq = seq;
        this.type = type;
        this.x = x;
        this.y = y;
        this.z = z;
        this.data = data == null ? EMPTY : data;
    }

    public long gameTime() { return gameTime; }
    public long seq() { return seq; }
    public EventType type() { return type; }
    public int x() { return x; }
    public int y() { return y; }
    public int z() { return z; }
    public byte[] data() { return data; }
}
