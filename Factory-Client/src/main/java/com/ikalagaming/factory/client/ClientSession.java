package com.ikalagaming.factory.client;

import com.ikalagaming.factory.auth.Ed25519;
import com.ikalagaming.factory.auth.Identity;
import com.ikalagaming.factory.auth.KnownHosts;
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
import com.ikalagaming.factory.networking.request.clientbound.ClientBoundRequestHandler;
import com.ikalagaming.factory.networking.request.clientbound.CreatureUpdates;
import com.ikalagaming.factory.networking.request.clientbound.DebugLines;
import com.ikalagaming.factory.networking.request.clientbound.Disconnect;
import com.ikalagaming.factory.networking.request.clientbound.InventoryUpdate;
import com.ikalagaming.factory.networking.request.clientbound.ItemUpdates;
import com.ikalagaming.factory.networking.request.clientbound.Joined;
import com.ikalagaming.factory.networking.request.clientbound.PlayerLook;
import com.ikalagaming.factory.networking.request.clientbound.PlayerState;
import com.ikalagaming.factory.networking.request.clientbound.ServerHello;
import com.ikalagaming.factory.networking.request.clientbound.SnowLevels;
import com.ikalagaming.factory.networking.request.clientbound.TimeUpdate;
import com.ikalagaming.factory.networking.request.clientbound.UpdateTagRegistry;
import com.ikalagaming.factory.networking.request.clientbound.WeatherUpdate;
import com.ikalagaming.factory.networking.request.serverbound.ChatSend;
import com.ikalagaming.factory.networking.request.serverbound.CreativeItems;
import com.ikalagaming.factory.networking.request.serverbound.Hello;
import com.ikalagaming.factory.networking.request.serverbound.PlayerInputs;
import com.ikalagaming.factory.networking.request.serverbound.SetHotbarSlot;
import com.ikalagaming.factory.networking.request.serverbound.SetLook;
import com.ikalagaming.factory.networking.request.serverbound.SignIn;
import com.ikalagaming.factory.sim.Aim;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.BlockView;
import com.ikalagaming.factory.sim.Breaking;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.GameMode;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.BlockShapes;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkBlockView;
import com.ikalagaming.factory.world.ChunkCodec;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.Hardness;
import com.ikalagaming.factory.world.NeighborUpdates;
import com.ikalagaming.factory.world.Placing;
import com.ikalagaming.factory.world.Weather;
import com.ikalagaming.factory.world.World;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * The client's end of its connection to a server. Requests from the server arrive on server threads
 * and are applied on the main thread, through the executor it is given, so the {@link ClientWorld}
 * is only changed there.
 */
@Slf4j
public final class ClientSession implements ClientBoundRequestHandler {

    /** Makes nonces. */
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final Base64.Encoder BASE64 = Base64.getEncoder();
    private static final Base64.Decoder UNBASE64 = Base64.getDecoder();

    /**
     * The chunks the server sent.
     *
     * @return The world.
     */
    @Getter private final ClientWorld world = new ClientWorld();

    /**
     * The world's clock, kept in step with the server.
     *
     * @return The clock.
     */
    @Getter private final ClientClock clock = new ClientClock();

    /**
     * The world's weather, worked out from the clock; see {@link Weather}. Calm until the server
     * says otherwise.
     */
    @Getter private volatile Weather weather = new Weather(0, null);

    /** What falls where when it rains. Rain everywhere until the server says otherwise. */
    @Getter private volatile Weather.Climates climates = Weather.Climates.RAIN_EVERYWHERE;

    /**
     * The other players near, for drawing.
     *
     * @return The players.
     */
    @Getter private final OtherPlayers others = new OtherPlayers();

    /** The item entities in chunks this client has. Main thread only. */
    @Getter private final ClientItems items = new ClientItems();

    /** The creatures near the player, drawn between the places the server sent. */
    @Getter private final ClientCreatures creatures = new ClientCreatures();

    /**
     * The player's inventory and hotbars, as the server sent them.
     *
     * @return The inventory.
     */
    @Getter private final ClientInventory inventory = new ClientInventory();

    /** Lines the server sent for debugging, by channel. */
    private final Map<String, DebugLines> debugLines = new ConcurrentHashMap<>();

    /** Blocks changed ahead of the server, waiting for its answer. Main thread only. */
    private final PredictedBlocks predicted = new PredictedBlocks();

