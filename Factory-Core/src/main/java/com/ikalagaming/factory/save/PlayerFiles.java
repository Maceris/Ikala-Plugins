package com.ikalagaming.factory.save;

import com.ikalagaming.content.kvt.KvtFiles;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.NodeType;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Players' own files, {@code players/<account-id>.kvt} in a save: where they are, their game mode,
 * how they look, their inventory and their hotbars. See the Save File Format design doc.
 */
@Slf4j
public final class PlayerFiles {

    /** The folder in a save. */
    public static final String FOLDER = "players";

    /** The file extension. */
    public static final String EXTENSION = ".kvt";

    /** The format version written. */
    public static final int FORMAT_VERSION = 1;

    private static final String KEY_VERSION = "version";
    private static final String KEY_ACCOUNT = "account";
    private static final String KEY_WORLD = "world";
    private static final String KEY_X = "x";
    private static final String KEY_Y = "y";
    private static final String KEY_Z = "z";
    private static final String KEY_YAW = "yaw";
    private static final String KEY_PITCH = "pitch";
    private static final String KEY_GAME_MODE = "gameMode";
    private static final String KEY_APPEARANCE = "appearance";
    private static final String KEY_DESIGN = "design";
    private static final String KEY_EQUIPMENT = "equipment";
    private static final String KEY_LOOK = "look";
    private static final String KEY_INVENTORY = "inventory";
    private static final String KEY_ITEMS = "items";
    private static final String KEY_COUNTS = "counts";
    private static final String KEY_HOTBARS = "hotbars";

    /** The inventory format version written, so later stacking modes can migrate it. */
    public static final int INVENTORY_VERSION = 1;

    /**
     * What a player's file holds.
     *
     * @param accountId Their account.
     * @param world The world they are in.
     * @param x Where their feet are.
     * @param y Where their feet are.
     * @param z Where their feet are.
     * @param yaw Which way they face, in degrees.
     * @param pitch How far up or down they look, in degrees.
     * @param gameMode Their game mode's name.
     * @param appearance How they look, or null if their file has none yet.
     * @param inventory Each item they hold and its count, by full name.
     * @param hotbars Each hotbar slot's item, in slot order, blank for an empty slot; empty when
     *     their file has none.
     */
    public record PlayerData(
            @NonNull String accountId,
            @NonNull String world,
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            @NonNull String gameMode,
            Appearance appearance,
            @NonNull Map<String, Long> inventory,
            @NonNull List<String> hotbars) {

        /**
         * What a player's file holds, with an empty inventory and hotbars.
         *
         * @param accountId Their account.
         * @param world The world they are in.
         * @param x Where their feet are.
         * @param y Where their feet are.
         * @param z Where their feet are.
         * @param yaw Which way they face, in degrees.
         * @param pitch How far up or down they look, in degrees.
         * @param gameMode Their game mode's name.
         * @param appearance How they look, or null if their file has none yet.
         */
        public PlayerData(
                @NonNull String accountId,
                @NonNull String world,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                @NonNull String gameMode,
                Appearance appearance) {
            this(accountId, world, x, y, z, yaw, pitch, gameMode, appearance, Map.of(), List.of());
        }
    }

    /** Not made. */
    private PlayerFiles() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Where a player's file is.
     *
     * @param saveFolder The save.
     * @param accountId Their account id.
     * @return The path.
     * @throws IllegalArgumentException If the id isn't safe in a file name.
     */
    public static Path fileFor(@NonNull Path saveFolder, @NonNull String accountId) {
        if (!accountId.matches("[A-Za-z0-9-]+")) {
            throw new IllegalArgumentException("Not an account id: " + accountId);
        }
        return saveFolder.resolve(FOLDER).resolve(accountId + EXTENSION);
    }

    /**
     * Read a player's file.
     *
     * @param saveFolder The save.
     * @param accountId Their account id.
     * @return What it holds, or empty if they have none yet, or it was damaged and is now set aside
     *     so that a new one can be saved.
     * @throws IOException If it couldn't be read or set aside, so writing a new one would lose it.
     */
    public static Optional<PlayerData> read(@NonNull Path saveFolder, @NonNull String accountId)
            throws IOException {
        final Path file = fileFor(saveFolder, accountId);
        try {
            final Optional<Node> node = KvtFiles.read(file);
            if (node.isEmpty()) {
                return Optional.empty();
            }
            final Node n = node.get();
            return Optional.of(
                    new PlayerData(
                            accountId,
                            n.get(KEY_WORLD),
                            ((Number) n.get(KEY_X)).doubleValue(),
                            ((Number) n.get(KEY_Y)).doubleValue(),
                            ((Number) n.get(KEY_Z)).doubleValue(),
                            ((Number) n.get(KEY_YAW)).floatValue(),
                            ((Number) n.get(KEY_PITCH)).floatValue(),
                            n.hasChild(KEY_GAME_MODE) ? n.get(KEY_GAME_MODE) : "",
                            n.hasChild(KEY_APPEARANCE) ? appearance(n.get(KEY_APPEARANCE)) : null,
                            n.hasChild(KEY_INVENTORY) ? inventory(n.get(KEY_INVENTORY)) : Map.of(),
                            n.hasChild(KEY_HOTBARS) ? List.copyOf(n.get(KEY_HOTBARS)) : List.of()));
        } catch (IOException | RuntimeException e) {
            log.error("Could not read {}; it is kept as {}", file, SafeFiles.setAside(file), e);
            return Optional.empty();
        }
    }

