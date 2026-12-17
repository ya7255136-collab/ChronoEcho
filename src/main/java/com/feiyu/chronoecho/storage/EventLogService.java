package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedOutputStream;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 事件日志服务（阶段 2）：服务器线程提交，单 IO 线程写入 v2 分段文件（记录级压缩 + CRC + 尾部索引）。
 *
 * <p>段文件在关闭/轮转时写尾部并 fsync；崩溃遗留的无尾部分段由 {@link StorageRecovery} 处理。</p>
 */
public final class EventLogService implements AutoCloseable {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");
    private static final int DEFAULT_MAX_QUEUE = 200_000;
    private static final int SEGMENT_MAX_RECORDS = 50_000;
    private static final long SEGMENT_MAX_BYTES = 8L * 1024 * 1024;

    private final Path root;
    private final BlockingQueue<Pending> queue;
    private final ExecutorService io;
    private final ConcurrentMap<ResourceKey<Level>, AtomicLong> seq = new ConcurrentHashMap<>();
    private final Map<ResourceKey<Level>, Stream> streams = new HashMap<>();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong written = new AtomicLong();
    private final AtomicLong storageErrors = new AtomicLong();
    private volatile boolean accepting = true;
    private volatile boolean overloaded = false;

    public EventLogService(Path root) {
        this(root, Integer.getInteger("chronoecho.io.queueCapacity", DEFAULT_MAX_QUEUE));
    }

