package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.language.Choice;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What each of the player's characters has at hand all the time: what they can do, and what they
 * can use. It fills itself, and what is in it keeps its place until the player moves it. For one
 * thread.
 */
@RequiredArgsConstructor
public final class Hotbar {

    /** How many places are in a row, one for each key. */
    public static final int COLUMNS = 12;

    /** The most rows there can be. */
    public static final int MOST_ROWS = 4;

    /** What of it is shown. */
    public enum Part {
        /** All of it, each thing in its place. */
        ALL,
        /** Only what a character does by itself. */
        ACTIONS,
        /** Only what it can use. */
        ITEMS
    }

    /**
     * Something in the bar, either an action or an item.
     *
     * @param action The ID of the action, or null.
     * @param item The item, or null.
     */
    public record Slot(String action, ThingId item) {}

    private final LoadedPacks packs;

    /** What each character has, with null for empty places. */
    private final Map<ThingId, List<Slot>> bars = new HashMap<>();

    /** What the player took out. */
    private final Map<ThingId, Set<Slot>> removed = new HashMap<>();

    /** What was last looked at. */
    private Moment now;

    /** What of it is shown. */
    @Getter @Setter @NonNull private Part part = Part.ALL;

    /** Whether everything stays where it is. */
    @Getter @Setter private boolean isLocked;

    /** How many rows are shown. */
    @Getter private int rows = 2;

    /**
     * Show more or fewer rows. What is in those that aren't shown stays there.
     *
     * @param more How many more.
     */
    public void addRows(int more) {
        rows = Math.clamp((long) rows + more, 1, MOST_ROWS);
    }

    /**
     * Take in what has changed for whoever is played.
     *
     * @param next What the player knows.
     */
    public void refresh(@NonNull Moment next) {
        if (next == now) {
            return;
        }
        now = next;
        final List<Slot> bar = bars.computeIfAbsent(now.self(), who -> new ArrayList<>());
        final Set<Slot> out = removed.computeIfAbsent(now.self(), who -> new HashSet<>());
        final List<Slot> wanted = wanted();
        // Something else that turns up later isn't what was taken out
        out.removeIf(slot -> slot.item() != null && !now.known().things().containsKey(slot.item()));
        bar.replaceAll(slot -> wanted.contains(slot) ? slot : null);
        for (Slot slot : wanted) {
            if (!bar.contains(slot) && !out.contains(slot)) {
                put(bar, slot);
            }
        }
    }

    private static void put(@NonNull List<Slot> bar, @NonNull Slot slot) {
        final int free = bar.indexOf(null);
        if (free < 0) {
            bar.add(slot);
        } else {
            bar.set(free, slot);
        }
    }

    /** All that belongs in the bar, in order. */
    private List<Slot> wanted() {
        final KnownWorld world = now.world();
        final Collection<ActionKind> kinds = packs.rules().actions().values();
        final Set<String> alone = new HashSet<>();
        world.choices(now.self()).forEach(choice -> alone.add(choice.action()));
        final List<Slot> out = new ArrayList<>();
        kinds.stream()
                .filter(kind -> kind.bar() > 0)
                // What one only does to oneself comes and goes, like getting up
                .filter(kind -> kind.self() != ActionKind.Self.ONLY || alone.contains(kind.id()))
                .sorted(Comparator.comparingInt(ActionKind::bar).thenComparing(ActionKind::id))
                .forEach(kind -> out.add(new Slot(kind.id(), null)));
        now.known().things().keySet().stream()
                .filter(world::isCarried)
                .filter(thing -> !uses(packs, world, thing).isEmpty())
                .sorted(Comparator.comparing(ThingId::toString))
                .forEach(thing -> out.add(new Slot(null, thing)));
        return out;
    }

    /**
     * What an item is there for, which is what using it means.
     *
     * @param packs The packs.
     * @param world What is known.
     * @param thing The item.
     * @return What can be done with it right now, to something that is still to be picked.
     */
    static List<Choice> uses(
            @NonNull LoadedPacks packs, @NonNull KnownWorld world, @NonNull ThingId thing) {
        return world.choices(thing).stream()
                .filter(Choice::needsTarget)
                .filter(choice -> choice.reason() == null)
                .filter(
                        choice -> {
                            final ActionKind kind = packs.rules().actions().get(choice.action());
                            return kind.isUse() && kind.self() != ActionKind.Self.ONLY;
                        })
                .toList();
    }

    /**
     * What is shown.
     *
     * @return What is in each place, with null for empty ones. It has as many as fit.
     */
    public List<Slot> shown() {
        final List<Slot> bar = now == null ? List.of() : bars.get(now.self());
        final List<Slot> out = new ArrayList<>(bar);
        if (part != Part.ALL) {
            out.removeIf(slot -> slot == null || (slot.action() == null) != (part == Part.ITEMS));
        }
        while (out.size() < rows * COLUMNS) {
            out.add(null);
        }
        return Collections.unmodifiableList(out.subList(0, rows * COLUMNS));
    }

    /**
     * Whether things can be moved around, which only makes sense while all of it is shown.
     *
     * @return True if so.
     */
    public boolean canArrange() {
        return !isLocked && part == Part.ALL && now != null;
    }

    /**
     * Have two places trade what is in them.
     *
     * @param from The one.
     * @param to The other.
     */
    public void swap(int from, int to) {
        if (!canArrange()) {
            return;
        }
        final List<Slot> bar = bars.get(now.self());
        while (bar.size() <= Math.max(from, to)) {
            bar.add(null);
        }
        Collections.swap(bar, from, to);
    }

    /**
     * Take something out. It stays out until {@link #restore}.
     *
     * @param place Where it is.
     */
    public void remove(int place) {
        if (canArrange() && place < bars.get(now.self()).size()) {
            final Slot was = bars.get(now.self()).set(place, null);
            if (was != null) {
                removed.get(now.self()).add(was);
            }
        }
    }

    /**
     * Whether something was taken out.
     *
     * @return True if so.
     */
    public boolean canRestore() {
        return now != null && !removed.get(now.self()).isEmpty();
    }

    /** Put everything back that was taken out, and everything in its usual order. */
    public void restore() {
        if (now != null) {
            removed.get(now.self()).clear();
            final List<Slot> bar = bars.get(now.self());
            bar.clear();
            bar.addAll(wanted());
        }
    }

    /**
     * How many actions of a round something takes.
     *
     * @param slot What.
     * @return How many, the fewest if an item has several uses.
     */
    public int cost(@NonNull Slot slot) {
        return slot.action() != null
                ? packs.rules().actions().get(slot.action()).cost()
                : uses(packs, now.world(), slot.item()).stream()
                        .map(choice -> packs.rules().actions().get(choice.action()))
                        .filter(Objects::nonNull)
                        .mapToInt(ActionKind::cost)
                        .min()
                        .orElse(0);
    }
}