    /**
     * Write a player's file.
     *
     * @param saveFolder The save.
     * @param data What to write.
     * @throws IOException If it can't be written.
     */
    public static void write(@NonNull Path saveFolder, @NonNull PlayerData data)
            throws IOException {
        final Path file = fileFor(saveFolder, data.accountId());
        Files.createDirectories(file.getParent());
        final Node node = new Node();
        node.add(KEY_VERSION, FORMAT_VERSION);
        node.add(KEY_ACCOUNT, data.accountId());
        node.add(KEY_WORLD, data.world());
        node.add(KEY_X, data.x());
        node.add(KEY_Y, data.y());
        node.add(KEY_Z, data.z());
        node.add(KEY_YAW, data.yaw());
        node.add(KEY_PITCH, data.pitch());
        node.add(KEY_GAME_MODE, data.gameMode());
        if (data.appearance() != null) {
            node.add(KEY_APPEARANCE, appearanceNode(data.appearance()));
        }
        node.add(KEY_INVENTORY, inventoryNode(data.inventory()));
        if (!data.hotbars().isEmpty()) {
            node.add(KEY_HOTBARS, NodeType.STRING_ARRAY, List.copyOf(data.hotbars()));
        }
        KvtFiles.write(node, file);
    }

    /**
     * Read an appearance.
     *
     * @param node Its design, equipment and the player's own design.
     * @return The appearance.
     */
    private static Appearance appearance(Node node) {
        final Map<String, String> equipment = new TreeMap<>();
        if (node.hasChild(KEY_EQUIPMENT)) {
            final Node slots = node.get(KEY_EQUIPMENT);
            for (String slot : slots.getKeys()) {
                equipment.put(slot, slots.get(slot));
            }
        }
        final String look = node.hasChild(KEY_LOOK) ? node.get(KEY_LOOK) : "";
        return new Appearance(node.get(KEY_DESIGN), equipment, look);
    }

    /**
     * Read an inventory: its items and their counts, in the same order.
     *
     * @param node The inventory.
     * @return Each item's count, sorted by name.
     * @throws IllegalArgumentException If the lists differ in length or a count is negative.
     */
    private static Map<String, Long> inventory(Node node) {
        final List<String> items = node.get(KEY_ITEMS);
        final List<Long> counts = node.get(KEY_COUNTS);
        if (items == null || counts == null || items.size() != counts.size()) {
            throw new IllegalArgumentException("The inventory's items and counts don't match");
        }
        final Map<String, Long> inventory = new TreeMap<>();
        for (int i = 0; i < items.size(); ++i) {
            final long count = counts.get(i);
            if (count < 0) {
                throw new IllegalArgumentException("A negative count for " + items.get(i));
            }
            if (count > 0) {
                inventory.merge(items.get(i), count, Long::sum);
            }
        }
        return inventory;
    }

    /**
     * Write an inventory: its format version, then its items and their counts in two lists.
     *
     * @param inventory Each item's count.
     * @return The node.
     */
    private static Node inventoryNode(Map<String, Long> inventory) {
        final Map<String, Long> sorted = new TreeMap<>(inventory);
        final Node node = new Node();
        node.add(KEY_VERSION, INVENTORY_VERSION);
        node.add(KEY_ITEMS, NodeType.STRING_ARRAY, List.copyOf(sorted.keySet()));
        node.add(KEY_COUNTS, NodeType.LONG_ARRAY, List.copyOf(sorted.values()));
        return node;
    }

    /**
     * Write an appearance.
     *
     * @param appearance The appearance.
     * @return Its design and each slot's item.
     */
    private static Node appearanceNode(Appearance appearance) {
        final Node node = new Node();
        node.add(KEY_DESIGN, appearance.design());
        final Node slots = new Node();
        appearance.equipment().forEach(slots::add);
        node.add(KEY_EQUIPMENT, slots);
        if (!appearance.look().isEmpty()) {
            node.add(KEY_LOOK, appearance.look());
        }
        return node;
    }
}
