package com.ikalagaming.factory.server;

import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.networking.request.clientbound.DebugLines;
import com.ikalagaming.factory.server.nav.NavDebug;
import com.ikalagaming.factory.server.nav.NavPath;
import com.ikalagaming.factory.server.nav.Navigation;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;

/** {@code /nav}, which shows a player what navigation knows around them. */
final class NavCommands {

    /** The nav command's name. */
    static final String NAV_COMMAND = "nav";

    /** How far out {@code /nav places} looks unless told, in blocks. */
    private static final int PLACES_RADIUS = 6;

    /** The furthest out {@code /nav places} looks, in blocks. */
    private static final int MAX_PLACES_RADIUS = 16;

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
    NavCommands(@NonNull ServerWorld world, @NonNull ServerCommands commands) {
        this.world = world;
        this.commands = commands;
    }

    /**
     * Show a path, or the places nearby, or clear them: lines only the sender sees.
     *
     * @param sender Who asked, who must be a player.
     * @param args What to show and its words.
     */
    void nav(@NonNull CommandSender sender, @NonNull List<String> args) {
        final ServerPlayer player = sender.player();
        if (player == null) {
            sender.reply(ChatText.of("Only a player can see navigation.", ChatText.RED));
            return;
        }
        if (args.isEmpty()) {
            commands.usage(sender, NAV_COMMAND);
            return;
        }
        final Navigation navigation = commands.navigation(sender);
        if (navigation == null) {
            return;
        }
        switch (args.getFirst().toLowerCase(Locale.ROOT)) {
            case "path" -> path(sender, player, navigation, args.subList(1, args.size()));
            case "places" -> places(sender, player, navigation, args.subList(1, args.size()));
            case "clear" -> {
                if (args.size() != 1) {
                    commands.usage(sender, NAV_COMMAND);
                    return;
                }
                player.getConnection().send(new DebugLines(NavDebug.PATH_CHANNEL));
                player.getConnection().send(new DebugLines(NavDebug.PLACES_CHANNEL));
                sender.reply(ChatText.of("Cleared the navigation lines.", ChatText.GREY));
            }
            default -> commands.usage(sender, NAV_COMMAND);
        }
    }

    /**
     * Find a path from the player to a block on a worker thread, and draw it when it is found.
     *
     * @param sender Who asked.
     * @param player The player, where the path starts.
     * @param navigation The world's navigation.
     * @param args The goal's x, y and z.
     */
    private void path(
            @NonNull CommandSender sender,
            @NonNull ServerPlayer player,
            @NonNull Navigation navigation,
            @NonNull List<String> args) {
        if (args.size() != 3) {
            commands.usage(sender, NAV_COMMAND);
            return;
        }
        final int[] goal = ServerCommands.cell(sender, args);
        if (goal == null) {
            commands.usage(sender, NAV_COMMAND);
            return;
        }
        navigation
                .findPath(
                        MovementProfile.PLAYER,
                        Math.round(player.getX() * Fixed.ONE),
                        Math.round(player.getY() * Fixed.ONE),
                        Math.round(player.getZ() * Fixed.ONE),
                        goal[0],
                        goal[1],
                        goal[2])
                .thenAccept(
                        path ->
                                world.post(
                                        () -> {
                                            if (path.moves().isEmpty()) {
                                                sender.reply(
                                                        ChatText.of(
                                                                "You aren't standing anywhere"
                                                                        + " navigation knows.",
                                                                ChatText.RED));
                                                return;
                                            }
                                            player.getConnection()
                                                    .send(
                                                            NavDebug.path(
                                                                    path, goal[0], goal[1],
                                                                    goal[2]));
                                            sender.reply(
                                                    ChatText.of(describe(path), ChatText.GREY));
                                        }));
    }

    /**
     * A path in a few words.
     *
     * @param path The path.
     * @return The words.
     */
    private static String describe(@NonNull NavPath path) {
        return String.format(
                Locale.ROOT,
                "%s: %d moves, %.1f s, %d places searched.",
                path.reached()
                        ? "Found a path"
                        : path.onTheWay()
                                ? "Found the first piece of a path"
                                : "No path; this gets nearest",
                path.moves().size() - 1,
                path.cost() / 1000.0,
                path.expanded());
    }

    /**
     * Draw the places around the player.
     *
     * @param sender Who asked.
     * @param player The player, in the middle.
     * @param navigation The world's navigation.
     * @param args The radius, if given.
     */
    private void places(
            @NonNull CommandSender sender,
            @NonNull ServerPlayer player,
            @NonNull Navigation navigation,
            @NonNull List<String> args) {
        if (args.size() > 1) {
            commands.usage(sender, NAV_COMMAND);
            return;
        }
        final OptionalLong radius =
                args.isEmpty()
                        ? OptionalLong.of(PLACES_RADIUS)
                        : ServerCommands.whole(args.getFirst());
        if (radius.isEmpty() || radius.getAsLong() < 0 || radius.getAsLong() > MAX_PLACES_RADIUS) {
            sender.reply(
                    ChatText.of(
                            "The radius is a whole number from 0 to " + MAX_PLACES_RADIUS + ".",
                            ChatText.RED));
            return;
        }
        final DebugLines lines =
                NavDebug.places(
                        navigation.view(),
                        MovementProfile.PLAYER.size(),
                        (int) Math.floor(player.getX()),
                        (int) Math.floor(player.getY()),
                        (int) Math.floor(player.getZ()),
                        (int) radius.getAsLong());
        player.getConnection().send(lines);
        sender.reply(
                ChatText.of(
                        "Showing " + lines.size() + " lines for the places nearby.",
                        ChatText.GREY));
    }
}