    /** Each block's shape, read from the definitions when first needed. */
    private BlockShapes shapes;

    /** The rules for placing blocks, read from the definitions when first needed. */
    private Placing placing;

    /** How long blocks take to break, from the definitions unless a test set them. */
    private Hardness hardness;

    /** Runs work on the main thread. */
    private final Executor mainThread;

    /** Told once the server accepts the join. */
    private final Consumer<Joined> onJoined;

    /** Told why, if the server turns the player away or can't prove who it is. */
    private final Consumer<String> onRefused;

    /** The player's master secret, which their key for each server comes from. */
    private final Identity identity;

    /** The host keys seen before, by server id. */
    private final KnownHosts knownHosts;

    /** The name the player signs in as. */
    private String username;

    /** This connection's nonce, sent in {@code Hello}. */
    private byte[] clientNonce;

    /** Whether the sign-in was sent, so a second {@code ServerHello} is ignored. */
    private boolean signInSent;

    /** Whether the session was refused, so nothing more is handled. */
    private boolean refused;

    /**
     * Whether the session was closed, so messages that arrived before it closed and still wait for
     * the main thread are dropped rather than handled against a world being torn down.
     */
    private boolean closed;

    /** Shows lines of chat. */
    private Consumer<ChatText> onChat = text -> {};

    /** Sends requests to the server; set once connected. */
    private Connection toServer;

    /**
     * The player's id, once joined.
     *
     * @return The id, or null before the server accepts the join.
     */
    @Getter private String playerId;

    /**
     * The prediction of the player's movement, once joined.
     *
     * @return The prediction, or null before the server accepts the join.
     */
    @Getter private Prediction prediction;

    /**
     * When the player's command frames run, once joined.
     *
     * @return The clock, or null before the server accepts the join.
     */
    @Getter private FrameClock frameClock;

    /**
     * A session.
     *
     * @param mainThread Runs work on the main thread.
     * @param identity The player's master secret.
     * @param knownHosts The host keys seen before.
     * @param onJoined Told on the main thread once the server accepts the join.
     * @param onRefused Told on the main thread, with the reason to show, if the server turns the
     *     player away or can't prove who it is.
     */
    public ClientSession(
            @NonNull Executor mainThread,
            @NonNull Identity identity,
            @NonNull KnownHosts knownHosts,
            @NonNull Consumer<Joined> onJoined,
            @NonNull Consumer<String> onRefused) {
        this.mainThread = mainThread;
        this.identity = identity;
        this.knownHosts = knownHosts;
        this.onJoined = onJoined;
        this.onRefused = onRefused;
    }

    /**
     * Join the server over a connection: say hello, check the server's proof of who it is, then
     * sign in with this player's key for that server. See {@link SignInProof}.
     *
     * @param connection Sends requests to the server.
     * @param name The name to join as.
     */
    public void join(@NonNull Connection connection, @NonNull String name) {
        toServer = connection;
        username = name;
        clientNonce = new byte[SignInProof.NONCE_BYTES];
        RANDOM.nextBytes(clientNonce);
        toServer.send(new Hello(BASE64.encodeToString(clientNonce)));
    }

    @Override
    public void handle(@NonNull ServerHello request) {
        if (signInSent || refused || toServer == null) {
            return;
        }
        final byte[] serverId;
        final byte[] hostKey;
        final byte[] serverNonce;
        final boolean proven;
        try {
            serverId = UNBASE64.decode(request.getServerId());
            hostKey = UNBASE64.decode(request.getHostKey());
            serverNonce = UNBASE64.decode(request.getServerNonce());
            proven =
                    serverId.length == SignInProof.SERVER_ID_BYTES
                            && Ed25519.verify(
                                    Ed25519.publicKey(hostKey),
                                    SignInProof.host(serverId, hostKey, clientNonce, serverNonce),
                                    UNBASE64.decode(request.getSignature()));
        } catch (IllegalArgumentException | NullPointerException e) {
            refuse("The server sent a greeting this can't read");
            return;
        }
        if (!proven) {
            refuse("The server couldn't prove who it is");
            return;
        }
        switch (knownHosts.check(serverId, hostKey)) {
            case CHANGED -> {
                refuse(
                        "This server's host key changed since you last joined it, so it may not"
                                + " be the same server. Not signing in.");
                return;
            }
            case NEW ->
                    log.info("First visit to server {}; its host key is now pinned", hex(serverId));
            case MATCH -> log.debug("Server {} proved its host key", hex(serverId));
        }
        final KeyPair key = identity.keyFor(serverId);
        final byte[] publicKey = key.getPublic().getEncoded();
        final byte[] signature =
                Ed25519.sign(
                        key.getPrivate(),
                        SignInProof.signIn(
                                serverId, hostKey, clientNonce, serverNonce, username, publicKey));
        signInSent = true;
        toServer.send(
                new SignIn(
                        username,
                        BASE64.encodeToString(publicKey),
                        BASE64.encodeToString(signature)));
    }

