package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.server.BotBehavior;
import com.ikalagaming.factory.server.TeleportRequest;
import com.ikalagaming.factory.sim.Angle;
import com.ikalagaming.factory.sim.BlockShape;
import com.ikalagaming.factory.sim.Body;
import com.ikalagaming.factory.sim.Fixed;
import com.ikalagaming.factory.sim.Frames;
import com.ikalagaming.factory.sim.MoveMode;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * A bot walking to a block: it asks navigation for a path on a worker thread, standing still while
 * it waits, then follows it. A long path comes a piece at a time, and it asks for the next piece at
 * the end of each. Tick thread only. See the Navigation design doc, "Following a Path".
 *
 * <ul>
 *   <li>When blocks change on the path still ahead, it checks the moves there against the world as
 *       it is now; if one can't be made any more, it mends the path with a short search back to a
 *       later point of it, and asks for a new path only if that fails.
 *   <li>When it gets stuck, it mends once, then asks again from where it is.
 *   <li>When the path stopped short of the goal, it asks again, a few times, then gives up and
 *       stands.
 *   <li>It claims the places it will enter in the next second, so other creatures' searches steer
 *       around it ({@link Crowd}).
 *   <li>A profile that opens doors stops before a closed door on its path, looks at it and presses
 *       the place button, as a player opens one, then waits for it to open.
 * </ul>
 */
public final class GoTo implements BotBehavior {

    /** How the bot is doing. */
    public enum Status {
        /** Waiting for a path. */
        SEARCHING,
        /** Following one. */
        WALKING,
        /** At the goal. */
        ARRIVED,
        /** Out of tries. */
        GAVE_UP
    }

    /** How many paths it asks for before giving up. */
    static final int MAX_SEARCHES = 4;

    /** Frames it waits after a search that found nothing, for nav chunks to be built: a second. */
    static final int RETRY_FRAMES = PathFollower.STUCK_FRAMES;

    /** How long it waits for a door it pressed at to open before pressing again: half a second. */
    static final int DOOR_WAIT_FRAMES = 500 / Frames.FRAME_MILLIS;

    /** How many times it presses at one door before leaving it to the follower. */
    static final int DOOR_PRESSES = 4;

    /**
     * How near a closed door it stops to open it, from the middle of its body to the middle of the
     * door's cell along the ground, in meters: short of the panel, well within reach.
     */
    static final double DOOR_REACH = 1.6;

    /** How many moves ahead it looks for a closed door. */
    private static final int DOOR_AHEAD = 2;

    /** How far ahead it claims places, in seconds of walking. */
    private static final double CLAIM_SECONDS = 1;

    /** Frames between claims while on the same move: half a claim's life. */
    private static final int CLAIM_REFRESH_FRAMES = PathFollower.STUCK_FRAMES / 2;

    /** Finds paths. */
    private final Navigation navigation;

    /** How the body moves. */
    private final MovementProfile profile;

    /** How high its eyes are above its feet, in fixed point, to aim at doors. */
    private final long eyeHeight;

    /** The body, for following paths. */
    private final Body body;

    /** The goal cell's x. */
    private final int goalX;

    /** The goal cell's y. */
    private final int goalY;

    /** The goal cell's z. */
    private final int goalZ;

    /** The search under way, or null. */
    private CompletableFuture<NavPath> searching;

    /** The path being followed, or null. */
    private NavPath path;

    /** Follows {@link #path}, or null. */
    private PathFollower follower;

    /** How many searches it started. */
    private int searches;

    /** Frames left to wait before searching again. */
    private int wait;

    /** How it is doing. */
    private Status status = Status.SEARCHING;

    /** Its number in the crowd. */
    private final int owner = Crowd.newOwner();

    /** The navigation version the path was asked for at: changes after it are checked. */
    private long version;

    /** Whether the search under way mends the path rather than finding a new one. */
    private boolean mending;

    /** Whether it already tried mending since it last got stuck on this path. */
    private boolean mendedStuck;

    /** The move it last claimed places from, or -1. */
    private int claimedMove = -1;

    /** The frame it last claimed places at. */
    private long claimedFrame;

    /** How many times it mended a path, for tests. */
    private int mends;

    /** The door it last pressed at, packed, or 0 for none yet. */
    private long door;

    /** How many times it pressed at that door. */
    private int doorPresses;

    /** The frame it last pressed at a door. */
    private long doorFrame = Long.MIN_VALUE / 2;

    /** The first frame it can teleport again. */
    private long teleportFrame = Long.MIN_VALUE;

    /** The teleport it asked for with its last input, or null. */
    private TeleportRequest teleport;

    /**
     * Walk a player's body to a block.
     *
     * @param navigation Finds paths.
     * @param profile How the body moves.
     * @param goalX The goal cell's x.
     * @param goalY The goal cell's y.
     * @param goalZ The goal cell's z.
     */
    public GoTo(
            @NonNull Navigation navigation,
            @NonNull MovementProfile profile,
            int goalX,
            int goalY,
            int goalZ) {
        this(navigation, profile, Body.PLAYER, goalX, goalY, goalZ);
    }

