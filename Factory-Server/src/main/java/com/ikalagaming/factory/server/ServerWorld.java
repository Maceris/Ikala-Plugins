package com.ikalagaming.factory.server;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.Schedule;
import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.auth.Ed25519;
import com.ikalagaming.factory.auth.HostIdentity;
import com.ikalagaming.factory.auth.SignInProof;
import com.ikalagaming.factory.chat.ChatText;
import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.networking.base.Connection;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.networking.request.clientbound.BlockActionsAnswered;
import com.ikalagaming.factory.networking.request.clientbound.BlockChanges;
import com.ikalagaming.factory.networking.request.clientbound.ChatMessage;
import com.ikalagaming.factory.networking.request.clientbound.ChunkData;
import com.ikalagaming.factory.networking.request.clientbound.ChunkUnload;
import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;
import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.networking.request.clientbound.PlayerLook;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.networking.request.clientbound.SnowLevels;
import com.ikalagaming.factory.networking.request.clientbound.TimeUpdate;
import com.ikalagaming.factory.networking.request.clientbound.WeatherUpdate;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.save.ChunkStore;
import com.ikalagaming.factory.save.EntityChunks;
import com.ikalagaming.factory.save.PlayerFiles;
import com.ikalagaming.factory.save.Registration;
import com.ikalagaming.factory.save.Saves;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Breaking;
import com.ikalagaming.factory.sim.Creature;
import com.ikalagaming.factory.sim.Creatures;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.ItemEntities;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.sim.PlayerSimulation;
import com.ikalagaming.factory.sim.WorldClock;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkCodec;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.CreatureKind;
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.NeighborUpdates;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.StateTable;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.WorldTime;
import com.ikalagaming.factory.world.gen.SpawnFinder;
import com.ikalagaming.factory.world.gen.SpawnPlatform;
import com.ikalagaming.factory.world.gen.WorldGenerator;
import com.ikalagaming.permissions.Group;
import com.ikalagaming.permissions.PermissionPlugin;
import com.ikalagaming.permissions.PermissionStore;
import com.ikalagaming.permissions.Permissions;
import com.ikalagaming.permissions.Subject;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * One open world on the server: its generator, its spawn, the chunks loaded so far and the pool
 * that generates them. Chunks nobody changed are never saved; they are generated again from the
 * seed when needed. See the Starting a Game design doc.
 */
@Slf4j
public final class ServerWorld implements AutoCloseable {

    /** Half a block, to put a player in the middle of their spawn block. */
    private static final double HALF_BLOCK = 0.5;

    /** How long {@link #close()} waits for generation threads to stop. */
    private static final long CLOSE_WAIT_SECONDS = 5;

    /** How long a chunk that couldn't be loaded waits before it is tried again: 5 s. */
    static final long CHUNK_RETRY_TICKS = 5L * Server.TICKS_PER_SECOND;

    /** How many chunks out from a player's chunk are sent, sideways, unless set otherwise. */
    public static final int DEFAULT_VIEW_RADIUS = 8;

    /** How many chunks up and down from a player's chunk are sent, unless set otherwise. */
    public static final int DEFAULT_VERTICAL_RADIUS = 4;

    /** The most chunks out sideways the view may be set to. */
    public static final int MAX_VIEW_RADIUS = 64;

    /** The most chunks up and down the view may be set to. */
    public static final int MAX_VERTICAL_RADIUS = 16;

    /** The system property that sets the view radius a world starts with, in chunks. */
    public static final String VIEW_RADIUS_PROPERTY = "lotomation.viewRadius";

    /** The system property that sets the vertical radius a world starts with, in chunks. */
    public static final String VERTICAL_RADIUS_PROPERTY = "lotomation.verticalRadius";

    /** How far in front of a player a bot they add stands, in meters. */
    private static final double BOT_DISTANCE = 2;

    /** The design a new player looks like, until there is a character creator. */
    public static final String DEFAULT_DESIGN = "lotomation:design/default";

    /**
     * How many chunks past the view radius a sent chunk may be before the client is told to drop
     * it, so walking back and forth over a chunk border doesn't send the same chunks again.
     */
    static final int DROP_MARGIN = 1;

    /** How many chunks each player may be waiting on at once, so the nearest come first. */
    static final int MAX_PENDING = 32;

    /**
     * How long a chunk no player needs stays loaded, in upkeeps: the server's own work, such as
     * sending chunks, which runs {@value Server#TICKS_PER_SECOND} times a second of real time
     * whatever the world's rate.
     */
    static final long IDLE_TICKS = 30L * Server.TICKS_PER_SECOND;

    /** How often players are sent the time, in upkeeps. */
    static final long TIME_EVERY_TICKS = 5L * Server.TICKS_PER_SECOND;

    /** How often idle chunks are dropped, in upkeeps. */
    static final long UNLOAD_EVERY_TICKS = Server.TICKS_PER_SECOND;

    /** How often changed chunks and the item entities of loaded chunks are saved, in upkeeps. */
    static final long SAVE_EVERY_TICKS = 30L * Server.TICKS_PER_SECOND;

    /**
     * How long a command frame may spend on extra world frames while sprinting, in nanoseconds,
     * leaving the rest of the frame for the players.
     */
    static final long SPRINT_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(10);

    /**
     * The save the world is in.
     *
     * @return The save's folder.
     */
    @Getter private final Path saveFolder;

    /**
     * The world's folder name inside the save.
     *
     * @return The folder name.
     */
    @Getter private final String worldFolder;

    /**
     * Makes the world's chunks.
     *
     * @return The generator.
     */
    @Getter private final WorldGenerator generator;

    /**
     * Where new players start.
     *
     * @return The spawn.
     */
    @Getter private final SpawnFinder.Spawn spawn;

    /** Whether each block, by name, stops movement. */
    private final BlockShapes shapes;

    /** Chunks loaded or being generated. */
    private final Map<ChunkPos, CompletableFuture<Chunk>> chunks = new ConcurrentHashMap<>();

    /**
     * Chunks that failed to load or generate, with the tick to forget the failure on, so asking
     * again tries again. Tick thread only.
     */
    private final Map<ChunkPos, FailedChunk> failedChunks = new HashMap<>();

    /**
     * A chunk that failed.
     *
     * @param chunk The failed load, which stands in for the chunk until it is tried again.
     * @param retryAt The tick to forget it on.
     */
    private record FailedChunk(CompletableFuture<Chunk> chunk, long retryAt) {}

    /** Generates chunks at low priority, so the client's frames stay smooth. */
    private final ExecutorService generation;

    /**
     * Routes roads in the background at low priority, so a chunk never waits for a long road: it is
     * sent without its roads, which are laid once they are routed.
     */
    private final ExecutorService routing;

    /**
     * Chunks loaded without their roads, with what they had then, until the roads are laid. Their
     * roads are laid only where a block is still what it was.
     */
    private final Map<ChunkPos, Chunk> withoutRoads = new ConcurrentHashMap<>();

    /**
     * Chunks whose roads are routed, waiting to be laid a few at a time: laying a square's roads
     * all at once would send players every change in one frame.
     */
    private final Queue<RoadsToLay> roadsToLay = new ConcurrentLinkedQueue<>();

    /** The most chunks whose roads are laid each time posted work runs. */
    private static final int ROADS_PER_FRAME = 4;

    /**
     * A chunk's roads, routed and waiting to be laid.
     *
     * @param pos The chunk.
     * @param before The chunk as it was made without its roads.
     * @param after The chunk as made with them.
     */
    private record RoadsToLay(ChunkPos pos, Chunk before, Chunk after) {}

    /**
     * Chunks saved with changes before their roads were laid, which get them when next loaded. Read
     * from the world's file when it opens and written back with the chunks.
     */
    private final Set<ChunkPos> roadsPending = ConcurrentHashMap.newKeySet();

    /** Whether {@link #roadsPending} changed since it was last written. */
    private volatile boolean roadsPendingChanged;

    /** Held while changing the world's file, which is read, changed and written back whole. */
    private final ReentrantLock worldFileLock = new ReentrantLock();

    /** Writes the players' files, the time and the weather, so the tick thread never waits. */
    private final ExecutorService saver =
            Executors.newSingleThreadExecutor(
                    task -> {
                        final Thread thread = new Thread(task, "World progress saving");
                        thread.setDaemon(true);
                        return thread;
                    });

    /** Players' files not on disk yet, the newest of each, by account. */
    private final Map<String, PlayerFiles.PlayerData> unsavedPlayers = new ConcurrentHashMap<>();

    /**
     * Accounts whose player file couldn't be read or set aside, so it is never written over. Tick
     * thread only.
     */
    private final Set<String> unreadablePlayers = new HashSet<>();

    /** Runs long searches, such as {@code /locate}, one at a time and off the tick thread. */
    private final ExecutorService searches =
            Executors.newSingleThreadExecutor(
                    task -> {
                        final Thread thread = new Thread(task, "World search");
                        thread.setDaemon(true);
                        thread.setPriority(Thread.MIN_PRIORITY);
                        return thread;
                    });

    /** Upkeeps run so far: the server's own work, {@value Server#TICKS_PER_SECOND} a second. */
    private final AtomicLong upkeeps = new AtomicLong();

    /** World ticks run so far, for other threads; the clock in {@link #sim} is the truth. */
    private final AtomicLong ticks = new AtomicLong();

    /** The entity in {@link #sim} that holds the {@link WorldClock}. */
    private final long worldEntity;

    /**
     * The frame block changes are stamped with: the frame before the one running until its players
     * have moved, since movement in a frame sees only changes stamped before it.
     */
    private long blockStamp = -1;

    /** Block changes not yet sent, for the frame {@link #pendingStamp}, by chunk. */
    private final Map<ChunkPos, List<int[]>> pendingChanges = new LinkedHashMap<>();

    /** The frame the pending block changes are stamped with. */
    private long pendingStamp = -1;

    /** The blocks of {@link #pendingChanges}, with their states, in the same order. */
    private final Map<ChunkPos, List<Block>> pendingNames = new HashMap<>();

    /**
     * Whether each of {@link #pendingChanges} only opened or closed its block, in the same order.
     */
    private final Map<ChunkPos, List<Boolean>> pendingToggles = new HashMap<>();

    /**
     * Chunks changed since they were generated, which are kept loaded until changes can be saved,
     * since generating them again would lose the changes. Tick thread only.
     */
    private final Set<ChunkPos> edited = new HashSet<>();

    /** Chunks copied since generating, so the generation threads never see a change. */
    private final Set<ChunkPos> owned = new HashSet<>();

    /** Chunks the listeners were told are loaded. Tick thread only. */
    private final Set<ChunkPos> announced = new HashSet<>();

    /** What hears about chunks loading, unloading and changing. */
    private final List<ChunkListener> listeners = new CopyOnWriteArrayList<>();

    /**
     * Hears about the world's chunks, on the tick thread. The chunks it is given are its own: the
     * world never changes them afterward.
     */
    public interface ChunkListener extends AutoCloseable {
        /**
         * A chunk finished loading.
         *
         * @param pos The chunk.
         * @param chunk Its blocks.
         */
        void chunkLoaded(@NonNull ChunkPos pos, @NonNull Chunk chunk);

        /**
         * A loaded chunk was dropped.
         *
         * @param pos The chunk.
         */
        void chunkUnloaded(@NonNull ChunkPos pos);

        /**
         * Blocks changed in a frame.
         *
         * @param chunks Each chunk with a change, as it is after the frame's changes.
         * @param cells Each changed block, as x, y and z.
         */
        void blocksChanged(@NonNull Map<ChunkPos, Chunk> chunks, @NonNull List<int[]> cells);

        /**
         * Blocks only opened or closed in a frame, like doors: their state changed, but not what
         * they are. Told after {@link #blocksChanged} for the same frame, and only about cells that
         * frame didn't otherwise change. Unless a listener says otherwise, these are changes like
         * any other.
         *
         * @param chunks Each chunk with such a change, as it is after the frame's changes.
         * @param cells Each block opened or closed, as x, y and z.
         */
        default void blocksToggled(
                @NonNull Map<ChunkPos, Chunk> chunks, @NonNull List<int[]> cells) {
            blocksChanged(chunks, cells);
        }

        /** Stop, when the world closes. */
        @Override
        default void close() {
            // Nothing to stop
        }
    }

    /**
     * Tell a listener about chunks from now on, and about the chunks already loaded. Closed with
     * the world. Tick thread only, or before the tick thread starts.
     *
     * @param listener The listener.
     */
    public void addListener(@NonNull ChunkListener listener) {
        listeners.add(listener);
        for (ChunkPos pos : announced) {
            loadedChunk(pos).ifPresent(chunk -> listener.chunkLoaded(pos, snapshot(pos, chunk)));
        }
    }

    /**
     * The first listener of a type, such as navigation.
     *
     * @param type The listener's type.
     * @param <T> The type.
     * @return The listener, or empty if none was added.
     */
    public <T extends ChunkListener> Optional<T> listener(@NonNull Class<T> type) {
        for (ChunkListener listener : listeners) {
            if (type.isInstance(listener)) {
                return Optional.of(type.cast(listener));
            }
        }
        return Optional.empty();
    }

    /**
     * A chunk as it is now, that the world won't change.
     *
     * @param pos The chunk.
     * @param chunk The loaded chunk.
     * @return The chunk itself if the world never changes it in place, else a copy.
     */
    private Chunk snapshot(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        return owned.contains(pos) ? chunk.copy() : chunk;
    }

    /**
     * Tell the listeners a chunk finished loading, if it is still loaded and they weren't told
     * already. Tick thread only.
     *
     * @param pos The chunk.
     */
    private void announce(@NonNull ChunkPos pos) {
        final Optional<Chunk> loaded = loadedChunk(pos);
        if (loaded.isEmpty() || !announced.add(pos)) {
            return;
        }
        for (ChunkListener listener : listeners) {
            listener.chunkLoaded(pos, snapshot(pos, loaded.get()));
        }
    }

    /**
     * Whether the world may run faster than normal: only when no one else can join, as in single
     * player. Speeding up costs the server, and every player on it, more.
     */
    private volatile boolean speedUpAllowed = true;

    /** How long the last world frame took, in nanoseconds. */
    private volatile long worldFrameNanos;

    /** How long the last world tick took, in nanoseconds. */
    private volatile long worldTickNanos;

    /** Command frames run so far; the next frame's number. */
    private final AtomicLong frames = new AtomicLong();

