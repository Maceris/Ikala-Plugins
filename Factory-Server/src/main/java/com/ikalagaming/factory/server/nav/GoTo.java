package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.server.BotBehavior;
import com.ikalagaming.factory.sim.Movement;
import com.ikalagaming.factory.sim.PlayerInput;
import com.ikalagaming.factory.world.MovementProfile;

import lombok.NonNull;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * A bot walking to a block: it asks navigation for a path on a worker thread, standing still while
 * it waits, then follows it. A long path comes a piece at a time, and it asks for the next piece at
 * the end of each. When it gets stuck, or the path stopped short of the goal, it asks again from
 * where it is, a few times, then gives up and stands. Tick thread only.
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

    @Override
    public PlayerInput input(
            long frame, @NonNull Movement self, @NonNull Function<String, Movement> players) {
        final PlayerInput still = new PlayerInput(0, self.yaw(), 0);
        if (status == Status.ARRIVED || status == Status.GAVE_UP) {
            return still;
        }
        if (follower != null) {
            final PlayerInput input = follower.input(self);
            switch (follower.status()) {
                case FOLLOWING -> {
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
                    // Ask again from here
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
            searching =
                    navigation.findPath(profile, self.x(), self.y(), self.z(), goalX, goalY, goalZ);
            return still;
        }
        if (!searching.isDone()) {
            return still;
        }
        // A search that threw counts as one that found nothing
        final NavPath found =
                searching.isCompletedExceptionally() ? NavPath.none() : searching.join();
        searching = null;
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
        path = found;
        follower = new PathFollower(found, profile);
        status = Status.WALKING;
        return follower.input(self);
    }
}
