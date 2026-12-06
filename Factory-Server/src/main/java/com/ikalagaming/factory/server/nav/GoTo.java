package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.server.BotBehavior;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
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

    /** How far ahead it claims places, in seconds of walking. */
    private static final double CLAIM_SECONDS = 1;

    /** Frames between claims while on the same move: half a claim's life. */
    private static final int CLAIM_REFRESH_FRAMES = PathFollower.STUCK_FRAMES / 2;

    /** Finds paths. */
    private final Navigation navigation;

    /** How the body moves. */
    private final MovementProfile profile;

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

    /**
     * Walk to a block.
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
        this.navigation = navigation;
        this.profile = profile;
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
    public PlayerInput input(
            long frame, @NonNull Movement self, @NonNull Function<String, Movement> players) {
        final PlayerInput still = new PlayerInput(0, self.yaw(), 0);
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
            final PlayerInput input = follower.input(self);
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
     * Start following a path.
     *
     * @param found The path.
     * @param self Where the body is.
     * @param frame The frame.
     * @return The first input.
     */
    private PlayerInput follow(NavPath found, Movement self, long frame) {
        path = found;
        follower = new PathFollower(found, profile);
        status = Status.WALKING;
        claimedMove = -1;
        final PlayerInput input = follower.input(self);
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