    /**
     * Set what shows lines of chat from the server.
     *
     * @param listener Gets each line, on the main thread.
     */
    public void setOnChat(@NonNull Consumer<ChatText> listener) {
        onChat = listener;
    }

    /**
     * Wear the player's own design, as the character creator saved it; the server keeps it and
     * shows it to everyone. Does nothing before joining.
     *
     * @param design The design as text, or empty to wear the game's design again.
     */
    public void setLook(@NonNull String design) {
        if (toServer != null && playerId != null) {
            toServer.send(new SetLook(design));
        }
    }

    /**
     * Say something in chat, or run a command if it starts with {@code /}.
     *
     * @param text What the player typed.
     */
    public void sendChat(@NonNull String text) {
        if (toServer != null && playerId != null) {
            toServer.send(new ChatSend(text));
        }
    }

    /**
     * Point a hotbar slot at an item, or empty it; the hotbar shows it at once.
     *
     * @param slot The slot, numbered across every hotbar.
     * @param item The item's full name, or blank.
     */
    public void sendHotbarSlot(int slot, @NonNull String item) {
        if (toServer != null && playerId != null) {
            inventory.setHotbarItem(slot, item);
            toServer.send(new SetHotbarSlot(slot, item));
        }
    }

    /**
     * Take items from the creative menu, or destroy some in it.
     *
     * @param item The item's full name.
     * @param count How many to take, or below zero, how many to destroy.
     */
    public void sendCreativeItems(@NonNull String item, long count) {
        if (toServer != null && playerId != null && count != 0) {
            toServer.send(new CreativeItems(item, count));
        }
    }

    @Override
    public void handle(@NonNull InventoryUpdate request) {
        inventory.apply(request);
    }

    @Override
    public void handle(@NonNull ChatMessage request) {
        onChat.accept(request.text());
    }

    @Override
    public void handle(@NonNull Disconnect request) {
        refuse(
                request.getReason() == null
                        ? "The server closed the connection"
                        : request.getReason());
    }

    /**
     * Give up on this session and say why.
     *
     * @param reason Why, to show the player.
     */
    private void refuse(@NonNull String reason) {
        if (refused) {
            return;
        }
        refused = true;
        log.warn("Not playing on the server: {}", reason);
        onRefused.accept(reason);
    }

    /**
     * Bytes as hex, for logs.
     *
     * @param bytes The bytes.
     * @return The hex.
     */
    private static String hex(byte @NonNull [] bytes) {
        return HexFormat.of().formatHex(bytes);
    }

    /**
     * Whether the server has accepted the join.
     *
     * @return True once joined.
     */
    public boolean isJoined() {
        return playerId != null;
    }

    /** Send the server the inputs it hasn't answered for yet. */
    public void sendInputs() {
        if (toServer == null || prediction == null) {
            return;
        }
        final PlayerInputs inputs = prediction.unacknowledged();
        if (inputs != null) {
            inputs.setSentNanos(System.nanoTime());
            toServer.send(inputs);
        }
    }

    @Override
    public void process(@NonNull Request request) {
        mainThread.execute(
                () -> {
                    if (!refused && !closed) {
                        request.handleUsing(this);
                    }
                });
    }

    @Override
    public void handle(@NonNull UpdateTagRegistry request) {
        // Tags aren't used by the client yet
    }

    @Override
    public void handle(@NonNull Joined request) {
        playerId = request.getPlayerId();
        others.setSelf(request.getEntity());
        prediction =
                new Prediction(
                        request.getFrame(),
                        Movement.at(
                                MoveMode.WALKING,
                                Math.round(request.getX() * Fixed.ONE),
                                Math.round(request.getY() * Fixed.ONE),
                                Math.round(request.getZ() * Fixed.ONE)),
                        GameMode.byOrdinal(request.getGameMode()),
                        blocksNow(),
                        this::breakMillis);
        frameClock = new FrameClock();
        frameClock.start(System.nanoTime());
        onJoined.accept(request);
    }