    /** The world's clock, in ticks; see {@link WorldTime}. */
    private final AtomicLong time;

    /** The world's weather, from its seed and any forced weather. */
    private volatile Weather weather = new Weather(0, null);

    /** What falls where when it rains, by the world's biomes. */
    private final Weather.Climates climates;

    /** Keeps the loaded chunks' snow. */
    private final ServerSnow snow;

    /**
     * Work for the tick thread, from requests and finished chunks, run before each frame and tick.
     */
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();

    /** Players and anything else simulated in command frames. Tick thread only. */
    private final World sim = new World();

    /** The systems that step {@link #sim} each frame. */
    private final Schedule schedule = PlayerSimulation.schedule();

    /** Players in the world, by id. Tick thread only. */
    private final Map<String, ServerPlayer> players = new LinkedHashMap<>();

    /** How many chunks out from a player's chunk are sent, sideways, see {@link #setViewRadius}. */
    private volatile int viewRadius =
            clampRadius(
                    Integer.getInteger(VIEW_RADIUS_PROPERTY, DEFAULT_VIEW_RADIUS), MAX_VIEW_RADIUS);

    /** How many chunks up and down from a player's chunk are sent, see {@link #setViewRadius}. */
    private volatile int verticalRadius =
            clampRadius(
                    Integer.getInteger(VERTICAL_RADIUS_PROPERTY, DEFAULT_VERTICAL_RADIUS),
                    MAX_VERTICAL_RADIUS);

    /** Inputs recorded with {@code /bot record}, by name, one a frame. Tick thread only. */
    private final Map<String, List<PlayerInput>> recordings = new HashMap<>();

    /** Where a bot's messages go: nowhere, since it has no client. */
    private static final Connection NOWHERE =
            new Connection() {
                @Override
                public void connect() {
                    // Nothing to connect to
                }

                @Override
                public void disconnect() {
                    // Nothing to disconnect from
                }

                @Override
                public boolean isLocal() {
                    return true;
                }

                @Override
                public void receive(@NonNull Request request) {
                    // A bot sends nothing
                }

                @Override
                public void send(@NonNull Request request) {
                    // A bot has no client to tell
                }
            };

    /**
     * Who can sign in to the world: the save's host identity, its accounts and its registration
     * policy.
     *
     * @param host The save's server id and host key.
     * @param accounts The save's accounts.
     * @param registration Who can make an account.
     * @param savesPlayers Whether players' files are read and written in the save.
     * @param permissions The save's permission groups and players' own permissions.
     */
    public record Access(
            @NonNull HostIdentity host,
            @NonNull Accounts accounts,
            @NonNull Registration registration,
            boolean savesPlayers,
            @NonNull PermissionStore permissions) {

        /** The groups every save has: one for each role, each inheriting the one below. */
        public static final Group[] DEFAULT_GROUPS = {
            Group.inheriting(Groups.DEFAULT),
            Group.inheriting(Groups.OPERATOR, Groups.DEFAULT),
            Group.inheriting(Groups.OWNER, Groups.OPERATOR)
        };

        /**
         * Access kept in memory, with a new host key, for tests.
         *
         * @return The access.
         */
        public static Access inMemory() {
            final byte[] id = new byte[SignInProof.SERVER_ID_BYTES];
            new SecureRandom().nextBytes(id);
            return new Access(
                    new HostIdentity(id, Ed25519.generate()),
                    Accounts.inMemory(),
                    Registration.OPEN,
                    false,
                    PermissionStore.inMemory(DEFAULT_GROUPS));
        }
    }

    /**
     * Who can sign in.
     *
     * @return The access.
     */
    @Getter private volatile Access access = Access.inMemory();

    /** Every item's full name. */
    private volatile Set<String> items = Set.of();

    /** Where placed blocks go, and which items place them. */
    private volatile Placing placing = new Placing(Set.of(), Set.of());

    /** What block changes do to the blocks around them; run on the tick thread only. */
    private volatile NeighborUpdates updates;

    /** How many more blocks neighbor updates may check this frame. Tick thread only. */
    private int updateBudget = NeighborUpdates.MAX_UPDATES;

    /** Every item entity. */
    private static final Query ITEM_ENTITIES =
            Query.of(ItemEntities.ITEM, ItemEntities.BODY, ItemEntities.TIMES);

    /** The loaded blocks, as item entities move through them; unloaded chunks are solid. */
    private final BlockView worldBlocks;

    /** The creature kinds, by full name. */
    private volatile Map<String, CreatureKind> creatureKinds = Map.of();

    /** Each creature's behavior, by entity, in the order they were added. Tick thread only. */
    private final Map<Long, BotBehavior> creatures = new LinkedHashMap<>();

    /** The frame each creature last used a door in, by entity. Tick thread only. */
    private final Map<Long, Long> creatureUses = new HashMap<>();

    /** The first world frame each creature that has teleported can teleport again. */
    private final Map<Long, Long> creatureTeleports = new HashMap<>();

    /** How long blocks take to break. */
    private volatile Hardness hardness = new Hardness(Map.of(), Set.of());

    /**
     * While a player holds use, the most frames between telling them their breaking was answered,
     * so a break their client predicted but the server didn't make goes back soon.
     */
    static final int BREAK_ANSWER_FRAMES = 8;

    /** The game mode new players start in. */
    private volatile GameMode defaultGameMode = GameMode.SURVIVAL;

    /**
     * Set the game mode new players start in.
     *
     * @param mode The game mode.
     */
    public void setDefaultGameMode(@NonNull GameMode mode) {
        defaultGameMode = mode;
    }

    /** The node needed to talk in chat. */
    public static final String CHAT_PERMISSION = "lotomation.chat";

    /** What players may do; replaced with the access. */
    private volatile Permissions permissions =
            new Permissions(PermissionPlugin.getRegistry(), access.permissions());

    /** The commands players and the console run. */
    private final ServerCommands commands = new ServerCommands(this);

    /** How many entries {@link #players} has, for other threads. */
    private final AtomicInteger playerCount = new AtomicInteger();

    /** When each chunk was last near a player, in ticks. Tick thread only. */
    private final Map<ChunkPos, Long> lastWanted = new HashMap<>();

    /** The blocks of changed chunks, in the world's regions folder. */
    private final ChunkStore blockStore;

    /** Item entities by the chunk they are in, in the world's entities folder. */
    private final ChunkStore entityStore;

    /** Saved entity chunks read by generation threads, to be spawned on the tick thread. */
    private final Map<ChunkPos, Node> savedEntities = new ConcurrentHashMap<>();

    /**
     * Chunks whose saved entities were spawned, so their item entities are saved with them. Tick
     * thread only.
     */
    private final Set<ChunkPos> entitiesLoaded = new HashSet<>();

    /** Chunks with a saved entity chunk, so emptying them removes it. Tick thread only. */
    private final Set<ChunkPos> entityRecords = new HashSet<>();

    /** Chunks whose saved blocks couldn't be read, so they are never written over. */
    private final Set<ChunkPos> unreadableBlocks = ConcurrentHashMap.newKeySet();

    /** Chunks whose saved entities couldn't be read, so they are never written over. */
    private final Set<ChunkPos> unreadableEntities = ConcurrentHashMap.newKeySet();

    /**
     * Open a world.
     *
     * @param saveFolder The save the world is in.
     * @param worldFolder The world's folder name inside the save.
     * @param generator Makes the world's chunks.
     * @param spawn Where new players start.
     * @param threads How many threads generate chunks.
     * @param time The world's clock, in ticks.
     */
    public ServerWorld(
            @NonNull Path saveFolder,
            @NonNull String worldFolder,
            @NonNull WorldGenerator generator,
            @NonNull SpawnFinder.Spawn spawn,
            int threads,
            long time) {
        this(saveFolder, worldFolder, generator, spawn, threads, time, BlockShapes.of(Map.of()));
    }

    /**
     * Open a world.
     *
     * @param saveFolder The save the world is in.
     * @param worldFolder The world's folder name inside the save.
     * @param generator Makes the world's chunks.
     * @param spawn Where new players start.
     * @param threads How many threads generate chunks.
     * @param time The world's clock, in ticks.
     * @param shapes Each block's shape, for movement. Blocks it doesn't name are full.
     */
    public ServerWorld(
            @NonNull Path saveFolder,
            @NonNull String worldFolder,
            @NonNull WorldGenerator generator,
            @NonNull SpawnFinder.Spawn spawn,
            int threads,
            long time,
            @NonNull BlockShapes shapes) {
        this.shapes = shapes;
        updates = new NeighborUpdates(shapes.table(), placing);
        worldBlocks = new ChunkBlockView(pos -> loadedChunk(pos).orElse(null), shapes);
        this.time = new AtomicLong(time);
        climates = Weather.Climates.of(generator.getWorldType().biomes());
        snow = new ServerSnow(shapes);
        worldEntity = sim.create();
        sim.set(WorldClock.COMPONENT, worldEntity, WorldClock.START);
        this.saveFolder = saveFolder;
        this.worldFolder = worldFolder;
        final Path folder = saveFolder.resolve(Saves.WORLDS_FOLDER).resolve(worldFolder);
        blockStore = new ChunkStore(folder.resolve(ChunkStore.REGIONS_FOLDER));
        entityStore = new ChunkStore(folder.resolve(ChunkStore.ENTITIES_FOLDER));
        this.generator = generator;
        this.spawn = spawn;
        roadsPending.addAll(Saves.readRoadsPending(saveFolder, worldFolder));
        final AtomicInteger routers = new AtomicInteger();
        routing =
                Executors.newFixedThreadPool(
                        Math.max(1, threads / 2),
                        task -> {
                            final Thread thread =
                                    new Thread(task, "Road routing " + routers.incrementAndGet());
                            thread.setDaemon(true);
                            thread.setPriority(Thread.MIN_PRIORITY);
                            return thread;
                        });
        final AtomicInteger count = new AtomicInteger();
        generation =
                new ThreadPoolExecutor(
                        Math.max(1, threads),
                        Math.max(1, threads),
                        0,
                        TimeUnit.MILLISECONDS,
                        new LinkedBlockingQueue<>(),
                        task -> {
                            Thread thread =
                                    new Thread(task, "World generation " + count.incrementAndGet());
                            thread.setDaemon(true);
                            thread.setPriority(Thread.MIN_PRIORITY);
                            return thread;
                        });
    }

    /**
     * How many threads generate chunks when not told: half the logical processors, about one per
     * core where cores run two threads each, less two so the client's render and main threads keep
     * theirs. Threads past one per core load chunks no faster, and only add contention and garbage
     * that stall the render thread: on a 12-core, 24-thread machine, 10 threads load as fast as 22
     * with a third of the frame time spikes.
     *
     * @return The thread count, at least 1.
     */
    public static int defaultThreads() {
        return Math.max(1, Runtime.getRuntime().availableProcessors() / 2 - 2);
    }

    /**
     * A chunk, generating it if it isn't loaded.
     *
     * @param pos The chunk.
     * @return Completes with the chunk once it is ready: as it was saved if it was ever changed,
     *     else generated. Its saved item entities appear on the tick thread once it is ready.
     */
    public CompletableFuture<Chunk> chunk(@NonNull ChunkPos pos) {
        return chunks.computeIfAbsent(
                pos,
                key -> {
                    final CompletableFuture<Chunk> made =
                            CompletableFuture.supplyAsync(() -> generate(key), generation);
                    made.thenRun(
                            () ->
                                    post(
                                            () -> {
                                                announce(key);
                                                spawnSaved(key);
                                                routeRoads(key);
                                            }));
                    made.exceptionally(
                            error -> {
                                post(() -> chunkFailed(key, made));
                                return null;
                            });
                    return made;
                });
    }

    /**
     * Note a chunk that couldn't be loaded, to try it again later rather than at once, since the
     * players near it would otherwise ask for it every tick. Tick thread only.
     *
     * @param pos The chunk.
     * @param failed The failed load.
     */
    private void chunkFailed(@NonNull ChunkPos pos, @NonNull CompletableFuture<Chunk> failed) {
        failedChunks.put(pos, new FailedChunk(failed, upkeeps.get() + CHUNK_RETRY_TICKS));
    }

    /**
     * Forget the chunks whose loading failed long enough ago, so they are loaded again when next
     * asked for. Tick thread only.
     *
     * @param now The current tick.
     */
    private void retryChunks(long now) {
        if (failedChunks.isEmpty()) {
            return;
        }
        final Iterator<Map.Entry<ChunkPos, FailedChunk>> each = failedChunks.entrySet().iterator();
        while (each.hasNext()) {
            final Map.Entry<ChunkPos, FailedChunk> entry = each.next();
            if (now >= entry.getValue().retryAt()) {
                chunks.remove(entry.getKey(), entry.getValue().chunk());
                each.remove();
            }
        }
    }

    /**
     * A chunk, only if it is already loaded.
     *
     * @param pos The chunk.
     * @return The chunk, or empty if it isn't loaded or is still being generated.
     */
    public Optional<Chunk> loadedChunk(@NonNull ChunkPos pos) {
        CompletableFuture<Chunk> chunk = chunks.get(pos);
        if (chunk == null || !chunk.isDone() || chunk.isCompletedExceptionally()) {
            return Optional.empty();
        }
        return Optional.of(chunk.join());
    }

    /**
     * Drop a chunk, saving its blocks if they changed and its item entities. Asking for it again
     * loads it as it was. Tick thread only.
     *
     * @param pos The chunk.
     * @return Whether it was loaded or being generated.
     */
    public boolean unload(@NonNull ChunkPos pos) {
        if (!chunks.containsKey(pos)) {
            return false;
        }
        saveBlocks(pos);
        withoutRoads.remove(pos);
        if (entitiesLoaded.remove(pos)) {
            final List<Long> items = itemsByChunk().getOrDefault(pos, List.of());
            saveEntities(pos, items);
            items.forEach(sim::destroy);
        }
        final CompletableFuture<Chunk> chunk = chunks.remove(pos);
        chunk.cancel(false);
        edited.remove(pos);
        owned.remove(pos);
        if (announced.remove(pos)) {
            for (ChunkListener listener : listeners) {
                listener.chunkUnloaded(pos);
            }
        }
        return true;
    }

    /**
     * How many chunks are loaded or being generated.
     *
     * @return The count.
     */
    public int loadedChunkCount() {
        return chunks.size();
    }

    /**
     * The world's clock.
     *
     * @return The time, in ticks; see {@link WorldTime}.
     */
    public long getTime() {
        return time.get();
    }

