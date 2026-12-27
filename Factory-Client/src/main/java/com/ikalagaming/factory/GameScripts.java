package com.ikalagaming.factory;

import com.ikalagaming.factory.client.ClientCreatures;
import com.ikalagaming.factory.client.ClientInventory;
import com.ikalagaming.factory.client.ClientSession;
import com.ikalagaming.factory.gui.InventoryScreen;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.render.BlockEffects;
import com.ikalagaming.factory.render.CreatureRenderer;
import com.ikalagaming.factory.save.NewGame;
import com.ikalagaming.factory.save.SaveSummary;
import com.ikalagaming.factory.save.Saves;
import com.ikalagaming.factory.saves.SaveUtil;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.StateList;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.Settlements;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenData;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.ui.script.StartupScripts;
import com.ikalagaming.graphics.vulkan.ClusterMath;
import com.ikalagaming.graphics.vulkan.FrameTimings;
import com.ikalagaming.graphics.vulkan.stages.LightCull;
import com.ikalagaming.plugins.PluginInfo;
import com.ikalagaming.plugins.PluginManager;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Vector2f;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the game's scripts can call, through the global {@code game}, like {@code game.command("/bot
 * add Alpha")}. Static methods only, so the global is the class and scripts hold no game objects.
 * For checks run at startup with {@code -Dikala.test.script}.
 *
 * <p>Scripts run on their own thread. What reads or changes the game is done on the main thread,
 * and the waits here sleep the script's thread while the game goes on.
 *
 * @author Ches Burks
 */
@Slf4j
public final class GameScripts {
    /** The name scripts use. */
    public static final String GLOBAL = "game";

    /** How long a read of the game waits for the main thread. */
    private static final long READ_SECONDS = 5;

    /** How often waits look again. */
    private static final long POLL_MILLIS = 50;

    /** Milliseconds in a second. */
    private static final long MILLIS_PER_SECOND = 1000;

    /** Splits a character fingerprint into its sections. */
    private static final String FINGERPRINT_SEPARATOR = " \\| ";

    /** Chat lines heard since the last command, as plain text. */
    private static final List<String> HEARD = new CopyOnWriteArrayList<>();

    /** A signed whole number in a chat line. */
    private static final Pattern NUMBER = Pattern.compile("-?\\d+");

    /** Not made. */
    private GameScripts() {}

    /**
     * Note a line of chat the player was shown.
     *
     * @param line The line, as plain text.
     */
    static void heard(@NonNull String line) {
        HEARD.add(line);
    }

    /**
     * Write a line to the log, for checks to report what they found.
     *
     * @param message The line, in plain ASCII.
     */
    public static void log(String message) {
        log.info("Script: {}", message);
    }

    /**
     * Write how long each part of a frame takes to the log, averaged over the last couple of
     * seconds, as Graphics Debug shows them, for checks that measure.
     *
     * @param label What the line is about, in plain ASCII.
     */
    public static void logTimings(String label) {
        final List<FrameTimings.Timing> timings =
                GraphicsManager.forPlugin(FactoryClientPlugin.PLUGIN_NAME).frameTimings();
        final StringBuilder line = new StringBuilder();
        for (FrameTimings.Timing timing : timings) {
            line.append(
                    String.format(
                            "%n    %-28s %8.3f ms avg %8.3f ms p95 %8.3f ms max",
                            timing.name(), timing.average(), timing.p95(), timing.max()));
        }
        final var renderer = GraphicsManager.getRenderInstance();
        if (renderer != null && renderer.getState().lightStats != null) {
            final LightCull.Stats stats = renderer.getState().lightStats;
            line.append(
                    String.format(
                            "%n    Lights %,d, busiest cluster %,d, %.1f listed a cluster,"
                                    + " %,d clusters full",
                            GraphicsManager.getScene().getLightRegistry().getLightCount(),
                            stats.busiest(),
                            stats.listed() / (double) ClusterMath.COUNT,
                            stats.overflowing()));
        }
        log.info("Script: timings {}:{}", label, timings.isEmpty() ? " none" : line);
    }

