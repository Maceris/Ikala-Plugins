package com.ikalagaming.factory.server;

import com.ikalagaming.factory.inventory.Hotbars;
import com.ikalagaming.factory.inventory.MergedInventory;
import com.ikalagaming.factory.networking.base.Request;
import com.ikalagaming.factory.save.Accounts;
import com.ikalagaming.factory.sim.Appearance;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.networking.Connection;

import lombok.Getter;
import lombok.NonNull;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A player in an open world, as the server sees them: where they are, and which chunks they have
 * been sent. Only touched on the server's tick thread.
 */
public final class ServerPlayer {

    /**
     * The player's account: who they are and their role.
     *
     * @return The account.
     */
    @Getter private volatile Accounts.Account account;

    /**
     * Change the player's account, as when an operator changes their role.
     *
     * @param changed The account, with the same id.
     */
    void setAccount(@NonNull Accounts.Account changed) {
        account = changed;
    }

    /**
     * The player's id.
     *
     * @return The id.
     */
    @Getter private final String id;

    /**
     * The name the player joined as.
     *
     * @return The name.
     */
    @Getter private final String name;

    /**
     * Sends requests to the player's client.
     *
     * @return The connection.
     */
    @Getter private final Connection<Request> connection;

    /**
     * The x of the player's feet, in blocks.
     *
     * @return The position.
     */
    @Getter private double x;

    /**
     * The y of the player's feet, in blocks.
     *
     * @return The position.
     */
    @Getter private double y;

    /**
     * The z of the player's feet, in blocks.
     *
     * @return The position.
     */
    @Getter private double z;

    /**
     * The player's simulated entity.
     *
     * @return The entity.
     */
    @Getter private final long entity;

    /** The player's inputs waiting for their frames. Tick thread only. */
    final InputBuffer inputs = new InputBuffer();

    /** When the newest input message was sent, by the client's clock, or 0. Tick thread only. */
    long echoNanos;

    /** When that message was handled, by the server's clock. Tick thread only. */
    long echoReceivedNanos;

    /** Chunks the client has been sent and not told to drop. */
    final Set<ChunkPos> sent = new HashSet<>();

    /** What a fake player does each frame, or null for a real player. Tick thread only. */
    BotBehavior bot;

    /** The inputs being recorded for {@code /bot record}, or null. Tick thread only. */
    List<PlayerInput> recording;

    /** The name the recording is kept under. Tick thread only. */
    String recordingName;

    /** The look of each player last sent to the client, by entity, while they are near. */
    final Map<Long, Appearance> looksSent = new HashMap<>();

    /** What the player carries. Tick thread only. */
    final MergedInventory inventory = new MergedInventory();

    /** The player's hotbars. Tick thread only. */
    final Hotbars hotbars = new Hotbars();

    /** Whether the hotbars changed since the client was last sent them. Tick thread only. */
    boolean hotbarsChanged;

    /**
     * The command frame of the player's last place, refused or not, so places come no faster than
     * {@link com.ikalagaming.factory.world.Placing#REPEAT_FRAMES} apart. Tick thread only.
     */
    long lastPlaceFrame = Long.MIN_VALUE / 2;

    /**
     * Whether the player did something to blocks this frame, which they are told was answered once
     * its changes are sent. Tick thread only.
     */
    boolean blockActions;

    /**
     * The command frame the player was last told their breaking was answered for, so frames held
     * breaking are answered at least every {@link ServerWorld#BREAK_ANSWER_FRAMES}. Tick thread
     * only.
     */
    long lastBreakAnswer = Long.MIN_VALUE / 2;

    /** Whether the player held use in the last frame. Tick thread only. */
    boolean using;

    /** Something the client has, as last sent. */
    static final class Known {
        /** The command frame it was last there in, to tell when it goes. */
        long frame;

        /** Its x, in fixed point. */
        private final long x;

        /** Its y. */
        private final long y;

        /** Its z. */
        private final long z;

        /** Its count, or which way it faces. */
        private final long extra;

        /**
         * Something as sent.
         *
         * @param frame The command frame.
         * @param x Its x, in fixed point.
         * @param y Its y.
         * @param z Its z.
         * @param extra Its count, or which way it faces.
         */
        Known(long frame, long x, long y, long z, long extra) {
            this.frame = frame;
            this.x = x;
            this.y = y;
            this.z = z;
            this.extra = extra;
        }

        /**
         * Whether it is still as it was sent.
         *
         * @param nowX Its x now.
         * @param nowY Its y.
         * @param nowZ Its z.
         * @param nowExtra Its count, or which way it faces.
         * @return True if nothing changed.
         */
        boolean isAt(long nowX, long nowY, long nowZ, long nowExtra) {
            return x == nowX && y == nowY && z == nowZ && extra == nowExtra;
        }
    }

    /** The item entities the client has, by entity. Tick thread only. */
    final java.util.Map<Long, Known> knownItems = new java.util.HashMap<>();

    /** The creatures the client has, by entity. Tick thread only. */
    final java.util.Map<Long, Known> knownCreatures = new java.util.HashMap<>();

    /** Chunks being generated or encoded for this player. */
    final Set<ChunkPos> pending = new HashSet<>();

    /** The chunk the player was in when chunks were last chosen, or null before that. */
    ChunkPos center;

    /** The chunks near {@link #center}, nearest first. */
    List<ChunkPos> wanted = List.of();

    /**
     * A player.
     *
     * @param account The player's account. The player's id.
     * @param connection Sends requests to the player's client.
     * @param x The x of the player's feet.
     * @param y The y of the player's feet.
     * @param z The z of the player's feet.
     */
    ServerPlayer(
            @NonNull Accounts.Account account,
            @NonNull Connection<Request> connection,
            long entity,
            double x,
            double y,
            double z) {
        this.account = account;
        this.id = account.id();
        this.name = account.username();
        this.connection = connection;
        this.entity = entity;
        moveTo(x, y, z);
    }

    /**
     * Whether this is a fake player, with no client. Tick thread only.
     *
     * @return True for a bot.
     */
    public boolean isBot() {
        return bot != null;
    }

    /**
     * Move the player.
     *
     * @param newX The x of the player's feet.
     * @param newY The y of the player's feet.
     * @param newZ The z of the player's feet.
     */
    void moveTo(double newX, double newY, double newZ) {
        x = newX;
        y = newY;
        z = newZ;
    }

    /**
     * The chunk the player is in.
     *
     * @return The chunk.
     */
    public ChunkPos chunk() {
        return ChunkPos.containing(
                (long) Math.floor(x), (long) Math.floor(y), (long) Math.floor(z));
    }

    /**
     * How far a chunk is from the player's chunk, so chunks are sent nearest first.
     *
     * @param pos The chunk.
     * @return The squared distance between chunk centers, in chunks.
     */
    long distanceSquared(@NonNull ChunkPos pos) {
        final ChunkPos here = chunk();
        final long dx = pos.x() - here.x();
        final long dy = pos.y() - here.y();
        final long dz = pos.z() - here.z();
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * Whether a chunk is within a box of chunks around the player's chunk.
     *
     * @param pos The chunk.
     * @param radius How many chunks out sideways.
     * @param verticalRadius How many chunks up and down.
     * @return True if it is in the box.
     */
    boolean isNear(@NonNull ChunkPos pos, int radius, int verticalRadius) {
        final ChunkPos here = chunk();
        return Math.abs(pos.x() - here.x()) <= radius
                && Math.abs(pos.z() - here.z()) <= radius
                && Math.abs(pos.y() - here.y()) <= verticalRadius;
    }
}
