package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.State;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Which things a rule is about. All of it has to fit.
 *
 * @param thing The one thing it is about, like {@code tavern:taproom/table}, or null.
 * @param is The blueprint it has to be or build on, or null.
 * @param tags The tags it needs.
 * @param states The states it has to be in.
 * @param product What its material has to turn into something for, such as {@code broken}, or null.
 * @param isOpening Whether it has to be an opening in a wall.
 */
public record Selector(
        String thing,
        String is,
        @NonNull List<String> tags,
        @NonNull List<State> states,
        String product,
        boolean isOpening) {

    /** Fits anything. */
    public static final Selector ANY = new Selector(null, null, List.of(), List.of(), null, false);

    /** Makes the lists unchangeable. */
    public Selector {
        tags = List.copyOf(tags);
        states = List.copyOf(states);
    }

    /**
     * What it asks for, for whoever writes the rules.
     *
     * @return The same words a file has, without what doesn't matter.
     */
    @Override
    public String toString() {
        final List<String> out = new ArrayList<>();
        if (thing != null) {
            out.add("thing: " + thing);
        }
        if (is != null) {
            out.add("is: " + is);
        }
        if (!tags.isEmpty()) {
            out.add("tag: " + String.join(", ", tags));
        }
        states.forEach(state -> out.add("state: " + state));
        if (product != null) {
            out.add("product: " + product);
        }
        if (isOpening) {
            out.add("opening: true");
        }
        return "{ " + String.join(", ", out) + " }";
    }

    /**
     * Whether a kind of thing can fit, whatever state it is in.
     *
     * @param kind The kind.
     * @param definitions What there is.
     * @return True if it can.
     */
    public boolean canBe(@NonNull Blueprint kind, @NonNull Definitions definitions) {
        return (is == null || definitions.isA(kind, is))
                && kind.tags().containsAll(tags)
                && states.stream().allMatch(state -> definitions.canBe(kind, state))
                && (product == null || definitions.product(kind, product) != null)
                && (!isOpening || kind.size() != null && kind.size().isOpening());
    }

    /**
     * Whether a thing fits.
     *
     * @param id What it is called.
     * @param kind What kind it is.
     * @param states Gives the state it is in, for a group's name.
     * @param definitions What there is.
     * @return True if it does.
     */
    public boolean fits(
            @NonNull String id,
            @NonNull Blueprint kind,
            @NonNull Function<String, State> states,
            @NonNull Definitions definitions) {
        return (thing == null || thing.equals(id))
                && canBe(kind, definitions)
                && this.states.stream()
                        .allMatch(state -> state.equals(states.apply(state.group())));
    }

    /**
     * Whether whatever fits this also fits another.
     *
     * @param other The other.
     * @param definitions What there is.
     * @return True if it always does.
     */
    boolean isWithin(@NonNull Selector other, @NonNull Definitions definitions) {
        final Blueprint kind = is == null ? null : definitions.blueprints().get(is);
        return (other.thing == null || other.thing.equals(thing))
                && (other.is == null || kind != null && definitions.isA(kind, other.is))
                && other.tags.stream()
                        .allMatch(
                                tag ->
                                        definitions.withParents(tags).contains(tag)
                                                || kind != null && kind.has(tag))
                && states.containsAll(other.states)
                && (other.product == null || other.product.equals(product))
                && (!other.isOpening || isOpening);
    }

    /**
     * Whether something could fit this and another at once.
     *
     * @param other The other.
     * @param definitions What there is.
     * @return True if there is such a kind of thing.
     */
    boolean overlaps(@NonNull Selector other, @NonNull Definitions definitions) {
        if (thing != null && other.thing != null && !thing.equals(other.thing)) {
            return false;
        }
        for (State state : states) {
            for (State wanted : other.states) {
                if (state.group().equals(wanted.group()) && !state.equals(wanted)) {
                    return false;
                }
            }
        }
        return definitions.blueprints().values().stream()
                .anyMatch(
                        kind ->
                                !kind.isAbstract()
                                        && canBe(kind, definitions)
                                        && other.canBe(kind, definitions));
    }
}