    /**
     * Report a check. A failed check makes the run exit with 1 when it ends with its script.
     *
     * @param passed Whether it passed.
     * @param what What was checked, in plain ASCII.
     * @return Whether it passed.
     */
    public static boolean check(boolean passed, String what) {
        if (passed) {
            log.info("Check passed: {}", what);
        } else {
            log.warn("Check failed: {}", what);
            StartupScripts.failed(FactoryClientPlugin.PLUGIN_NAME);
        }
        return passed;
    }

    /**
     * Wait on the script's thread while the game goes on.
     *
     * @param milliseconds How long.
     */
    public static void sleep(long milliseconds) {
        try {
            Thread.sleep(milliseconds);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Make a new single player world and start playing it, as the New Game screen does, with the
     * first world type the content has.
     *
     * @param name The save's name.
     * @param seed The seed, as the New Game screen takes it; blank for a random one.
     * @return Whether it was made; why not is logged.
     */
    public static boolean newWorld(String name, String seed) {
        return newWorld(name, seed, Settlements.NORMAL.getId());
    }

    /**
     * Make a new single player world with a level of settlement and start playing it.
     *
     * @param name The save's name.
     * @param seed The seed, as the New Game screen takes it; blank for a random one.
     * @param settlements How settled it is: none, sparse, normal or dense.
     * @return Whether it was made; why not is logged.
     */
    public static boolean newWorld(String name, String seed, String settlements) {
        final List<String> types =
                WorldgenData.load(FactoryPlugin.contentFolders()).all(Kind.WORLD_TYPE).stream()
                        .map(WorldgenData.DataFile::id)
                        .toList();
        if (types.isEmpty()) {
            log.warn("Script: there are no world types");
            return false;
        }
        final String version =
                PluginManager.getInstance()
                        .getInfo(FactoryPlugin.PLUGIN_NAME)
                        .map(PluginInfo::getVersion)
                        .orElse("0.0.0");
        final SaveSummary save;
        try {
            save =
                    Saves.create(
                            SaveUtil.savesFolder(),
                            new NewGame(
                                    name,
                                    types.getFirst(),
                                    seed,
                                    Settlements.named(settlements, Settlements.NORMAL)),
                            version,
                            new SecureRandom(),
                            Clock.systemUTC());
        } catch (IOException | RuntimeException e) {
            log.warn("Script: couldn't make the save {}", name, e);
            return false;
        }
        GraphicsManager.runOnMainThread(
                () -> {
                    SinglePlayerGame.hideMenus();
                    SinglePlayerGame.start(save);
                });
        return true;
    }

    /**
     * Leave the world for the main menu, saving it, as Exit to Main Menu does.
     *
     * @param seconds The most to wait for the player to have left.
     * @return Whether they left in time. The world finishes saving in the background, and opening a
     *     save waits for that.
     */
    public static boolean leaveWorld(int seconds) {
        GraphicsManager.runOnMainThread(SinglePlayerGame::exitToMainMenu);
        return waitFor(() -> !joined(), seconds);
    }

    /**
     * Play a save made before, as picking it on the Load Game screen does.
     *
     * @param name The save's name.
     * @return Whether a save of that name was found; whether it opened is logged.
     */
    public static boolean openWorld(String name) {
        final SaveSummary save =
                Saves.list(SaveUtil.savesFolder()).stream()
                        .filter(summary -> summary.name().equals(name))
                        .findFirst()
                        .orElse(null);
        if (save == null) {
            log.warn("Script: there is no save named {}", name);
            return false;
        }
        GraphicsManager.runOnMainThread(
                () -> {
                    SinglePlayerGame.hideMenus();
                    SinglePlayerGame.start(save);
                });
        return true;
    }

    /**
     * Point the player's view, as moving the mouse would.
     *
     * @param yawDegrees Which way they face, in degrees: 0 looks along -z, 90 along +x.
     * @param pitchDegrees How far they look up, in degrees: positive up, negative down.
     */
    public static void look(double yawDegrees, double pitchDegrees) {
        GraphicsManager.runOnMainThread(
                () ->
                        GraphicsManager.getScene()
                                .getCamera()
                                .setRotation(
                                        // The camera's pitch turns down for positive angles
                                        (float) Math.toRadians(-pitchDegrees),
                                        (float) Math.toRadians(yawDegrees)));
    }

    /**
     * Whether the player has joined a game.
     *
     * @return True once joined.
     */
    public static boolean joined() {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    return session != null && session.isJoined();
                },
                false);
    }

