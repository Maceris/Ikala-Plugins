package com.ikalagaming.factory.server;

import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.server.nav.GoTo;
import com.ikalagaming.factory.server.nav.Navigation;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * {@code /bot} and {@code /creature}, which add and steer fake players and creatures for testing.
 */
final class BotCommands {

    /** The bot command's name. */
    static final String BOT_COMMAND = "bot";

    /** The design a bot is added with to look like the player it is put in front of. */
    private static final String COPY_LOOK = "me";

    /** Means every bot or creature. */
    private static final String ALL = "all";

    /** The creature command's name. */
    static final String CREATURE_COMMAND = "creature";

    /** How far in front of a player a creature is put, in meters. */
    private static final double CREATURE_DISTANCE = 2;

    /** Half a block, to put a creature in the middle of its block. */
    private static final double HALF = 0.5;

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
    BotCommands(@NonNull ServerWorld world, @NonNull ServerCommands commands) {
        this.world = world;
        this.commands = commands;
    }

    /**
     * Add, list, steer or remove creatures, for testing.
     *
     * @param sender Who asked.
     * @param args What to do, then its words.
     */
    void creature(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty()) {
            commands.usage(sender, CREATURE_COMMAND);
            return;
        }
        final List<String> rest = args.subList(1, args.size());
        switch (args.getFirst().toLowerCase(Locale.ROOT)) {
            case "add" -> addCreature(sender, rest);
            case "remove" -> removeCreature(sender, rest);
            case "do" -> steerCreature(sender, rest);
            case "list" -> listCreatures(sender);
            default -> commands.usage(sender, CREATURE_COMMAND);
        }
    }

    /**
     * Add a creature at a block, or in front of the sender, or from the console in front of the
     * first person who joined, or at the spawn.
     *
     * @param sender Who asked.
     * @param args Its kind, and optionally the block it stands in.
     */
    private void addCreature(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() != 1 && args.size() != 4) {
            commands.usage(sender, CREATURE_COMMAND);
            return;
        }
        final Optional<CreatureKind> kind = world.creatures().kindNamed(args.getFirst());
        if (kind.isEmpty()) {
            sender.reply(
                    ChatText.of(
                            "There's no creature kind named " + args.getFirst() + ".",
                            ChatText.RED));
            return;
        }
        ServerPlayer near = sender.player();
        if (near == null) {
            near =
                    world.players().stream()
                            .filter(player -> !player.isBot())
                            .findFirst()
                            .orElse(null);
        }
        final double x;
        final double y;
        final double z;
        int yaw = 0;
        if (args.size() == 4) {
            final int[] cell = ServerCommands.cell(sender, args.subList(1, 4));
            if (cell == null) {
                commands.usage(sender, CREATURE_COMMAND);
                return;
            }
            x = cell[0] + HALF;
            y = cell[1];
            z = cell[2] + HALF;
        } else if (near != null) {
            // In front of the player, facing them
            final Movement there = world.movement(near);
            final double radians = there.yaw() * 2 * Math.PI / Angle.TURN;
            x = near.getX() + CREATURE_DISTANCE * Math.sin(radians);
            y = near.getY();
            z = near.getZ() - CREATURE_DISTANCE * Math.cos(radians);
            yaw = Angle.wrap((long) there.yaw() + Angle.HALF);
        } else {
            x = world.getSpawn().x() + HALF;
            y = world.getSpawn().y();
            z = world.getSpawn().z() + HALF;
        }
        final long entity = world.creatures().add(kind.get(), x, y, z, yaw);
        sender.reply(
                ChatText.of(
                        String.format(
                                Locale.ROOT,
                                "Added %s %d at %.1f, %.1f, %.1f.",
                                kind.get().name(),
                                entity,
                                x,
                                y,
                                z),
                        ChatText.GREY));
    }

    /**
     * Remove a creature, or all of them.
     *
     * @param sender Who asked.
     * @param args Its number, or {@code all}.
     */
    private void removeCreature(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() != 1) {
            commands.usage(sender, CREATURE_COMMAND);
            return;
        }
        final List<Long> gone;
        if (ALL.equalsIgnoreCase(args.getFirst())) {
            gone = world.creatures().entities();
        } else {
            final OptionalLong entity = creatureEntity(sender, args.getFirst());
            if (entity.isEmpty()) {
                return;
            }
            gone = List.of(entity.getAsLong());
        }
        gone.forEach(world.creatures()::remove);
        sender.reply(
                ChatText.of(
                        "Removed "
                                + gone.size()
                                + (gone.size() == 1 ? " creature." : " creatures."),
                        ChatText.GREY));
    }

    /**
     * Give a creature something to do.
     *
     * @param sender Who asked.
     * @param args Its number, then the behavior and its words.
     */
    private void steerCreature(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() < 2) {
            commands.usage(sender, CREATURE_COMMAND);
            return;
        }
        final OptionalLong entity = creatureEntity(sender, args.getFirst());
        if (entity.isEmpty()) {
            return;
        }
        final CreatureKind kind =
                world.creatures()
                        .kindNamed(world.creatures().get(entity.getAsLong()).kind())
                        .orElse(null);
        if (kind == null) {
            sender.reply(ChatText.of("That creature's kind is gone.", ChatText.RED));
            return;
        }
        final BotBehavior behavior =
                behavior(
                        sender,
                        args.subList(1, args.size()),
                        kind.movement(),
                        kind.body(),
                        CREATURE_COMMAND);
        if (behavior == null) {
            return;
        }
        world.creatures().steer(entity.getAsLong(), behavior);
        sender.reply(
                ChatText.of(
                        "Creature "
                                + entity.getAsLong()
                                + " will "
                                + String.join(" ", args.subList(1, args.size()))
                                + ".",
                        ChatText.GREY));
    }

    /**
     * List the creatures: number, kind and where each stands.
     *
     * @param sender Who asked.
     */
    private void listCreatures(@NonNull CommandSender sender) {
        final List<Long> creatures = world.creatures().entities();
        if (creatures.isEmpty()) {
            sender.reply(ChatText.of("There are no creatures.", ChatText.GREY));
            return;
        }
        for (long entity : creatures) {
            final Movement movement = world.creatures().movement(entity);
            sender.reply(
                    ChatText.of(
                            String.format(
                                    Locale.ROOT,
                                    "%d %s at %.2f, %.2f, %.2f",
                                    entity,
                                    world.creatures().get(entity).kind(),
                                    (double) movement.x() / Fixed.ONE,
                                    (double) movement.y() / Fixed.ONE,
                                    (double) movement.z() / Fixed.ONE),
                            ChatText.GREY));
        }
    }

    /**
     * A creature by its number, or tell the sender there is none.
     *
     * @param sender Who asked.
     * @param typed Its number as typed.
     * @return Its entity, or empty.
     */
    private OptionalLong creatureEntity(@NonNull CommandSender sender, @NonNull String typed) {
        try {
            final long entity = Long.parseLong(typed);
            if (world.creatures().get(entity) != null) {
                return OptionalLong.of(entity);
            }
        } catch (NumberFormatException e) {
            // Not a number, so no creature
        }
        sender.reply(ChatText.of("There's no creature " + typed + ".", ChatText.RED));
        return OptionalLong.empty();
    }

    /**
     * Add, change, steer or remove fake players, or record inputs for them to replay.
     *
     * @param sender Who asked.
     * @param args What to do, then its words.
     */
    void bot(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty()) {
            commands.usage(sender, BOT_COMMAND);
            return;
        }
        final List<String> rest = args.subList(1, args.size());
        switch (args.getFirst().toLowerCase(Locale.ROOT)) {
            case "add" -> addBot(sender, rest);
            case "remove" -> removeBot(sender, rest);
            case "equip" -> equipBot(sender, rest);
            case "do" -> steerBot(sender, rest);
            case "record" -> record(sender, rest);
            case "list" -> listBots(sender);
            default -> commands.usage(sender, BOT_COMMAND);
        }
    }

    /**
     * Add a bot in front of the sender, or from the console in front of the first person who
     * joined, so headless checks can put bots where a client looks.
     *
     * @param sender Who asked.
     * @param args Its name, and optionally its design, or {@value #COPY_LOOK} to look like the
     *     player it is put in front of, with nothing equipped.
     */
    private void addBot(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty() || args.size() > 2) {
            commands.usage(sender, BOT_COMMAND);
            return;
        }
        final String design = args.size() == 2 ? args.get(1) : ServerWorld.DEFAULT_DESIGN;
        try {
            ServerPlayer near = sender.player();
            if (near == null) {
                near =
                        world.players().stream()
                                .filter(player -> !player.isBot())
                                .findFirst()
                                .orElse(null);
            }
            Appearance appearance = Appearance.of(design);
            if (COPY_LOOK.equalsIgnoreCase(design)) {
                if (near == null) {
                    sender.reply(ChatText.of("No one to copy the look of.", ChatText.RED));
                    return;
                }
                final Appearance copied = world.appearance(near);
                appearance = Appearance.of(copied.design()).withLook(copied.look());
            }
            final ServerPlayer bot = world.addBot(args.getFirst(), appearance, near);
            sender.reply(ChatText.of("Added " + bot.getName() + ".", ChatText.GREY));
        } catch (IllegalArgumentException e) {
            sender.reply(ChatText.of(e.getMessage() + ".", ChatText.RED));
        }
    }

    /**
     * Remove a bot, or all of them.
     *
     * @param sender Who asked.
     * @param args Its name, or {@code all}.
     */
    private void removeBot(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() != 1) {
            commands.usage(sender, BOT_COMMAND);
            return;
        }
        final List<ServerPlayer> gone;
        if (ALL.equalsIgnoreCase(args.getFirst())) {
            gone = world.bots();
        } else {
            final ServerPlayer bot = bot(sender, args.getFirst());
            if (bot == null) {
                return;
            }
            gone = List.of(bot);
        }
        gone.forEach(world::leave);
        sender.reply(
                ChatText.of(
                        "Removed " + gone.size() + (gone.size() == 1 ? " bot." : " bots."),
                        ChatText.GREY));
    }

    /**
     * Put an item in a bot's slot, or empty it.
     *
     * @param sender Who asked.
     * @param args Its name, the slot, and optionally the item.
     */
    private void equipBot(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() < 2 || args.size() > 3) {
            commands.usage(sender, BOT_COMMAND);
            return;
        }
        final ServerPlayer bot = bot(sender, args.getFirst());
        if (bot == null) {
            return;
        }
        final String item = args.size() == 3 ? args.get(2) : null;
        world.setAppearance(bot, world.appearance(bot).withEquipped(args.get(1), item));
        sender.reply(
                ChatText.of(
                        bot.getName()
                                + (item == null
                                        ? " emptied " + args.get(1)
                                        : " equipped " + item + " in " + args.get(1))
                                + ".",
                        ChatText.GREY));
    }

    /**
     * Give a bot something to do.
     *
     * @param sender Who asked.
     * @param args Its name, then the behavior and its words.
     */
    private void steerBot(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() < 2) {
            commands.usage(sender, BOT_COMMAND);
            return;
        }
        final ServerPlayer bot = bot(sender, args.getFirst());
        if (bot == null) {
            return;
        }
        final BotBehavior behavior =
                behavior(
                        sender,
                        args.subList(1, args.size()),
                        MovementProfile.PLAYER,
                        Body.PLAYER,
                        BOT_COMMAND);
        if (behavior == null) {
            return;
        }
        bot.bot = behavior;
        sender.reply(
                ChatText.of(
                        bot.getName()
                                + " will "
                                + String.join(" ", args.subList(1, args.size()))
                                + ".",
                        ChatText.GREY));
    }

    /**
     * A behavior from its words.
     *
     * @param sender Who asked, told what was wrong if anything.
     * @param args The behavior and its words.
     * @param profile How the body moves, for finding paths.
     * @param body The body, for aiming at doors.
     * @param command The command, whose usage to show when the words are wrong.
     * @return The behavior, or null if the words aren't one.
     */
    private BotBehavior behavior(
            @NonNull CommandSender sender,
            @NonNull List<String> args,
            @NonNull MovementProfile profile,
            @NonNull Body body,
            @NonNull String command) {
        final String what = args.getFirst().toLowerCase(Locale.ROOT);
        switch (what) {
            case "idle" -> {
                return args.size() == 1 ? BotBehavior.idle() : badBehavior(sender, command);
            }
            case "walk" -> {
                if (args.size() != 2) {
                    return badBehavior(sender, command);
                }
                final int buttons =
                        switch (args.get(1).toLowerCase(Locale.ROOT)) {
                            case "forward" -> PlayerInput.FORWARD;
                            case "back" -> PlayerInput.BACK;
                            case "left" -> PlayerInput.LEFT;
                            case "right" -> PlayerInput.RIGHT;
                            default -> 0;
                        };
                return buttons == 0 ? badBehavior(sender, command) : BotBehavior.hold(buttons);
            }
            case "circle" -> {
                try {
                    return args.size() == 2
                            ? BotBehavior.circle(Double.parseDouble(args.get(1)))
                            : badBehavior(sender, command);
                } catch (IllegalArgumentException e) {
                    return badBehavior(sender, command);
                }
            }
            case "follow" -> {
                if (args.size() > 2) {
                    return badBehavior(sender, command);
                }
                if (args.size() == 1 && sender.player() == null) {
                    sender.reply(ChatText.of("Name a player to follow.", ChatText.RED));
                    return null;
                }
                return BotBehavior.follow(
                        args.size() == 2 ? args.get(1) : sender.player().getName());
            }
            case "goto" -> {
                if (args.size() != 4) {
                    return badBehavior(sender, command);
                }
                final int[] goal = ServerCommands.cell(sender, args.subList(1, 4));
                if (goal == null) {
                    return badBehavior(sender, command);
                }
                final Navigation navigation = commands.navigation(sender);
                if (navigation == null) {
                    return null;
                }
                return new GoTo(navigation, profile, body, goal[0], goal[1], goal[2]);
            }
            case "replay" -> {
                if (args.size() != 2) {
                    return badBehavior(sender, command);
                }
                final List<PlayerInput> inputs = world.recording(args.get(1));
                if (inputs == null) {
                    sender.reply(
                            ChatText.of(
                                    "There's no recording named " + args.get(1) + ".",
                                    ChatText.RED));
                    return null;
                }
                return BotBehavior.replay(inputs);
            }
            default -> {
                return badBehavior(sender, command);
            }
        }
    }

    /**
     * Tell the sender how to type a command that takes a behavior.
     *
     * @param sender Who asked.
     * @param command The command.
     * @return Null, for no behavior.
     */
    private BotBehavior badBehavior(@NonNull CommandSender sender, @NonNull String command) {
        commands.usage(sender, command);
        return null;
    }

    /**
     * Start or stop recording the sender's inputs.
     *
     * @param sender Who asked.
     * @param args The recording's name, or {@code stop}.
     */
    private void record(@NonNull CommandSender sender, @NonNull List<String> args) {
        final ServerPlayer player = sender.player();
        if (player == null) {
            sender.reply(ChatText.of("Only a player can record their inputs.", ChatText.RED));
            return;
        }
        if (args.size() != 1) {
            commands.usage(sender, BOT_COMMAND);
            return;
        }
        if (ServerCommands.STOP.equalsIgnoreCase(args.getFirst())) {
            final int frames = world.stopRecording(player);
            sender.reply(
                    frames < 0
                            ? ChatText.of("You aren't recording.", ChatText.RED)
                            : ChatText.of("Recorded " + frames + " frames.", ChatText.GREY));
            return;
        }
        world.startRecording(player, args.getFirst());
        sender.reply(
                ChatText.of(
                        "Recording your inputs as "
                                + args.getFirst()
                                + "; /bot record stop to end.",
                        ChatText.GREY));
    }

    /**
     * List the bots.
     *
     * @param sender Who asked.
     */
    private void listBots(@NonNull CommandSender sender) {
        final List<ServerPlayer> bots = world.bots();
        sender.reply(
                ChatText.of(
                        bots.isEmpty()
                                ? "There are no bots."
                                : "Bots: "
                                        + String.join(
                                                ", ",
                                                bots.stream().map(ServerPlayer::getName).toList()),
                        ChatText.GREY));
    }

    /**
     * A bot by name, telling the sender if there is none.
     *
     * @param sender Who asked.
     * @param name Its name.
     * @return The bot, or null.
     */
    private ServerPlayer bot(@NonNull CommandSender sender, @NonNull String name) {
        final ServerPlayer player = world.playerNamed(name);
        if (player == null || !player.isBot()) {
            sender.reply(ChatText.of("There's no bot named " + name + ".", ChatText.RED));
            return null;
        }
        return player;
    }
}
