package com.ikalagaming.factory.sim;

/** What the movement tests start from: a floor, someone standing on it, and walking. */
final class SimFixtures {

    /** Ground below y = 0, nothing above. */
    static final BlockView FLOOR = BlockView.where((x, y, z) -> y < 0);

    /** Standing on {@link #FLOOR} in the middle of block (0, 0, 0), looking toward -z. */
    static final Movement STANDING =
            new Movement(MoveMode.WALKING, Fixed.ONE / 2, 0, Fixed.ONE / 2, 0, 0, 0, 0, 0, true);

    /** Walking forward, which is toward -z at yaw 0. */
    static final PlayerInput FORWARD = new PlayerInput(PlayerInput.FORWARD, 0, 0);

    /** Not made. */
    private SimFixtures() {}
}
