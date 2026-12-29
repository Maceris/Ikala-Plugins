package com.ikalagaming.factory.sim;

import com.ikalagaming.ecs.ComponentType;
import com.ikalagaming.ecs.Query;
import com.ikalagaming.ecs.World;

import lombok.NonNull;

/**
 * Players breaking blocks over time, a system of the simulation the server runs and clients
 * predict. Holding {@link PlayerInput#USE} on a block counts up toward its time; looking at another
 * block or letting go starts over. A finished break is marked in the frame's state, and whoever
 * runs the frame removes the block after it. Breaks come at most {@value #MAX_PER_SECOND} a second,
 * however fast the tool; only tools get near that. Creative breaks anything at once, but holding
 * use breaks only one block every {@value #CREATIVE_GAP_MILLIS} ms, as in Minecraft. See the Block
 * States design doc, "Placing and Breaking".
 */
public final class Breaking {

    /** The most breaks a second, even when breaking takes no time. */
    public static final int MAX_PER_SECOND = 20;

    /** The time between breaks the cap allows, in microseconds: 50 ms. */
    static final long GAP_MICROS = 1_000_000L / MAX_PER_SECOND;

    /** The time between breaks in creative, in milliseconds. */
    public static final int CREATIVE_GAP_MILLIS = 300;

    /** A command frame, in microseconds. */
    static final long FRAME_MICROS = Frames.FRAME_MILLIS * 1000L;

    /** Each player's breaking. */
    public static final ComponentType<State> STATE =
            ComponentType.simulated("lotomation:breaking", State.class);

    /**
     * How long each block takes the player to break. Local: blocks aren't rolled back with the
     * frames. A player without one breaks nothing.
     */
    public static final ComponentType<Times> TIMES =
            ComponentType.local("lotomation:break_times", Times.class);

    /** Players that can break blocks. */
    private static final Query BREAKERS =
            Query.of(STATE, PlayerSimulation.MOVEMENT, PlayerSimulation.INPUT, TIMES);

    /** How long a player takes to break blocks. */
    @FunctionalInterface
    public interface Times {
        /** A block that can't be broken, or isn't known. */
        long CANNOT = -1;

        /**
         * How long a player takes to break a block.
         *
         * @param x The block's x.
         * @param y The block's y.
         * @param z The block's z.
         * @param gameMode The player's game mode.
         * @return The time in milliseconds, 0 for at once, or {@link #CANNOT}.
         */
        long millis(int x, int y, int z, @NonNull GameMode gameMode);
    }

    /**
     * A player's breaking after a frame.
     *
     * @param x The block being broken's x.
     * @param y Its y.
     * @param z Its z.
     * @param active Whether a block is being broken; the position means nothing otherwise.
     * @param progressMillis How long it has been broken for, in milliseconds.
     * @param requiredMillis How long it takes in all.
     * @param waitMicros How long until the cap allows the next break, in microseconds; at most a
     *     frame below 0, so a pause doesn't bank breaks.
     * @param broke Whether the block broke in this frame.
     */
    public record State(
            int x,
            int y,
            int z,
            boolean active,
            long progressMillis,
            long requiredMillis,
            long waitMicros,
            boolean broke) {

        /** Not breaking anything. */
        public static final State NONE = new State(0, 0, 0, false, 0, 0, 0, false);

        /**
         * How far along the break is, in stages for the crack overlay.
         *
         * @param stages How many stages there are.
         * @return The stage, from 0 to stages - 1, or -1 when nothing is being broken over time.
         */
        public int stage(int stages) {
            if (!active || requiredMillis <= 0) {
                return -1;
            }
            return (int) Math.min(stages - 1, progressMillis * stages / requiredMillis);
        }
    }

    /** Not made. */
    private Breaking() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Step every player that breaks blocks. Runs after movement, so it aims from where the frame
     * left them, as placing does.
     *
     * @param world The world.
     */
    static void run(@NonNull World world) {
        world.each(
                BREAKERS,
                entity -> {
                    final BlockView blocks =
                            world.has(PlayerSimulation.BLOCKS, entity)
                                    ? world.get(PlayerSimulation.BLOCKS, entity)
                                    : BlockView.SOLID;
                    final GameMode gameMode =
                            world.has(PlayerSimulation.GAME_MODE, entity)
                                    ? world.get(PlayerSimulation.GAME_MODE, entity)
                                    : GameMode.SURVIVAL;
                    world.set(
                            STATE,
                            entity,
                            step(
                                    world.get(STATE, entity),
                                    world.get(PlayerSimulation.INPUT, entity),
                                    world.get(PlayerSimulation.MOVEMENT, entity),
                                    blocks,
                                    world.get(TIMES, entity),
                                    gameMode));
                });
    }

    /**
     * Step a player's breaking one frame.
     *
     * @param before Their breaking after the frame before.
     * @param input Their input for this frame.
     * @param movement Their movement after this frame.
     * @param blocks The blocks they see.
     * @param times How long blocks take them.
     * @param gameMode Their game mode.
     * @return Their breaking after this frame.
     */
    public static State step(
            @NonNull State before,
            @NonNull PlayerInput input,
            @NonNull Movement movement,
            @NonNull BlockView blocks,
            @NonNull Times times,
            @NonNull GameMode gameMode) {
        final long wait = Math.max(before.waitMicros() - FRAME_MICROS, -FRAME_MICROS);
        if (!input.held(PlayerInput.USE)) {
            return idle(wait);
        }
        final Aim.Hit hit = Aim.from(blocks, movement, gameMode);
        if (hit == null) {
            return idle(wait);
        }
        final long required = times.millis(hit.x(), hit.y(), hit.z(), gameMode);
        if (required < 0) {
            return idle(wait);
        }
        final boolean same =
                before.active()
                        && !before.broke()
                        && before.x() == hit.x()
                        && before.y() == hit.y()
                        && before.z() == hit.z();
        final long progress =
                Math.min((same ? before.progressMillis() : 0) + Frames.FRAME_MILLIS, required);
        if (progress >= required && wait <= 0) {
            final long gap =
                    gameMode == GameMode.CREATIVE ? CREATIVE_GAP_MILLIS * 1000L : GAP_MICROS;
            return new State(hit.x(), hit.y(), hit.z(), true, progress, required, wait + gap, true);
        }
        return new State(hit.x(), hit.y(), hit.z(), true, progress, required, wait, false);
    }

    /**
     * Break what a player clicked, if one frame is enough to break it, for a click whose own frame
     * has already run. No time passes, so it can't break faster than holding use would.
     *
     * @param before Their breaking now.
     * @param input The input with the click.
     * @param movement Their movement now, looking the way they clicked.
     * @param blocks The blocks they see.
     * @param times How long blocks take them.
     * @param gameMode Their game mode.
     * @return Their breaking with the block broken, or as it was if the click breaks nothing.
     */
    public static State click(
            @NonNull State before,
            @NonNull PlayerInput input,
            @NonNull Movement movement,
            @NonNull BlockView blocks,
            @NonNull Times times,
            @NonNull GameMode gameMode) {
        final State ready =
                new State(0, 0, 0, false, 0, 0, before.waitMicros() + FRAME_MICROS, false);
        final State after = step(ready, input, movement, blocks, times, gameMode);
        return after.broke() ? after : before;
    }

    /**
     * Not breaking anything.
     *
     * @param wait The time until the next break is allowed.
     * @return The state.
     */
    private static State idle(long wait) {
        return wait == 0 ? State.NONE : new State(0, 0, 0, false, 0, 0, wait, false);
    }
}
