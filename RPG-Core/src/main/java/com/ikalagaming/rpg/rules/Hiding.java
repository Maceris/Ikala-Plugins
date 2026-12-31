package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;

/**
 * How creatures go unnoticed by those who would mind them.
 *
 * @param state The state of those who hide.
 * @param seen The state they are in once they were noticed.
 * @param start The ID of the action that hides someone.
 * @param stop The ID of the action that ends it.
 * @param check The ID of what is rolled when someone could notice them, who is the patient of it.
 * @param unseen How that goes if they don't.
 * @param reach How far away anyone is noticed, in thousandths of a meter.
 * @param angle How wide those see who could notice someone who hides, in thousandths of a degree.
 *     Someone who doesn't hide is noticed on all sides, as they can be heard.
 */
public record Hiding(
        @NonNull State state,
        @NonNull State seen,
        @NonNull String start,
        @NonNull String stop,
        @NonNull String check,
        @NonNull String unseen,
        int reach,
        int angle) {

    /** All the way around, in degrees. */
    static final int AROUND = 360;

    /**
     * Whether a place is in front of someone, as far as it is about which way they look.
     *
     * @param turn How far they are turned, in thousandths of a degree.
     * @param by How far the place is to the right of them, turned the same way.
     * @return True if it is.
     */
    private boolean isWithin(int turn, int by) {
        final int apart = Units.withinTurn(by - turn);
        return Math.min(apart, AROUND * Units.THOUSAND - apart) * 2L <= angle;
    }

    /**
     * Whether someone who hides could be noticed at a place, if nothing is in between.
     *
     * @param from Where whoever looks is.
     * @param turn How far they are turned, in thousandths of a degree.
     * @param to The place.
     * @return True if so.
     */
    public boolean isInFront(@NonNull Point from, int turn, @NonNull Point to) {
        return from.distance(to) <= reach && (from.equals(to) || isWithin(turn, from.turnTo(to)));
    }
}
