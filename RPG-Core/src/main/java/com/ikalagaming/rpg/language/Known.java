package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Whom something is told to: what they know, and which characters are theirs. Whatever isn't in
 * here is never named to them.
 *
 * @param things What they know about each thing.
 * @param characters The characters they are in charge of. If it is only one, that is "you".
 * @param introduced Whose names they know besides those.
 */
public record Known(
        @NonNull Map<ThingId, ThingView> things,
        @NonNull Set<ThingId> characters,
        @NonNull Set<ThingId> introduced) {

    /** Makes the collections unchangeable. */
    public Known {
        things = Collections.unmodifiableMap(new LinkedHashMap<>(things));
        characters = Set.copyOf(characters);
        introduced = Set.copyOf(introduced);
    }

    /**
     * Put together what someone knows.
     *
     * @param things What they know about each thing.
     * @param characters The characters they are in charge of.
     * @return It.
     */
    public static Known of(
            @NonNull Collection<ThingView> things, @NonNull Collection<ThingId> characters) {
        final Map<ThingId, ThingView> all = new LinkedHashMap<>();
        things.forEach(view -> all.put(view.id(), view));
        return new Known(all, Set.copyOf(characters), Set.of());
    }

    /**
     * This with others whose names they know.
     *
     * @param others Who.
     * @return What they know with that.
     */
    public Known introducedTo(@NonNull Collection<ThingId> others) {
        return new Known(things, characters, Set.copyOf(others));
    }

    /**
     * Whether they know what someone is called.
     *
     * @param thing Who.
     * @return True if so.
     */
    boolean isByName(@NonNull ThingId thing) {
        return characters.contains(thing) || introduced.contains(thing);
    }

    /**
     * Whether something is the only character they have.
     *
     * @param thing The thing.
     * @return True if it is.
     */
    boolean isYou(@NonNull ThingId thing) {
        return characters.size() == 1 && characters.contains(thing);
    }

    /**
     * What is on something in some way, as far as they know.
     *
     * @param holder What it is on.
     * @param relation How.
     * @return The things.
     */
    public List<ThingView> on(@NonNull ThingId holder, @NonNull Relation relation) {
        return things.values().stream()
                .filter(view -> holder.equals(view.holder()) && view.relation() == relation)
                .toList();
    }
}
