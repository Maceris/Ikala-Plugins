package com.ikalagaming.factory.lab;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.TreeStringSerialization;
import com.ikalagaming.factory.world.gen.debug.WorldgenDebug;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Saved Lab views: a name, a target, a plane, where the view is centered and its zoom. Kept in a
 * KVT file in the plugin's data folder, so they survive restarts and can be shared.
 */
@Slf4j
public final class Bookmarks {

    /** The key for the list of bookmarks. */
    public static final String BOOKMARKS = "bookmarks";

    /** The key for a bookmark's name. */
    public static final String NAME = "name";

    /** The key for a bookmark's target. */
    public static final String TARGET = "target";

    /** The key for a bookmark's plane. */
    public static final String PLANE = "plane";

    /** The key for a bookmark's center. */
    public static final String CENTER = "center";

    /** The key for a bookmark's scale. */
    public static final String SCALE = "scale";

    /**
     * One saved view.
     *
     * @param name What it is called.
     * @param target What it shows.
     * @param plane The plane.
     * @param center The world position at the middle, as x, y, z.
     * @param scale Blocks per pixel.
     */
    public record Bookmark(
            @NonNull String name,
            @NonNull String target,
            WorldgenDebug.@NonNull Plane plane,
            double @NonNull [] center,
            double scale) {}

    /** Where they are saved. */
    private final Path file;

    /** The bookmarks, in the order added. */
    private final List<Bookmark> entries = new ArrayList<>();

    /** Whether the file couldn't all be read, so that it is kept before saving in its place. */
    private boolean damaged;

    /**
     * Read bookmarks from a file, if it exists.
     *
     * @param file Where they are kept.
     */
    public Bookmarks(@NonNull Path file) {
        this.file = file;
        load();
    }

    /**
     * The bookmarks.
     *
     * @return The bookmarks, in the order added.
     */
    public List<Bookmark> list() {
        return Collections.unmodifiableList(entries);
    }

    /**
     * Add a bookmark and save.
     *
     * @param bookmark The bookmark.
     */
    public void add(@NonNull Bookmark bookmark) {
        entries.add(bookmark);
        save();
    }

    /**
     * Remove a bookmark and save.
     *
     * @param index Which one.
     */
    public void remove(int index) {
        entries.remove(index);
        save();
    }

    /** Read the file, keeping anything readable. */
    private void load() {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            final Optional<Node> root =
                    TreeStringSerialization.fromString(
                            Files.readString(file, StandardCharsets.UTF_8));
            if (root.isEmpty()) {
                damaged = true;
                log.warn("Could not read the Worldgen Lab bookmarks from {}", file);
                return;
            }
            if (!root.get().hasChild(BOOKMARKS)) {
                return;
            }
            for (Node node : root.get().getNodeArray(BOOKMARKS)) {
                entries.add(
                        new Bookmark(
                                node.getString(NAME),
                                node.getString(TARGET),
                                WorldgenDebug.Plane.valueOf(node.getString(PLANE)),
                                node.getDoubleArray(CENTER).stream()
                                        .mapToDouble(Double::doubleValue)
                                        .toArray(),
                                node.getDouble(SCALE)));
            }
        } catch (IOException | RuntimeException e) {
            damaged = true;
            log.warn("Could not read the Worldgen Lab bookmarks from {}", file, e);
        }
    }

    /** Write the file. */
    private void save() {
        Node root = new Node();
        root.addNodeArray(BOOKMARKS);
        List<Node> nodes = root.getNodeArray(BOOKMARKS);
        for (Bookmark bookmark : entries) {
            Node node = new Node();
            node.addString(NAME, bookmark.name());
            node.addString(TARGET, bookmark.target());
            node.addString(PLANE, bookmark.plane().name());
            List<Double> center = new ArrayList<>();
            for (double v : bookmark.center()) {
                center.add(v);
            }
            node.addDoubleArray(CENTER, center);
            node.addDouble(SCALE, bookmark.scale());
            nodes.add(node);
        }
        try {
            if (damaged && Files.exists(file)) {
                // If this fails, nothing is saved over the file
                log.warn(
                        "Kept the Worldgen Lab bookmarks that could not be read as {}",
                        SafeFiles.setAside(file));
            }
            damaged = false;
            SafeFiles.write(file, TreeStringSerialization.toString(root));
        } catch (IOException e) {
            log.warn("Could not save the Worldgen Lab bookmarks to {}", file, e);
        }
    }
}
