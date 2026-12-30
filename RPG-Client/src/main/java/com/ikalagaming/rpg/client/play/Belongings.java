package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.language.ItemCard;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.rules.Fact;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What windows show of things: their cards, in what order, and which of them are selected. For one
 * thread.
 */
@RequiredArgsConstructor
public final class Belongings {

    /** By what things are put in order. */
    public enum Order {
        /** What the player came by last is first. */
        NEWEST,
        /** By what kind of item they are, and then by name. */
        KIND,
        /** By name. */
        NAME,
        /** The heaviest first. */
        WEIGHT
    }

    private final TextPlayer player;

    /** The cards, with what they were made for. */
    private final Map<ThingId, Made> cards = new HashMap<>();

    /** When each thing came into the hands of the player's characters. */
    private final Map<ThingId, Integer> since = new HashMap<>();

    /** The selected things, in the order they were selected. */
    private final Set<ThingId> selected = new LinkedHashSet<>();

    /** What was clicked last without Shift, or null. */
    private ThingId last;

    private int arrivals;
    private Moment now;

    /**
     * What an item is put in order by.
     *
     * @return It.
     */
    @Getter private Order order = Order.NEWEST;

    /** A card, and how the thing was when it was made. */
    private record Made(@NonNull ThingView view, @NonNull ItemCard card) {}

    /**
     * Take in what has changed. What is gone isn't selected anymore.
     *
     * @param next What the player knows.
     */
    public void refresh(@NonNull Moment next) {
        if (next == now) {
            return;
        }
        now = next;
        final Map<ThingId, ThingView> things = now.known().things();
        cards.keySet().retainAll(things.keySet());
        selected.retainAll(things.keySet());
        since.keySet().retainAll(things.keySet());
        for (ThingView view : things.values()) {
            final ThingId owner = now.world().carrier(view.id()).orElse(null);
            if (owner == null || !now.own().contains(owner)) {
                since.remove(view.id());
            } else if (!since.containsKey(view.id())) {
                since.put(view.id(), ++arrivals);
            }
        }
    }

    /**
     * The card of a thing.
     *
     * @param thing The thing, which the player knows.
     * @return Its card.
     */
    public ItemCard card(@NonNull ThingId thing) {
        final ThingView view = now.known().things().get(thing);
        final Made made = cards.get(thing);
        if (made != null && made.view().equals(view)) {
            return made.card();
        }
        final ItemCard card = player.card(thing);
        cards.put(thing, new Made(view, card));
        return card;
    }

    /** Go on to the next way to put things in order. */
    public void reorder() {
        order = Order.values()[(order.ordinal() + 1) % Order.values().length];
    }

    /**
     * Things in the order they are shown.
     *
     * @param views The things.
     * @param search What has to be in the name or the kind of each, or blank for all.
     * @return Their IDs.
     */
    public List<ThingId> list(@NonNull Collection<ThingView> views, @NonNull String search) {
        final String wanted = search.strip().toLowerCase(Locale.ROOT);
        final Comparator<ThingId> byName = Comparator.comparing(thing -> card(thing).title());
        final Comparator<ThingId> how =
                switch (order) {
                    case NEWEST ->
                            Comparator.comparing(
                                    (ThingId thing) -> since.getOrDefault(thing, 0),
                                    Comparator.reverseOrder());
                    case KIND -> Comparator.comparing(this::kindOf);
                    case NAME -> byName;
                    case WEIGHT ->
                            Comparator.comparing(
                                    (ThingId thing) -> now.world().weight(thing),
                                    Comparator.reverseOrder());
                };
        return views.stream()
                .map(ThingView::id)
                .filter(
                        thing ->
                                (card(thing).title() + " " + kindOf(thing))
                                        .toLowerCase(Locale.ROOT)
                                        .contains(wanted))
                .sorted(how.thenComparing(byName).thenComparing(ThingId::toString))
                .toList();
    }

    /** What kind of item something is, as its card says it. */
    private String kindOf(@NonNull ThingId thing) {
        return card(thing).at(Info.Place.TYPE).stream()
                .filter(entry -> entry.fact().tag() != null)
                .map(ItemCard.Entry::text)
                .findFirst()
                .orElse("");
    }

    /**
     * The numbers in which a card differs from another, for comparing an item with what is in hand.
     *
     * @param card The card.
     * @param other The other.
     * @return How much more the card has of each on average, in thousandths, by the ID of the fact.
     */
    public static Map<String, Long> compare(@NonNull ItemCard card, @NonNull ItemCard other) {
        final Map<String, Long> out = new HashMap<>();
        for (ItemCard.Entry entry : card.at(Info.Place.MAIN)) {
            other.at(Info.Place.MAIN).stream()
                    .map(ItemCard.Entry::fact)
                    .filter(fact -> fact.id().equals(entry.fact().id()))
                    .findFirst()
                    .ifPresent(fact -> out.put(fact.id(), average(entry.fact()) - average(fact)));
        }
        return out;
    }

    private static long average(@NonNull Fact fact) {
        return fact.amounts().values().stream()
                .mapToLong(amount -> (amount.least() + amount.most()) / 2)
                .sum();
    }

    /**
     * Click a thing in a window.
     *
     * @param thing The thing.
     * @param shown Everything in the window, in order.
     * @param isMore Whether to add it to what is selected, or take it out again.
     * @param isRange Whether to select everything from what was clicked last up to it.
     */
    public void click(
            @NonNull ThingId thing, @NonNull List<ThingId> shown, boolean isMore, boolean isRange) {
        final int from = last == null ? -1 : shown.indexOf(last);
        final int to = shown.indexOf(thing);
        if (isRange && from >= 0 && to >= 0) {
            if (!isMore) {
                selected.clear();
            }
            selected.addAll(shown.subList(Math.min(from, to), Math.max(from, to) + 1));
            return;
        }
        last = thing;
        if (!isMore) {
            selected.clear();
            selected.add(thing);
        } else if (!selected.remove(thing)) {
            selected.add(thing);
        }
    }

    /** Select nothing. */
    public void clear() {
        selected.clear();
        last = null;
    }

    /**
     * Whether a thing is selected.
     *
     * @param thing The thing.
     * @return True if so.
     */
    public boolean isSelected(@NonNull ThingId thing) {
        return selected.contains(thing);
    }

    /**
     * What moves if a thing is dragged: everything selected if it is part of that, or else only it.
     *
     * @param thing The thing.
     * @return The things.
     */
    public List<ThingId> dragged(@NonNull ThingId thing) {
        return selected.contains(thing)
                ? Collections.unmodifiableList(new ArrayList<>(selected))
                : List.of(thing);
    }
}