    @Override
    public void handle(@NonNull ChunkData request) {
        final ChunkPos pos = new ChunkPos(request.getX(), request.getY(), request.getZ());
        final Chunk chunk;
        try {
            chunk = ChunkCodec.decode(request.getChunk());
        } catch (RuntimeException e) {
            log.warn("The server sent chunk {} in a form this can't read", pos, e);
            return;
        }
        world.put(pos, chunk);
    }

    @Override
    public void handle(@NonNull TimeUpdate request) {
        clock.set(request.getTicks(), request.getTicksPerSecond());
    }

    @Override
    public void handle(@NonNull WeatherUpdate request) {
        try {
            climates = request.climates();
            weather = request.weather();
        } catch (IllegalArgumentException e) {
            log.warn("The server sent weather this can't read", e);
        }
    }

    @Override
    public void handle(@NonNull SnowLevels request) {
        final ChunkPos pos = new ChunkPos(request.getX(), request.getY(), request.getZ());
        final Optional<Chunk> held = world.chunk(pos);
        if (held.isEmpty() || request.getFills() == null) {
            return;
        }
        final byte[] levels;
        try {
            levels = ChunkCodec.decodeSnow(request.getFills());
        } catch (RuntimeException e) {
            log.warn("The server sent snow for chunk {} in a form this can't read", pos, e);
            return;
        }
        // A copy, since the renderer may be reading the one it has
        final Chunk chunk = held.get().copy();
        chunk.setSnowLevels(levels);
        world.put(pos, chunk);
    }

    @Override
    public void handle(@NonNull PlayerState request) {
        if (prediction == null) {
            return;
        }
        final long clientFrame = prediction.getFrame();
        others.onState(request.getFrame(), request.getOthers(), clientFrame);
        try {
            prediction.onServerState(
                    request.getFrame(),
                    request.movement(),
                    request.gameMode(),
                    request.getBuffered(),
                    request.getMissed());
        } catch (IllegalArgumentException e) {
            log.warn("The server sent a player state this can't read", e);
            return;
        }
        final long resync =
                frameClock.onServer(
                        request.getFrame(),
                        clientFrame,
                        request.getBuffered(),
                        request.getMissed(),
                        request.getEchoNanos(),
                        request.getHeldNanos(),
                        System.nanoTime());
        if (resync != FrameClock.NO_RESYNC) {
            log.info(
                    "Resyncing the command frames from {} to {}; the server answered for {}",
                    prediction.getFrame(),
                    resync,
                    request.getFrame());
            prediction.resync(resync);
        }
    }

    @Override
    public void handle(@NonNull PlayerLook request) {
        try {
            others.onLook(request.getEntity(), request.appearance());
        } catch (IllegalArgumentException e) {
            log.warn("The server sent a player look this can't read", e);
        }
    }

    /**
     * The lines the server sent for debugging, on every channel. Any thread.
     *
     * @return The lines, which nothing changes once sent.
     */
    public Collection<DebugLines> debugLines() {
        return debugLines.values();
    }

    @Override
    public void handle(@NonNull DebugLines request) {
        if (request.getChannel() == null
                || request.getPoints().size() != request.size() * DebugLines.NUMBERS_PER_LINE) {
            log.warn("The server sent debug lines this can't read");
            return;
        }
        if (request.size() == 0) {
            debugLines.remove(request.getChannel());
        } else {
            debugLines.put(request.getChannel(), request);
        }
    }

