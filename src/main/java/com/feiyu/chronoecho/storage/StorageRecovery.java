package com.feiyu.chronoecho.storage;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 启动时检查未提交（缺少有效尾部）的分段并尽量恢复；无法恢复的整段移入 quarantine。
 */
public final class StorageRecovery {
    private static final Logger LOGGER = LogManager.getLogger("ChronoEcho");

    private StorageRecovery() {
    }

    public static int run(Path root) {
        Path streams = root.resolve("streams");
        Path quarantine = root.resolve("quarantine");
        int recoveredCount = 0;
        if (!Files.isDirectory(streams)) {
            return 0;
        }
        try (DirectoryStream<Path> dims = Files.newDirectoryStream(streams)) {
            for (Path dimDir : dims) {
                if (!Files.isDirectory(dimDir)) {
                    continue;
                }
                try (DirectoryStream<Path> segments = Files.newDirectoryStream(dimDir, "seg_*.che")) {
                    for (Path segment : segments) {
                        try {
                            if (SegmentFile.readFooter(segment) != null) {
                                continue;
                            }
                            int version;
                            try (DataInputStream in = new DataInputStream(
                                    new BufferedInputStream(Files.newInputStream(segment)))) {
                                version = EventCodec.readHeader(in).version();
                            }
                            if (version == EventCodec.LEGACY_VERSION) {
                                continue;
                            }
                            int records = SegmentFile.recover(segment, quarantine);
                            if (records > 0) {
                                recoveredCount++;
                                LOGGER.warn("Recovered unsealed segment {} -> {} records", segment.getFileName(), records);
                            } else {
                                LOGGER.error("Quarantined unrecoverable segment {}", segment.getFileName());
                            }
                        } catch (IOException e) {
                            LOGGER.warn("Failed to validate segment {}", segment, e);
                        }
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.warn("Storage recovery scan failed", e);
        }
        return recoveredCount;
    }
}
