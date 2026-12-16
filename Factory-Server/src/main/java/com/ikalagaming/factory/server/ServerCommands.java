package com.ikalagaming.factory.server;

import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.networking.request.clientbound.DebugLines;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.server.nav.GoTo;
import com.ikalagaming.factory.server.nav.NavDebug;
import com.ikalagaming.factory.server.nav.NavPath;
import com.ikalagaming.factory.server.nav.Navigation;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.WorldClock;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.WorldTime;
import com.ikalagaming.factory.world.gen.Locator;
import com.ikalagaming.factory.world.gen.WorldType;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.LongUnaryOperator;
import java.util.regex.Pattern;

/**
 * The commands players type in chat after {@code /}, and the server console runs without it. Each
 * needs a permission node, which {@code permissions.yml} in this plugin declares. Commands run on
 * the world's tick thread.
 */
@Slf4j
public final class ServerCommands {

    /** Permission nodes. */
    public static final String HELP = "lotomation.command.help";

    public static final String GAMEMODE = "lotomation.command.gamemode";
    public static final String GAMEMODE_OTHERS = "lotomation.command.gamemode.others";
    public static final String OP = "lotomation.command.op";
    public static final String DEOP = "lotomation.command.deop";
    public static final String ACCEPT = "lotomation.command.accept";
    public static final String SAY = "lotomation.command.say";
    public static final String TIME = "lotomation.command.time";
    public static final String TICK = "lotomation.command.tick";
    public static final String VIEW = "lotomation.command.view";

    /** The permission to show or force the weather. */
    public static final String WEATHER = "lotomation.command.weather";

    /** The weather command's name. */
    static final String WEATHER_COMMAND = "weather";

    /** The weather command's word for letting the weather run on its own again. */
    static final String WEATHER_NATURAL = "natural";

    /** How long forced weather lasts when no length is given, in ticks: a day. */
    static final long WEATHER_DEFAULT_TICKS = WorldTime.DAY_TICKS;

    /** The view command's name. */
    private static final String VIEW_COMMAND = "view";

    public static final String SETBLOCK = "lotomation.command.setblock";
    public static final String GIVE = "lotomation.command.give";

    /** The give command's name. */
    private static final String GIVE_COMMAND = "give";

    /** The setblock command's name. */
    private static final String SETBLOCK_COMMAND = "setblock";

    /** Ends the reply naming someone who isn't online. */
    private static final String NOT_PLAYING = " isn't playing.";

    public static final String BOT = "lotomation.command.bot";

    /** The permission to add and steer creatures. */
    public static final String CREATURE = "lotomation.command.creature";

    public static final String NAV = "lotomation.command.nav";
    public static final String TP = "lotomation.command.tp";
    public static final String TP_OTHERS = "lotomation.command.tp.others";

    /** The tp command's name. */
    private static final String TP_COMMAND = "tp";

    public static final String LOCATE = "lotomation.command.locate";

    /** The locate command's name. */
    private static final String LOCATE_COMMAND = "locate";

    /** What {@code /locate} looks for: biomes. */
    private static final String LOCATE_BIOME = "biome";

    /** What {@code /locate} looks for: structures. */
    private static final String LOCATE_STRUCTURE = "structure";

    /**
     * The furthest from the middle of the world a player can be sent along any axis, in meters, so
     * every cell they can reach has whole-number coordinates.
     */
    static final double MAX_TP = WorldType.MAX_BORDER;

    /** A decimal number as /tp takes it: no exponent, hex or infinity. */
    private static final Pattern DECIMAL = Pattern.compile("[-+]?[0-9]*\\.?[0-9]+");

    /** Where in a cell a whole-number coordinate sends a player across: its middle. */
    private static final double CELL_MIDDLE = 0.5;

    /** The nav command's name. */
    private static final String NAV_COMMAND = "nav";

    /** How far out {@code /nav places} looks unless told, in blocks. */
    private static final int PLACES_RADIUS = 6;

    /** The furthest out {@code /nav places} looks, in blocks. */
    private static final int MAX_PLACES_RADIUS = 16;

    /** The bot command's name and its words. */
    private static final String BOT_COMMAND = "bot";

    /** The design a bot is added with to look like the player it is put in front of. */
    private static final String COPY_LOOK = "me";

    private static final String ALL = "all";

    /** The creature command's name. */
    private static final String CREATURE_COMMAND = "creature";

    /** How far in front of a player a creature is put, in meters. */
    private static final double CREATURE_DISTANCE = 2;

    /** Half a block, to put a creature in the middle of its block. */
    private static final double HALF = 0.5;

    private static final String STOP = "stop";

    /** What relative coordinates start with. */
    private static final String RELATIVE = "~";

    /** Nanoseconds in a millisecond, for showing times. */
    private static final double NANOS_PER_MILLI = 1e6;

    /** What a command does. */
    @FunctionalInterface
    interface Handler {
        /**
         * Run it.
         *
         * @param sender Who ran it.
         * @param args The words after its name.
         */
        void run(@NonNull CommandSender sender, @NonNull List<String> args);
    }

    /**
     * A command.
     *
     * @param name Its name, typed after {@code /}.
     * @param permission The node needed to run it.
     * @param usage How to type it.
     * @param description What it does.
     * @param handler What runs.
     */
    record Command(
            @NonNull String name,
            @NonNull String permission,
            @NonNull String usage,
            @NonNull String description,
            @NonNull Handler handler) {}