    /**
     * Walk a body to a block.
     *
     * @param navigation Finds paths.
     * @param profile How the body moves.
     * @param body The body, whose eyes aim at doors.
     * @param goalX The goal cell's x.
     * @param goalY The goal cell's y.
     * @param goalZ The goal cell's z.
     */
    public GoTo(
            @NonNull Navigation navigation,
            @NonNull MovementProfile profile,
            @NonNull Body body,
            int goalX,
            int goalY,
            int goalZ) {
        this.navigation = navigation;
        this.profile = profile;
        this.eyeHeight = body.eyeHeight();
        this.body = body;
        this.goalX = goalX;
        this.goalY = goalY;
        this.goalZ = goalZ;
    }

    /**
     * How the bot is doing.
     *
     * @return The status.
     */
    public Status status() {
        return status;
    }

    /**
     * The path being followed.
     *
     * @return The path, or null while there is none.
     */
    public NavPath path() {
        return path;
    }

    /**
     * How many times it mended its path.
     *
     * @return The count.
     */
    public int mends() {
        return mends;
    }

    @Override
    public TeleportRequest teleport() {
        return teleport;
    }

    @Override
    public PlayerInput input(
            long frame, @NonNull Movement self, @NonNull Function<String, Movement> players) {
        teleport = null;
        // A flier up in the air hovers while it waits or once it is there, rather than falling
        final boolean hovers =
                profile.flies() && self.mode() == MoveMode.FLYING && !self.onGround();
        final PlayerInput still = new PlayerInput(hovers ? PlayerInput.FLY : 0, self.yaw(), 0);
        if (status == Status.ARRIVED || status == Status.GAVE_UP) {
            navigation.crowd().clear(owner);
            return still;
        }
        if (follower != null
                && navigation.changedAhead(version, path.moves(), follower.moveIndex())) {
            // Check what is ahead against the world as it is now
            version = navigation.version();
            final int broken =
                    PathRepair.firstBroken(
                            navigation.view(), profile, path.moves(), follower.moveIndex());
            if (broken >= 0) {
                return mend(self, broken, still);
            }
        }
        if (follower != null) {
            final PlayerInput opening = openDoor(frame, self);
            if (opening != null) {
                return opening;
            }
            final PlayerInput input = followerInput(self, frame);
            switch (follower.status()) {
                case FOLLOWING -> {
                    claim(frame);
                    return input;
                }
                case ARRIVED -> {
                    if (path.reached()) {
                        status = Status.ARRIVED;
                        follower = null;
                        return still;
                    }
                    if (path.onTheWay()) {
                        // The end of a piece: the next one is a step on, not a retry
                        searches = 0;
                    }
                    // Else at the nearest place it knew of; the world may have changed since
                }
                case STUCK -> {
                    if (!mendedStuck) {
                        // Pushed off, or blocked by something the nav data doesn't know of
                        mendedStuck = true;
                        return mend(self, follower.moveIndex(), still);
                    }
                    // Else ask again from here
                }
            }
            follower = null;
        }
        if (searching == null) {
            if (wait > 0) {
                --wait;
                return still;
            }
            if (searches >= MAX_SEARCHES) {
                status = Status.GAVE_UP;
                return still;
            }
            ++searches;
            status = Status.SEARCHING;
            version = navigation.version();
            mendedStuck = false;
            searching =
                    navigation.findPath(
                            profile,
                            self.x(),
                            self.y(),
                            self.z(),
                            goalX,
                            goalY,
                            goalZ,
                            owner,
                            Navigation.DEFAULT_PRIORITY);
            return still;
        }
        if (!searching.isDone()) {
            return still;
        }
        // A search that threw counts as one that found nothing
        final NavPath found =
                searching.isCompletedExceptionally() ? NavPath.none() : searching.join();
        searching = null;
        if (mending) {
            mending = false;
            if (!found.isEmpty()) {
                ++mends;
                return follow(found, self, frame);
            }
            // Couldn't be mended: ask for a new path, which counts as a try
            return still;
        }
        if (found.isEmpty()) {
            if (found.reached()) {
                // Already there
                status = Status.ARRIVED;
                path = found;
            } else {
                wait = RETRY_FRAMES;
            }
            return still;
        }
        return follow(found, self, frame);
    }

