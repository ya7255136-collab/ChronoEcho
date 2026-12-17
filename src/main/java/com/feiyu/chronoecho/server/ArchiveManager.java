package com.feiyu.chronoecho.server;

import com.feiyu.chronoecho.region.RegionRecord;
import com.feiyu.chronoecho.snapshot.SnapshotStore;
import com.feiyu.chronoecho.storage.EventCodec;
import com.feiyu.chronoecho.storage.EventLogReader;
import com.feiyu.chronoecho.storage.EventLogService;
import com.feiyu.chronoecho.storage.SegmentFile;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 归档（阶段 21 引入引用计数）：
 * - 分段文件统一存放在共享 blob 目录 archives/blobs/&lt;dimension&gt;/&lt;seg&gt;.che，
 *   同一维度多个归档引用同一分段时只保存一份；每个 blob 旁的 &lt;seg&gt;.refs 记录引用它的归档
 *   （每行 "region_&lt;id&gt;/&lt;archiveName&gt;"）。
 * - 每个归档目录只保存 manifest.txt（B: 分段引用 / N: 快照副本）与快照副本。
 * - 删除归档时移除引用；引用计数归零才删除 blob。旧格式归档（S: 分段副本）仍可列出/恢复/删除。
 * - restore 时若目标分段已存在则跳过，且恢复复制的文件不会触碰引用计数。
 */
public final class ArchiveManager {
    private ArchiveManager() {
    }

    public static Path root(ServerState state) {
        return state.server().getWorldPath(LevelResource.ROOT).resolve("data").resolve("chronoecho");
    }

    public static int archive(ServerState state, RegionRecord region, String name, long from, long to) throws IOException {
        return archive(root(state), region, name, from, to);
    }

    static int archive(Path root, RegionRecord region, String name, long from, long to) throws IOException {
        String safe = name.replaceAll("[^a-zA-Z0-9_.-]", "_");
        Path dir = root.resolve("archives").resolve("region_" + region.id()).resolve(safe);
        if (Files.exists(dir)) {
            throw new IOException("归档已存在：" + safe);
        }
        Files.createDirectories(dir);
        String ref = "region_" + region.id() + "/" + safe;
        List<String> segments = new ArrayList<>();
        Path blobsDir = blobsDir(root, region);
        Path streamsDir = root.resolve("streams").resolve(EventLogService.dimensionDirName(region.dimension()));
        for (Path segment : EventLogReader.listSegments(streamsDir)) {
            EventCodec.Footer footer;
            try {
                footer = SegmentFile.readFooter(segment);
            } catch (IOException e) {
                footer = null;
            }
            if (footer == null || footer.lastGameTime() < from || footer.firstGameTime() > to) {
                continue;
            }
            String fileName = segment.getFileName().toString();
            Files.createDirectories(blobsDir);
            Path blob = blobsDir.resolve(fileName);
            if (!Files.exists(blob)) {
                Files.copy(segment, blob, StandardCopyOption.REPLACE_EXISTING);
            }
            addRef(blob, ref);
            segments.add(fileName);
        }
        List<String> snapshots = new ArrayList<>();
        Path snapDir = root.resolve("regions").resolve("region_" + region.id()).resolve("snapshots");
        if (Files.isDirectory(snapDir)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(snapDir, "snap_*.chs")) {
                for (Path snapshot : stream) {
                    try {
                        SnapshotStore.Summary summary = SnapshotStore.readSummary(snapshot);
                        if (summary.gameTime() < from || summary.gameTime() > to) {
                            continue;
                        }
                        Path outDir = dir.resolve("snapshots");
                        Files.createDirectories(outDir);
                        Files.copy(snapshot, outDir.resolve(snapshot.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                        snapshots.add(snapshot.getFileName().toString());
                    } catch (IOException ignored) {
                        // 损坏快照不入归档
                    }
                }
            }
        }
        StringBuilder manifest = new StringBuilder();
        manifest.append("region=").append(region.id()).append('\n');
        manifest.append("dimension=").append(region.dimension()).append('\n');
        manifest.append("from=").append(from).append('\n');
        manifest.append("to=").append(to).append('\n');
        for (String segment : segments) {
            manifest.append("B:").append(segment).append('\n');
        }
        for (String snapshot : snapshots) {
            manifest.append("N:").append(snapshot).append('\n');
        }
        Files.writeString(dir.resolve("manifest.txt"), manifest.toString());
        return segments.size();
    }

    public static List<String> list(ServerState state, long regionId) throws IOException {
        return list(root(state), regionId);
    }

    static List<String> list(Path root, long regionId) throws IOException {
        Path dir = root.resolve("archives").resolve("region_" + regionId);
        List<String> names = new ArrayList<>();
        if (Files.isDirectory(dir)) {
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
                for (Path entry : stream) {
                    if (Files.isDirectory(entry)) {
                        names.add(entry.getFileName().toString());
                    }
                }
            }
        }
        names.sort(String::compareTo);
        return names;
    }