    /**
     * Set the world's clock, telling every player at once. Tick thread only.
     *
     * @param newTime The time, in ticks; see {@link WorldTime}.
     */
    public void setTime(long newTime) {
        time.set(newTime);
        sendTime();
    }

    /**
     * The world's weather.
     *
     * @return The weather.
     */
    public Weather getWeather() {
        return weather;
    }

    /**
     * What falls where when it rains.
     *
     * @return The climates.
     */
    public Weather.Climates getClimates() {
        return climates;
    }

    /**
     * Set the world's weather, telling every player. Tick thread only, once players are in.
     *
     * @param newWeather The weather.
     */
    public void setWeather(@NonNull Weather newWeather) {
        weather = newWeather;
        final WeatherUpdate update = WeatherUpdate.of(newWeather, climates);
        for (ServerPlayer player : players.values()) {
            player.getConnection().send(update);
        }
    }

    /**
     * Give a chunk new snow levels and tell the players who have it. The chunk is copied, so a
     * player waiting for it gets it encoded again with the new levels. Tick thread only.
     *
     * @param pos The chunk.
     * @param levels Its new levels, in layout order.
     * @param save Whether the chunk must be saved for them.
     */
    void setSnow(@NonNull ChunkPos pos, byte @NonNull [] levels, boolean save) {
        final Optional<Chunk> loaded = loadedChunk(pos);
        if (loaded.isEmpty()) {
            return;
        }
        final Chunk chunk = loaded.get().copy();
        chunk.setSnowLevels(levels);
        chunks.put(pos, CompletableFuture.completedFuture(chunk));
        owned.add(pos);
        if (save) {
            edited.add(pos);
        }
        final SnowLevels update =
                new SnowLevels(pos.x(), pos.y(), pos.z(), ChunkCodec.encodeFills(chunk));
        for (ServerPlayer player : players.values()) {
            if (!player.isBot() && player.sent.contains(pos)) {
                player.getConnection().send(update);
            }
        }
    }

    /** Send every player the world's clock and how fast it runs. Tick thread only. */
    private void sendTime() {
        final TimeUpdate update = timeUpdate();
        for (ServerPlayer player : players.values()) {
            player.getConnection().send(update);
        }
    }

    /**
     * The world's clock and how fast it runs, for a client. Tick thread only.
     *
     * @return The update.
     */
    private TimeUpdate timeUpdate() {
        return new TimeUpdate(time.get(), clock().effectiveRate());
    }

    /**
     * How many world ticks have run.
     *
     * @return The tick count.
     */
    public long getTicks() {
        return ticks.get();
    }

    /**
     * How fast the world runs and how far it has run. Tick thread only.
     *
     * @return The clock.
     */
    public WorldClock clock() {
        return sim.get(WorldClock.COMPONENT, worldEntity);
    }

    /**
     * Change how fast the world runs, from the next command frame, and tell every player. Tick
     * thread only.
     *
     * @param newClock The clock.
     */
    public void setClock(@NonNull WorldClock newClock) {
        sim.set(WorldClock.COMPONENT, worldEntity, newClock);
        sendTime();
    }

    /**
     * Whether the world may run faster than normal, as only single player may.
     *
     * @return True if it may.
     */
    public boolean isSpeedUpAllowed() {
        return speedUpAllowed;
    }

    /**
     * Allow or forbid running the world faster than normal. The server forbids it once others can
     * join.
     *
     * @param allowed True to allow it.
     */
    public void setSpeedUpAllowed(boolean allowed) {
        speedUpAllowed = allowed;
    }

    /**
     * How long the last world frame took, without its tick.
     *
     * @return The time, in nanoseconds.
     */
    public long getWorldFrameNanos() {
        return worldFrameNanos;
    }

    /**
     * How long the last world tick took.
     *
     * @return The time, in nanoseconds.
     */
    public long getWorldTickNanos() {
        return worldTickNanos;
    }

    /**
     * Change a block in a loaded chunk, then what that does to the blocks around it (support lost,
     * stair corners), and tell the players who have those chunks at the end of the frame. Changes
     * made before a frame's players move are stamped with the frame before, since that movement
     * already sees them. Tick thread only.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param given The new block.
     * @return False if the chunk isn't loaded, so nothing changed.
     */
    public boolean setBlock(int x, int y, int z, @NonNull Block given) {
        if (!put(x, y, z, given)) {
            return false;
        }
        updates.changed(x, y, z);
        runUpdates();
        return true;
    }

    /**
     * Change several blocks together, as one change: each is made before any neighbor update runs,
     * so a door's two halves go in at once. Tick thread only.
     *
     * @param changes The blocks and where they go.
     * @return False if a chunk isn't loaded; the blocks in loaded chunks are still changed.
     */
    public boolean setBlocks(@NonNull List<Placing.Change> changes) {
        boolean all = true;
        for (Placing.Change change : changes) {
            if (put(change.x(), change.y(), change.z(), change.block())) {
                updates.changed(change.x(), change.y(), change.z());
            } else {
                all = false;
            }
        }
        runUpdates();
        return all;
    }

    /**
     * Open or close a door, both its halves and the other door of a double door, as a player or a
     * creature does. Only its {@code open} state changes, so listeners are told it was toggled
     * ({@link ChunkListener#blocksToggled}), and nothing around it is updated, since a door's thin
     * panel holds nothing up either way. Tick thread only.
     *
     * @param x Either half's x.
     * @param y Its y.
     * @param z Its z.
     * @param open Whether to open it, or close it.
     * @return True if anything changed; false if it isn't a door, its chunk isn't loaded, or it
     *     already was that way.
     */
    public boolean setDoorOpen(int x, int y, int z, boolean open) {
        return toggle(placing.getDoors().opened(x, y, z, open, this::loadedBlock));
    }

    /**
     * Open a closed door or close an open one, as {@link #setDoorOpen}. Tick thread only.
     *
     * @param x Either half's x.
     * @param y Its y.
     * @param z Its z.
     * @return True if anything changed; false if it isn't a door or its chunk isn't loaded.
     */
    public boolean toggleDoor(int x, int y, int z) {
        return toggle(placing.getDoors().toggled(x, y, z, this::loadedBlock));
    }

    /**
     * Whether a door is open. Tick thread only.
     *
     * @param x Either half's x.
     * @param y Its y.
     * @param z Its z.
     * @return True if it is open; false if it is closed, isn't a door, or isn't loaded.
     */
    public boolean doorOpen(int x, int y, int z) {
        return placing.getDoors().isOpen(loadedBlock(x, y, z));
    }

    /**
     * Make changes that only open or close blocks.
     *
     * @param changes The changes.
     * @return True if any was made.
     */
    private boolean toggle(List<Placing.Change> changes) {
        boolean any = false;
        for (Placing.Change change : changes) {
            any |= put(change.x(), change.y(), change.z(), change.block(), true);
        }
        return any;
    }

    /**
     * Run the neighbor updates waiting, within what is left of the frame's budget: blocks that lost
     * their support break and drop their items, stairs take their corners. Tick thread only.
     */
    private void runUpdates() {
        if (updates.idle() || updateBudget <= 0) {
            return;
        }
        updateBudget -=
                updates.run(
                        new NeighborUpdates.Blocks() {
                            @Override
                            public Block block(int x, int y, int z) {
                                return loadedBlock(x, y, z);
                            }

                            @Override
                            public void set(int x, int y, int z, @NonNull Block block) {
                                put(x, y, z, block);
                            }
                        },
                        updateBudget,
                        change -> {
                            final String name = change.before().getName();
                            if (change.broke() && items.contains(name)) {
                                dropBlock(name, change.x(), change.y(), change.z());
                            }
                        });
    }

    /**
     * The block at a position in the loaded world. Tick thread only.
     *
     * @param x The block's x.
     * @param y Its y.
     * @param z Its z.
     * @return The block, or null if its chunk isn't loaded.
     */
    private Block loadedBlock(int x, int y, int z) {
        return loadedChunk(ChunkPos.containing(x, y, z))
                .map(
                        chunk ->
                                chunk.getBlock(
                                        Math.floorMod(
                                                x, com.ikalagaming.factory.world.World.CHUNK_SIZE),
                                        Math.floorMod(
                                                y, com.ikalagaming.factory.world.World.CHUNK_SIZE),
                                        Math.floorMod(
                                                z, com.ikalagaming.factory.world.World.CHUNK_SIZE)))
                .orElse(null);
    }

    /**
     * Change one block, sending the change to players with its chunk, without changing the blocks
     * around it. Tick thread only.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param given The new block.
     * @return False if the chunk isn't loaded, so nothing changed.
     */
    private boolean put(int x, int y, int z, @NonNull Block given) {
        return put(x, y, z, given, false);
    }

    /**
     * Change one block, sending the change to players with its chunk, without changing the blocks
     * around it. Tick thread only.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param given The new block.
     * @param toggle Whether it only opens or closes the block, which listeners are told apart.
     * @return False if the chunk isn't loaded, so nothing changed.
     */
    private boolean put(int x, int y, int z, @NonNull Block given, boolean toggle) {
        // Every state value written out, so equal states make equal blocks in the palette
        final Block block = shapes.table().canonical(given);
        final ChunkPos pos = ChunkPos.containing(x, y, z);
        final Optional<Chunk> loaded = loadedChunk(pos);
        if (loaded.isEmpty()) {
            return false;
        }
        Chunk chunk = loaded.get();
        final int inX = Math.floorMod(x, com.ikalagaming.factory.world.World.CHUNK_SIZE);
        final int inY = Math.floorMod(y, com.ikalagaming.factory.world.World.CHUNK_SIZE);
        final int inZ = Math.floorMod(z, com.ikalagaming.factory.world.World.CHUNK_SIZE);
        if (chunk.getBlock(inX, inY, inZ).equals(block)) {
            return true;
        }
        if (owned.add(pos)) {
            // The generation thread that made it may still be encoding it, so change a copy
            chunk = chunk.copy();
            chunks.put(pos, CompletableFuture.completedFuture(chunk));
        }
        chunk.setBlock(inX, inY, inZ, block);
        edited.add(pos);
        ItemEntities.wake(sim, x, y, z);
        if (blockStamp != pendingStamp) {
            flushBlockChanges();
            pendingStamp = blockStamp;
        }
        pendingChanges.computeIfAbsent(pos, key -> new ArrayList<>()).add(new int[] {x, y, z});
        pendingNames.computeIfAbsent(pos, key -> new ArrayList<>()).add(block);
        pendingToggles.computeIfAbsent(pos, key -> new ArrayList<>()).add(toggle);
        return true;
    }

