package com.ikalagaming.factory.server;

import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.world.gen.Locator;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/** {@code /locate}, which finds the nearest biome or structure. */
@Slf4j
final class LocateCommands {

    /** The locate command's name. */
    static final String LOCATE_COMMAND = "locate";

    /** What {@code /locate} looks for: biomes. */
    private static final String LOCATE_BIOME = "biome";

    /** What {@code /locate} looks for: structures. */
    private static final String LOCATE_STRUCTURE = "structure";

    /** The world the commands act on. */
    private final ServerWorld world;

    /** Every command, for telling senders how to type them. */
    private final ServerCommands commands;

    /**
     * The commands for a world.
     *
     * @param world The world.
     * @param commands Every command.
     */
    LocateCommands(@NonNull ServerWorld world, @NonNull ServerCommands commands) {
        this.world = world;
        this.commands = commands;
    }

    /**
     * Find the nearest biome or structure on the world's search thread, and tell the sender when it
     * is found. Searches from the sender, or from a place given, or from the spawn for the console.
     *
     * @param sender Who asked.
     * @param args What to look for, what it is, and maybe where to look from.
     */
    void locate(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() != 2 && args.size() != 2 + 3) {
            commands.usage(sender, LOCATE_COMMAND);
            return;
        }
        final String kind = args.getFirst().toLowerCase(Locale.ROOT);
        final boolean biome = LOCATE_BIOME.equals(kind);
        if (!biome && !LOCATE_STRUCTURE.equals(kind)) {
            commands.usage(sender, LOCATE_COMMAND);
            return;
        }
        final long[] from = from(sender, args);
        if (from == null) {
            commands.usage(sender, LOCATE_COMMAND);
            return;
        }
        final Locator locator = new Locator(world.getGenerator());
        final String query = args.get(1);
        final Set<String> ids = biome ? locator.biomeIds(query) : locator.structureIds(query);
        if (ids.isEmpty()) {
            sender.reply(
                    ChatText.of(
                            query.startsWith(WorldgenCompiler.TAG_PREFIX)
                                    ? "No " + kind + " in this world has the tag " + query + "."
                                    : "No " + kind + " in this world is called " + query + ".",
                            ChatText.RED));
            return;
        }
        sender.reply(ChatText.of("Looking for " + describeIds(ids) + "...", ChatText.GREY));
        world.search(
                        () ->
                                biome
                                        ? locator.biome(
                                                ids,
                                                from[0],
                                                from[1],
                                                from[2],
                                                Locator.DEFAULT_BIOME_RADIUS)
                                        : locator.structure(
                                                ids,
                                                from[0],
                                                from[2],
                                                Locator.DEFAULT_STRUCTURE_RADIUS,
                                                Locator.DEFAULT_MAX_FITS))
                .whenComplete(
                        (result, error) ->
                                world.post(() -> report(sender, ids, biome, result, error)));
    }

    /**
     * Where {@code /locate} searches from: a place given, the sender, or the spawn.
     *
     * @param sender Who asked.
     * @param args The command's words; a place is the third to fifth.
     * @return The block, or null if a place given couldn't be read.
     */
    private long[] from(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() > 2) {
            final int[] cell = ServerCommands.cell(sender, args.subList(2, args.size()));
            return cell == null ? null : new long[] {cell[0], cell[1], cell[2]};
        }
        final ServerPlayer player = sender.player();
        if (player == null) {
            return new long[] {world.getSpawn().x(), world.getSpawn().y(), world.getSpawn().z()};
        }
        return new long[] {
            (long) Math.floor(player.getX()),
            (long) Math.floor(player.getY()),
            (long) Math.floor(player.getZ())
        };
    }

    /**
     * Some IDs in a few words.
     *
     * @param ids The IDs.
     * @return The one ID, or the first few and how many more.
     */
    private static String describeIds(@NonNull Set<String> ids) {
        final int shown = 3;
        final List<String> list = List.copyOf(ids);
        if (list.size() <= shown) {
            return String.join(", ", list);
        }
        return String.join(", ", list.subList(0, shown))
                + " and "
                + (list.size() - shown)
                + " more";
    }

    /**
     * Tell the sender what {@code /locate} found.
     *
     * @param sender Who asked.
     * @param ids What it looked for.
     * @param biome Whether it looked for biomes.
     * @param result What it found, or null if it failed.
     * @param error Why it failed, or null.
     */
    private static void report(
            @NonNull CommandSender sender,
            @NonNull Set<String> ids,
            boolean biome,
            Locator.Result result,
            Throwable error) {
        if (error != null || result == null) {
            log.warn("A locate search failed", error);
            sender.reply(ChatText.of("The search failed; see the server log.", ChatText.RED));
            return;
        }
        if (result.found().isEmpty()) {
            sender.reply(
                    ChatText.of(
                            result.cutShort()
                                    ? "Found no "
                                            + describeIds(ids)
                                            + " in the "
                                            + result.looked()
                                            + " nearest places it could be."
                                    : "Found no "
                                            + describeIds(ids)
                                            + " within "
                                            + (biome
                                                    ? Locator.DEFAULT_BIOME_RADIUS
                                                    : Locator.DEFAULT_STRUCTURE_RADIUS)
                                            + " blocks.",
                            ChatText.RED));
            return;
        }
        final Locator.Found found = result.found().get();
        sender.reply(
                ChatText.of(
                        String.format(
                                Locale.ROOT,
                                "Nearest %s is at %d %d %d, %.0f blocks away%s.",
                                found.id(),
                                found.x(),
                                found.y(),
                                found.z(),
                                found.distance(),
                                result.cutShort() ? " (nearest of the places looked at)" : ""),
                        ChatText.WHITE));
    }
}
