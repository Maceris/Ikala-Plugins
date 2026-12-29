package com.ikalagaming.factory.sim;

/** What the movement tests start from, and ways to move for a number of frames. */
final class SimFixtures {

    /** Ground below y = 0, nothing above. */
    static final BlockView FLOOR = BlockView.where((x, y, z) -> y < 0);

    /** Standing on {@link #FLOOR} in the middle of block (0, 0, 0), looking toward -z. */
    static final Movement STANDING =
            new Movement(MoveMode.WALKING, Fixed.ONE / 2, 0, Fixed.ONE / 2, 0, 0, 0, 0, 0, true);

    /** Walking forward, which is toward -z at yaw 0. */
    static final PlayerInput FORWARD = new PlayerInput(PlayerInput.FORWARD, 0, 0);

    /**
     * Step a player in survival with the same input for a number of frames.
     *
     * @param start Where they start.
     * @param input The input, every frame.
     * @param frames How many frames.
     * @param blocks The blocks.
     * @return Where they end.
     */
    static Movement run(Movement start, PlayerInput input, int frames, BlockView blocks) {
        return run(start, input, frames, blocks, GameMode.SURVIVAL);
    }

    /**
     * Step a player with the same input for a number of frames.
     *
     * @param start Where they start.
     * @param input The input, every frame.
     * @param frames How many frames.
     * @param blocks The blocks.
     * @param mode The game mode.
     * @return Where they end.
     */
    static Movement run(
            Movement start, PlayerInput input, int frames, BlockView blocks, GameMode mode) {
        Movement movement = start;
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.step(movement, input, blocks, mode);
        }
        return movement;
    }

    /**
     * Move a body with the same input for a number of frames, in whichever way its gait allows.
     *
     * @param start Where it starts.
     * @param input The input, every frame.
     * @param frames How many frames.
     * @param blocks The blocks.
     * @param body The body.
     * @param gait Its gait.
     * @return Where it ends.
     */
    static Movement move(
            Movement start, PlayerInput input, int frames, BlockView blocks, Body body, Gait gait) {
        Movement movement = start;
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.move(movement, input, blocks, body, gait);
        }
        return movement;
    }

    /**
     * Walk a body with the same input for a number of frames.
     *
     * @param start Where it starts.
     * @param input The input, every frame.
     * @param frames How many frames.
     * @param blocks The blocks.
     * @param body The body.
     * @param gait Its gait.
     * @return Where it ends.
     */
    static Movement walk(
            Movement start, PlayerInput input, int frames, BlockView blocks, Body body, Gait gait) {
        Movement movement = start;
        for (int i = 0; i < frames; ++i) {
            movement = PlayerSimulation.walk(movement, input, blocks, body, gait);
        }
        return movement;
    }

    /** Not made. */
    private SimFixtures() {}
}