    /** The world the commands act on. */
    private final ServerWorld world;

    /** The commands, by name. */
    private final Map<String, Command> commands = new LinkedHashMap<>();

    /**
     * The commands for a world.
     *
     * @param world The world.
     */
    ServerCommands(@NonNull ServerWorld world) {
        this.world = world;
        add(new Command("help", HELP, "/help", "List the commands you can use", this::help));
        add(
                new Command(
                        "gamemode",
                        GAMEMODE,
                        "/gamemode <survival|creative|spectator> [player]",
                        "Change a game mode",
                        this::gameMode));
        add(new Command("op", OP, "/op <player>", "Make a player an operator", this::op));
        add(
                new Command(
                        "deop",
                        DEOP,
                        "/deop <player>",
                        "Take operator away from a player",
                        this::deop));
        add(
                new Command(
                        "accept",
                        ACCEPT,
                        "/accept <player>",
                        "Let a player who asked to join in",
                        this::accept));
        add(
                new Command(
                        "say",
                        SAY,
                        "/say <message>",
                        "Speak to everyone as the server",
                        this::say));
        add(
                new Command(
                        "time",
                        TIME,
                        "/time [set <noon|sunset|HH:MM|hour> | add <ticks|hours h|days d>]",
                        "Show or change the time of day",
                        this::time));
        add(
                new Command(
                        "tick",
                        TICK,
                        "/tick [rate <ticks a second> | freeze | unfreeze | step [ticks] | sprint"
                                + " <ticks|stop>]",
                        "Show or change how fast the world runs; players keep moving",
                        this::tick));
        add(
                new Command(
                        WEATHER_COMMAND,
                        WEATHER,
                        "/weather [clear | cloudy | rain | storm [ticks|hours h|days d] | natural]",
                        "Show the weather, or force a kind for a while (a day if no length)",
                        this::weather));
        add(
                new Command(
                        VIEW_COMMAND,
                        VIEW,
                        "/view [chunks sideways] [chunks up and down]",
                        "Show or change how far around players chunks are loaded",
                        this::view));
        add(
                new Command(
                        SETBLOCK_COMMAND,
                        SETBLOCK,
                        "/setblock <x> <y> <z> <block>[key=value,...]",
                        "Change one block, maybe in a state; ~ is relative to you",
                        this::setBlock));
        add(
                new Command(
                        GIVE_COMMAND,
                        GIVE,
                        "/give <item> [count] [player]",
                        "Give items; one if no count, to you if no player",
                        this::give));
        add(
                new Command(
                        BOT_COMMAND,
                        BOT,
                        "/bot <add <name> [design|me] | remove <name|all> | equip <name> <slot> [item]"
                                + " | do <name> <idle | walk <forward|back|left|right> | circle"
                                + " <radius> | follow [player] | goto <x> <y> <z> | replay"
                                + " <recording>> | record <recording|stop> | list>",
                        "Add and steer fake players, for testing",
                        this::bot));
        add(
                new Command(
                        CREATURE_COMMAND,
                        CREATURE,
                        "/creature <add <kind> [x y z] | remove <number|all> | do <number> <idle |"
                                + " walk <forward|back|left|right> | circle <radius> | follow"
                                + " [player] | goto <x> <y> <z> | replay <recording>> | list>",
                        "Add and steer creatures, for testing",
                        this::creature));
        add(
                new Command(
                        NAV_COMMAND,
                        NAV,
                        "/nav <path <x> <y> <z> | places [radius] | clear>",
                        "Show what navigation knows around you",
                        this::nav));
        add(
                new Command(
                        TP_COMMAND,
                        TP,
                        "/tp <x> <y> <z> | <player> | <player> <x> <y> <z> | <player> <to player>",
                        "Send yourself or a player somewhere; ~ is relative",
                        this::teleport));
        add(
                new Command(
                        LOCATE_COMMAND,
                        LOCATE,
                        "/locate <biome|structure> <id|#tag> [x y z]",
                        "Find the nearest biome or structure to you, or to a place",
                        this::locate));
    }

    /**
     * Add a command.
     *
     * @param command The command.
     */
    private void add(@NonNull Command command) {
        commands.put(command.name(), command);
    }

    /**
     * The command names, for registering with the console.
     *
     * @return The names.
     */
    public List<String> names() {
        return List.copyOf(commands.keySet());
    }

    /**
     * Run a command line. Tick thread only.
     *
     * @param sender Who runs it.
     * @param line The line, with or without the leading {@code /}.
     */
    public void dispatch(@NonNull CommandSender sender, @NonNull String line) {
        final String text = line.startsWith("/") ? line.substring(1) : line;
        final List<String> words =
                Arrays.stream(text.strip().split("\\s+")).filter(word -> !word.isEmpty()).toList();
        if (words.isEmpty()) {
            return;
        }
        final Command command = commands.get(words.getFirst().toLowerCase(Locale.ROOT));
        if (command == null) {
            sender.reply(ChatText.of("Unknown command. Type /help for a list.", ChatText.RED));
            return;
        }
        if (!world.permissions().has(sender.subject(), command.permission())) {
            sender.reply(ChatText.of("You don't have permission to do that.", ChatText.RED));
            return;
        }
        log.info("{} ran /{}", sender.name(), text.strip());
        command.handler().run(sender, words.subList(1, words.size()));
    }

