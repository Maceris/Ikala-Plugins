package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * What a click would come to, as far as the player can know.
 *
 * @param choice What it would do, or null for walking or nothing.
 * @param path Where the character would walk, or nothing if they would stay.
 * @param length How long that is, in thousandths of a meter.
 * @param effort How much of a turn's way it takes.
 * @param left How much of it is left, or {@link #NO_TURNS}.
 * @param isWay Whether there is a way at all.
 * @param dangers What on the way it is better to stay away from.
 * @param range How far it goes, or null if it isn't aimed.
 * @param stand Where the character would do it from.
 * @param target Where it would be done, or null.
 * @param isFar Whether that is so far away that it is harder.
 * @param isBlocked Whether something is in between from where the character is now.
 * @param chance How likely it is to go well, or null if there is nothing to tell.
 * @param reason Why it can't be done, or null if it can.
 * @param landing Where a thing would stand afterwards, or null if nothing is moved.
 * @param isPathShown Whether the player wants to see the way. In turns every step counts, and
 *     otherwise only while they ask for it or aim.
 */
public record Preview(
        Choice choice,
        @NonNull List<Point> path,
        long length,
        long effort,
        int left,
        boolean isWay,
        @NonNull List<ThingId> dangers,
        KnownWorld.Range range,
        @NonNull Point stand,
        Point target,
        boolean isFar,
        boolean isBlocked,
        KnownWorld.Chance chance,
        Choice.Reason reason,
        Landing landing,
        boolean isPathShown) {

    /**
     * Where a thing would stand.
     *
     * @param thing The thing.
     * @param at The place.
     * @param up How far above the floor, in thousandths of a meter.
     * @param turn How far it would be turned, in thousandths of a degree.
     * @param isFree Whether it can.
     */
    public record Landing(
            @NonNull ThingId thing, @NonNull Point at, int up, int turn, boolean isFree) {}

    /** What is left of the way while nobody takes turns. */
    public static final int NO_TURNS = -1;

    /** Makes the lists unchangeable. */
    public Preview {
        path = List.copyOf(path);
        dangers = List.copyOf(dangers);
    }

    /**
     * Whether the character gets all the way this turn.
     *
     * @return True if so, or if nobody takes turns.
     */
    public boolean isEnough() {
        return left == NO_TURNS || effort <= left;
    }
}