    @Override
    public void handle(@NonNull BlockChanges request) {
        final int count = request.size();
        if (request.getPositions().size() != count * 3) {
            log.warn("The server sent block changes this can't read");
            return;
        }
        // Kept first, as the blocks were, so frames before the change replay without it
        final BlockView before = blocksNow();
        final Map<ChunkPos, Chunk> changed = new LinkedHashMap<>();
        for (int i = 0; i < count; ++i) {
            final int x = request.getPositions().get(3 * i);
            final int y = request.getPositions().get(3 * i + 1);
            final int z = request.getPositions().get(3 * i + 2);
            final ChunkPos pos = ChunkPos.containing(x, y, z);
            Chunk chunk = changed.get(pos);
            if (chunk == null) {
                final Optional<Chunk> held = world.chunk(pos);
                if (held.isEmpty()) {
                    continue;
                }
                // A copy, since the renderer may be reading the one it has
                chunk = held.get().copy();
                changed.put(pos, chunk);
            }
            if (prediction != null) {
                prediction.blockChanged(x, y, z, request.getFrame(), before);
            }
            final Block block = request.block(i);
            predicted.serverChanged(x, y, z, block);
            chunk.setBlock(
                    Math.floorMod(x, World.CHUNK_SIZE),
                    Math.floorMod(y, World.CHUNK_SIZE),
                    Math.floorMod(z, World.CHUNK_SIZE),
                    block);
        }
        changed.forEach(world::put);
    }

    @Override
    public void handle(@NonNull ItemUpdates request) {
        items.onUpdates(request, prediction == null ? request.getFrame() : prediction.getFrame());
    }

    @Override
    public void handle(@NonNull CreatureUpdates request) {
        creatures.onUpdates(
                request, prediction == null ? request.getFrame() : prediction.getFrame());
    }

    @Override
    public void handle(@NonNull BlockActionsAnswered request) {
        settle(predicted.answered(request.getFrame()), request.getFrame());
    }

    /**
     * Place a block as the server will for an input that presses place, so it shows at once: the
     * same rules, from the predicted movement after the input's frame. An item whose use places
     * another block, like a flint and steel's fire, places that block. A door aimed at opens or
     * closes instead, unless the player sneaks. The server's answer for the frame keeps it or puts
     * back what was there.
     *
     * @param frame The frame just stepped.
     * @param input Its input.
     * @return Where the block went, or the door opened or closed; null if this frame places
     *     nothing.
     */
    public Placing.Target predictPlace(long frame, @NonNull PlayerInput input) {
        if (prediction == null) {
            return null;
        }
        // Changes whose answer never came, such as those of a lost input, go back to the server's
        settle(predicted.expire(frame - Prediction.RING), frame);
        if (!input.held(PlayerInput.PLACE)) {
            return null;
        }
        final GameMode mode = prediction.gameMode();
        if (mode == GameMode.SPECTATOR) {
            return null;
        }
        final Placing rules = placingRules();
        final Movement movement = prediction.movement(frame);
        final Aim.Hit hit = Aim.from(blocksNow(), movement, mode);
        if (hit == null) {
            return null;
        }
        if (!input.held(PlayerInput.DOWN)
                && rules.getDoors().isDoor(knownBlockAt(hit.x(), hit.y(), hit.z()))) {
            for (Placing.Change change :
                    rules.getDoors().toggled(hit.x(), hit.y(), hit.z(), this::knownBlockAt)) {
                final Block before = knownBlockAt(change.x(), change.y(), change.z());
                changeLocally(change.x(), change.y(), change.z(), change.block(), frame);
                predicted.predicted(change.x(), change.y(), change.z(), frame, before);
            }
            return new Placing.Target(hit.x(), hit.y(), hit.z());
        }
        final String item = inventory.hotbarItem(input.slot());
        final String placed = rules.blockOf(item);
        if (placed == null || (mode == GameMode.SURVIVAL && inventory.count(item) < 1)) {
            return null;
        }
        final Placing.Target target = rules.target(hit, this::knownBlock);
        if (target == null) {
            return null;
        }
        final Block block = rules.placed(placed, hit, target, movement.yaw(), this::knownBlockAt);
        if (block == null) {
            return null;
        }
        final List<Placing.Change> cells = new ArrayList<>();
        cells.add(new Placing.Change(target.x(), target.y(), target.z(), block));
        cells.addAll(rules.alsoPlaced(block, target));
        for (Placing.Change cell : cells) {
            if (Placing.overlaps(
                    blockShapes().shape(cell.block()),
                    new Placing.Target(cell.x(), cell.y(), cell.z()),
                    movement)) {
                return null;
            }
        }
        // Every cell first, so a door's halves see each other when the neighbors are checked
        for (Placing.Change cell : cells) {
            final Block before = knownBlockAt(cell.x(), cell.y(), cell.z());
            changeLocally(cell.x(), cell.y(), cell.z(), cell.block(), frame);
            predicted.predicted(cell.x(), cell.y(), cell.z(), frame, before);
        }
        for (Placing.Change cell : cells) {
            reshapeAround(rules, cell.x(), cell.y(), cell.z(), frame);
        }
        return target;
    }