    public EventLogService(Path root, int maxQueue) {
        this.root = root;
        StorageRecovery.run(root);
        initSeqFromExisting();
        this.queue = new LinkedBlockingQueue<>(Math.max(1, maxQueue));
        this.io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ChronoEcho-IO");
            t.setDaemon(true);
            return t;
        });
        this.io.execute(this::run);
    }

    public long nextSeq(ResourceKey<Level> dimension) {
        return seq.computeIfAbsent(dimension, key -> new AtomicLong()).incrementAndGet();
    }

    /**
     * 从已有分段恢复每个维度的事件序号水位，保证跨重启 Sequence ID 不回退。
     */
    private void initSeqFromExisting() {
        Path streamsDir = root.resolve("streams");
        if (!Files.isDirectory(streamsDir)) {
            return;
        }
        try (DirectoryStream<Path> dims = Files.newDirectoryStream(streamsDir)) {
            for (Path dimDir : dims) {
                if (!Files.isDirectory(dimDir)) {
                    continue;
                }
                try {
                    List<Path> files = new ArrayList<>();
                    try (DirectoryStream<Path> segments = Files.newDirectoryStream(dimDir, "seg_*.che")) {
                        for (Path file : segments) {
                            files.add(file);
                        }
                    }
                    files.sort(Comparator.comparing(path -> path.getFileName().toString()));
                    if (files.isEmpty()) {
                        continue;
                    }
                    Path last = files.get(files.size() - 1);
                    String dimension;
                    try (DataInputStream in = new DataInputStream(
                            new BufferedInputStream(Files.newInputStream(last)))) {
                        dimension = EventCodec.readHeader(in).dimension();
                    }
                    List<ChronoEvent> events = SegmentFile.readAll(last).events();
                    if (events.isEmpty()) {
                        continue;
                    }
                    ResourceLocation location = ResourceLocation.tryParse(dimension);
                    if (location == null) {
                        continue;
                    }
                    long maxSeq = events.get(events.size() - 1).seq();
                    seq.put(ResourceKey.create(Registries.DIMENSION, location), new AtomicLong(maxSeq));
                } catch (IOException e) {
                    LOGGER.warn("Failed to read sequence watermark from {}", dimDir, e);
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Failed to initialize sequence counters from existing logs", e);
        }
    }

    public void submit(ResourceKey<Level> dimension, ChronoEvent event) {
        if (!accepting || !queue.offer(new Pending(dimension, event, null))) {
            dropped.incrementAndGet();
            overloaded = true;
        }
    }

    /**
     * 等待队列中已经提交的事件写到磁盘，供命令/测试读回验证。
     */
    public void flushPending() {
        if (!accepting) {
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        if (!queue.offer(new Pending(null, null, latch))) {
            return;
        }
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public long dropped() {
        return dropped.get();
    }

    public long written() {
        return written.get();
    }

    public long storageErrors() {
        return storageErrors.get();
    }

    /** 队列是否处于过载状态（曾发生写入失败/队列满）。 */
    public boolean isOverloaded() {
        return overloaded;
    }

    public void clearOverloadFlag() {
        overloaded = false;
    }

    @Override
    public void close() {
        if (!accepting) {
            return;
        }
        accepting = false;
        queue.offer(Pending.POISON);
        io.shutdown();
        try {
            if (!io.awaitTermination(10, TimeUnit.SECONDS)) {
                io.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            io.shutdownNow();
        }
    }

    private void run() {
        try {
            boolean stop = false;
            while (!stop) {
                Pending pending = queue.take();
                if (pending == Pending.POISON) {
                    break;
                }
                handle(pending);
                Pending next;
                while ((next = queue.poll()) != null) {
                    if (next == Pending.POISON) {
                        stop = true;
                        break;
                    }
                    handle(next);
                }
                flushAll();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException e) {
            storageErrors.incrementAndGet();
            overloaded = true;
            LOGGER.error("ChronoEcho IO thread failed; further events may not be written", e);
        } finally {
            closeStreams();
        }
    }

    private void handle(Pending pending) throws IOException {
        if (pending.barrier() != null) {
            flushAll();
            pending.barrier().countDown();
            return;
        }
        Stream stream = streams.get(pending.dimension());
        if (stream == null || stream.records >= SEGMENT_MAX_RECORDS || stream.size() >= SEGMENT_MAX_BYTES) {
            if (stream != null) {
                stream.close();
            }
            stream = openStream(pending.dimension());
            streams.put(pending.dimension(), stream);
        }
        stream.write(pending.event());
        written.incrementAndGet();
    }

    private Stream openStream(ResourceKey<Level> dimension) throws IOException {
        Path dir = root.resolve("streams").resolve(dimensionDirName(dimension.location()));
        Files.createDirectories(dir);
        int next = 0;
        try (DirectoryStream<Path> existing = Files.newDirectoryStream(dir, "seg_*.che")) {
            for (Path file : existing) {
                String name = file.getFileName().toString();
                try {
                    int index = Integer.parseInt(name.substring(4, name.length() - 4));
                    next = Math.max(next, index + 1);
                } catch (RuntimeException ignored) {
                    // 非标准文件名忽略
                }
            }
        }
        Path file = dir.resolve(String.format(Locale.ROOT, "seg_%08d.che", next));
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Channels.newOutputStream(channel), 64 * 1024));
        EventCodec.writeHeaderV2(out, dimension.location().toString());
        out.flush();
        return new Stream(file, channel, out);
    }

    private void flushAll() throws IOException {
        for (Stream stream : streams.values()) {
            stream.flush();
        }
    }

    private void closeStreams() {
        for (Stream stream : streams.values()) {
            try {
                stream.close();
            } catch (IOException e) {
                storageErrors.incrementAndGet();
                LOGGER.warn("Failed to close event segment {}", stream.file, e);
            }
        }
        streams.clear();
    }

    public static String dimensionDirName(ResourceLocation location) {
        return (location.getNamespace() + "_" + location.getPath()).replaceAll("[^a-zA-Z0-9_.-]", "_");
    }

    private record Pending(ResourceKey<Level> dimension, ChronoEvent event, CountDownLatch barrier) {
        static final Pending POISON = new Pending(null, null, null);
    }

    private static final class Stream {
        final Path file;
        final FileChannel channel;
        final DataOutputStream out;
        int records;
        long firstGameTime;
        long lastGameTime;

        Stream(Path file, FileChannel channel, DataOutputStream out) {
            this.file = file;
            this.channel = channel;
            this.out = out;
        }

        void write(ChronoEvent event) throws IOException {
            EventCodec.writeRecordV2(out, event);
            if (records == 0) {
                firstGameTime = event.gameTime();
            }
            lastGameTime = event.gameTime();
            records++;
        }

        long size() throws IOException {
            out.flush();
            return channel.size();
        }

        void flush() throws IOException {
            out.flush();
        }

        void close() throws IOException {
            if (records == 0) {
                out.close();
                channel.close();
                Files.deleteIfExists(file);
                return;
            }
            out.flush();
            long dataBytes = channel.size();
            SegmentFile.writeFooter(out, records, firstGameTime, lastGameTime, dataBytes);
            out.flush();
            channel.force(true);
            out.close();
        }
    }
}
