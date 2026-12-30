package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which of the player's characters stay together. Whoever is played leads, and the others of the
 * group follow once they are done with what they were told. For one thread.
 */
@RequiredArgsConstructor
public final class Companions {

    /** How far apart characters are at most to start out together, in thousandths of a meter. */
    private static final int TOGETHER = 15_000;

    private final TextPlayer player;

    /** The groups, each with everyone in the order they joined. */
    private final List<Set<ThingId>> groups = new ArrayList<>();

    /** What each character had to do when it was told something new, until it hears of that. */
    private final Map<ThingId, ToClient.Plan> asked = new HashMap<>();

    /** How often each was told to stop, as far as that was taken in. */
    private final Map<ThingId, Integer> stops = new HashMap<>();

    private Moment now;

    /**
     * Take in what has changed, and have everyone follow who should.
     *
     * @param next What the player knows.
     */
    public void refresh(@NonNull Moment next) {
        if (next == now) {
            return;
        }
        final ThingId before = now == null ? null : now.self();
        now = next;
        groups.forEach(group -> group.removeIf(who -> !now.own().contains(who)));
        groups.removeIf(Set::isEmpty);
        now.own().stream().filter(who -> groupOf(who).isEmpty()).toList().forEach(this::arrive);
        asked.entrySet().removeIf(entry -> entry.getValue() != now.plans().get(entry.getKey()));
        for (ThingId who : now.own()) {
            final int count = now.stops().getOrDefault(who, 0);
            final Integer old = stops.put(who, count);
            if (old != null && old != count && !who.equals(now.self())) {
                split(who);
            }
            final ThingId whom = following(who);
            if (whom != null && now.own().contains(whom) && !groupOf(who).contains(whom)) {
                // Someone said so
                join(who, whom);
            }
        }
        if (before != null
                && !before.equals(now.self())
                && groupOf(now.self()).contains(following(now.self()))) {
            // Whoever leads goes nowhere by itself
            tell(now.self(), null);
        }
        gather();
    }

    /** Someone the player has only now. */
    private void arrive(@NonNull ThingId who) {
        final Position at = at(who);
        for (Set<ThingId> group : groups) {
            final Position there = at(group.iterator().next());
            if (at != null
                    && there != null
                    && at.map().equals(there.map())
                    && at.at().distance(there.at()) <= TOGETHER) {
                group.add(who);
                return;
            }
        }
        groups.add(new LinkedHashSet<>(Set.of(who)));
    }

    private Position at(@NonNull ThingId who) {
        return now.known().things().containsKey(who) ? now.known().things().get(who).at() : null;
    }

    /** Whom someone follows, or null for nobody. */
    private ThingId following(@NonNull ThingId who) {
        final ToClient.Plan plan = now.plans().get(who);
        return !asked.containsKey(who)
                        && plan != null
                        && !plan.steps().isEmpty()
                        && plan.steps().getFirst() instanceof Step.Follow(ThingId whom)
                ? whom
                : null;
    }

    /** Have everyone in the group of whoever is played follow them, unless they are busy. */
    private void gather() {
        final Set<ThingId> group = groupOf(now.self());
        // If the player has them follow one of the others, that one leads
        final ThingId followed = following(now.self());
        final ThingId leader = followed != null && group.contains(followed) ? followed : now.self();
        for (ThingId who : group) {
            final ToClient.Plan plan = now.plans().get(who);
            final ToClient.Member member = now.member(who);
            if (who.equals(leader)
                    || who.equals(now.self())
                    || asked.containsKey(who)
                    || member == null
                    || member.mode() != ToClient.Mode.REAL_TIME
                    || at(who) == null
                    || at(leader) == null
                    || !at(who).map().equals(at(leader).map())) {
                continue;
            }
            final ThingId whom = following(who);
            final boolean isIdle = plan == null || plan.steps().isEmpty();
            if (isIdle || whom != null && !whom.equals(leader)) {
                tell(who, leader);
            }
        }
    }

    private void tell(@NonNull ThingId who, ThingId whom) {
        final ToClient.Plan plan = now.plans().get(who);
        if (plan != null) {
            asked.put(who, plan);
        }
        player.follow(who, whom);
    }

    /**
     * Everyone who stays with a character.
     *
     * @param who The character.
     * @return Them, with the character itself, or nobody if it isn't the player's.
     */
    public Set<ThingId> groupOf(@NonNull ThingId who) {
        return groups.stream()
                .filter(group -> group.contains(who))
                .findFirst()
                .<Set<ThingId>>map(LinkedHashSet::new)
                .orElseGet(LinkedHashSet::new);
    }

    /**
     * The groups.
     *
     * @return Them, in the order they were made.
     */
    public List<Set<ThingId>> groups() {
        return groups.stream().<Set<ThingId>>map(LinkedHashSet::new).toList();
    }

    /**
     * Have a character stay with another from now on.
     *
     * @param who The character.
     * @param whom The other.
     */
    public void join(@NonNull ThingId who, @NonNull ThingId whom) {
        if (now == null
                || who.equals(whom)
                || groupOf(whom).isEmpty()
                || groupOf(whom).contains(who)) {
            return;
        }
        leave(who);
        groups.stream().filter(group -> group.contains(whom)).forEach(group -> group.add(who));
        gather();
    }

    /**
     * Have a character stay where it is from now on.
     *
     * @param who The character.
     */
    public void split(@NonNull ThingId who) {
        if (now == null || groupOf(who).size() < 2) {
            return;
        }
        final Set<ThingId> others = groupOf(who);
        leave(who);
        groups.add(new LinkedHashSet<>(Set.of(who)));
        for (ThingId other : now.own()) {
            // Whoever is played may be the one who leaves, and the others wait then
            final ThingId whom = following(other);
            if (others.contains(other)
                    && whom != null
                    && others.contains(whom)
                    && !groupOf(other).contains(whom)) {
                tell(other, null);
            }
        }
    }

    private void leave(@NonNull ThingId who) {
        groups.forEach(group -> group.remove(who));
        groups.removeIf(Set::isEmpty);
    }

    /** Have all of the player's characters stay together. */
    public void joinAll() {
        if (now != null) {
            now.own().forEach(who -> join(who, now.self()));
        }
    }

    /** Have everyone go alone if all are together, and otherwise bring them together. */
    public void toggle() {
        if (groups.size() == 1) {
            splitAll();
        } else {
            joinAll();
        }
    }

    /** Have each of the player's characters go by itself. */
    public void splitAll() {
        if (now != null) {
            now.own().forEach(this::split);
        }
    }
}