    /**
     * List the commands the sender may use.
     *
     * @param sender Who asked.
     * @param args Ignored.
     */
    private void help(@NonNull CommandSender sender, @NonNull List<String> args) {
        sender.reply(ChatText.of("Commands you can use:", ChatText.YELLOW));
        for (Command command : commands.values()) {
            if (world.permissions().has(sender.subject(), command.permission())) {
                sender.reply(
                        ChatText.of(command.usage(), ChatText.WHITE)
                                .append(" - " + command.description(), ChatText.GREY));
            }
        }
    }

    /**
     * Change the sender's or another player's game mode.
     *
     * @param sender Who asked.
     * @param args The mode, and optionally a player.
     */
    private void gameMode(@NonNull CommandSender sender, @NonNull List<String> args) {
        final Optional<GameMode> mode =
                args.isEmpty() ? Optional.empty() : GameMode.named(args.getFirst());
        if (mode.isEmpty() || args.size() > 2) {
            usage(sender, "gamemode");
            return;
        }
        final ServerPlayer target;
        if (args.size() == 2) {
            if (!world.permissions().has(sender.subject(), GAMEMODE_OTHERS)) {
                sender.reply(
                        ChatText.of(
                                "You don't have permission to change others' game modes.",
                                ChatText.RED));
                return;
            }
            target = online(args.get(1));
            if (target == null) {
                sender.reply(ChatText.of(args.get(1) + NOT_PLAYING, ChatText.RED));
                return;
            }
        } else if (sender.player() != null) {
            target = sender.player();
        } else {
            sender.reply(ChatText.of("Name a player: /gamemode <mode> <player>", ChatText.RED));
            return;
        }
        world.setGameMode(target, mode.get());
        final String modeName = mode.get().id();
        world.tell(target, ChatText.of("Your game mode is now " + modeName + ".", ChatText.GREY));
        if (target != sender.player()) {
            sender.reply(
                    ChatText.of(
                            target.getName() + "'s game mode is now " + modeName + ".",
                            ChatText.GREY));
        }
    }

    /**
     * Make a player an operator.
     *
     * @param sender Who asked.
     * @param args The player.
     */
    private void op(@NonNull CommandSender sender, @NonNull List<String> args) {
        final Accounts.Account account = account(sender, args, "op");
        if (account == null) {
            return;
        }
        if (account.role().isOperator()) {
            sender.reply(
                    ChatText.of(account.username() + " is already an operator.", ChatText.GREY));
            return;
        }
        changeRole(account, Accounts.Role.OPERATOR);
        sender.reply(ChatText.of(account.username() + " is now an operator.", ChatText.GREY));
        final ServerPlayer player = world.player(account.id());
        if (player != null) {
            world.tell(player, ChatText.of("You are now an operator.", ChatText.YELLOW));
        }
    }

    /**
     * Take operator away from a player. The owner keeps it.
     *
     * @param sender Who asked.
     * @param args The player.
     */
    private void deop(@NonNull CommandSender sender, @NonNull List<String> args) {
        final Accounts.Account account = account(sender, args, "deop");
        if (account == null) {
            return;
        }
        if (account.role() == Accounts.Role.OWNER) {
            sender.reply(ChatText.of("The owner can't be made a player.", ChatText.RED));
            return;
        }
        if (!account.role().isOperator()) {
            sender.reply(ChatText.of(account.username() + " isn't an operator.", ChatText.GREY));
            return;
        }
        changeRole(account, Accounts.Role.PLAYER);
        sender.reply(ChatText.of(account.username() + " is no longer an operator.", ChatText.GREY));
        final ServerPlayer player = world.player(account.id());
        if (player != null) {
            world.tell(player, ChatText.of("You are no longer an operator.", ChatText.YELLOW));
        }
    }

    /**
     * Let in a player who asked to join.
     *
     * @param sender Who asked.
     * @param args The player.
     */
    private void accept(@NonNull CommandSender sender, @NonNull List<String> args) {
        final Accounts.Account account = account(sender, args, "accept");
        if (account == null) {
            return;
        }
        if (!account.pending()) {
            sender.reply(ChatText.of(account.username() + " can already join.", ChatText.GREY));
            return;
        }
        world.getAccess().accounts().update(account.withPending(false));
        sender.reply(
                ChatText.of(
                        account.username() + " can join now; they need to connect again.",
                        ChatText.GREY));
    }