    /**
     * Open a closed door just ahead on the path, as a player does: stop near it, look at it and
     * press the place button, then wait for it to open.
     *
     * @param frame The frame.
     * @param self Where the body is.
     * @return The input, or null if there is no closed door to open here.
     */
    private PlayerInput openDoor(long frame, Movement self) {
        if (!profile.opensDoors() || follower.status() != PathFollower.Status.FOLLOWING) {
            return null;
        }
        final NavView view = navigation.view();
        final List<Move> moves = path.moves();
        final int end = Math.min(moves.size(), follower.moveIndex() + DOOR_AHEAD);
        for (int i = follower.moveIndex(); i < end; ++i) {
            final Move move = moves.get(i);
            final OptionalLong found =
                    view.closedDoor(profile.size(), move.x(), move.y(), move.z());
            if (found.isEmpty()) {
                continue;
            }
            final long cell = found.getAsLong();
            final double dx = NavView.unpackX(cell) + 0.5 - (double) self.x() / Fixed.ONE;
            final double dz = NavView.unpackZ(cell) + 0.5 - (double) self.z() / Fixed.ONE;
            final double across = Math.hypot(dx, dz);
            if (across > DOOR_REACH) {
                return null;
            }
            if (cell != door) {
                door = cell;
                doorPresses = 0;
            }
            if (doorPresses >= DOOR_PRESSES) {
                // It won't open: leave it to the follower, which gets stuck and mends
                return null;
            }
            final double eye = (double) (self.y() + eyeHeight) / Fixed.ONE;
            final double dy = NavView.unpackY(cell) + 0.5 - eye;
            // Positive pitch looks down
            final int pitch =
                    (int) Math.round(Math.atan2(-dy, across) / (2 * Math.PI) * Angle.TURN);
            final int yaw = BotBehavior.yawToward(dx, dz);
            if (frame - doorFrame < DOOR_WAIT_FRAMES) {
                return new PlayerInput(0, yaw, pitch);
            }
            doorFrame = frame;
            ++doorPresses;
            return new PlayerInput(PlayerInput.PLACE, yaw, pitch);
        }
        return null;
    }

    /**
     * A path that ends with a flight into an air leaf holding the goal, ending at the goal's cell
     * instead, so the body stops there rather than anywhere in the leaf.
     *
     * @param found The path.
     * @return The path, the same one if it doesn't end in such a leaf.
     */
    private NavPath toGoalCell(NavPath found) {
        final List<Move> moves = found.moves();
        if (!found.reached() || moves.isEmpty()) {
            return found;
        }
        final Move last = moves.getLast();
        if (last.side() == 1
                || goalX < last.x()
                || goalX >= last.x() + last.side()
                || goalY < last.y()
                || goalY >= last.y() + last.side()
                || goalZ < last.z()
                || goalZ >= last.z() + last.side()) {
            return found;
        }
        final List<Move> ended = new ArrayList<>(moves);
        ended.set(
                ended.size() - 1,
                new Move(
                        last.kind(), goalX, goalY, goalZ, goalY * BlockShape.CELL, last.cost(), 1));
        return new NavPath(ended, true, found.cost(), found.expanded(), found.onTheWay());
    }

    /**
     * The follower's input for a frame, and the teleport it asks for, if any. A teleport is taken
     * to happen, so it doesn't ask again until its teleport is ready; if the world refused it, the
     * follower asks again then.
     *
     * @param self Where the body is.
     * @param frame The frame.
     * @return The input.
     */
    private PlayerInput followerInput(Movement self, long frame) {
        final PlayerInput input = follower.input(self, frame >= teleportFrame);
        teleport = follower.teleport();
        if (teleport != null) {
            teleportFrame = frame + profile.teleportFrames();
        }
        return input;
    }

    /**
     * Start following a path.
     *
     * @param found The path.
     * @param self Where the body is.
     * @param frame The frame.
     * @return The first input.
     */
    private PlayerInput follow(NavPath found, Movement self, long frame) {
        path = toGoalCell(found);
        follower = new PathFollower(path, profile, body, navigation.view());
        status = Status.WALKING;
        claimedMove = -1;
        final PlayerInput input = followerInput(self, frame);
        claim(frame);
        return input;
    }

    /**
     * Stand still and mend the path on a worker: a short search from here back to it, from a move
     * on.
     *
     * @param self Where the body is.
     * @param from The first move whose end may be rejoined.
     * @param still Standing still.
     * @return Standing still, while the search runs.
     */
    private PlayerInput mend(Movement self, int from, PlayerInput still) {
        final NavPath old = path;
        follower = null;
        mending = true;
        status = Status.SEARCHING;
        version = navigation.version();
        searching =
                navigation.mend(
                        profile,
                        self.x(),
                        self.y(),
                        self.z(),
                        old,
                        from,
                        owner,
                        Navigation.DEFAULT_PRIORITY);
        return still;
    }

    /**
     * Claim the places the body will enter in the next second, when it starts a new move or the
     * last claim is half run out.
     *
     * @param frame The frame.
     */
    private void claim(long frame) {
        if (follower == null || follower.status() != PathFollower.Status.FOLLOWING) {
            return;
        }
        final int at = follower.moveIndex();
        if (at == claimedMove && frame - claimedFrame < CLAIM_REFRESH_FRAMES) {
            return;
        }
        claimedMove = at;
        claimedFrame = frame;
        final List<Move> moves = path.moves();
        final double reach = profile.walkSpeed() * CLAIM_SECONDS;
        final List<Long> ahead = new ArrayList<>();
        double walked = 0;
        for (int i = at; i < moves.size() && walked <= reach; ++i) {
            final Move from = moves.get(i - 1);
            final Move move = moves.get(i);
            walked += Math.hypot(move.x() - from.x(), move.z() - from.z());
            ahead.add(move.place());
        }
        navigation
                .crowd()
                .claim(
                        owner,
                        ahead.stream().mapToLong(Long::longValue).toArray(),
                        System.nanoTime());
    }
}