    /**
     * Break a block as the server will when the frame's predicted breaking finished one, so it goes
     * at once. The server's answer for the frame keeps it gone or puts it back.
     *
     * @param frame The frame just stepped, after {@link #predictPlace} for it.
     * @return True if a block was broken.
     */
    public boolean predictBreak(long frame) {
        if (prediction == null) {
            return false;
        }
        final Breaking.State state = prediction.breaking(frame);
        if (!state.broke()) {
            return false;
        }
        final Block before = knownBlockAt(state.x(), state.y(), state.z());
        if (before == null) {
            return false;
        }
        changeLocally(state.x(), state.y(), state.z(), World.AIR, frame);
        predicted.predicted(state.x(), state.y(), state.z(), frame, before);
        reshapeAround(placingRules(), state.x(), state.y(), state.z(), frame);
        return true;
    }

    /**
     * Predict what a change does to the blocks around it, as the server's neighbor updates will:
     * blocks that lose their support break (the server drops their items), stairs take their
     * corners. Each is a predicted change of its own, so it goes back with its cause if the server
     * refuses that.
     *
     * @param rules The placing rules.
     * @param x The changed block's x.
     * @param y Its y.
     * @param z Its z.
     * @param frame The command frame it changed in.
     */
    private void reshapeAround(@NonNull Placing rules, int x, int y, int z, long frame) {
        final NeighborUpdates updates = new NeighborUpdates(blockShapes().table(), rules);
        updates.changed(x, y, z);
        updates.run(
                new NeighborUpdates.Blocks() {
                    @Override
                    public Block block(int bx, int by, int bz) {
                        return knownBlockAt(bx, by, bz);
                    }

                    @Override
                    public void set(int bx, int by, int bz, @NonNull Block block) {
                        changeLocally(bx, by, bz, block, frame);
                    }
                },
                NeighborUpdates.MAX_UPDATES,
                change ->
                        predicted.predicted(
                                change.x(), change.y(), change.z(), frame, change.before()));
    }

    /**
     * The player's breaking after the latest predicted frame, for the crack overlay.
     *
     * @return The breaking; nothing before joining.
     */
    public Breaking.State breaking() {
        return prediction == null
                ? Breaking.State.NONE
                : prediction.breaking(prediction.getFrame());
    }

    /**
     * How long a block this client has takes the player to break.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param gameMode The player's game mode.
     * @return The time in milliseconds, or {@link Breaking.Times#CANNOT}.
     */
    private long breakMillis(int x, int y, int z, @NonNull GameMode gameMode) {
        final String name = knownBlock(x, y, z);
        return name == null ? Breaking.Times.CANNOT : hardnessRules().millis(name, gameMode);
    }

    /**
     * Point the selected slot of the shown hotbar at the item of the block aimed at, as Minecraft's
     * pick block does. Hotbar slots hold no items, only which item they show, so this works in
     * survival too; the slot then shows how many of it the inventory has.
     *
     * @return The item picked, or null if nothing is aimed at or no item places the block.
     */
    public String pickBlock() {
        final Aim.Hit hit = aimed();
        if (hit == null) {
            return null;
        }
        final String name = world.blockName(hit.x(), hit.y(), hit.z());
        if (name == null || !placingRules().placeable(name)) {
            return null;
        }
        sendHotbarSlot(inventory.getShownBar() * Hotbars.SLOTS + inventory.getSelectedSlot(), name);
        return name;
    }

    /**
     * What the player aims at after the latest predicted frame, as placing would see it.
     *
     * @return The block, or null if none is in reach or before joining.
     */
    public Aim.Hit aimed() {
        if (prediction == null) {
            return null;
        }
        return Aim.from(
                blocksNow(), prediction.movement(prediction.getFrame()), prediction.gameMode());
    }

    /**
     * A block's shape, as movement and aiming see it.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The shape; full where the chunk isn't here.
     */
    public BlockShape shapeAt(int x, int y, int z) {
        return blocksNow().shape(x, y, z);
    }

