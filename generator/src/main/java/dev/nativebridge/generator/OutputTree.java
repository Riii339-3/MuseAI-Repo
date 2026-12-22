package dev.nativebridge.generator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Output directory that is synchronised instead of rewritten: unchanged files keep their time
 * stamp, so C++ builds and IDE indexes stay incremental, and stale files are deleted.
 */
final class OutputTree {
    private final Path root;
    private final Set<Path> written = new HashSet<>();
    private final Set<Path> createdDirectories = new HashSet<>();
    private int changed;

    OutputTree(Path root) {
        this.root = root;
    }

    void write(String relative, String text) {
        write(relative, text.getBytes(StandardCharsets.UTF_8));
    }

    void write(String relative, byte[] content) {
        Path file = root.resolve(relative);
        if (!written.add(file)) {
            throw new IllegalStateException("generated twice: " + relative);
        }
        try {
            if (Files.isRegularFile(file) && Files.size(file) == content.length && Arrays.equals(Files.readAllBytes(file), content)) {
                return;
            }
            if (createdDirectories.add(file.getParent())) {
                Files.createDirectories(file.getParent());
            }
            Files.write(file, content);
            changed++;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Deletes everything that was not written in this run, then empty directories. */
    void deleteStale() throws IOException {
        List<Path> all;
        try (Stream<Path> files = Files.walk(root)) {
            all = files.sorted(java.util.Comparator.reverseOrder()).collect(Collectors.toList());
        }
        for (Path path : all) {
            if (Files.isDirectory(path)) {
                try (Stream<Path> children = Files.list(path)) {
                    if (!path.equals(root) && children.findAny().isEmpty()) {
                        Files.delete(path);
                    }
                }
            } else if (!written.contains(path)) {
                Files.delete(path);
                changed++;
            }
        }
    }

    int fileCount() {
        return written.size();
    }

    int changedCount() {
        return changed;
    }
}