    /**
     * The block a name means: a block's full name, or the part after its namespace when only one
     * block has it, such as {@code stone}; {@code air} is air.
     *
     * @param name What was typed.
     * @return The block's full name, or empty if no block has it.
     */
    public Optional<String> blockNamed(@NonNull String name) {
        final String wanted = name.strip().toLowerCase(java.util.Locale.ROOT);
        if (shapes.contains(wanted)) {
            return Optional.of(wanted);
        }
        if (wanted.contains(":")) {
            return Optional.empty();
        }
        final List<String> matches =
                shapes.names().stream()
                        .filter(full -> full.substring(full.indexOf(':') + 1).equals(wanted))
                        .toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    /**
     * A block in a state, as {@code /setblock} takes it.
     *
     * @param name The block's full name.
     * @param values Its state values, like {@code facing=east,half=top}; keys left out take their
     *     defaults.
     * @return The block.
     * @throws IllegalArgumentException If the block has no such key or value.
     */
    public Block blockInState(@NonNull String name, @NonNull String values) {
        return shapes.table().block(name, values);
    }

    /**
     * An item by its full name, or by its name without the namespace when only one item has it.
     *
     * @param name The name as typed.
     * @return The item's full name, or empty if there is no such item or more than one.
     */
    public Optional<String> itemNamed(@NonNull String name) {
        final String wanted = name.strip().toLowerCase(java.util.Locale.ROOT);
        if (items.contains(wanted)) {
            return Optional.of(wanted);
        }
        if (wanted.contains(":")) {
            return Optional.empty();
        }
        final List<String> matches =
                items.stream()
                        .filter(full -> full.substring(full.indexOf(':') + 1).equals(wanted))
                        .toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    /** Send each player the pending block changes in chunks they have. Tick thread only. */
    private void flushBlockChanges() {
        if (pendingChanges.isEmpty()) {
            return;
        }
        tellListeners();
        for (ServerPlayer player : players.values()) {
            BlockChanges message = null;
            for (Map.Entry<ChunkPos, List<int[]>> entry : pendingChanges.entrySet()) {
                if (!player.sent.contains(entry.getKey())) {
                    continue;
                }
                if (message == null) {
                    message = new BlockChanges(pendingStamp);
                }
                final List<Block> blocks = pendingNames.get(entry.getKey());
                for (int i = 0; i < entry.getValue().size(); ++i) {
                    final int[] at = entry.getValue().get(i);
                    final Block block = blocks.get(i);
                    final int id = shapes.table().id(block);
                    message.add(
                            at[0],
                            at[1],
                            at[2],
                            block.getName(),
                            id == StateTable.UNKNOWN ? "" : shapes.table().text(id));
                }
            }
            if (message != null) {
                player.getConnection().send(message);
            }
        }
        pendingChanges.clear();
        pendingNames.clear();
        pendingToggles.clear();
    }

    /**
     * How many command frames have run.
     *
     * @return The frame count, which is also the number of the next frame.
     */
    public long getFrames() {
        return frames.get();
    }

    /**
     * Run something on the tick thread, before the next frame or tick, whichever comes first. Safe
     * from any thread.
     *
     * @param task The work.
     */
    public void post(@NonNull Runnable task) {
        tasks.add(task);
    }

    /**
     * Set who can sign in, before anyone connects.
     *
     * @param newAccess The access.
     */
    public void setAccess(@NonNull Access newAccess) {
        access = newAccess;
        permissions = new Permissions(PermissionPlugin.getRegistry(), newAccess.permissions());
    }

    /**
     * Set which items exist, so players can only take or point hotbars at those. Before anyone
     * joins.
     *
     * @param names Every item's full name.
     */
    public void setItems(@NonNull Collection<String> names) {
        items = Set.copyOf(names);
    }

    /**
     * Set the rules for placing blocks: which items place them and what they replace. Before anyone
     * joins; until then nothing can be placed.
     *
     * @param rules The rules.
     */
    public void setPlacing(@NonNull Placing rules) {
        placing = rules;
        updates = new NeighborUpdates(shapes.table(), rules);
    }

    /**
     * Set how long blocks take to break. Before anyone joins; until then nothing can be broken.
     *
     * @param times The times.
     */
    public void setHardness(@NonNull Hardness times) {
        hardness = times;
    }

    /**
     * Every item's full name, as {@link #setItems} gave them.
     *
     * @return The names.
     */
    public Set<String> items() {
        return items;
    }

    /**
     * What players may do, from the declared nodes and the save's groups.
     *
     * @return The permissions.
     */
    public Permissions permissions() {
        return permissions;
    }

    /**
     * Who a player is for permissions: an operator if their role is, in their role's group.
     *
     * @param player The player.
     * @return The subject.
     */
    public static Subject subjectFor(@NonNull ServerPlayer player) {
        final Accounts.Account account = player.getAccount();
        return new Subject(
                account.id(), account.role().isOperator(), List.of(Groups.of(account.role())));
    }

    /**
     * Run a long search off the tick thread, after any searches already running. Post the answer
     * back with {@link #post} to act on it.
     *
     * @param work The search.
     * @param <T> What it finds.
     * @return What it finds, once it is done.
     */
    public <T> CompletableFuture<T> search(@NonNull Supplier<T> work) {
        return CompletableFuture.supplyAsync(work, searches);
    }

    /**
     * The commands players and the console run.
     *
     * @return The commands.
     */
    public ServerCommands commands() {
        return commands;
    }

    /**
     * Send a player a line of chat. Tick thread only.
     *
     * @param player The player.
     * @param text The line.
     */
    public void tell(@NonNull ServerPlayer player, @NonNull ChatText text) {
        player.getConnection().send(ChatMessage.of(text));
    }

    /**
     * Send everyone a line of chat, and log it. Tick thread only.
     *
     * @param text The line.
     */
    public void broadcast(@NonNull ChatText text) {
        log.info("[Chat] {}", text.plain());
        for (ServerPlayer player : players.values()) {
            tell(player, text);
        }
    }

    /**
     * A player says something, or runs a command. Tick thread only.
     *
     * @param player The player.
     * @param text What they typed.
     */
    void chat(@NonNull ServerPlayer player, @NonNull String text) {
        final String line = text.strip();
        if (line.isEmpty()) {
            return;
        }
        if (line.startsWith("/")) {
            commands.dispatch(new PlayerSender(this, player), line);
            return;
        }
        if (!permissions.has(subjectFor(player), CHAT_PERMISSION)) {
            tell(player, ChatText.of("You can't talk in chat here.", ChatText.RED));
            return;
        }
        broadcast(nameTag(player).append(line, ChatText.DEFAULT));
    }

    /**
     * How a player's name starts their lines: their role's title in its color, then their name.
     *
     * @param player The player.
     * @return The start of the line.
     */
    static ChatText nameTag(@NonNull ServerPlayer player) {
        return switch (player.getAccount().role()) {
            case OWNER ->
                    ChatText.of("[Owner] ", ChatText.GOLD)
                            .append("<" + player.getName() + "> ", ChatText.DEFAULT);
            case OPERATOR ->
                    ChatText.of("[Op] ", ChatText.AQUA)
                            .append("<" + player.getName() + "> ", ChatText.DEFAULT);
            case PLAYER -> ChatText.of("<" + player.getName() + "> ");
        };
    }

    /** A player as the sender of a command. */
    private record PlayerSender(@NonNull ServerWorld world, @NonNull ServerPlayer player)
            implements CommandSender {
        @Override
        public String name() {
            return player.getName();
        }

        @Override
        public Subject subject() {
            return subjectFor(player);
        }

        @Override
        public void reply(@NonNull ChatText text) {
            world.tell(player, text);
        }
    }

    /**
     * Add a player with a throwaway account, for tests. Tick thread only.
     *
     * @param name The name the player joins as.
     * @param connection Sends requests to the player's client.
     * @return The player.
     */
    ServerPlayer join(@NonNull String name, @NonNull Connection connection) {
        return join(
                new Accounts.Account(
                        UUID.randomUUID().toString(),
                        name,
                        new byte[0],
                        Accounts.Role.PLAYER,
                        false,
                        false,
                        0),
                connection);
    }

    /**
     * Find a player who is in the world, by account id. Tick thread only.
     *
     * @param accountId The account id.
     * @return The player, or null if they aren't here.
     */
    ServerPlayer player(@NonNull String accountId) {
        return players.get(accountId);
    }

    /**
     * Add a signed-in player where they left off, or at the spawn the first time, and tell their
     * client it joined. Tick thread only.
     *
     * @param account The player's account.
     * @param connection Sends requests to the player's client.
     * @return The player.
     */
    ServerPlayer join(@NonNull Accounts.Account account, @NonNull Connection connection) {
        return join(account, connection, null);
    }

    /**
     * Add a player where they left off, or at the spawn the first time, and tell their client it
     * joined. Tick thread only.
     *
     * @param account The player's account.
     * @param connection Sends requests to the player's client.
     * @param bot What a fake player does, or null for a real one.
     * @return The player.
     */
    private ServerPlayer join(
            @NonNull Accounts.Account account, @NonNull Connection connection, BotBehavior bot) {
        final long entity = sim.create();
        double startX = spawn.x() + HALF_BLOCK;
        double startY = spawn.y();
        double startZ = spawn.z() + HALF_BLOCK;
        float yaw = 0;
        float pitch = 0;
        GameMode gameMode = defaultGameMode;
        Appearance appearance = Appearance.of(DEFAULT_DESIGN);
        final Optional<PlayerFiles.PlayerData> saved =
                savedPlayer(account.id()).filter(data -> data.world().equals(worldFolder));
        if (saved.isPresent()) {
            startX = saved.get().x();
            startY = saved.get().y();
            startZ = saved.get().z();
            yaw = saved.get().yaw();
            pitch = saved.get().pitch();
            gameMode = GameMode.named(saved.get().gameMode()).orElse(defaultGameMode);
            if (saved.get().appearance() != null) {
                appearance = saved.get().appearance();
            }
        }
        final ServerPlayer player =
                new ServerPlayer(account, connection, entity, startX, startY, startZ);
        player.bot = bot;
        if (saved.isPresent()) {
            saved.get().inventory().forEach(player.inventory::set);
            player.hotbars.setAll(saved.get().hotbars());
        }
        sim.set(
                PlayerSimulation.MOVEMENT,
                entity,
                Movement.at(
                        MoveMode.WALKING,
                        Math.round(startX * Fixed.ONE),
                        Math.round(startY * Fixed.ONE),
                        Math.round(startZ * Fixed.ONE)));
        sim.set(PlayerSimulation.INPUT, entity, PlayerInput.NONE);
        sim.set(PlayerSimulation.GAME_MODE, entity, gameMode);
        sim.set(Appearance.COMPONENT, entity, appearance);
        sim.set(Breaking.STATE, entity, Breaking.State.NONE);
        sim.set(
                Breaking.TIMES,
                entity,
                (x, y, z, mode) -> {
                    final String name = sentBlockName(player, x, y, z);
                    return name == null ? Breaking.Times.CANNOT : hardness.millis(name, mode);
                });
        sim.set(
                PlayerSimulation.BLOCKS,
                entity,
                new ChunkBlockView(pos -> sentChunk(player, pos), shapes));
        players.put(player.getId(), player);
        playerCount.set(countPeople());
        connection.send(
                new Joined(
                        player.getId(),
                        player.getX(),
                        player.getY(),
                        player.getZ(),
                        (float) Math.toRadians(yaw),
                        (float) Math.toRadians(pitch),
                        viewRadius,
                        verticalRadius,
                        frames.get(),
                        gameMode.ordinal(),
                        entity));
        connection.send(timeUpdate());
        connection.send(WeatherUpdate.of(weather, climates));
        player.inventory.takeChanged();
        connection.send(InventoryUpdate.of(true, player.inventory.entries(), player.hotbars.all()));
        broadcast(ChatText.of(account.username() + " joined the game", ChatText.YELLOW));
        log.info(
                "{} joined at {}, {}, {}",
                account.username(),
                player.getX(),
                player.getY(),
                player.getZ());
        return player;
    }

    /**
     * What was last saved of a player, even if it hasn't reached the disk. Tick thread only.
     *
     * @param accountId Their account.
     * @return It, or empty if they are new, their file was damaged, or players aren't saved.
     */
    private Optional<PlayerFiles.PlayerData> savedPlayer(@NonNull String accountId) {
        if (!access.savesPlayers()) {
            return Optional.empty();
        }
        final PlayerFiles.PlayerData unsaved = unsavedPlayers.get(accountId);
        if (unsaved != null) {
            return Optional.of(unsaved);
        }
        try {
            final Optional<PlayerFiles.PlayerData> read = PlayerFiles.read(saveFolder, accountId);
            unreadablePlayers.remove(accountId);
            return read;
        } catch (IOException e) {
            unreadablePlayers.add(accountId);
            log.error("Could not read the player file of {}; it won't be saved", accountId, e);
            return Optional.empty();
        }
    }

    /**
     * A chunk as a player's movement sees it: only once it has been sent to them, so that the
     * server and their client agree that the chunks beyond are solid. Tick thread only.
     *
     * @param player The player.
     * @param pos The chunk.
     * @return The chunk, or null if the player hasn't been sent it.
     */
    private Chunk sentChunk(@NonNull ServerPlayer player, @NonNull ChunkPos pos) {
        if (!player.sent.contains(pos)) {
            return null;
        }
        final CompletableFuture<Chunk> chunk = chunks.get(pos);
        return chunk == null || !chunk.isDone() || chunk.isCompletedExceptionally()
                ? null
                : chunk.getNow(null);
    }

    /**
     * Remove a player whose client left, and everything simulated for them. Tick thread only.
     *
     * @param player The player.
     */
    void leave(@NonNull ServerPlayer player) {
        if (players.remove(player.getId()) == null) {
            return;
        }
        savePlayer(player);
        playerCount.set(countPeople());
        sim.destroy(player.getEntity());
        log.info("{} left", player.getName());
        broadcast(ChatText.of(player.getName() + " left the game", ChatText.YELLOW));
    }

    /**
     * Save a player's file: where they are, which way they face and what they carry. Writing
     * happens in the background. Tick thread only, or after it stopped.
     *
     * @param player The player.
     */
    private void savePlayer(@NonNull ServerPlayer player) {
        if (!access.savesPlayers()
                || player.isBot()
                || unreadablePlayers.contains(player.getId())) {
            return;
        }
        final Movement movement = sim.get(PlayerSimulation.MOVEMENT, player.getEntity());
        final float yaw = movement == null ? 0 : (float) (movement.yaw() * 360.0 / Angle.TURN);
        final float pitch = movement == null ? 0 : (float) (movement.pitch() * 360.0 / Angle.TURN);
        unsavedPlayers.put(
                player.getId(),
                new PlayerFiles.PlayerData(
                        player.getId(),
                        worldFolder,
                        player.getX(),
                        player.getY(),
                        player.getZ(),
                        yaw,
                        pitch,
                        gameMode(player).id(),
                        sim.get(Appearance.COMPONENT, player.getEntity()),
                        player.inventory.entries(),
                        player.hotbars.all()));
        // Every one waiting, so any that failed before are tried again
        saver.execute(this::writePlayers);
    }

    /** Write the players' files that aren't on disk yet. Saver thread, or once it stopped. */
    private void writePlayers() {
        for (PlayerFiles.PlayerData data : List.copyOf(unsavedPlayers.values())) {
            try {
                PlayerFiles.write(saveFolder, data);
                unsavedPlayers.remove(data.accountId(), data);
            } catch (IOException e) {
                log.warn("Could not save the player file of {}", data.accountId(), e);
            }
        }
    }

    /**
     * A player's game mode. Tick thread only.
     *
     * @param player The player.
     * @return Their game mode.
     */
    public GameMode gameMode(@NonNull ServerPlayer player) {
        final GameMode mode = sim.get(PlayerSimulation.GAME_MODE, player.getEntity());
        return mode == null ? defaultGameMode : mode;
    }

    /**
     * Change a player's game mode from the next frame. Their client learns it from the next state
     * it gets. Tick thread only.
     *
     * @param player The player.
     * @param mode The game mode.
     */
    public void setGameMode(@NonNull ServerPlayer player, @NonNull GameMode mode) {
        sim.set(PlayerSimulation.GAME_MODE, player.getEntity(), mode);
        log.info("{} is now in {} mode", player.getName(), mode.id());
    }

    /**
     * How many real players are in the world, leaving out bots. Tick thread only.
     *
     * @return The count.
     */
    private int countPeople() {
        int count = 0;
        for (ServerPlayer player : players.values()) {
            if (!player.isBot()) {
                ++count;
            }
        }
        return count;
    }

    /**
     * Where a player is and how they move. Tick thread only.
     *
     * @param player The player.
     * @return Their movement.
     */
    public Movement movement(@NonNull ServerPlayer player) {
        return sim.get(PlayerSimulation.MOVEMENT, player.getEntity());
    }

    /**
     * A player's movement, by name. Tick thread only.
     *
     * @param name Their name.
     * @return Their movement, or null if no player has that name.
     */
    private Movement movementOf(@NonNull String name) {
        final ServerPlayer player = playerNamed(name);
        return player == null ? null : sim.get(PlayerSimulation.MOVEMENT, player.getEntity());
    }

    /**
     * A player in the world by name, ignoring case; real players before bots. Tick thread only.
     *
     * @param name Their name.
     * @return The player, or null if there is none.
     */
    ServerPlayer playerNamed(@NonNull String name) {
        ServerPlayer found = null;
        for (ServerPlayer player : players.values()) {
            if (player.getName().equalsIgnoreCase(name)) {
                if (!player.isBot()) {
                    return player;
                }
                found = player;
            }
        }
        return found;
    }

    /**
     * Add a fake player in front of another, facing them, or at the spawn, standing still. It runs
     * like any player, with its inputs from its behavior instead of a client, and is never saved.
     * Tick thread only.
     *
     * @param name Its name.
     * @param appearance How it looks.
     * @param near A player to put it beside, or null for the spawn.
     * @return The bot.
     * @throws IllegalArgumentException If a player already has the name.
     */
    ServerPlayer addBot(@NonNull String name, @NonNull Appearance appearance, ServerPlayer near) {
        if (playerNamed(name) != null) {
            throw new IllegalArgumentException("A player is already named " + name);
        }
        final ServerPlayer bot =
                join(
                        new Accounts.Account(
                                UUID.randomUUID().toString(),
                                name,
                                new byte[0],
                                Accounts.Role.PLAYER,
                                false,
                                false,
                                0),
                        NOWHERE,
                        BotBehavior.idle());
        setAppearance(bot, appearance);
        if (near != null) {
            // In front of the player, facing them
            final Movement there = sim.get(PlayerSimulation.MOVEMENT, near.getEntity());
            final double radians = there.yaw() * 2 * Math.PI / Angle.TURN;
            teleport(
                    bot,
                    near.getX() + BOT_DISTANCE * Math.sin(radians),
                    near.getY(),
                    near.getZ() - BOT_DISTANCE * Math.cos(radians));
            setGameMode(bot, gameMode(near));
            final Movement placed = sim.get(PlayerSimulation.MOVEMENT, bot.getEntity());
            sim.set(
                    PlayerSimulation.MOVEMENT,
                    bot.getEntity(),
                    new Movement(
                            placed.mode(),
                            placed.x(),
                            placed.y(),
                            placed.z(),
                            0,
                            0,
                            0,
                            Angle.wrap((long) there.yaw() + Angle.HALF),
                            0,
                            placed.onGround()));
        }
        return bot;
    }

    /**
     * Use these creature kinds, replacing any from before. Tick thread, or before the world runs.
     *
     * @param kinds The kinds.
     */
    public void setCreatureKinds(@NonNull Collection<CreatureKind> kinds) {
        final Map<String, CreatureKind> byName = new LinkedHashMap<>();
        for (CreatureKind kind : kinds) {
            byName.put(kind.name(), kind);
        }
        creatureKinds = Map.copyOf(byName);
    }

    /**
     * A creature kind by its full name, or by its name without the namespace when only one kind has
     * it.
     *
     * @param name The name as typed.
     * @return The kind, or empty if there is no such kind or more than one.
     */
    public Optional<CreatureKind> creatureKindNamed(@NonNull String name) {
        final String wanted = name.strip().toLowerCase(java.util.Locale.ROOT);
        final CreatureKind exact = creatureKinds.get(wanted);
        if (exact != null) {
            return Optional.of(exact);
        }
        if (wanted.contains(":")) {
            return Optional.empty();
        }
        final List<CreatureKind> matches =
                creatureKinds.values().stream()
                        .filter(
                                kind ->
                                        kind.name()
                                                .substring(kind.name().indexOf(':') + 1)
                                                .equals(wanted))
                        .toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    /**
     * Add a creature, standing still. It steps in world frames, with its inputs from its behavior,
     * idle to start with, and is never saved. Tick thread only.
     *
     * @param kind Its kind.
     * @param x The x of its feet, in meters.
     * @param y The y of its feet, in meters.
     * @param z The z of its feet, in meters.
     * @param yaw Which way it faces.
     * @return Its entity.
     */
    public long addCreature(@NonNull CreatureKind kind, double x, double y, double z, int yaw) {
        final long entity = sim.create();
        sim.set(
                Creatures.CREATURE,
                entity,
                new Creature(kind.name(), kind.body(), kind.movement().gait()));
        sim.set(
                PlayerSimulation.MOVEMENT,
                entity,
                new Movement(
                        MoveMode.WALKING,
                        Math.round(x * Fixed.ONE),
                        Math.round(y * Fixed.ONE),
                        Math.round(z * Fixed.ONE),
                        0,
                        0,
                        0,
                        Angle.wrap(yaw),
                        0,
                        false));
        sim.set(PlayerSimulation.INPUT, entity, new PlayerInput(0, Angle.wrap(yaw), 0));
        creatures.put(entity, BotBehavior.idle());
        return entity;
    }

    /**
     * Remove a creature. Tick thread only.
     *
     * @param entity Its entity.
     * @return Whether there was such a creature.
     */
    public boolean removeCreature(long entity) {
        if (creatures.remove(entity) == null) {
            return false;
        }
        creatureUses.remove(entity);
        creatureTeleports.remove(entity);
        sim.destroy(entity);
        return true;
    }

    /**
     * The creatures. Tick thread only.
     *
     * @return Their entities, in the order they were added.
     */
    public List<Long> creatures() {
        return List.copyOf(creatures.keySet());
    }

    /**
     * Give a creature something to do. Tick thread only.
     *
     * @param entity Its entity.
     * @param behavior What it does, making its input each world frame.
     * @return Whether there was such a creature.
     */
    public boolean steerCreature(long entity, @NonNull BotBehavior behavior) {
        if (!creatures.containsKey(entity)) {
            return false;
        }
        creatures.put(entity, behavior);
        return true;
    }

    /**
     * What a creature is doing. Tick thread only.
     *
     * @param entity Its entity.
     * @return Its behavior, or null if there is no such creature.
     */
    public BotBehavior creatureBehavior(long entity) {
        return creatures.get(entity);
    }

    /**
     * A creature's kind, body and gait. Tick thread only.
     *
     * @param entity Its entity.
     * @return The creature, or null if there is no such creature.
     */
    public Creature creature(long entity) {
        return creatures.containsKey(entity) ? sim.get(Creatures.CREATURE, entity) : null;
    }

    /**
     * Where a creature is and how it moves. Tick thread only.
     *
     * @param entity Its entity.
     * @return Its movement, or null if there is no such creature.
     */
    public Movement creatureMovement(long entity) {
        return creatures.containsKey(entity) ? sim.get(PlayerSimulation.MOVEMENT, entity) : null;
    }

    /**
     * Give each creature where the world is simulated its input from its behavior, then step them
     * all. Part of a world frame. Tick thread only.
     */
    private void stepCreatures() {
        final long frame = frames.get();
        for (Map.Entry<Long, BotBehavior> entry : creatures.entrySet()) {
            final long entity = entry.getKey();
            final Movement movement = sim.get(PlayerSimulation.MOVEMENT, entity);
            if (!simulatedAt(
                    Fixed.block(movement.x()),
                    Fixed.block(movement.y()),
                    Fixed.block(movement.z()))) {
                continue;
            }
            sim.set(
                    PlayerSimulation.INPUT,
                    entity,
                    entry.getValue().input(frame, movement, this::movementOf).sanitized());
            final TeleportRequest teleport = entry.getValue().teleport();
            if (teleport != null) {
                teleportCreature(entity, teleport, frame);
            }
        }
        Creatures.step(sim, worldBlocks, this::simulatedAt);
        for (long entity : creatures.keySet()) {
            if (sim.get(PlayerSimulation.INPUT, entity).held(PlayerInput.PLACE)) {
                useDoor(entity, frame);
            }
        }
    }

    /**
     * Teleport a creature where its behavior asked, if its kind teleports that far, its last
     * teleport is long enough ago, and its body fits there. The target may be up to a block further
     * than its teleport, since a creature doesn't stand exactly in the middle of its cell. Tick
     * thread only.
     *
     * @param entity The creature.
     * @param teleport Where to.
     * @param frame The world frame.
     */
    private void teleportCreature(long entity, TeleportRequest teleport, long frame) {
        final Long ready = creatureTeleports.get(entity);
        if (ready != null && frame < ready) {
            return;
        }
        final Creature creature = sim.get(Creatures.CREATURE, entity);
        final CreatureKind kind = creatureKinds.get(creature.kind());
        if (kind == null || !kind.movement().specials().teleports()) {
            return;
        }
        final Movement before = sim.get(PlayerSimulation.MOVEMENT, entity);
        final double dx = (double) (teleport.x() - before.x()) / Fixed.ONE;
        final double dy = (double) (teleport.y() - before.y()) / Fixed.ONE;
        final double dz = (double) (teleport.z() - before.z()) / Fixed.ONE;
        if (Math.sqrt(dx * dx + dy * dy + dz * dz) > kind.movement().specials().teleport() + 1) {
            return;
        }
        final Movement after =
                PlayerSimulation.teleport(
                        before,
                        teleport.x(),
                        teleport.y(),
                        teleport.z(),
                        worldBlocks,
                        creature.body(),
                        creature.gait());
        if (after == null) {
            return;
        }
        sim.set(PlayerSimulation.MOVEMENT, entity, after);
        creatureTeleports.put(entity, frame + kind.movement().teleportFrames());
    }

    /**
     * Open or close the door a creature aims at with its own eyes, as a player in survival would,
     * if its kind opens doors. Creatures only use doors: they don't place blocks or use items. Not
     * more often than {@link Placing#REPEAT_FRAMES}. Tick thread only.
     *
     * @param entity The creature.
     * @param frame The world frame.
     */
    private void useDoor(long entity, long frame) {
        final Long last = creatureUses.get(entity);
        if (last != null && frame - last < Placing.REPEAT_FRAMES) {
            return;
        }
        final Creature creature = sim.get(Creatures.CREATURE, entity);
        final CreatureKind kind = creatureKinds.get(creature.kind());
        if (kind == null || !kind.movement().opensDoors()) {
            return;
        }
        creatureUses.put(entity, frame);
        final Aim.Hit hit =
                Aim.from(
                        worldBlocks,
                        sim.get(PlayerSimulation.MOVEMENT, entity),
                        creature.body().eyeHeight(),
                        Aim.reach(GameMode.SURVIVAL));
        if (hit == null) {
            return;
        }
        final Block block = loadedBlock(hit.x(), hit.y(), hit.z());
        if (placing.getDoors().isDoor(block)) {
            toggleDoor(hit.x(), hit.y(), hit.z());
        }
    }

    /**
     * The fake players. Tick thread only.
     *
     * @return The bots, in the order they joined.
     */
    List<ServerPlayer> bots() {
        final List<ServerPlayer> bots = new ArrayList<>();
        for (ServerPlayer player : players.values()) {
            if (player.isBot()) {
                bots.add(player);
            }
        }
        return bots;
    }

    /**
     * Start recording a player's inputs, replacing a recording of the same name when done. Tick
     * thread only.
     *
     * @param player The player.
     * @param name What to keep it under.
     */
    void startRecording(@NonNull ServerPlayer player, @NonNull String name) {
        player.recording = new ArrayList<>();
        player.recordingName = name;
    }

    /**
     * Stop recording a player's inputs and keep what was recorded, if anything. Tick thread only.
     *
     * @param player The player.
     * @return How many frames were kept, or -1 if they weren't recording.
     */
    int stopRecording(@NonNull ServerPlayer player) {
        final List<PlayerInput> recorded = player.recording;
        if (recorded == null) {
            return -1;
        }
        player.recording = null;
        if (!recorded.isEmpty()) {
            recordings.put(player.recordingName, List.copyOf(recorded));
        }
        return recorded.size();
    }

    /**
     * A recording of inputs. Tick thread only.
     *
     * @param name Its name.
     * @return The inputs, one a frame, or null if there is none by that name.
     */
    List<PlayerInput> recording(@NonNull String name) {
        return recordings.get(name);
    }

    /**
     * How a player looks. Tick thread only.
     *
     * @param player The player.
     * @return Their appearance.
     */
    public Appearance appearance(@NonNull ServerPlayer player) {
        return sim.get(Appearance.COMPONENT, player.getEntity());
    }

    /**
     * Change how a player looks, as when they equip something. The players near them, themselves
     * included, are sent the new look after the next frame. Tick thread only.
     *
     * @param player The player.
     * @param appearance How they look now.
     */
    public void setAppearance(@NonNull ServerPlayer player, @NonNull Appearance appearance) {
        sim.set(Appearance.COMPONENT, player.getEntity(), appearance);
    }

    /**
     * Move a player somewhere at once, standing still and looking the same way. Their client learns
     * it from the next state it gets, and its prediction starts again from there. Tick thread only.
     *
     * @param player The player.
     * @param x Where, in meters.
     * @param y Where, in meters.
     * @param z Where, in meters.
     */
    public void teleport(@NonNull ServerPlayer player, double x, double y, double z) {
        final Movement movement = sim.get(PlayerSimulation.MOVEMENT, player.getEntity());
        sim.set(
                PlayerSimulation.MOVEMENT,
                player.getEntity(),
                new Movement(
                        movement == null ? MoveMode.WALKING : movement.mode(),
                        Math.round(x * Fixed.ONE),
                        Math.round(y * Fixed.ONE),
                        Math.round(z * Fixed.ONE),
                        0,
                        0,
                        0,
                        movement == null ? 0 : movement.yaw(),
                        movement == null ? 0 : movement.pitch(),
                        false));
        player.moveTo(x, y, z);
    }

    /**
     * The players in the world. Tick thread only.
     *
     * @return The players.
     */
    Collection<ServerPlayer> players() {
        return players.values();
    }

    /**
     * How many players are in the world. Safe from any thread.
     *
     * @return The count.
     */
    public int playerCount() {
        return playerCount.get();
    }

    /**
     * Run the work posted to the tick thread, as a paused world still does, and lay the roads of
     * the next few chunks whose roads are routed. Tick thread only.
     */
    void runTasks() {
        Runnable task = tasks.poll();
        while (task != null) {
            try {
                task.run();
            } catch (RuntimeException e) {
                log.warn("A server task failed", e);
            }
            task = tasks.poll();
        }
        layWaitingRoads();
    }

    /**
     * Run one command frame, every {@value Frames#FRAME_MILLIS} ms, in the order the Command Frames
     * design doc gives: the players, what they did to the world, the world frames and ticks due,
     * the server's own upkeep, then what each player is sent. Server thread only.
     */
    void frame() {
        final long frame = frames.get();
        // Work posted between frames, such as commands, happened after the last frame's movement
        blockStamp = frame - 1;
        // Updates a long chain left over from the last frame
        updateBudget = NeighborUpdates.MAX_UPDATES;
        runUpdates();
        runTasks();
        for (ServerPlayer player : players.values()) {
            final PlayerInput input =
                    player.isBot()
                            ? player.bot
                                    .input(
                                            frame,
                                            sim.get(PlayerSimulation.MOVEMENT, player.getEntity()),
                                            this::movementOf)
                                    .sanitized()
                            : player.inputs.take(frame);
            sim.set(PlayerSimulation.INPUT, player.getEntity(), input);
            if (player.recording != null) {
                player.recording.add(input);
            }
        }
        schedule.run(sim);
        blockStamp = frame;
        for (ServerPlayer player : players.values()) {
            final PlayerInput input = sim.get(PlayerSimulation.INPUT, player.getEntity());
            if (input.held(PlayerInput.PLACE)) {
                place(player, input, frame);
                player.blockActions = !player.isBot();
            }
            breakBlock(player, input, frame);
            if (input.held(PlayerInput.DROP)) {
                throwItem(player, input);
            }
        }
        runWorld();
        final Map<Long, Long> taken = pickUp();
        if (WorldClock.ticksBy(frame + 1) > WorldClock.ticksBy(frame)) {
            upkeep();
        }
        flushBlockChanges();
        for (ServerPlayer player : players.values()) {
            final Movement movement = sim.get(PlayerSimulation.MOVEMENT, player.getEntity());
            player.moveTo(
                    (double) movement.x() / Fixed.ONE,
                    (double) movement.y() / Fixed.ONE,
                    (double) movement.z() / Fixed.ONE);
            final PlayerState state =
                    PlayerState.of(
                            frame,
                            movement,
                            gameMode(player),
                            player.inputs.buffered(frame),
                            player.inputs.misses());
            if (player.echoNanos != 0) {
                state.setEchoNanos(player.echoNanos);
                state.setHeldNanos(System.nanoTime() - player.echoReceivedNanos);
            }
            state.setOthers(othersNear(player));
            sendLooks(player, state.getOthers());
            player.getConnection().send(state);
            sendInventory(player);
            sendItems(player, frame, taken);
            sendCreatures(player, frame);
            if (player.blockActions) {
                // After the frame's block changes, which are sent in order before it
                player.blockActions = false;
                player.getConnection().send(new BlockActionsAnswered(frame));
            }
        }
        frames.incrementAndGet();
    }

    /**
     * Use what a player aims at, or place a block for them from the hotbar slot their input
     * selects, at what they aim at after this frame's movement, as their client predicted it. The
     * place button opens and closes a door aimed at, unless the player sneaks, which places against
     * it instead. Refused, leaving everything as it was, for spectators, places closer together
     * than {@link Placing#REPEAT_FRAMES}, items that put down no block or that a survival player
     * has none of, nothing in reach, nowhere to put it, or a block that would overlap a player. A
     * block two cells tall, like a door, goes in both cells or not at all. An item whose use places
     * another block, like a flint and steel's fire, places it the same way. In survival a block's
     * own item is used up; such an item isn't. Tick thread only.
     *
     * @param player The player.
     * @param input Their input for the frame.
     * @param frame The frame.
     */
    private void place(@NonNull ServerPlayer player, @NonNull PlayerInput input, long frame) {
        final GameMode mode = gameMode(player);
        if (mode == GameMode.SPECTATOR || frame - player.lastPlaceFrame < Placing.REPEAT_FRAMES) {
            return;
        }
        player.lastPlaceFrame = frame;
        final long entity = player.getEntity();
        final BlockView view =
                sim.has(PlayerSimulation.BLOCKS, entity)
                        ? sim.get(PlayerSimulation.BLOCKS, entity)
                        : BlockView.SOLID;
        final Aim.Hit hit = Aim.from(view, sim.get(PlayerSimulation.MOVEMENT, entity), mode);
        if (hit == null) {
            return;
        }
        if (!input.held(PlayerInput.DOWN)
                && placing.getDoors().isDoor(sentBlock(player, hit.x(), hit.y(), hit.z()))) {
            toggleDoor(hit.x(), hit.y(), hit.z());
            return;
        }
        final String item = player.hotbars.get(input.slot());
        final boolean survival = mode == GameMode.SURVIVAL;
        final String placed = placing.blockOf(item);
        if (placed == null || (survival && player.inventory.count(item) < 1)) {
            return;
        }
        final Placing.Target target =
                placing.target(hit, (x, y, z) -> sentBlockName(player, x, y, z));
        if (target == null) {
            return;
        }
        final Block block =
                placing.placed(
                        placed,
                        hit,
                        target,
                        sim.get(PlayerSimulation.MOVEMENT, entity).yaw(),
                        (x, y, z) -> sentBlock(player, x, y, z));
        if (block == null) {
            return;
        }
        final List<Placing.Change> cells = new ArrayList<>();
        cells.add(new Placing.Change(target.x(), target.y(), target.z(), block));
        cells.addAll(placing.alsoPlaced(block, target));
        for (Placing.Change cell : cells) {
            final BlockShape shape = shapes.shape(cell.block());
            final Placing.Target at = new Placing.Target(cell.x(), cell.y(), cell.z());
            for (ServerPlayer other : players.values()) {
                if (Placing.overlaps(
                        shape, at, sim.get(PlayerSimulation.MOVEMENT, other.getEntity()))) {
                    return;
                }
            }
        }
        if (setBlocks(cells) && survival && placing.usedUp(item)) {
            player.inventory.take(item, 1);
        }
    }

    /**
     * Remove the block a player finished breaking this frame, as their client predicted it. The
     * player is told their breaking was answered on frames that broke something, on the frame they
     * let go, and every {@link #BREAK_ANSWER_FRAMES} while they hold use, so a break their client
     * predicted that the server didn't make goes back soon. Tick thread only.
     *
     * @param player The player.
     * @param input Their input for the frame.
     * @param frame The frame.
     */
    private void breakBlock(@NonNull ServerPlayer player, @NonNull PlayerInput input, long frame) {
        final long entity = player.getEntity();
        final Breaking.State state =
                sim.has(Breaking.STATE, entity) ? sim.get(Breaking.STATE, entity) : null;
        final boolean using = input.held(PlayerInput.USE);
        final boolean released = player.using && !using;
        player.using = using;
        if (state != null && state.broke()) {
            final String broken = sentBlockName(player, state.x(), state.y(), state.z());
            if (setBlock(state.x(), state.y(), state.z(), com.ikalagaming.factory.world.World.AIR)
                    && gameMode(player) == GameMode.SURVIVAL
                    && broken != null
                    && items.contains(broken)) {
                dropBlock(broken, state.x(), state.y(), state.z());
            }
        }
        if (player.isBot()) {
            return;
        }
        if ((state != null && state.broke())
                || released
                || (using && frame - player.lastBreakAnswer >= BREAK_ANSWER_FRAMES)) {
            player.lastBreakAnswer = frame;
            player.blockActions = true;
        }
    }

    /**
     * Whether item entities at a block step: whether its chunk is loaded.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return True if its chunk is loaded.
     */
    private boolean simulatedAt(long x, long y, long z) {
        return loadedChunk(ChunkPos.containing((int) x, (int) y, (int) z)).isPresent();
    }

    /**
     * Drop a broken block's item where it was, tossed a little. Tick thread only.
     *
     * @param item The item's full name.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     */
    void dropBlock(@NonNull String item, int x, int y, int z) {
        ItemEntities.spawn(
                sim,
                new ItemEntities.Item(item, 1),
                ((long) x << Fixed.SHIFT) + Fixed.ONE / 2,
                ((long) y << Fixed.SHIFT) + Fixed.ONE / 2 - ItemEntities.HALF_SIZE,
                ((long) z << Fixed.SHIFT) + Fixed.ONE / 2,
                0,
                0,
                0,
                clock().worldFrames(),
                ItemEntities.DROP_PICKUP_FRAMES,
                ItemEntities.DROP_SALT);
    }

    /**
     * Throw the item in a player's selected hotbar slot: one, or every one with {@link
     * PlayerInput#DROP_ALL}. Survival players throw only what they hold; creative players with none
     * throw one anyway. Spectators throw nothing. Tick thread only.
     *
     * @param player The player.
     * @param input Their input for the frame.
     */
    private void throwItem(@NonNull ServerPlayer player, @NonNull PlayerInput input) {
        final GameMode mode = gameMode(player);
        final String item = player.hotbars.get(input.slot());
        if (mode == GameMode.SPECTATOR || item == null || !items.contains(item)) {
            return;
        }
        final long held = player.inventory.count(item);
        long count = input.held(PlayerInput.DROP_ALL) ? held : Math.min(1, held);
        count = player.inventory.take(item, count);
        if (count == 0) {
            if (mode != GameMode.CREATIVE) {
                return;
            }
            count = 1;
        }
        final long[] start =
                ItemEntities.thrown(sim.get(PlayerSimulation.MOVEMENT, player.getEntity()));
        ItemEntities.spawn(
                sim,
                new ItemEntities.Item(item, count),
                start[0],
                start[1],
                start[2],
                start[3],
                start[4],
                start[5],
                clock().worldFrames(),
                ItemEntities.THROW_PICKUP_FRAMES,
                ItemEntities.THROW_SALT);
    }

    /**
     * Give players the item entities in their reach that can be picked up: as much of each as their
     * inventory takes, leaving the rest. Spectators pick up nothing. Tick thread only.
     *
     * @return Each item entity picked up whole, and the player entity that took it.
     */
    private Map<Long, Long> pickUp() {
        final Map<Long, Long> taken = new HashMap<>();
        final long worldFrame = clock().worldFrames();
        for (ServerPlayer player : players.values()) {
            if (player.isBot() || gameMode(player) == GameMode.SPECTATOR) {
                continue;
            }
            final Movement movement = sim.get(PlayerSimulation.MOVEMENT, player.getEntity());
            sim.each(
                    ITEM_ENTITIES,
                    entity -> {
                        final ItemEntities.Times times = sim.get(ItemEntities.TIMES, entity);
                        final ItemEntities.Body body = sim.get(ItemEntities.BODY, entity);
                        if (worldFrame < times.pickupFrame()
                                || !ItemEntities.inPickupReach(movement, body)) {
                            return;
                        }
                        final ItemEntities.Item item = sim.get(ItemEntities.ITEM, entity);
                        final long added = player.inventory.add(item.item(), item.count());
                        if (added == item.count()) {
                            sim.destroy(entity);
                            taken.put(entity, player.getEntity());
                        } else if (added > 0) {
                            sim.set(
                                    ItemEntities.ITEM,
                                    entity,
                                    new ItemEntities.Item(item.item(), item.count() - added));
                        }
                    });
        }
        return taken;
    }

    /**
     * Tell a player about the item entities in chunks they have that appeared, moved, changed count
     * or went since they were last told. Tick thread only.
     *
     * @param player The player.
     * @param frame The command frame.
     * @param taken Item entities picked up this frame, and who took them.
     */
    private void sendItems(
            @NonNull ServerPlayer player, long frame, @NonNull Map<Long, Long> taken) {
        final ItemUpdates updates = new ItemUpdates(frame);
        final Set<Long> seen = new HashSet<>();
        sim.each(
                ITEM_ENTITIES,
                entity -> {
                    final ItemEntities.Body body = sim.get(ItemEntities.BODY, entity);
                    final ChunkPos pos =
                            ChunkPos.containing(
                                    (int) Fixed.block(body.x()),
                                    (int) Fixed.block(body.y()),
                                    (int) Fixed.block(body.z()));
                    if (!player.sent.contains(pos)) {
                        return;
                    }
                    seen.add(entity);
                    final ItemEntities.Item item = sim.get(ItemEntities.ITEM, entity);
                    final long[] known = player.knownItems.get(entity);
                    if (known != null
                            && known[0] == body.x()
                            && known[1] == body.y()
                            && known[2] == body.z()
                            && known[3] == item.count()) {
                        return;
                    }
                    updates.update(
                            entity,
                            known == null ? item.item() : "",
                            item.count(),
                            body.x(),
                            body.y(),
                            body.z());
                    player.knownItems.put(
                            entity, new long[] {body.x(), body.y(), body.z(), item.count()});
                });
        final var known = player.knownItems.keySet().iterator();
        while (known.hasNext()) {
            final long entity = known.next();
            if (!seen.contains(entity)) {
                known.remove();
                updates.remove(entity, taken.getOrDefault(entity, ItemUpdates.NOBODY));
            }
        }
        if (!updates.isEmpty()) {
            player.getConnection().send(updates);
        }
    }

    /**
     * Send a player what changed among the creatures in chunks they have, if anything did: those
     * new to them with their kind, those that moved or turned, and those gone. Tick thread only.
     *
     * @param player The player.
     * @param frame The frame just run.
     */
    private void sendCreatures(@NonNull ServerPlayer player, long frame) {
        final CreatureUpdates updates = new CreatureUpdates(frame);
        final Set<Long> seen = new HashSet<>();
        for (long entity : creatures.keySet()) {
            final Movement movement = sim.get(PlayerSimulation.MOVEMENT, entity);
            final ChunkPos pos =
                    ChunkPos.containing(
                            (int) Fixed.block(movement.x()),
                            (int) Fixed.block(movement.y()),
                            (int) Fixed.block(movement.z()));
            if (!player.sent.contains(pos)) {
                continue;
            }
            seen.add(entity);
            final long[] known = player.knownCreatures.get(entity);
            if (known != null
                    && known[0] == movement.x()
                    && known[1] == movement.y()
                    && known[2] == movement.z()
                    && known[3] == movement.yaw()) {
                continue;
            }
            updates.update(
                    entity,
                    known == null ? sim.get(Creatures.CREATURE, entity).kind() : "",
                    movement.x(),
                    movement.y(),
                    movement.z(),
                    movement.yaw());
            player.knownCreatures.put(
                    entity, new long[] {movement.x(), movement.y(), movement.z(), movement.yaw()});
        }
        final var known = player.knownCreatures.keySet().iterator();
        while (known.hasNext()) {
            final long entity = known.next();
            if (!seen.contains(entity)) {
                known.remove();
                updates.remove(entity);
            }
        }
        if (!updates.isEmpty()) {
            player.getConnection().send(updates);
        }
    }

    /**
     * The block at a position as a player has been sent it. Tick thread only.
     *
     * @param player The player.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The block's full name, or null if they haven't been sent its chunk.
     */
    private String sentBlockName(@NonNull ServerPlayer player, int x, int y, int z) {
        final Block block = sentBlock(player, x, y, z);
        return block == null ? null : block.getName();
    }

    /**
     * The block at a position, with its state, as a player has been sent it. Tick thread only.
     *
     * @param player The player.
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The block, or null if they haven't been sent its chunk.
     */
    private Block sentBlock(@NonNull ServerPlayer player, int x, int y, int z) {
        final Chunk chunk = sentChunk(player, ChunkPos.containing(x, y, z));
        return chunk == null
                ? null
                : chunk.getBlock(
                        Math.floorMod(x, com.ikalagaming.factory.world.World.CHUNK_SIZE),
                        Math.floorMod(y, com.ikalagaming.factory.world.World.CHUNK_SIZE),
                        Math.floorMod(z, com.ikalagaming.factory.world.World.CHUNK_SIZE));
    }

    /**
     * Send a player what changed in their inventory and hotbars since they were last sent it. Tick
     * thread only.
     *
     * @param player The player.
     */
    private void sendInventory(@NonNull ServerPlayer player) {
        final SortedSet<String> changed = player.inventory.takeChanged();
        if (changed.isEmpty() && !player.hotbarsChanged) {
            return;
        }
        final Map<String, Long> counts = new TreeMap<>();
        for (String item : changed) {
            counts.put(item, player.inventory.count(item));
        }
        final List<String> hotbars = player.hotbarsChanged ? player.hotbars.all() : List.of();
        player.hotbarsChanged = false;
        player.getConnection().send(InventoryUpdate.of(false, counts, hotbars));
    }

    /**
     * Point one of a player's hotbar slots at an item, or empty it. Any item that exists may go in
     * a slot, held or not. Tick thread only.
     *
     * @param player The player.
     * @param slot The slot, numbered across every hotbar.
     * @param item The item's full name, or blank to empty the slot.
     * @return True if the slot now refers to the item; false for a slot or item that doesn't exist.
     */
    public boolean setHotbarSlot(@NonNull ServerPlayer player, int slot, @NonNull String item) {
        if (!Hotbars.isSlot(slot) || !(item.isEmpty() || items.contains(item))) {
            return false;
        }
        if (player.hotbars.set(slot, item)) {
            player.hotbarsChanged = true;
        }
        return true;
    }

    /**
     * Give a player some of an item, as much as fits. Tick thread only.
     *
     * @param player The player.
     * @param item The item's full name.
     * @param count How many, 0 or more.
     * @return How many they got; 0 if the item doesn't exist.
     */
    public long give(@NonNull ServerPlayer player, @NonNull String item, long count) {
        if (!items.contains(item) || count <= 0) {
            return 0;
        }
        return player.inventory.add(item, count);
    }

    /**
     * Take items from the creative menu into a player's inventory, or destroy some of theirs in it.
     * Only players in creative mode may. Tick thread only.
     *
     * @param player The player.
     * @param item The item's full name.
     * @param count How many to add, or below zero, how many to destroy.
     * @return How many were added (positive) or destroyed (negative); 0 if refused.
     */
    public long creativeItems(@NonNull ServerPlayer player, @NonNull String item, long count) {
        if (gameMode(player) != GameMode.CREATIVE || count == 0) {
            return 0;
        }
        if (count > 0) {
            return give(player, item, count);
        }
        // Destroying works for items no plugin defines any more, too
        return -player.inventory.take(item, count == Long.MIN_VALUE ? Long.MAX_VALUE : -count);
    }

    /**
     * The other players near one, as they are after this frame: within the chunks they are sent,
     * the nearest {@link PlayerState#MAX_OTHERS}, sorted by entity. Tick thread only.
     *
     * @param player The player.
     * @return The others.
     */
    private List<PlayerState.Other> othersNear(@NonNull ServerPlayer player) {
        final List<ServerPlayer> near = new ArrayList<>();
        for (ServerPlayer other : players.values()) {
            if (other != player && player.isNear(other.chunk(), viewRadius, verticalRadius)) {
                near.add(other);
            }
        }
        if (near.isEmpty()) {
            return List.of();
        }
        if (near.size() > PlayerState.MAX_OTHERS) {
            near.sort(
                    Comparator.comparingLong(
                                    (ServerPlayer other) -> player.distanceSquared(other.chunk()))
                            .thenComparingLong(ServerPlayer::getEntity));
            near.subList(PlayerState.MAX_OTHERS, near.size()).clear();
        }
        near.sort(Comparator.comparingLong(ServerPlayer::getEntity));
        final List<PlayerState.Other> others = new ArrayList<>(near.size());
        for (ServerPlayer other : near) {
            others.add(
                    new PlayerState.Other(
                            other.getEntity(),
                            sim.get(PlayerSimulation.MOVEMENT, other.getEntity())));
        }
        return others;
    }

    /**
     * Send a player the looks of themselves and the others near them that they don't have yet or
     * that changed, and forget the looks of those who went out of range, so coming back sends them
     * again. Tick thread only.
     *
     * @param player The player.
     * @param others The others near them.
     */
    private void sendLooks(@NonNull ServerPlayer player, @NonNull List<PlayerState.Other> others) {
        final Set<Long> near = new HashSet<>();
        near.add(player.getEntity());
        for (PlayerState.Other other : others) {
            near.add(other.entity());
        }
        player.looksSent.keySet().retainAll(near);
        for (long entity : near) {
            final Appearance appearance = sim.get(Appearance.COMPONENT, entity);
            if (appearance != null && !appearance.equals(player.looksSent.get(entity))) {
                player.looksSent.put(entity, appearance);
                player.getConnection().send(PlayerLook.of(entity, appearance));
            }
        }
    }

    /**
     * Run the world frames this command frame is due, and while sprinting as many more as fit in
     * {@link #SPRINT_BUDGET_NANOS}. Server thread only.
     */
    private void runWorld() {
        WorldClock clock = clock();
        final int due = clock.framesDue();
        clock = clock.afterCommandFrame();
        for (int i = 0; i < due; ++i) {
            clock = worldFrame(clock);
        }
        if (clock.isSprinting()) {
            final long start = System.nanoTime();
            do {
                clock = worldFrame(clock);
            } while (clock.isSprinting() && System.nanoTime() - start < SPRINT_BUDGET_NANOS);
            if (!clock.isSprinting()) {
                sim.set(WorldClock.COMPONENT, worldEntity, clock);
                sendTime();
                return;
            }
        }
        sim.set(WorldClock.COMPONENT, worldEntity, clock);
    }

    /**
     * Run one world frame: everything that moves and isn't a player, item entities and creatures,
     * then the world tick if one is due.
     *
     * @param clock The clock before it.
     * @return The clock after it.
     */
    private WorldClock worldFrame(@NonNull WorldClock clock) {
        final long start = System.nanoTime();
        final boolean tickDue = clock.tickDue();
        ItemEntities.step(sim, worldBlocks, this::simulatedAt, clock.worldFrames());
        stepCreatures();
        final long frameEnd = System.nanoTime();
        worldFrameNanos = frameEnd - start;
        if (tickDue) {
            tick();
            worldTickNanos = System.nanoTime() - frameEnd;
        }
        return clock.afterWorldFrame();
    }

    /** Run one world tick: the day clock, and later blocks and machines. Server thread only. */
    private void tick() {
        ticks.incrementAndGet();
        final long now = time.incrementAndGet();
        snow.tick(weather.at(now).precipitation());
    }

    /**
     * The server's own work, {@value Server#TICKS_PER_SECOND} times a second of real time whatever
     * the world's rate, so a frozen world still sends players the chunks they walk to. Server
     * thread only.
     */
    void upkeep() {
        final long now = upkeeps.incrementAndGet();
        runTasks();
        retryChunks(now);
        for (ServerPlayer player : players.values()) {
            stream(player);
        }
        if (now % TIME_EVERY_TICKS == 0 || clock().isSprinting()) {
            sendTime();
        }
        if (now % UNLOAD_EVERY_TICKS == 0) {
            unloadIdle(now);
        }
        snow.upkeep(chunks.keySet(), this::loadedChunk, climates, this::setSnow);
        if (now % SAVE_EVERY_TICKS == 0) {
            saveAll();
            saveProgress();
        }
    }

    /**
     * Send a player the chunks near them, nearest first, and tell their client to drop chunks they
     * left behind.
     *
     * @param player The player.
     */
    private void stream(@NonNull ServerPlayer player) {
        final ChunkPos here = player.chunk();
        if (!here.equals(player.center)) {
            player.center = here;
            player.wanted = nearestFirst(here, viewRadius, verticalRadius);
            final List<ChunkPos> dropped = new ArrayList<>();
            for (ChunkPos pos : player.sent) {
                if (!isNear(here, pos, viewRadius + DROP_MARGIN, verticalRadius + DROP_MARGIN)) {
                    dropped.add(pos);
                }
            }
            for (ChunkPos pos : dropped) {
                player.sent.remove(pos);
                player.getConnection().send(new ChunkUnload(pos.x(), pos.y(), pos.z()));
            }
        }
        if (player.pending.size() >= MAX_PENDING) {
            return;
        }
        for (ChunkPos pos : player.wanted) {
            if (player.pending.size() >= MAX_PENDING) {
                return;
            }
            if (player.sent.contains(pos) || player.pending.contains(pos)) {
                continue;
            }
            player.pending.add(pos);
            // A bot only needs to know it has the chunk, for its collisions
            final boolean encode = !player.isBot();
            chunk(pos)
                    .thenApply(
                            chunk -> new Encoded(chunk, encode ? ChunkCodec.encode(chunk) : null))
                    .whenComplete(
                            (encoded, error) -> post(() -> deliver(player, pos, encoded, error)));
        }
    }

    /**
     * Send a chunk that finished generating, if the player still wants it. Tick thread only.
     *
     * @param player The player it was for.
     * @param pos The chunk.
     * @param encoded The chunk and its encoding, or null if it failed.
     * @param error Why it failed, or null.
     */
    private void deliver(
            @NonNull ServerPlayer player, @NonNull ChunkPos pos, Encoded encoded, Throwable error) {
        player.pending.remove(pos);
        if (error != null || encoded == null) {
            if (!(error instanceof CancellationException)
                    && !(error != null && error.getCause() instanceof CancellationException)) {
                log.warn("Chunk {} couldn't be made", pos, error);
            }
            return;
        }
        if (!players.containsKey(player.getId())
                || !isNear(player.chunk(), pos, viewRadius, verticalRadius)) {
            return;
        }
        player.sent.add(pos);
        if (player.isBot()) {
            return;
        }
        // A block changed since it was encoded, so the encoding is out of date
        final Chunk current = loadedChunk(pos).orElse(encoded.chunk());
        final Node node = current == encoded.chunk() ? encoded.node() : ChunkCodec.encode(current);
        player.getConnection().send(new ChunkData(pos.x(), pos.y(), pos.z(), node));
    }

    /**
     * A chunk and its encoding.
     *
     * @param chunk The chunk that was encoded.
     * @param node Its encoding, or null for a bot, which is never sent it.
     */
    private record Encoded(@NonNull Chunk chunk, Node node) {}

    /**
     * Drop chunks no player has been near for {@value #IDLE_TICKS} ticks.
     *
     * @param now The current tick.
     */
    private void unloadIdle(long now) {
        for (ServerPlayer player : players.values()) {
            for (ChunkPos pos : player.wanted) {
                lastWanted.put(pos, now);
            }
        }
        for (ChunkPos pos : List.copyOf(chunks.keySet())) {
            final long wanted = lastWanted.getOrDefault(pos, 0L);
            if (now - wanted > IDLE_TICKS) {
                unload(pos);
                lastWanted.remove(pos);
            }
        }
    }

    /**
     * How many chunks out from a player's chunk are sent, sideways.
     *
     * @return The radius.
     */
    public int viewRadius() {
        return viewRadius;
    }

    /**
     * How many chunks up and down from a player's chunk are sent.
     *
     * @return The radius.
     */
    public int verticalRadius() {
        return verticalRadius;
    }

    /**
     * Change how far around each player chunks are sent, kept within 1 and {@link #MAX_VIEW_RADIUS}
     * sideways and 1 and {@link #MAX_VERTICAL_RADIUS} up and down. Every player is sent what the
     * new view adds, nearest first, and told to drop what it leaves out. Tick thread only.
     *
     * @param radius Chunks out sideways.
     * @param vertical Chunks up and down.
     */
    public void setViewRadius(int radius, int vertical) {
        viewRadius = clampRadius(radius, MAX_VIEW_RADIUS);
        verticalRadius = clampRadius(vertical, MAX_VERTICAL_RADIUS);
        for (ServerPlayer player : players.values()) {
            // So the next stream works out the wanted and dropped chunks again
            player.center = null;
        }
    }

    /**
     * A radius kept within 1 and a most.
     *
     * @param radius The radius.
     * @param most The most.
     * @return The radius kept within them.
     */
    private static int clampRadius(int radius, int most) {
        return Math.clamp(radius, 1, most);
    }

    /**
     * The chunks within a view of a chunk, nearest first.
     *
     * @param center The chunk the player is in.
     * @param radius Chunks out sideways.
     * @param vertical Chunks up and down.
     * @return The chunks.
     */
    static List<ChunkPos> nearestFirst(@NonNull ChunkPos center, int radius, int vertical) {
        final List<ChunkPos> result = new ArrayList<>();
        for (int dy = -vertical; dy <= vertical; ++dy) {
            for (int dz = -radius; dz <= radius; ++dz) {
                for (int dx = -radius; dx <= radius; ++dx) {
                    result.add(new ChunkPos(center.x() + dx, center.y() + dy, center.z() + dz));
                }
            }
        }
        result.sort(
                Comparator.comparingLong(
                        pos -> {
                            final long dx = pos.x() - center.x();
                            final long dy = pos.y() - center.y();
                            final long dz = pos.z() - center.z();
                            return dx * dx + dy * dy + dz * dz;
                        }));
        return result;
    }

    /**
     * Whether a chunk is within a view of a chunk.
     *
     * @param center The chunk the player is in.
     * @param pos The chunk.
     * @param radius Chunks out sideways that count.
     * @param vertical Chunks up and down that count.
     * @return True if it is near enough.
     */
    static boolean isNear(
            @NonNull ChunkPos center, @NonNull ChunkPos pos, int radius, int vertical) {
        return Math.abs(pos.x() - center.x()) <= radius
                && Math.abs(pos.z() - center.z()) <= radius
                && Math.abs(pos.y() - center.y()) <= vertical;
    }

    /**
     * Load a chunk as it was saved, or generate it, with the spawn platform stamped in if it
     * reaches the chunk. Reads its saved entities for the tick thread to spawn. Generation threads.
     *
     * @param pos The chunk.
     * @return The chunk.
     */
    private Chunk generate(@NonNull ChunkPos pos) {
        readEntities(pos);
        final Optional<Chunk> saved = readBlocks(pos);
        if (saved.isPresent()) {
            if (roadsPending.contains(pos)) {
                // Saved before its roads were laid: lay them where it still is as it was made
                withoutRoads.put(pos, withPlatform(pos, generator.generateWithoutRoads(pos)));
            }
            return saved.get();
        }
        if (generator.roadsReady(pos)) {
            return withPlatform(pos, generator.generate(pos));
        }
        // Routing its roads could take minutes, so it comes without them and they follow. The world
        // copies a chunk before changing it, so this stays as it was made
        final Chunk chunk = withPlatform(pos, generator.generateWithoutRoads(pos));
        withoutRoads.put(pos, chunk);
        return chunk;
    }

    /**
     * A generated chunk with the spawn platform stamped in, if it reaches the chunk.
     *
     * @param pos The chunk.
     * @param chunk The chunk as generated, which is changed.
     * @return The chunk.
     */
    private Chunk withPlatform(@NonNull ChunkPos pos, @NonNull Chunk chunk) {
        if (spawn.platform() && SpawnPlatform.touches(pos, spawn)) {
            final Block floor = generator.getWorldType().defaultBlock();
            SpawnPlatform.stamp(chunk, pos, spawn, floor);
        }
        return chunk;
    }

    /**
     * Route the roads of a chunk loaded without them, in the background, and lay them once they are
     * routed. Tick thread only.
     *
     * @param pos The chunk.
     */
    private void routeRoads(@NonNull ChunkPos pos) {
        final Chunk before = withoutRoads.get(pos);
        if (before == null) {
            return;
        }
        generator
                .prepareRoads(pos, routing)
                .thenApplyAsync(done -> withPlatform(pos, generator.generate(pos)), generation)
                .whenComplete(
                        (after, failure) -> {
                            if (failure != null) {
                                final Throwable cause =
                                        failure instanceof CompletionException wrapped
                                                        && wrapped.getCause() != null
                                                ? wrapped.getCause()
                                                : failure;
                                // Stopped when the world closed: nothing to lay
                                if (!(cause instanceof CancellationException
                                        || cause instanceof RejectedExecutionException)) {
                                    log.warn("Couldn't lay the roads of chunk {}", pos, cause);
                                }
                                return;
                            }
                            roadsToLay.add(new RoadsToLay(pos, before, after));
                        });
    }

    /** Lay the roads of the next few chunks whose roads are routed. Tick thread only. */
    private void layWaitingRoads() {
        for (int i = 0; i < ROADS_PER_FRAME; ++i) {
            final RoadsToLay next = roadsToLay.poll();
            if (next == null) {
                return;
            }
            layRoads(next.pos(), next.before(), next.after());
        }
    }

    /**
     * Lay a chunk's roads, now they are routed: every block the roads change is changed, where the
     * chunk still has what it had without them, so nothing anyone built or broke is undone. A chunk
     * nobody changed is then as if generated with its roads, so it isn't saved. Tick thread only.
     *
     * @param pos The chunk.
     * @param before The chunk as it was made without its roads.
     * @param after The chunk as made with them.
     */
    private void layRoads(@NonNull ChunkPos pos, @NonNull Chunk before, @NonNull Chunk after) {
        if (!withoutRoads.remove(pos, before) || loadedChunk(pos).isEmpty()) {
            return;
        }
        final boolean changed = edited.contains(pos);
        final int size = com.ikalagaming.factory.world.World.CHUNK_SIZE;
        for (int y = 0; y < size; ++y) {
            for (int z = 0; z < size; ++z) {
                for (int x = 0; x < size; ++x) {
                    final Block was = before.getBlock(x, y, z);
                    final Block road = after.getBlock(x, y, z);
                    if (!road.equals(was)) {
                        final int wx = (int) (pos.blockX() + x);
                        final int wy = (int) (pos.blockY() + y);
                        final int wz = (int) (pos.blockZ() + z);
                        if (was.equals(loadedBlock(wx, wy, wz))) {
                            put(wx, wy, wz, road);
                        }
                    }
                }
            }
        }
        if (!changed) {
            edited.remove(pos);
        }
        if (roadsPending.remove(pos)) {
            roadsPendingChanged = true;
        }
    }

    /**
     * A chunk's saved blocks. A chunk whose save can't be read is generated instead, and never
     * saved over, so what is on disk isn't lost.
     *
     * @param pos The chunk.
     * @return The chunk, or empty if it was never saved.
     */
    private Optional<Chunk> readBlocks(@NonNull ChunkPos pos) {
        try {
            return blockStore.read(pos).map(ChunkCodec::decode);
        } catch (IOException | RuntimeException e) {
            unreadableBlocks.add(pos);
            log.error(
                    "Couldn't read saved chunk {}, generating it instead; it won't be saved",
                    pos,
                    e);
            return Optional.empty();
        }
    }

    /**
     * Read a chunk's saved entities for {@link #spawnSaved(ChunkPos)}.
     *
     * @param pos The chunk.
     */
    private void readEntities(@NonNull ChunkPos pos) {
        try {
            entityStore
                    .read(pos)
                    .ifPresentOrElse(
                            node -> savedEntities.put(pos, node), () -> savedEntities.remove(pos));
        } catch (IOException | RuntimeException e) {
            unreadableEntities.add(pos);
            log.error("Couldn't read the saved entities of chunk {}; they won't be saved", pos, e);
        }
    }

    /**
     * Spawn a chunk's saved entities once it is loaded, if they weren't already. Tick thread only.
     *
     * @param pos The chunk.
     */
    private void spawnSaved(@NonNull ChunkPos pos) {
        if (loadedChunk(pos).isEmpty() || !entitiesLoaded.add(pos)) {
            return;
        }
        final Node node = savedEntities.remove(pos);
        if (node == null) {
            return;
        }
        entityRecords.add(pos);
        try {
            EntityChunks.load(sim, node, clock().worldFrames());
        } catch (IllegalArgumentException e) {
            unreadableEntities.add(pos);
            log.error("Couldn't load the saved entities of chunk {}; they won't be saved", pos, e);
        }
    }

    /**
     * Save a chunk's blocks if they changed since it was last saved. Tick thread only.
     *
     * @param pos The chunk.
     */
    private void saveBlocks(@NonNull ChunkPos pos) {
        if (!edited.remove(pos) || unreadableBlocks.contains(pos)) {
            return;
        }
        loadedChunk(pos).ifPresent(chunk -> blockStore.write(pos, ChunkCodec.encode(chunk)));
        if (withoutRoads.containsKey(pos) && roadsPending.add(pos)) {
            roadsPendingChanged = true;
        }
    }

    /**
     * Save the item entities in a chunk, replacing what was saved for it. Tick thread only.
     *
     * @param pos The chunk.
     * @param items Every item entity in it.
     */
    private void saveEntities(@NonNull ChunkPos pos, @NonNull List<Long> items) {
        if (unreadableEntities.contains(pos)) {
            return;
        }
        if (items.isEmpty()) {
            if (entityRecords.remove(pos)) {
                entityStore.remove(pos);
            }
            return;
        }
        final long frame = clock().worldFrames();
        final List<Node> nodes = new ArrayList<>(items.size());
        for (long item : items) {
            nodes.add(EntityChunks.item(sim, item, frame));
        }
        entityStore.write(pos, EntityChunks.chunk(nodes));
        entityRecords.add(pos);
    }

    /**
     * Every item entity's item. Tick thread only.
     *
     * @return The items, in no order.
     */
    List<ItemEntities.Item> itemEntities() {
        final List<ItemEntities.Item> result = new ArrayList<>();
        sim.each(ITEM_ENTITIES, entity -> result.add(sim.get(ItemEntities.ITEM, entity)));
        return result;
    }

    /**
     * Whether a chunk's saved entities were spawned. Tick thread only.
     *
     * @param pos The chunk.
     * @return True once they were, until it unloads.
     */
    boolean entitiesReady(@NonNull ChunkPos pos) {
        return entitiesLoaded.contains(pos);
    }

    /**
     * Every item entity, by the chunk it is in.
     *
     * @return The item entities by chunk.
     */
    private Map<ChunkPos, List<Long>> itemsByChunk() {
        final Map<ChunkPos, List<Long>> result = new HashMap<>();
        sim.each(
                ITEM_ENTITIES,
                entity -> {
                    final ItemEntities.Body body = sim.get(ItemEntities.BODY, entity);
                    result.computeIfAbsent(
                                    ChunkPos.containing(
                                            Fixed.block(body.x()),
                                            Fixed.block(body.y()),
                                            Fixed.block(body.z())),
                                    key -> new ArrayList<>())
                            .add(entity);
                });
        return result;
    }

    /**
     * Save every changed chunk, and the item entities of every chunk whose saved entities were
     * loaded. Writing happens in the background. Tick thread only.
     */
    void saveAll() {
        for (ChunkPos pos : List.copyOf(edited)) {
            saveBlocks(pos);
        }
        if (roadsPendingChanged) {
            roadsPendingChanged = false;
            worldFileLock.lock();
            try {
                Saves.writeRoadsPending(saveFolder, worldFolder, List.copyOf(roadsPending));
            } catch (IOException e) {
                roadsPendingChanged = true;
                log.warn("Couldn't record the chunks waiting for their roads", e);
            } finally {
                worldFileLock.unlock();
            }
        }
        final Map<ChunkPos, List<Long>> items = itemsByChunk();
        for (ChunkPos pos : entitiesLoaded) {
            saveEntities(pos, items.getOrDefault(pos, List.of()));
        }
        blockStore.retryFailed();
        entityStore.retryFailed();
    }

    /**
     * Save the players, the time and the weather, so a crash loses no more of them than it does of
     * the chunks: items picked up would otherwise be gone from the saved world and from the player.
     * Writing happens in the background. Tick thread only.
     */
    private void saveProgress() {
        for (ServerPlayer player : players.values()) {
            savePlayer(player);
        }
        final long time = getTime();
        final Weather.Forced forced = weather.forced();
        saver.execute(
                () -> {
                    worldFileLock.lock();
                    try {
                        Saves.writeTime(saveFolder, worldFolder, time);
                        Saves.writeWeather(saveFolder, worldFolder, forced);
                    } catch (IOException e) {
                        log.warn("Could not save the time and weather of {}", saveFolder, e);
                    } finally {
                        worldFileLock.unlock();
                    }
                });
    }

    /**
     * Save item entities waiting in chunks whose saved entities were never loaded, as items that
     * flew out of the loaded world, adding them to what those chunks have saved. Only when the
     * world closes, since loading the chunk later spawns its saved items alongside the waiting
     * ones.
     */
    private void saveWaitingItems() {
        final long frame = clock().worldFrames();
        for (Map.Entry<ChunkPos, List<Long>> entry : itemsByChunk().entrySet()) {
            final ChunkPos pos = entry.getKey();
            if (entitiesLoaded.contains(pos)) {
                continue;
            }
            if (unreadableEntities.contains(pos)) {
                log.warn("Dropped {} items in chunk {}", entry.getValue().size(), pos);
                continue;
            }
            try {
                final List<Node> nodes = new ArrayList<>();
                final Optional<Node> saved = entityStore.read(pos);
                if (saved.isPresent()
                        && saved.get().hasChild(EntityChunks.KEY_ENTITIES)
                        && saved.get().get(EntityChunks.KEY_ENTITIES) instanceof List<?> old) {
                    for (Object node : old) {
                        if (node instanceof Node entity) {
                            nodes.add(entity);
                        }
                    }
                }
                for (long item : entry.getValue()) {
                    nodes.add(EntityChunks.item(sim, item, frame));
                }
                entityStore.write(pos, EntityChunks.chunk(nodes));
            } catch (IOException e) {
                log.warn("Dropped {} items in chunk {}", entry.getValue().size(), pos, e);
            }
        }
    }

    /** Tell the listeners about the pending block changes. Tick thread only. */
    private void tellListeners() {
        if (listeners.isEmpty()) {
            return;
        }
        final Map<ChunkPos, Chunk> changed = new LinkedHashMap<>();
        final List<int[]> cells = new ArrayList<>();
        final Map<ChunkPos, Chunk> toggledChunks = new LinkedHashMap<>();
        final List<int[]> toggled = new ArrayList<>();
        for (Map.Entry<ChunkPos, List<int[]>> entry : pendingChanges.entrySet()) {
            final ChunkPos pos = entry.getKey();
            if (!announced.contains(pos)) {
                continue;
            }
            final Optional<Chunk> loaded = loadedChunk(pos);
            if (loaded.isEmpty()) {
                continue;
            }
            final Chunk snapshot = snapshot(pos, loaded.get());
            // A cell changed in any other way this frame is an edit, even if it was toggled too
            final List<Boolean> toggles = pendingToggles.get(pos);
            final Set<List<Integer>> edits = new HashSet<>();
            for (int i = 0; i < entry.getValue().size(); ++i) {
                if (!toggles.get(i)) {
                    final int[] at = entry.getValue().get(i);
                    edits.add(List.of(at[0], at[1], at[2]));
                }
            }
            for (int i = 0; i < entry.getValue().size(); ++i) {
                final int[] at = entry.getValue().get(i);
                if (!toggles.get(i)) {
                    changed.put(pos, snapshot);
                    cells.add(at);
                } else if (!edits.contains(List.of(at[0], at[1], at[2]))) {
                    toggledChunks.put(pos, snapshot);
                    toggled.add(at);
                }
            }
        }
        for (ChunkListener listener : listeners) {
            if (!changed.isEmpty()) {
                listener.blocksChanged(changed, cells);
            }
            if (!toggled.isEmpty()) {
                listener.blocksToggled(toggledChunks, toggled);
            }
        }
    }

    @Override
    public void close() {
        // Called after the tick thread stopped, so the players can be read here
        for (ServerPlayer player : players.values()) {
            savePlayer(player);
        }
        for (ChunkListener listener : listeners) {
            try {
                listener.close();
            } catch (Exception e) {
                log.warn("A chunk listener didn't close", e);
            }
        }
        generation.shutdownNow();
        searches.shutdownNow();
        // Routing stops at its next check; nothing waits for it, since nothing it makes is saved
        routing.shutdownNow();
        try {
            if (!generation.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("World generation threads didn't stop within {} s", CLOSE_WAIT_SECONDS);
            }
            if (!searches.awaitTermination(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                log.warn("The world search thread didn't stop within {} s", CLOSE_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        saveAll();
        saveWaitingItems();
        saver.shutdown();
        try {
            if (saver.awaitTermination(ChunkStore.CLOSE_WAIT_SECONDS, TimeUnit.SECONDS)) {
                writePlayers();
            } else {
                log.warn("The players weren't all saved in {} s", ChunkStore.CLOSE_WAIT_SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        blockStore.close();
        entityStore.close();
        chunks.clear();
        tasks.clear();
    }
}