    /**
     * What of a block is aimed at and outlined: its collision, or the outline a block without
     * collision gives.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The outline; full where the chunk isn't here.
     */
    public BlockShape outlineAt(int x, int y, int z) {
        return blocksNow().outline(x, y, z);
    }

    /**
     * How many block changes are waiting for the server's answer.
     *
     * @return The count.
     */
    public int waitingBlockChanges() {
        return predicted.size();
    }

    /**
     * Use other block shapes, placing rules and break times than the definitions', for tests.
     *
     * @param blockShapes The shapes.
     * @param rules The placing rules.
     * @param times The break times.
     */
    void useRules(
            @NonNull BlockShapes blockShapes, @NonNull Placing rules, @NonNull Hardness times) {
        shapes = blockShapes;
        placing = rules;
        hardness = times;
    }

    /**
     * Each block's shape, read from the definitions the first time.
     *
     * @return The shapes.
     */
    private BlockShapes blockShapes() {
        if (shapes == null) {
            shapes = BlockCollisions.shapes();
        }
        return shapes;
    }

    /**
     * The rules for placing, read from the definitions the first time.
     *
     * @return The rules.
     */
    private Placing placingRules() {
        if (placing == null) {
            placing = BlockCollisions.placing();
        }
        return placing;
    }

    /**
     * How long blocks take to break, read from the definitions the first time.
     *
     * @return The times.
     */
    private Hardness hardnessRules() {
        if (hardness == null) {
            hardness = BlockCollisions.hardness();
        }
        return hardness;
    }

    /**
     * A block the client has.
     *
     * @param x Its x.
     * @param y Its y.
     * @param z Its z.
     * @return Its full name, or null if its chunk isn't here.
     */
    private String knownBlock(int x, int y, int z) {
        return world.blockName(x, y, z);
    }

    /**
     * The block at a position, with its state, as this client has it.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @return The block, or null if its chunk isn't here.
     */
    private Block knownBlockAt(int x, int y, int z) {
        return world.block(x, y, z);
    }

    /**
     * Put back blocks the server has answered for where they differ from what it has.
     *
     * @param settled The blocks, as the server has them.
     * @param frame The frame the client's movement first sees them in, less one.
     */
    private void settle(@NonNull List<PredictedBlocks.Settled> settled, long frame) {
        for (PredictedBlocks.Settled block : settled) {
            final Block now = knownBlockAt(block.x(), block.y(), block.z());
            if (now != null && !now.equals(block.block())) {
                changeLocally(block.x(), block.y(), block.z(), block.block(), frame);
            }
        }
    }

    /**
     * Change a block here, ahead of or back from the server, keeping the block before for replaying
     * earlier frames.
     *
     * @param x The block's x.
     * @param y The block's y.
     * @param z The block's z.
     * @param block The new block.
     * @param frame The command frame it changed in; movement sees it from the next one.
     */
    private void changeLocally(int x, int y, int z, @NonNull Block block, long frame) {
        final ChunkPos pos = ChunkPos.containing(x, y, z);
        final Optional<Chunk> held = world.chunk(pos);
        if (held.isEmpty()) {
            return;
        }
        if (prediction != null) {
            prediction.blockChanged(x, y, z, frame, blocksNow());
        }
        // A copy, since the renderer may be reading the one it has
        final Chunk chunk = held.get().copy();
        chunk.setBlock(
                Math.floorMod(x, World.CHUNK_SIZE),
                Math.floorMod(y, World.CHUNK_SIZE),
                Math.floorMod(z, World.CHUNK_SIZE),
                block);
        world.put(pos, chunk);
    }

    /**
     * Movement's view of the blocks this client has now.
     *
     * @return The view.
     */
    private BlockView blocksNow() {
        return new ChunkBlockView(pos -> world.chunk(pos).orElse(null), blockShapes());
    }

    @Override
    public void handle(@NonNull ChunkUnload request) {
        world.remove(new ChunkPos(request.getX(), request.getY(), request.getZ()));
    }

    /**
     * The connection to the server.
     *
     * @return The connection, or null before joining or after leaving.
     */
    public Connection getConnection() {
        return toServer;
    }

    /** Drop everything, as when leaving the world. */
    public void close() {
        closed = true;
        world.clear();
        if (toServer != null) {
            toServer.disconnect();
        }
        toServer = null;
        playerId = null;
        prediction = null;
        frameClock = null;
        predicted.clear();
        items.clear();
        creatures.clear();
    }
}
