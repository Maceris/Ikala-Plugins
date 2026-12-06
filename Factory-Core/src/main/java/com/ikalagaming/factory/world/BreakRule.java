package com.ikalagaming.factory.world;

import lombok.NonNull;

/**
 * How a block is broken: the action a tool needs to break it well, the tier that tool needs, and
 * how long it takes. See the Block States design doc, "Placing and Breaking", and the Tools design
 * doc, "Actions and Tiers".
 *
 * <ul>
 *   <li>A tool with the action and at least the tier breaks it in {@code hardness} seconds at speed
 *       1, faster at higher speeds.
 *   <li>The wrong action, or bare hands, takes {@value #WRONG_TOOL_FACTOR} times as long, and only
 *       if the block needs no tier.
 *   <li>Below the tier, breaking makes no progress at all.
 * </ul>
 *
 * @param action The action a tool needs, like {@value #BREAK}, {@value #CHOP} or {@value #DIG}.
 * @param tier The tier the tool needs; 0 for none, which bare hands meet.
 * @param hardnessMillis How long it takes with the right tool at speed 1, in milliseconds.
 */
public record BreakRule(@NonNull String action, int tier, long hardnessMillis) {

    /** Removes hard blocks, like stone. */
    public static final String BREAK = "break";

    /** Removes wood and plants. */
    public static final String CHOP = "chop";

    /** Removes loose blocks, like dirt and sand. */
    public static final String DIG = "dig";

    /** How many times as long the wrong action or bare hands take. */
    public static final int WRONG_TOOL_FACTOR = 5;

    /** A block that can't be broken this way. */
    public static final long CANNOT = -1;

    /** What a block file without {@code break} gets: 1 s with a pick, 5 s by hand. */
    public static final BreakRule DEFAULT = new BreakRule(BREAK, 0, 1000);

    /**
     * A rule.
     *
     * @param action The action.
     * @param tier The tier, 0 or more.
     * @param hardnessMillis The time, 0 or more.
     * @throws IllegalArgumentException If the tier or time is negative.
     */
    public BreakRule {
        if (tier < 0 || hardnessMillis < 0) {
            throw new IllegalArgumentException(
                    "A break rule needs a tier and hardness of 0 or more");
        }
    }

    /**
     * How long breaking takes with bare hands.
     *
     * @return The time in milliseconds, or {@link #CANNOT} if the block needs a tier.
     */
    public long handMillis() {
        return tier > 0 ? CANNOT : hardnessMillis * WRONG_TOOL_FACTOR;
    }
}
