package com.feiyu.chronoecho.storage;

import com.feiyu.chronoecho.event.ChronoEvent;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 分段文件（阶段 2）：头 + 记录块 + 尾部索引。尾部缺失视为未提交/崩溃分段。
 *
 * <p>尾部：magic(4) + recordCount(4) + firstGameTime(8) + lastGameTime(8) + dataBytes(8) = 32 字节。</p>
 */
public final class SegmentFile {
    public static final int FOOTER_MAGIC = 0x43454E32; // CEN2
    public static final int FOOTER_SIZE = 32;

    private SegmentFile() {
    }

    public record ReadResult(List<ChronoEvent> events, int version, boolean footerValid) {
    }

    public static void writeFooter(DataOutputStream out, int count, long firstGameTime,
                                   long lastGameTime, long dataBytes) throws IOException {
        out.writeInt(FOOTER_MAGIC);
        out.writeInt(count);
        out.writeLong(firstGameTime);
        out.writeLong(lastGameTime);
        out.writeLong(dataBytes);
    }

    public static EventCodec.Footer readFooter(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long size = channel.size();
            if (size < FOOTER_SIZE) {
                return null;
            }
            ByteBuffer buffer = ByteBuffer.allocate(FOOTER_SIZE);
            long position = size - FOOTER_SIZE;
            int read = 0;
            while (buffer.hasRemaining()) {
                int n = channel.read(buffer, position + read);
                if (n <= 0) {
                    return null;
                }
                read += n;
            }
            buffer.flip();
            int magic = buffer.getInt();
            if (magic != FOOTER_MAGIC) {
                return null;
            }
            int count = buffer.getInt();
            long first = buffer.getLong();
            long last = buffer.getLong();
            long dataBytes = buffer.getLong();
            if (count < 0 || dataBytes < 0 || first > last) {
                return null;
            }
            return new EventCodec.Footer(count, first, last, dataBytes);
        }
    }

    public static ReadResult readAll(Path file) throws IOException {
        EventCodec.Footer footer = readFooter(file);
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            EventCodec.Header header = EventCodec.readHeader(in);
            List<ChronoEvent> events = new ArrayList<>();
            if (header.version() == EventCodec.LEGACY_VERSION) {
                while (true) {
                    try {
                        events.add(EventCodec.readRecordV1(in));
                    } catch (EOFException eof) {
                        break;
                    }
                }
                return new ReadResult(events, header.version(), true);
            }
            if (footer != null) {
                for (int i = 0; i < footer.count(); i++) {
                    events.add(EventCodec.readRecordV2(in));
                }
                return new ReadResult(events, header.version(), true);
            }
            // 无有效尾部：尽力读取，坏记录处停止（调用方决定是否修复）
            while (true) {
                try {
                    events.add(EventCodec.readRecordV2(in));
                } catch (EOFException eof) {
                    break;
                } catch (IOException corrupt) {
                    break;
                }
            }
            return new ReadResult(events, header.version(), false);
        }
    }

    /**
     * 修复未封口（缺少有效尾部）的 v2 分段：保留 CRC 通过的前缀记录，截断坏尾并补写尾部。
     * 若没有任何有效记录则移入 quarantine。
     *
     * @return 保留的记录数；v1 分段返回 -1（不处理）
     */
    public static int recover(Path file, Path quarantineDir) throws IOException {
        List<ChronoEvent> recovered = new ArrayList<>();
        long validEnd;
        long first = 0L;
        long last = 0L;
        int version;
        try (FileInputStream fis = new FileInputStream(file.toFile());
             DataInputStream in = new DataInputStream(fis)) {
            EventCodec.Header header = EventCodec.readHeader(in);
            version = header.version();
            if (version == EventCodec.LEGACY_VERSION) {
                return -1;
            }
            validEnd = fis.getChannel().position();
            while (true) {
                try {
                    ChronoEvent event = EventCodec.readRecordV2(in);
                    recovered.add(event);
                    validEnd = fis.getChannel().position();
                    if (recovered.size() == 1) {
                        first = event.gameTime();
                    }
                    last = event.gameTime();
                } catch (EOFException eof) {
                    break;
                } catch (IOException corrupt) {
                    break;
                }
            }
        }
        // 先关闭文件再移动/截断，否则 Windows 上无法操作。
        if (recovered.isEmpty()) {
            quarantine(file, quarantineDir);
            return 0;
        }
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
            raf.setLength(validEnd);
            raf.seek(validEnd);
            DataOutputStream out = new DataOutputStream(Channels.newOutputStream(raf.getChannel()));
            writeFooter(out, recovered.size(), first, last, validEnd);
            out.flush();
            raf.getChannel().force(true);
        }
        return recovered.size();
    }

    public static Path quarantine(Path file, Path quarantineDir) throws IOException {
        Files.createDirectories(quarantineDir);
        Path target = quarantineDir.resolve(file.getFileName().toString() + "." + System.currentTimeMillis() + ".bad");
        Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
        return target;
    }
}
