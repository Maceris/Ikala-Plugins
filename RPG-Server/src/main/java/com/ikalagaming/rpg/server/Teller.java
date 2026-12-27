package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tells one player what changed since they were last told, out of what their characters know. All
 * that goes to a player goes through here.
 */
@RequiredArgsConstructor
final class Teller {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** The party. */
    private final Party party;

    /** The player's ID. */
    private final String player;

    /** The way to the player. */
    private final Client client;

    /** The things the player was told about, as they were told. */
    private final Map<ThingId, ThingView> things = new HashMap<>();

    /** What the player's characters have to do, as they were told. */
    private final Map<ThingId, ToClient.Plan> plans = new HashMap<>();

    /** The party and the clock, as they were told, or null before that. */
    private ToClient.Situation situation;

    /**
     * Send a message.
     *
     * @param message The message.
     */
    void send(@NonNull ToClient message) {
        client.send(RecordTrees.toBytes(ToClient.class, message));
    }

    /**
     * Tell the player whatever is new.
     *
     * @param now The party and the clock.
     */
    void update(@NonNull ToClient.Situation now) {
        if (!now.equals(situation)) {
            situation = now;
            send(now);
        }
        final Map<ThingId, ThingView> known = known();
        final List<ThingId> forgotten =
                things.keySet().stream().filter(id -> !known.containsKey(id)).toList();
        if (!forgotten.isEmpty()) {
            send(new ToClient.Forgotten(forgotten));
        }
        final List<ThingView> changed =
                known.values().stream()
                        .filter(view -> !view.equals(things.get(view.id())))
                        .toList();
        if (!changed.isEmpty()) {
            send(new ToClient.Seen(changed));
        }
        things.clear();
        things.putAll(known);

        final Map<ThingId, ToClient.Plan> doing = new LinkedHashMap<>();
        for (long who : party.of(player)) {
            final Orders orders = state.get(Parts.ORDERS, who);
            final ThingId id = surroundings.id(who);
            doing.put(id, new ToClient.Plan(id, orders.steps(), orders.held()));
        }
        final List<ToClient.Plan> news = new ArrayList<>(doing.values());
        news.removeIf(plan -> plan.equals(plans.get(plan.who())));
        news.forEach(this::send);
        plans.clear();
        plans.putAll(doing);
    }

    /**
     * What the player's characters know together.
     *
     * @return The newest each of them knows about things.
     */
    private Map<ThingId, ThingView> known() {
        final Map<ThingId, ThingView> out = new LinkedHashMap<>();
        for (long who : party.of(player)) {
            for (Knowledge.Known known : state.get(Parts.KNOWLEDGE, who).things().values()) {
                out.merge(known.view().id(), known.view(), Teller::better);
            }
        }
        return out;
    }

    /**
     * The more useful of what two characters know about the same thing.
     *
     * @param one What one knows.
     * @param other What the other knows.
     * @return The newer, or the one who knows what it is on.
     */
    private static ThingView better(@NonNull ThingView one, @NonNull ThingView other) {
        if (one.lostAt() == other.lostAt()) {
            return one.holder() == null ? other : one;
        }
        if (one.inSight() || other.inSight()) {
            return one.inSight() ? one : other;
        }
        return one.lostAt() > other.lostAt() ? one : other;
    }
}
