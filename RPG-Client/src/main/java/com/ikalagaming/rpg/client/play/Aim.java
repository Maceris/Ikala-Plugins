package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

/**
 * Something that waits for a click on what it is to be done to.
 *
 * @param choice What.
 * @param instrument What it is done with.
 * @param atPlaces Whether a place will do as well as a thing.
 * @param then Whether to do it after what the character does already.
 */
public record Aim(
        @NonNull Choice choice, @NonNull ThingId instrument, boolean atPlaces, boolean then) {}