    /**
     * Speak to everyone as the server.
     *
     * @param sender Who asked.
     * @param args The words.
     */
    private void say(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty()) {
            usage(sender, "say");
            return;
        }
        world.broadcast(ChatText.of("[Server] " + String.join(" ", args), ChatText.GOLD));
    }

    /**
     * Show the time, set the time of day keeping the day, or move the clock on or back. Moving it
     * by days changes the moon's phase; setting it doesn't.
     *
     * @param sender Who asked.
     * @param args Nothing, {@code set <time of day>} or {@code add <length>}.
     */
    private void time(@NonNull CommandSender sender, @NonNull List<String> args) {
        final long now = world.getTime();
        if (args.isEmpty()) {
            sender.reply(ChatText.of(TimeArguments.describe(now), ChatText.GREY));
            return;
        }
        if (args.size() != 2) {
            usage(sender, "time");
            return;
        }
        final OptionalLong changed =
                switch (args.getFirst().toLowerCase(Locale.ROOT)) {
                    case "set" ->
                            mapped(
                                    TimeArguments.timeOfDay(args.get(1)),
                                    ofDay -> TimeArguments.sameDay(now, ofDay));
                    case "add" -> mapped(TimeArguments.length(args.get(1)), step -> now + step);
                    default -> OptionalLong.empty();
                };
        if (changed.isEmpty()) {
            usage(sender, "time");
            return;
        }
        final long time = Math.max(0, changed.getAsLong());
        world.setTime(time);
        world.broadcast(
                ChatText.of(
                        sender.name() + " set the time to " + TimeArguments.describe(time) + ".",
                        ChatText.GREY));
    }

    /**
     * Show the weather where the sender is, force a kind of weather for a while, or let it run on
     * its own again.
     *
     * @param sender Who asked.
     * @param args Nothing, a kind and an optional length, or {@value #WEATHER_NATURAL}.
     */
    private void weather(@NonNull CommandSender sender, @NonNull List<String> args) {
        final long now = world.getTime();
        final Weather weather = world.getWeather();
        if (args.isEmpty()) {
            sender.reply(ChatText.of(describeWeather(weather.at(now)), ChatText.GREY));
            return;
        }
        final String word = args.getFirst().toLowerCase(Locale.ROOT);
        if (WEATHER_NATURAL.equals(word) && args.size() == 1) {
            final Weather.Forced held = weather.forced();
            if (held != null && held.until() > now) {
                // Ends now, blending back to the natural weather
                world.setWeather(
                        weather.withForced(
                                new Weather.Forced(
                                        held.storminess(), Math.min(held.from(), now), now)));
            }
            world.broadcast(
                    ChatText.of(sender.name() + " let the weather run its course.", ChatText.GREY));
            return;
        }
        final Weather.Kind kind;
        try {
            kind = Weather.Kind.valueOf(word.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            usage(sender, WEATHER_COMMAND);
            return;
        }
        long length = WEATHER_DEFAULT_TICKS;
        if (args.size() == 2) {
            final OptionalLong given = TimeArguments.length(args.get(1));
            if (given.isEmpty() || given.getAsLong() <= 0) {
                usage(sender, WEATHER_COMMAND);
                return;
            }
            length = given.getAsLong();
        } else if (args.size() > 2) {
            usage(sender, WEATHER_COMMAND);
            return;
        }
        world.setWeather(
                weather.withForced(new Weather.Forced(kind.storminess(), now, now + length)));
        world.broadcast(
                ChatText.of(
                        sender.name()
                                + " set the weather to "
                                + word
                                + " for "
                                + TimeArguments.describeLength(length)
                                + ".",
                        ChatText.GREY));
    }

    /**
     * Put the weather in words.
     *
     * @param conditions The weather.
     * @return Like {@code Rain, 80% cloud, wind 9 m/s from the southwest}.
     */
    static String describeWeather(Weather.@NonNull Conditions conditions) {
        final String kind;
        if (conditions.storm() > 0.5f) {
            kind = "Storm";
        } else if (conditions.precipitation() > 0) {
            kind = "Rain or snow";
        } else if (conditions.cover() > 0.6f) {
            kind = "Cloudy";
        } else {
            kind = "Clear";
        }
        return String.format(
                Locale.ROOT,
                "%s, %d%% cloud, wind %.0f m/s from the %s",
                kind,
                Math.round(conditions.cover() * 100),
                conditions.windSpeed(),
                compassFrom(conditions.windDirection()));
    }

    /**
     * Where a wind comes from, as a compass point: north is -z and east +x, as the sun rises.
     *
     * @param blowing The way it blows, in radians from +x toward +z.
     * @return Like {@code northwest}.
     */
    static String compassFrom(float blowing) {
        // It comes from the opposite way; compass angle from north (-z) clockwise toward east (+x)
        final double fromX = -Math.cos(blowing);
        final double fromZ = -Math.sin(blowing);
        final double bearing = Math.toDegrees(Math.atan2(fromX, -fromZ));
        final String[] points = {
            "north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"
        };
        return points[Math.floorMod(Math.round(bearing / 45), points.length)];
    }

    /**
     * Show how far around players chunks are loaded, or change it. A radius alone keeps the
     * vertical one.
     *
     * @param sender Who asked.
     * @param args Nothing, a radius sideways, or that and one up and down, in chunks.
     */
    private void view(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() > 2) {
            usage(sender, VIEW_COMMAND);
            return;
        }
        if (!args.isEmpty()) {
            final OptionalLong radius = whole(args.getFirst());
            final OptionalLong vertical =
                    args.size() == 2 ? whole(args.get(1)) : OptionalLong.of(world.verticalRadius());
            if (radius.isEmpty() || vertical.isEmpty()) {
                usage(sender, VIEW_COMMAND);
                return;
            }
            world.setViewRadius((int) radius.getAsLong(), (int) vertical.getAsLong());
        }
        sender.reply(
                ChatText.of(
                        "Chunks load "
                                + world.viewRadius()
                                + " out and "
                                + world.verticalRadius()
                                + " up and down from each player: "
                                + world.viewRadius() * World.CHUNK_SIZE
                                + " m out and "
                                + world.verticalRadius() * World.CHUNK_SIZE
                                + " m up and down.",
                        ChatText.GREY));
    }

    /**
     * Show how fast the world runs, or change it. Players keep moving whatever the world does. Only
     * single player may run it faster than normal.
     *
     * @param sender Who asked.
     * @param args Nothing, {@code rate <n>}, {@code freeze}, {@code unfreeze}, {@code step [n]} or
     *     {@code sprint <n|stop>}.
     */
    private void tick(@NonNull CommandSender sender, @NonNull List<String> args) {
        final WorldClock clock = world.clock();
        if (args.isEmpty()) {
            sender.reply(ChatText.of(describe(clock), ChatText.GREY));
            return;
        }
        final String action = args.getFirst().toLowerCase(Locale.ROOT);
        final String what;
        WorldClock changed;
        switch (action) {
            case "rate" -> {
                final OptionalLong rate =
                        args.size() == 2 ? whole(args.get(1)) : OptionalLong.empty();
                if (rate.isEmpty()
                        || rate.getAsLong() < 1
                        || rate.getAsLong() > WorldClock.MAX_RATE) {
                    usage(sender, "tick");
                    return;
                }
                if (rate.getAsLong() > WorldClock.NORMAL_RATE && !world.isSpeedUpAllowed()) {
                    sender.reply(
                            ChatText.of(
                                    "The world can only run faster than normal in single player.",
                                    ChatText.RED));
                    return;
                }
                changed = clock.withRate((int) rate.getAsLong());
                what = "set the world to " + rate.getAsLong() + " ticks a second";
            }
            case "freeze" -> {
                changed = clock.withFrozen(true);
                what = "froze the world";
            }
            case "unfreeze" -> {
                changed = clock.withFrozen(false);
                what = "unfroze the world";
            }
            case "step" -> {
                final OptionalLong ticks =
                        args.size() == 1 ? OptionalLong.of(1) : whole(args.get(1));
                if (args.size() > 2 || ticks.isEmpty() || ticks.getAsLong() < 1) {
                    usage(sender, "tick");
                    return;
                }
                changed = clock.stepping(ticks.getAsLong());
                what = "stepped the world " + ticks.getAsLong() + " ticks";
            }
            case "sprint" -> {
                if (args.size() != 2) {
                    usage(sender, "tick");
                    return;
                }
                if ("stop".equalsIgnoreCase(args.get(1))) {
                    changed = clock.sprinting(0);
                    what = "stopped the world sprinting";
                } else {
                    final OptionalLong ticks = whole(args.get(1));
                    if (ticks.isEmpty() || ticks.getAsLong() < 1) {
                        usage(sender, "tick");
                        return;
                    }
                    if (!world.isSpeedUpAllowed()) {
                        sender.reply(
                                ChatText.of(
                                        "The world can only sprint in single player.",
                                        ChatText.RED));
                        return;
                    }
                    changed = clock.sprinting(ticks.getAsLong());
                    what = "set the world sprinting through " + ticks.getAsLong() + " ticks";
                }
            }
            default -> {
                usage(sender, "tick");
                return;
            }
        }
        world.setClock(changed);
        world.broadcast(ChatText.of(sender.name() + " " + what + ".", ChatText.GREY));
    }

    /**
     * How fast the world runs and how far it has run, for {@code /tick}.
     *
     * @param clock The clock.
     * @return The text.
     */
    private String describe(@NonNull WorldClock clock) {
        final String state;
        if (clock.isSprinting()) {
            state = "sprinting, " + clock.sprintTicks() + " ticks to go";
        } else if (clock.frozen()) {
            state =
                    clock.stepTicks() > 0
                            ? "frozen, stepping " + clock.stepTicks() + " more ticks"
                            : "frozen";
        } else {
            state = clock.rate() + " ticks a second";
        }
        return String.format(
                Locale.ROOT,
                "World: %s; %d world frames, %d ticks; the last world tick took %.2f ms.",
                state,
                clock.worldFrames(),
                clock.worldTicks(),
                world.getWorldTickNanos() / NANOS_PER_MILLI);
    }

    /**
     * Change one block, which must be in a loaded chunk.
     *
     * @param sender Who asked.
     * @param args The x, y and z, each a whole number or {@code ~} with an optional offset from the
     *     sender, then the block.
     */
    private void setBlock(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() != 4) {
            usage(sender, SETBLOCK_COMMAND);
            return;
        }
        final int[] cell = cell(sender, args.subList(0, 3));
        if (cell == null) {
            usage(sender, SETBLOCK_COMMAND);
            return;
        }
        // The block, then maybe its state in brackets: oak_stairs[facing=east,half=top]
        final String typed = args.get(3);
        final int bracket = typed.indexOf('[');
        if (bracket >= 0 && !typed.endsWith("]")) {
            usage(sender, SETBLOCK_COMMAND);
            return;
        }
        final String name = bracket < 0 ? typed : typed.substring(0, bracket);
        final String values = bracket < 0 ? "" : typed.substring(bracket + 1, typed.length() - 1);
        final Optional<String> found = world.blockNamed(name);
        if (found.isEmpty()) {
            sender.reply(ChatText.of("There's no block named " + name + ".", ChatText.RED));
            return;
        }
        final Block block;
        try {
            block = world.blockInState(found.get(), values);
        } catch (IllegalArgumentException e) {
            sender.reply(ChatText.of(e.getMessage() + ".", ChatText.RED));
            return;
        }
        if (!world.setBlock(cell[0], cell[1], cell[2], block)) {
            sender.reply(ChatText.of("That block isn't loaded.", ChatText.RED));
            return;
        }
        sender.reply(
                ChatText.of(
                        String.format(
                                Locale.ROOT,
                                "Set %d, %d, %d to %s%s.",
                                cell[0],
                                cell[1],
                                cell[2],
                                found.get(),
                                values.isBlank() ? "" : "[" + values + "]"),
                        ChatText.GREY));
    }

    /**
     * Give a player items, as much as fits.
     *
     * @param sender Who asked.
     * @param args The item, then optionally a count and a player.
     */
    private void give(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty() || args.size() > 3) {
            usage(sender, GIVE_COMMAND);
            return;
        }
        final Optional<String> item = world.itemNamed(args.getFirst());
        if (item.isEmpty()) {
            sender.reply(
                    ChatText.of("There's no item named " + args.getFirst() + ".", ChatText.RED));
            return;
        }
        long count = 1;
        if (args.size() >= 2) {
            try {
                count = Long.parseLong(args.get(1));
            } catch (NumberFormatException e) {
                count = 0;
            }
            if (count <= 0) {
                sender.reply(
                        ChatText.of("The count must be a whole number above 0.", ChatText.RED));
                return;
            }
        }
        final ServerPlayer target = args.size() == 3 ? online(args.get(2)) : sender.player();
        if (target == null) {
            sender.reply(
                    ChatText.of(
                            args.size() == 3
                                    ? args.get(2) + NOT_PLAYING
                                    : "Name a player: /give <item> <count> <player>",
                            ChatText.RED));
            return;
        }
        final long given = world.give(target, item.get(), count);
        sender.reply(
                ChatText.of(
                        String.format(
                                Locale.ROOT,
                                "Gave %s %d of %s%s.",
                                target.getName(),
                                given,
                                item.get(),
                                given < count ? " (the rest didn't fit)" : ""),
                        ChatText.GREY));
    }

    /**
     * A block from three coordinates, each a whole number or {@code ~} with an optional offset.
     *
     * @param sender Who typed them, for {@code ~}.
     * @param args The x, y and z.
     * @return The block's x, y and z, or null if they aren't coordinates.
     */
    private static int[] cell(@NonNull CommandSender sender, @NonNull List<String> args) {
        final ServerPlayer player = sender.player();
        final OptionalLong x = coordinate(args.getFirst(), player == null ? null : player.getX());
        final OptionalLong y = coordinate(args.get(1), player == null ? null : player.getY());
        final OptionalLong z = coordinate(args.get(2), player == null ? null : player.getZ());
        if (x.isEmpty() || y.isEmpty() || z.isEmpty()) {
            return null;
        }
        return new int[] {(int) x.getAsLong(), (int) y.getAsLong(), (int) z.getAsLong()};
    }

    /**
     * The world's navigation, or tell the sender there is none.
     *
     * @param sender Who asked.
     * @return The navigation, or null.
     */
    private Navigation navigation(@NonNull CommandSender sender) {
        final Optional<Navigation> navigation = world.listener(Navigation.class);
        if (navigation.isEmpty()) {
            sender.reply(ChatText.of("This world has no navigation.", ChatText.RED));
            return null;
        }
        return navigation.get();
    }

    /**
     * Show a path, or the places nearby, or clear them: lines only the sender sees.
     *
     * @param sender Who asked, who must be a player.
     * @param args What to show and its words.
     */
    private void nav(@NonNull CommandSender sender, @NonNull List<String> args) {
        final ServerPlayer player = sender.player();
        if (player == null) {
            sender.reply(ChatText.of("Only a player can see navigation.", ChatText.RED));
            return;
        }
        if (args.isEmpty()) {
            usage(sender, NAV_COMMAND);
            return;
        }
        final Navigation navigation = navigation(sender);
        if (navigation == null) {
            return;
        }
        switch (args.getFirst().toLowerCase(Locale.ROOT)) {
            case "path" -> navPath(sender, player, navigation, args.subList(1, args.size()));
            case "places" -> navPlaces(sender, player, navigation, args.subList(1, args.size()));
            case "clear" -> {
                if (args.size() != 1) {
                    usage(sender, NAV_COMMAND);
                    return;
                }
                player.getConnection().send(new DebugLines(NavDebug.PATH_CHANNEL));
                player.getConnection().send(new DebugLines(NavDebug.PLACES_CHANNEL));
                sender.reply(ChatText.of("Cleared the navigation lines.", ChatText.GREY));
            }
            default -> usage(sender, NAV_COMMAND);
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
    private void navPath(
            @NonNull CommandSender sender,
            @NonNull ServerPlayer player,
            @NonNull Navigation navigation,
            @NonNull List<String> args) {
        if (args.size() != 3) {
            usage(sender, NAV_COMMAND);
            return;
        }
        final int[] goal = cell(sender, args);
        if (goal == null) {
            usage(sender, NAV_COMMAND);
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
    private void navPlaces(
            @NonNull CommandSender sender,
            @NonNull ServerPlayer player,
            @NonNull Navigation navigation,
            @NonNull List<String> args) {
        if (args.size() > 1) {
            usage(sender, NAV_COMMAND);
            return;
        }
        final OptionalLong radius =
                args.isEmpty() ? OptionalLong.of(PLACES_RADIUS) : whole(args.getFirst());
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

    /**
     * Send the sender or another player to a place or to another player. Sending anyone but
     * yourself needs {@link #TP_OTHERS}.
     *
     * @param sender Who asked.
     * @param args A place, a player to go to, a player and a place, or two players.
     */
    private void teleport(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty() || args.size() > 4) {
            usage(sender, TP_COMMAND);
            return;
        }
        // One word or two are players; three are a place; four are a player and a place
        final boolean namesWho = args.size() == 2 || args.size() == 4;
        final ServerPlayer who = namesWho ? online(args.getFirst()) : sender.player();
        if (who == null) {
            sender.reply(
                    ChatText.of(
                            namesWho
                                    ? args.getFirst() + NOT_PLAYING
                                    : "Name a player: /tp <player> <x> <y> <z>",
                            ChatText.RED));
            return;
        }
        if (who != sender.player() && !world.permissions().has(sender.subject(), TP_OTHERS)) {
            sender.reply(
                    ChatText.of("You don't have permission to send other players.", ChatText.RED));
            return;
        }
        final double[] to;
        final String where;
        if (args.size() == 1 || args.size() == 2) {
            final String targetName = args.getLast();
            final ServerPlayer target = online(targetName);
            if (target == null) {
                sender.reply(ChatText.of(targetName + NOT_PLAYING, ChatText.RED));
                return;
            }
            to = new double[] {target.getX(), target.getY(), target.getZ()};
            where = target.getName();
        } else {
            to = place(who, args.subList(args.size() - 3, args.size()));
            if (to == null) {
                usage(sender, TP_COMMAND);
                return;
            }
            // Players may wander past the border, but nothing sends them there
            if (!world.getGenerator()
                    .getWorldType()
                    .inside(
                            (long) Math.floor(to[0]),
                            (long) Math.floor(to[1]),
                            (long) Math.floor(to[2]))) {
                sender.reply(ChatText.of("That's outside the world border.", ChatText.RED));
                return;
            }
            where = String.format(Locale.ROOT, "%.2f, %.2f, %.2f", to[0], to[1], to[2]);
        }
        world.teleport(who, to[0], to[1], to[2]);
        if (who != sender.player()) {
            world.tell(
                    who, ChatText.of(sender.name() + " sent you to " + where + ".", ChatText.GREY));
        }
        sender.reply(
                ChatText.of(
                        (who == sender.player() ? "You went" : "Sent " + who.getName())
                                + " to "
                                + where
                                + ".",
                        ChatText.GREY));
    }

    /**
     * A place to send a player, from three coordinates: each a number, or {@code ~} and an optional
     * offset from where the player is. A whole number is the middle of that cell across, and its
     * bottom up.
     *
     * @param who The player being sent, whom {@code ~} is relative to.
     * @param args The x, y and z.
     * @return The place's x, y and z in meters, or null if they aren't coordinates or are too far
     *     out.
     */
    static double[] place(@NonNull ServerPlayer who, @NonNull List<String> args) {
        final double[] here = {who.getX(), who.getY(), who.getZ()};
        final double[] place = new double[3];
        for (int axis = 0; axis < 3; ++axis) {
            final String text = args.get(axis).strip();
            final boolean relative = text.startsWith(RELATIVE);
            final String number = relative ? text.substring(RELATIVE.length()) : text;
            final double value;
            if (relative && number.isEmpty()) {
                value = 0;
            } else {
                if (!DECIMAL.matcher(number).matches()) {
                    return null;
                }
                value = Double.parseDouble(number);
            }
            final boolean middle = !relative && axis != 1 && value == Math.floor(value);
            place[axis] = relative ? here[axis] + value : middle ? value + CELL_MIDDLE : value;
            if (Math.abs(place[axis]) > MAX_TP) {
                return null;
            }
        }
        return place;
    }

    /**
     * A block coordinate: a whole number, or {@code ~} and an optional whole offset from where the
     * sender stands.
     *
     * @param text What was typed.
     * @param here Where the sender is along the axis, or null for the console.
     * @return The coordinate, or empty if it isn't one.
     */
    static OptionalLong coordinate(@NonNull String text, Double here) {
        if (!text.startsWith(RELATIVE)) {
            return whole(text);
        }
        if (here == null) {
            return OptionalLong.empty();
        }
        final String offset = text.substring(RELATIVE.length());
        final OptionalLong by = offset.isEmpty() ? OptionalLong.of(0) : whole(offset);
        return by.isEmpty() ? by : OptionalLong.of((long) Math.floor(here) + by.getAsLong());
    }

    /**
     * A whole number within the range of an {@code int}.
     *
     * @param text What was typed.
     * @return The number, or empty if it isn't one.
     */
    static OptionalLong whole(@NonNull String text) {
        try {
            return OptionalLong.of(Integer.parseInt(text.strip()));
        } catch (NumberFormatException e) {
            return OptionalLong.empty();
        }
    }

    /**
     * Change an optional time.
     *
     * @param value The time, or empty.
     * @param change What to make of it.
     * @return The changed time, or empty.
     */
    private static OptionalLong mapped(
            @NonNull OptionalLong value, @NonNull LongUnaryOperator change) {
        return value.isPresent() ? OptionalLong.of(change.applyAsLong(value.getAsLong())) : value;
    }

    /**
     * The account a command names, or tell the sender why there isn't one.
     *
     * @param sender Who asked.
     * @param args The words, with the name first.
     * @param command The command, for its usage.
     * @return The account, or null.
     */
    private Accounts.Account account(
            @NonNull CommandSender sender, @NonNull List<String> args, @NonNull String command) {
        if (args.size() != 1) {
            usage(sender, command);
            return null;
        }
        final Optional<Accounts.Account> account =
                world.getAccess().accounts().byName(args.getFirst());
        if (account.isEmpty()) {
            sender.reply(
                    ChatText.of(
                            "No player named " + args.getFirst() + " has been here.",
                            ChatText.RED));
            return null;
        }
        return account.get();
    }

    /**
     * Change an account's role, and the player's if they are here.
     *
     * @param account The account.
     * @param role The new role.
     */
    private void changeRole(@NonNull Accounts.Account account, @NonNull Accounts.Role role) {
        final Accounts.Account changed = account.withRole(role);
        world.getAccess().accounts().update(changed);
        final ServerPlayer player = world.player(account.id());
        if (player != null) {
            player.setAccount(changed);
        }
    }

    /**
     * The player with a name who is in the world.
     *
     * @param name The name, in any case.
     * @return The player, or null.
     */
    private ServerPlayer online(@NonNull String name) {
        for (ServerPlayer player : new ArrayList<>(world.players())) {
            if (player.getName().equalsIgnoreCase(name)) {
                return player;
            }
        }
        return null;
    }

    /**
     * Add, list, steer or remove creatures, for testing.
     *
     * @param sender Who asked.
     * @param args What to do, then its words.
     */
    private void creature(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty()) {
            usage(sender, CREATURE_COMMAND);
            return;
        }
        final List<String> rest = args.subList(1, args.size());
        switch (args.getFirst().toLowerCase(Locale.ROOT)) {
            case "add" -> addCreature(sender, rest);
            case "remove" -> removeCreature(sender, rest);
            case "do" -> steerCreature(sender, rest);
            case "list" -> listCreatures(sender);
            default -> usage(sender, CREATURE_COMMAND);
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
            usage(sender, CREATURE_COMMAND);
            return;
        }
        final Optional<CreatureKind> kind = world.creatureKindNamed(args.getFirst());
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
            final int[] cell = cell(sender, args.subList(1, 4));
            if (cell == null) {
                usage(sender, CREATURE_COMMAND);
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
        final long entity = world.addCreature(kind.get(), x, y, z, yaw);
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
            usage(sender, CREATURE_COMMAND);
            return;
        }
        final List<Long> gone;
        if (ALL.equalsIgnoreCase(args.getFirst())) {
            gone = world.creatures();
        } else {
            final OptionalLong entity = creatureEntity(sender, args.getFirst());
            if (entity.isEmpty()) {
                return;
            }
            gone = List.of(entity.getAsLong());
        }
        gone.forEach(world::removeCreature);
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
            usage(sender, CREATURE_COMMAND);
            return;
        }
        final OptionalLong entity = creatureEntity(sender, args.getFirst());
        if (entity.isEmpty()) {
            return;
        }
        final CreatureKind kind =
                world.creatureKindNamed(world.creature(entity.getAsLong()).kind()).orElse(null);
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
        world.steerCreature(entity.getAsLong(), behavior);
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
        final List<Long> creatures = world.creatures();
        if (creatures.isEmpty()) {
            sender.reply(ChatText.of("There are no creatures.", ChatText.GREY));
            return;
        }
        for (long entity : creatures) {
            final Movement movement = world.creatureMovement(entity);
            sender.reply(
                    ChatText.of(
                            String.format(
                                    Locale.ROOT,
                                    "%d %s at %.2f, %.2f, %.2f",
                                    entity,
                                    world.creature(entity).kind(),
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
            if (world.creature(entity) != null) {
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
    private void bot(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.isEmpty()) {
            usage(sender, BOT_COMMAND);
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
            default -> usage(sender, BOT_COMMAND);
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
            usage(sender, BOT_COMMAND);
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
            usage(sender, BOT_COMMAND);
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
            usage(sender, BOT_COMMAND);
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
            usage(sender, BOT_COMMAND);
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
                final int[] goal = cell(sender, args.subList(1, 4));
                if (goal == null) {
                    return badBehavior(sender, command);
                }
                final Navigation navigation = navigation(sender);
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
        usage(sender, command);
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
            usage(sender, BOT_COMMAND);
            return;
        }
        if (STOP.equalsIgnoreCase(args.getFirst())) {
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

    /**
     * Find the nearest biome or structure on the world's search thread, and tell the sender when it
     * is found. Searches from the sender, or from a place given, or from the spawn for the console.
     *
     * @param sender Who asked.
     * @param args What to look for, what it is, and maybe where to look from.
     */
    private void locate(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() != 2 && args.size() != 2 + 3) {
            usage(sender, LOCATE_COMMAND);
            return;
        }
        final String kind = args.getFirst().toLowerCase(Locale.ROOT);
        final boolean biome = LOCATE_BIOME.equals(kind);
        if (!biome && !LOCATE_STRUCTURE.equals(kind)) {
            usage(sender, LOCATE_COMMAND);
            return;
        }
        final long[] from = locateFrom(sender, args);
        if (from == null) {
            usage(sender, LOCATE_COMMAND);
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
                                world.post(() -> reportLocate(sender, ids, biome, result, error)));
    }

    /**
     * Where {@code /locate} searches from: a place given, the sender, or the spawn.
     *
     * @param sender Who asked.
     * @param args The command's words; a place is the third to fifth.
     * @return The block, or null if a place given couldn't be read.
     */
    private long[] locateFrom(@NonNull CommandSender sender, @NonNull List<String> args) {
        if (args.size() > 2) {
            final int[] cell = cell(sender, args.subList(2, args.size()));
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
    private static void reportLocate(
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

    /**
     * Tell the sender how to type a command.
     *
     * @param sender Who asked.
     * @param command The command.
     */
    private void usage(@NonNull CommandSender sender, @NonNull String command) {
        sender.reply(ChatText.of("Usage: " + commands.get(command).usage(), ChatText.RED));
    }
}