    public static int restore(ServerState state, RegionRecord region, String name) throws IOException {
        return restore(root(state), region, name);
    }

    static int restore(Path root, RegionRecord region, String name) throws IOException {
        String safe = name.replaceAll("[^a-zA-Z0-9_.-]", "_");
        Path dir = root.resolve("archives").resolve("region_" + region.id()).resolve(safe);
        Path manifestFile = dir.resolve("manifest.txt");
        if (!Files.isRegularFile(manifestFile)) {
            throw new IOException("归档不存在：" + safe);
        }
        Path streamsDir = root.resolve("streams").resolve(EventLogService.dimensionDirName(region.dimension()));
        Files.createDirectories(streamsDir);
        Path blobsDir = blobsDir(root, region);
        Path snapDir = root.resolve("regions").resolve("region_" + region.id()).resolve("snapshots");
        int restored = 0;
        for (String line : Files.readAllLines(manifestFile)) {
            if (line.startsWith("B:")) {
                String file = line.substring(2);
                Path source = blobsDir.resolve(file);
                Path target = streamsDir.resolve(file);
                if (Files.isRegularFile(source) && !Files.exists(target)) {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                    restored++;
                }
            } else if (line.startsWith("S:")) {
                String file = line.substring(2);
                Path source = dir.resolve(file);
                Path target = streamsDir.resolve(file);
                if (Files.isRegularFile(source) && !Files.exists(target)) {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                    restored++;
                }
            } else if (line.startsWith("N:")) {
                String file = line.substring(2);
                Path source = dir.resolve("snapshots").resolve(file);
                Path target = snapDir.resolve(file);
                if (Files.isRegularFile(source) && !Files.exists(target)) {
                    Files.createDirectories(snapDir);
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                    restored++;
                }
            }
        }
        return restored;
    }

    public static int delete(ServerState state, RegionRecord region, String name) throws IOException {
        return delete(root(state), region, name);
    }

    /**
     * 删除归档：解除对共享 blob 的引用，引用计数归零的分段从 blob 目录删除；
     * 归档目录（manifest、快照副本、旧格式分段副本）整体删除。返回解除引用的分段数。
     */
    static int delete(Path root, RegionRecord region, String name) throws IOException {
        String safe = name.replaceAll("[^a-zA-Z0-9_.-]", "_");
        Path dir = root.resolve("archives").resolve("region_" + region.id()).resolve(safe);
        Path manifestFile = dir.resolve("manifest.txt");
        if (!Files.isRegularFile(manifestFile)) {
            throw new IOException("归档不存在：" + safe);
        }
        String ref = "region_" + region.id() + "/" + safe;
        Path blobsDir = blobsDir(root, region);
        int released = 0;
        for (String line : Files.readAllLines(manifestFile)) {
            if (!line.startsWith("B:")) {
                continue;
            }
            String file = line.substring(2);
            Path blob = blobsDir.resolve(file);
            List<String> refs = readRefs(blob);
            refs.remove(ref);
            if (refs.isEmpty()) {
                Files.deleteIfExists(blob);
                Files.deleteIfExists(refsFile(blob));
            } else {
                writeRefs(blob, refs);
            }
            released++;
        }
        deleteRecursively(dir);
        return released;
    }

    /** 某维度某分段当前被多少个归档引用（测试与排障用）。 */
    public static int refCount(ServerState state, RegionRecord region, String segmentFile) throws IOException {
        return refCount(root(state), region, segmentFile);
    }

    static int refCount(Path root, RegionRecord region, String segmentFile) throws IOException {
        return readRefs(blobsDir(root, region).resolve(segmentFile)).size();
    }

    /** 某维度某分段的引用列表（测试与排障用）。 */
    public static List<String> refs(ServerState state, RegionRecord region, String segmentFile) throws IOException {
        return refs(root(state), region, segmentFile);
    }

    static List<String> refs(Path root, RegionRecord region, String segmentFile) throws IOException {
        return readRefs(blobsDir(root, region).resolve(segmentFile));
    }

    private static Path blobsDir(Path root, RegionRecord region) {
        return root.resolve("archives").resolve("blobs").resolve(EventLogService.dimensionDirName(region.dimension()));
    }

    private static Path refsFile(Path blob) {
        return blob.resolveSibling(blob.getFileName().toString() + ".refs");
    }

    private static void addRef(Path blob, String ref) throws IOException {
        List<String> refs = readRefs(blob);
        if (!refs.contains(ref)) {
            refs.add(ref);
        }
        writeRefs(blob, refs);
    }

    private static List<String> readRefs(Path blob) throws IOException {
        Path file = refsFile(blob);
        if (!Files.isRegularFile(file)) {
            return new ArrayList<>();
        }
        return new ArrayList<>(new LinkedHashSet<>(Files.readAllLines(file, StandardCharsets.UTF_8)));
    }

    private static void writeRefs(Path blob, List<String> refs) throws IOException {
        Files.write(refsFile(blob), refs, StandardCharsets.UTF_8);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }
}
