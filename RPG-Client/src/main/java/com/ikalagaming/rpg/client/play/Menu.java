package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.List;

/**
 * What can be done with a thing.
 *
 * @param thing The thing.
 * @param choices What can be done, in order.
 * @param inside What it holds or carries, which can't be clicked itself.
 */
public record Menu(
        @NonNull ThingId thing, @NonNull List<Choice> choices, @NonNull List<ThingId> inside) {
    /** Makes the lists unchangeable. */
    public Menu {
        choices = List.copyOf(choices);
        inside = List.copyOf(inside);
    }
}
