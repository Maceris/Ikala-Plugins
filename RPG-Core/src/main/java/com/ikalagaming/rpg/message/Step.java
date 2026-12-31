package com.ikalagaming.rpg.message;

import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/** One thing for a character to do. Typing, clicking and menus all end up as these. */
public sealed interface Step {

    /**
     * Walk somewhere.
     *
     * @param map The map the place is on, which has to be the one the character is on by then.
     * @param at The place.
     */
    record WalkTo(@NonNull String map, @NonNull Point at) implements Step {}

    /**
     * Walk into an area, to the closest free place in it.
     *
     * @param map The map the area is on, which has to be the one the character is on by then.
     * @param area The area's name.
     */
    record WalkInto(@NonNull String map, @NonNull String area) implements Step {}

    /**
     * Walk up to something, close enough to touch.
     *
     * @param thing What, which the character has to know about.
     */
    record GoTo(@NonNull ThingId thing) implements Step {}

    /**
     * Stay close to someone until told otherwise. It does nothing during turns.
     *
     * @param whom Who, which the character has to know about.
     */
    record Follow(@NonNull ThingId whom) implements Step {}

    /**
     * Walk up to someone and talk to them until that is over.
     *
     * @param whom Who, which the character has to know about.
     */
    record Talk(@NonNull ThingId whom) implements Step {}

    /**
     * Walk up to someone and trade with them until told otherwise.
     *
     * @param whom Who, which the character has to know about.
     */
    record Trade(@NonNull ThingId whom) implements Step {}

    /**
     * Walk up to something and do something to it, again and again if the action goes on.
     *
     * @param action The ID of the action.
     * @param patient What to do it to, which the character has to know about.
     * @param instrument What to do it with, which the character has to hold, or null for bare
     *     hands.
     */
    record Act(@NonNull String action, @NonNull ThingId patient, ThingId instrument)
            implements Step {}

    /**
     * Do something with a thing to a place, such as throwing it there. Whoever does it walks until
     * the place is near enough.
     *
     * @param action The ID of the action.
     * @param map The map the place is on, which has to be the one the character is on by then.
     * @param at The place.
     * @param instrument What to do it with, which the character has to hold.
     * @param turn How far that should be turned if it ends up there, in thousandths of a degree
     *     clockwise from above.
     */
    record ActAt(
            @NonNull String action,
            @NonNull String map,
            @NonNull Point at,
            @NonNull ThingId instrument,
            int turn)
            implements Step {}

    /**
     * Go to another map.
     *
     * @param map The map the link is on, which has to be the one the character is on by then.
     * @param link The ID of the link.
     */
    record Leave(@NonNull String map, @NonNull String link) implements Step {}
}