    /**
     * Wait until the player has joined a game.
     *
     * @param seconds The most to wait.
     * @return Whether they joined in time.
     */
    public static boolean waitForJoin(int seconds) {
        return waitFor(GameScripts::joined, seconds);
    }

    /**
     * Say something in chat, or run a command if it starts with {@code /}, as the player. Forgets
     * the chat heard before, so {@link #waitForChat} looks at what follows it.
     *
     * @param text The line.
     */
    public static void command(String text) {
        HEARD.clear();
        GraphicsManager.runOnMainThread(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    if (session != null) {
                        session.sendChat(text);
                    }
                });
    }

    /**
     * Wait for a chat line since the last command.
     *
     * @param text The line, whole, as plain text.
     * @param seconds The most to wait.
     * @return Whether it came in time.
     */
    public static boolean waitForChat(String text, int seconds) {
        return waitFor(() -> HEARD.contains(text), seconds);
    }

    /**
     * Wait for a chat line since the last command that starts a certain way.
     *
     * @param start How it starts.
     * @param seconds The most to wait.
     * @return Whether it came in time.
     */
    public static boolean waitForChatStart(String start, int seconds) {
        return waitFor(() -> HEARD.stream().anyMatch(line -> line.startsWith(start)), seconds);
    }

    /**
     * The first chat line since the last command that starts a certain way.
     *
     * @param start How it starts.
     * @return The line, or empty if none has.
     */
    public static String heardLine(String start) {
        return HEARD.stream().filter(line -> line.startsWith(start)).findFirst().orElse("");
    }

    /**
     * A whole number in the first chat line since the last command that starts a certain way, such
     * as a place {@code /locate} found.
     *
     * @param start How the line starts.
     * @param index Which number in the line, from 0, counting signed whole numbers only.
     * @return The number, or 0 if there is no such line or number.
     */
    public static long heardNumber(String start, int index) {
        final Matcher numbers = NUMBER.matcher(heardLine(start));
        for (int i = 0; numbers.find(); ++i) {
            if (i == index) {
                return Long.parseLong(numbers.group());
            }
        }
        return 0;
    }

    /**
     * How much snow lies in a position, as the client has it.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The level in 1/16 m steps; 0 for none, if its chunk isn't here or outside a game.
     */
    public static int snowAt(int x, int y, int z) {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    return session == null ? 0 : session.getWorld().snow(x, y, z);
                },
                0);
    }

    /**
     * The biome at a position, as the client has it.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return The biome's ID; empty if its chunk isn't here or outside a game.
     */
    public static String biomeAt(int x, int y, int z) {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    final String biome = session == null ? null : session.getWorld().biome(x, y, z);
                    return biome == null ? "" : biome;
                },
                "");
    }

    /**
     * How many feet have been pressed into snow since the world was joined.
     *
     * @return The count, at most the largest int; 0 outside a game.
     */
    public static int footprints() {
        return read(
                () -> (int) Math.min(Integer.MAX_VALUE, SinglePlayerGame.footprintsPressed()), 0);
    }

    /**
     * How hard rain or snow falls now, as the client works it out.
     *
     * @return 0 to 1; 0 outside a game.
     */
    public static double precipitation() {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    return session == null || !session.getClock().isKnown()
                            ? 0.0
                            : (double)
                                    session.getWeather()
                                            .at(session.getClock().now())
                                            .precipitation();
                },
                0.0);
    }

    /**
     * How many other players the client has near.
     *
     * @return The count.
     */
    public static int others() {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    return session == null ? 0 : session.getOthers().count();
                },
                0);
    }

    /**
     * Wait until the client has a number of other players near.
     *
     * @param count How many.
     * @param seconds The most to wait.
     * @return Whether it did in time.
     */
    public static boolean waitForOthers(int count, int seconds) {
        return waitFor(() -> others() == count, seconds);
    }

    /**
     * How many other players are drawn as characters.
     *
     * @return The count.
     */
    public static int shown() {
        return read(SinglePlayerGame::shownCharacters, 0);
    }

    /**
     * Whether the player's own character is drawn.
     *
     * @return True once it is.
     */
    public static boolean selfShown() {
        return read(SinglePlayerGame::ownCharacterShown, false);
    }

    /**
     * Wait until the player's own character is drawn.
     *
     * @param seconds The most to wait.
     * @return Whether it was in time.
     */
    public static boolean waitForSelfShown(int seconds) {
        return waitFor(GameScripts::selfShown, seconds);
    }

    /**
     * Wait until a number of other players are drawn as characters.
     *
     * @param count How many.
     * @param seconds The most to wait.
     * @return Whether they were in time.
     */
    public static boolean waitForShown(int count, int seconds) {
        return waitFor(() -> shown() == count, seconds);
    }

    /**
     * The player's x, in meters.
     *
     * @return It, or NaN outside a game.
     */
    public static double playerX() {
        return meters(read(GameScripts::own, null), true);
    }

    /**
     * The height of the player's feet, in meters.
     *
     * @return It, or NaN outside a game.
     */
    public static double playerY() {
        final Movement movement = read(GameScripts::own, null);
        return movement == null ? Double.NaN : (double) movement.y() / Fixed.ONE;
    }

    /**
     * The player's z, in meters.
     *
     * @return It, or NaN outside a game.
     */
    public static double playerZ() {
        return meters(read(GameScripts::own, null), false);
    }

    /**
     * What another player's character draws, to compare with the character editor's build of the
     * same design (see {@code characters.saveFingerprint} in the editor's scripts).
     *
     * @param index Which, in the order they joined.
     * @return The description, or an empty string if they aren't drawn.
     */
    public static String otherFingerprint(int index) {
        return read(() -> SinglePlayerGame.characterFingerprint(index), "");
    }

    /**
     * Whether another player's character draws what a file says the editor drew, logging the
     * sections that differ.
     *
     * @param index Which other player, in the order they joined.
     * @param file The file the editor wrote.
     * @return True if they match.
     */
    public static boolean fingerprintMatches(int index, String file) {
        final String expected;
        try {
            expected = Files.readString(Path.of(file)).strip();
        } catch (IOException e) {
            log.warn("Script: couldn't read {}", file, e);
            return false;
        }
        final String actual = otherFingerprint(index);
        if (expected.equals(actual)) {
            return true;
        }
        final String[] want = expected.split(FINGERPRINT_SEPARATOR);
        final String[] got = actual.split(FINGERPRINT_SEPARATOR);
        for (int i = 0; i < Math.max(want.length, got.length); ++i) {
            final String a = i < want.length ? want[i] : "";
            final String b = i < got.length ? got[i] : "";
            if (!a.equals(b)) {
                log.warn("Script: the editor drew   {}", a);
                log.warn("Script: the game drew     {}", b);
            }
        }
        return false;
    }

    /**
     * Where another player is drawn, along x, in meters.
     *
     * @param index Which, in the order they joined.
     * @return It, or NaN if there's no such player.
     */
    public static double otherX(int index) {
        return meters(read(() -> other(index), null), true);
    }

    /**
     * Where another player is drawn, along z, in meters.
     *
     * @param index Which, in the order they joined.
     * @return It, or NaN if there's no such player.
     */
    public static double otherZ(int index) {
        return meters(read(() -> other(index), null), false);
    }

    /**
     * Where another player's feet are drawn, in meters.
     *
     * @param index Which, in the order they joined.
     * @return It, or NaN if there's no such player.
     */
    public static double otherY(int index) {
        final Movement movement = read(() -> other(index), null);
        return movement == null ? Double.NaN : (double) movement.y() / Fixed.ONE;
    }

    /**
     * How far another player is drawn from the player, along the ground, in meters.
     *
     * @param index Which, in the order they joined.
     * @return The distance, or NaN if there's no such player.
     */
    public static double otherDistance(int index) {
        final double dx = otherX(index) - playerX();
        final double dz = otherZ(index) - playerZ();
        return Math.hypot(dx, dz);
    }

    /**
     * How many of an item the player holds, as the client last heard.
     *
     * @param item The item's full name.
     * @return The count, or -1 outside a game.
     */
    public static long itemCount(String item) {
        return read(
                () -> {
                    final ClientInventory inventory = inventory();
                    return inventory == null ? -1L : inventory.count(item);
                },
                -1L);
    }

    /**
     * Wait until the player holds a number of an item.
     *
     * @param item The item's full name.
     * @param count How many.
     * @param seconds The most to wait.
     * @return Whether they did in time.
     */
    public static boolean waitForItemCount(String item, long count, int seconds) {
        return waitFor(() -> itemCount(item) == count, seconds);
    }

    /**
     * The item a hotbar slot points at, as the client holds it.
     *
     * @param slot The slot, numbered across every hotbar from 0.
     * @return The item's full name, or empty for none or outside a game.
     */
    public static String hotbarItem(int slot) {
        return read(
                () -> {
                    final ClientInventory inventory = inventory();
                    return inventory == null || !Hotbars.isSlot(slot)
                            ? Hotbars.EMPTY
                            : inventory.hotbarItem(slot);
                },
                Hotbars.EMPTY);
    }

    /**
     * Point a hotbar slot at an item, as pressing its number key over the item in the inventory
     * screen does.
     *
     * @param slot The slot, numbered across every hotbar from 0.
     * @param item The item's full name.
     */
    public static void pointSlot(int slot, String item) {
        GraphicsManager.runOnMainThread(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    if (session != null && Hotbars.isSlot(slot)) {
                        session.sendHotbarSlot(slot, item);
                    }
                });
    }

    /**
     * The item the selected slot of the shown hotbar points at.
     *
     * @return The item's full name, or empty for none or outside a game.
     */
    public static String selectedItem() {
        return read(
                () -> {
                    final ClientInventory inventory = inventory();
                    return inventory == null ? Hotbars.EMPTY : inventory.selectedItem();
                },
                Hotbars.EMPTY);
    }

    /**
     * Which hotbar is shown, from 0.
     *
     * @return The hotbar, or -1 outside a game.
     */
    public static int shownBar() {
        return read(
                () -> {
                    final ClientInventory inventory = inventory();
                    return inventory == null ? -1 : inventory.getShownBar();
                },
                -1);
    }

    /**
     * Whether the inventory screen is open.
     *
     * @return True if it is.
     */
    public static boolean inventoryOpen() {
        return read(
                () -> {
                    final InventoryScreen screen = SinglePlayerGame.inventoryScreen();
                    return screen != null && screen.isOpen();
                },
                false);
    }

    /**
     * Find where an item's slot is drawn on the open inventory screen, for {@link #slotX} and
     * {@link #slotY}. The slot must be in view, so search for it first.
     *
     * @param creative Whether to look in the creative menu rather than the inventory.
     * @param item The item's full name.
     * @param seconds The most to wait for it to be drawn.
     * @return Whether it was found.
     */
    public static boolean findSlot(boolean creative, String item, int seconds) {
        final boolean probing =
                read(
                        () -> {
                            final InventoryScreen screen = SinglePlayerGame.inventoryScreen();
                            if (screen == null) {
                                return false;
                            }
                            screen.probe(creative, item);
                            return true;
                        },
                        false);
        return probing && waitFor(() -> !Double.isNaN(slotX()), seconds);
    }

    /**
     * The x of the center of the slot {@link #findSlot} found, in window points.
     *
     * @return It, or NaN if none was found.
     */
    public static double slotX() {
        return probed().x;
    }

    /**
     * The y of the center of the slot {@link #findSlot} found, in window points.
     *
     * @return It, or NaN if none was found.
     */
    public static double slotY() {
        return probed().y;
    }

    /**
     * Where the probed slot was drawn.
     *
     * @return It, NaN if not found.
     */
    private static Vector2f probed() {
        return read(
                () -> {
                    final InventoryScreen screen = SinglePlayerGame.inventoryScreen();
                    return screen == null ? new Vector2f(Float.NaN) : screen.probed();
                },
                new Vector2f(Float.NaN));
    }

    /**
     * The items the inventory screen's grid shows, in order.
     *
     * @return Their keys joined by commas, or empty.
     */
    public static String inventoryShown() {
        return read(
                () -> {
                    final InventoryScreen screen = SinglePlayerGame.inventoryScreen();
                    return screen == null ? "" : String.join(",", screen.shownInventory());
                },
                "");
    }

    /**
     * The headers the inventory screen's grid shows, in order.
     *
     * @return The headers joined by commas, or empty.
     */
    public static String inventoryHeaders() {
        return read(
                () -> {
                    final InventoryScreen screen = SinglePlayerGame.inventoryScreen();
                    return screen == null ? "" : String.join(",", screen.shownHeaders());
                },
                "");
    }

    /**
     * The items on the inventory screen's cursor.
     *
     * @return Like {@code lotomation:stone x5}, or empty.
     */
    public static String held() {
        return read(
                () -> {
                    final InventoryScreen screen = SinglePlayerGame.inventoryScreen();
                    return screen == null ? "" : screen.heldText();
                },
                "");
    }

    /**
     * The items picked up lately, newest first.
     *
     * @return Their keys joined by commas, or empty.
     */
    public static String recentItems() {
        return read(
                () -> {
                    final ClientInventory inventory = inventory();
                    return inventory == null ? "" : String.join(",", inventory.recent());
                },
                "");
    }

    /**
     * A block as the client has it, placed blocks it predicted included.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The block's full name, or empty if its chunk isn't here or outside a game.
     */
    public static String blockAt(int x, int y, int z) {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    final String name =
                            session == null ? null : session.getWorld().blockName(x, y, z);
                    return name == null ? "" : name;
                },
                "");
    }

    /**
     * A block's state values as the client has it, as {@code /setblock} takes them.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The values, like {@code facing=east,half=bottom}, in key order; empty for a block
     *     without states, or if its chunk isn't here or outside a game.
     */
    public static String blockState(int x, int y, int z) {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    final Block block = session == null ? null : session.getWorld().block(x, y, z);
                    if (block == null) {
                        return "";
                    }
                    final StringBuilder text = new StringBuilder();
                    StateList.valuesIn(block.getData())
                            .forEach(
                                    (key, value) -> {
                                        if (!text.isEmpty()) {
                                            text.append(',');
                                        }
                                        text.append(key).append('=').append(value);
                                    });
                    return text.toString();
                },
                "");
    }

    /**
     * Wait until a block is one named.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param block The block's full name.
     * @param seconds The most to wait.
     * @return Whether it was in time.
     */
    public static boolean waitForBlock(int x, int y, int z, String block, int seconds) {
        return waitFor(() -> block.equals(blockAt(x, y, z)), seconds);
    }

    /**
     * Wait for the chunks around a place, so blocks there can be changed. Chunks near the player
     * may still be loading well after joining, above all in a settled world.
     *
     * @param x The place's x.
     * @param y The place's y.
     * @param z The place's z.
     * @param radius How far from it to look, in blocks, each way.
     * @param seconds The most to wait.
     * @return Whether they all came in time.
     */
    public static boolean waitForChunks(int x, int y, int z, int radius, int seconds) {
        return waitFor(
                () -> {
                    final int size = World.CHUNK_SIZE;
                    for (int cx = Math.floorDiv(x - radius, size);
                            cx <= Math.floorDiv(x + radius, size);
                            ++cx) {
                        for (int cy = Math.floorDiv(y - radius, size);
                                cy <= Math.floorDiv(y + radius, size);
                                ++cy) {
                            for (int cz = Math.floorDiv(z - radius, size);
                                    cz <= Math.floorDiv(z + radius, size);
                                    ++cz) {
                                if (blockAt(cx * size, cy * size, cz * size).isEmpty()) {
                                    return false;
                                }
                            }
                        }
                    }
                    return true;
                },
                seconds);
    }

    /**
     * The block the player aims at, the one placing builds against.
     *
     * @return Its x, y and z and the face aimed at (0 to 5: west, east, down, up, north, south),
     *     separated by spaces, or empty if none is in reach or outside a game.
     */
    public static String aimed() {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    final Aim.Hit hit = session == null ? null : session.aimed();
                    return hit == null
                            ? ""
                            : hit.x() + " " + hit.y() + " " + hit.z() + " " + hit.face();
                },
                "");
    }

    /**
     * How many blocks the client changed ahead of the server and is waiting to hear about.
     *
     * @return The count, or -1 outside a game.
     */
    public static int waitingBlocks() {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    return session == null ? -1 : session.waitingBlockChanges();
                },
                -1);
    }

    /**
     * How many item entities the client knows of, counting those flying to whoever picked them up.
     *
     * @return The count, or -1 outside a game.
     */
    public static int itemEntities() {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    return session == null ? -1 : session.getItems().size();
                },
                -1);
    }

    /**
     * How many point lights blocks like fire show near the camera.
     *
     * @return The count, or -1 outside a game.
     */
    public static int blockLights() {
        return read(
                () -> {
                    final BlockEffects effects = SinglePlayerGame.getBlockEffects();
                    return effects == null ? -1 : effects.lightCount();
                },
                -1);
    }

    /**
     * How many particle emitters blocks like fire show near the camera.
     *
     * @return The count, or -1 outside a game.
     */
    public static int blockEmitters() {
        return read(
                () -> {
                    final BlockEffects effects = SinglePlayerGame.getBlockEffects();
                    return effects == null ? -1 : effects.emitterCount();
                },
                -1);
    }

    /**
     * How many creatures the client knows of.
     *
     * @return The count, or -1 outside a game.
     */
    public static int creatures() {
        return read(
                () -> {
                    final ClientSession session = SinglePlayerGame.getSession();
                    return session == null ? -1 : session.getCreatures().size();
                },
                -1);
    }

    /**
     * A creature the client knows of, as the server last placed it.
     *
     * @param index Which, in the order they were added.
     * @return It, or null if there is no such creature or no game.
     */
    private static ClientCreatures.Drawn creature(int index) {
        final ClientSession session = SinglePlayerGame.getSession();
        if (session == null) {
            return null;
        }
        final List<ClientCreatures.Drawn> known = session.getCreatures().newest();
        return index >= 0 && index < known.size() ? known.get(index) : null;
    }

    /**
     * A creature's number, which {@code /creature} commands take.
     *
     * @param index Which, in the order they were added.
     * @return The number, or -1 if there is no such creature. Scripts have no longs, and entity
     *     numbers fit in an int.
     */
    public static int creatureId(int index) {
        return read(
                () -> {
                    final ClientCreatures.Drawn found = creature(index);
                    return found == null ? -1 : (int) found.id();
                },
                -1);
    }

    /**
     * Where a creature's feet are along x, as the server last placed it.
     *
     * @param index Which, in the order they were added.
     * @return The x, or NaN if there is no such creature.
     */
    public static double creatureX(int index) {
        return read(
                () -> {
                    final ClientCreatures.Drawn found = creature(index);
                    return found == null ? Double.NaN : found.x();
                },
                Double.NaN);
    }

    /**
     * How high a creature's feet are, as the server last placed it.
     *
     * @param index Which, in the order they were added.
     * @return The y, or NaN if there is no such creature.
     */
    public static double creatureY(int index) {
        return read(
                () -> {
                    final ClientCreatures.Drawn found = creature(index);
                    return found == null ? Double.NaN : found.y();
                },
                Double.NaN);
    }

    /**
     * Where a creature's feet are along z, as the server last placed it.
     *
     * @param index Which, in the order they were added.
     * @return The z, or NaN if there is no such creature.
     */
    public static double creatureZ(int index) {
        return read(
                () -> {
                    final ClientCreatures.Drawn found = creature(index);
                    return found == null ? Double.NaN : found.z();
                },
                Double.NaN);
    }

    /**
     * How many creatures are drawn, with a box in the scene.
     *
     * @return The count, or -1 outside a game.
     */
    public static int creatureBoxes() {
        return read(
                () -> {
                    final CreatureRenderer renderer = SinglePlayerGame.getCreatureRenderer();
                    return renderer == null ? -1 : renderer.shownCount();
                },
                -1);
    }

    /**
     * Wait until at least some creatures are drawn.
     *
     * @param atLeast How many.
     * @param seconds The most seconds to wait.
     * @return True if they were in time.
     */
    public static boolean waitForCreatureBoxes(int atLeast, int seconds) {
        return waitFor(() -> creatureBoxes() >= atLeast, seconds);
    }

    /**
     * Show creatures' kind names above them or not, as the F3 entity boxes do.
     *
     * @param show True to show them.
     */
    public static void creatureLabels(boolean show) {
        CreatureRenderer.setLabels(show);
    }

    /**
     * Wait until the client knows of at least some item entities.
     *
     * @param atLeast How many.
     * @param seconds The most seconds to wait.
     * @return True if it did in time.
     */
    public static boolean waitForItemEntities(int atLeast, int seconds) {
        return waitFor(() -> itemEntities() >= atLeast, seconds);
    }

    /**
     * The player's inventory. Main thread only.
     *
     * @return It, or null outside a game.
     */
    private static ClientInventory inventory() {
        final ClientSession session = SinglePlayerGame.getSession();
        return session == null ? null : session.getInventory();
    }

    /**
     * The player's predicted movement. Main thread only.
     *
     * @return It, or null outside a game.
     */
    private static Movement own() {
        final ClientSession session = SinglePlayerGame.getSession();
        if (session == null || session.getPrediction() == null) {
            return null;
        }
        return session.getPrediction().movement(session.getPrediction().getFrame());
    }

    /**
     * Another player's drawn movement. Main thread only.
     *
     * @param index Which, in the order they joined.
     * @return It, or null if there's no such player.
     */
    private static Movement other(int index) {
        final ClientSession session = SinglePlayerGame.getSession();
        if (session == null) {
            return null;
        }
        final List<Movement> drawn = session.getOthers().drawn();
        return index >= 0 && index < drawn.size() ? drawn.get(index) : null;
    }

    /**
     * A movement's x or z in meters.
     *
     * @param movement The movement, or null.
     * @param x Whether to take x rather than z.
     * @return The coordinate, or NaN without a movement.
     */
    private static double meters(Movement movement, boolean x) {
        if (movement == null) {
            return Double.NaN;
        }
        return (double) (x ? movement.x() : movement.z()) / Fixed.ONE;
    }

    /**
     * Wait until something is true.
     *
     * @param condition What to wait for.
     * @param seconds The most to wait.
     * @return Whether it came true in time.
     */
    private static boolean waitFor(@NonNull BooleanSupplier condition, int seconds) {
        final long end = System.currentTimeMillis() + seconds * MILLIS_PER_SECOND;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() >= end || Thread.currentThread().isInterrupted()) {
                return false;
            }
            sleep(POLL_MILLIS);
        }
        return true;
    }

    /**
     * Read something on the main thread.
     *
     * @param <T> What is read.
     * @param reader Reads it.
     * @param otherwise What to return if it can't be read in time.
     * @return What was read.
     */
    private static <T> T read(@NonNull Supplier<T> reader, T otherwise) {
        final CompletableFuture<T> result = new CompletableFuture<>();
        GraphicsManager.runOnMainThread(
                () -> {
                    try {
                        result.complete(reader.get());
                    } catch (RuntimeException e) {
                        result.completeExceptionally(e);
                    }
                });
        try {
            return result.get(READ_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return otherwise;
        } catch (ExecutionException | TimeoutException e) {
            log.warn("Script: couldn't read the game", e);
            return otherwise;
        }
    }
}
