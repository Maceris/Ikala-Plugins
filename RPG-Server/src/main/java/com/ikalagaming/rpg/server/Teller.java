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
import java.util.Objects;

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

    /** Knows who talks. */
    private final Conversations conversations;

    /** Knows who trades. */
    private final Trades trades;

    /** Knows the quests. */
    private final Stories stories;

    /** The player's ID. */
    private final String player;

    /** The way to the player. */
    private final Client client;

    /** The things the player was told about, as they were told. */
    private final Map<ThingId, ThingView> things = new HashMap<>();

    /** What the player's characters have to do, as they were told. */
    private final Map<ThingId, ToClient.Plan> plans = new HashMap<>();

    /** The conversations in earshot, as they were told, or null before that. */
    private List<ToClient.Talk> talks;

    /** How much was said in each, as far as the player heard, by who talks. */
    private final Map<ThingId, Integer> heard = new HashMap<>();

    /** What their characters trade in, as they were told. */
    private List<ToClient.Trade> traded = List.of();

    /** Whose names the player knows, as they were told. */
    private List<ThingId> introduced = List.of();

    /** The quests, as they were told, or null before that. */
    private List<ToClient.QuestState> quests;

    /** The party and the clock, as they were told, or null before that. */
    private ToClient.Situation situation;

    /**
     * Send a message.
     *
     * @param message The message.
     */
    void send(@NonNull ToClient message) {
        if (message instanceof ToClient.Said said) {
            heard.put(said.who(), said.number());
            // The line before may have told whose this is
            introduce();
        }
        client.send(RecordTrees.toBytes(ToClient.class, message));
    }

    private void introduce() {
        final List<ThingId> now = stories.introduced(player, things.values());
        if (!now.equals(introduced)) {
            introduced = now;
            send(new ToClient.Introduced(now));
        }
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

        introduce();
        final List<ToClient.QuestState> tasks = stories.known(player);
        if (!tasks.equals(quests)) {
            quests = tasks;
            send(new ToClient.Quests(tasks));
        }

        final List<ToClient.Trade> trading = trades.of(player);
        if (!trading.equals(traded)) {
            traded = trading;
            send(new ToClient.Trades(trading));
        }

        final List<ToClient.Talk> talking = conversations.heardBy(player);
        for (ToClient.Talk talk : talking) {
            final ToClient.Said last =
                    Objects.equals(heard.get(talk.who()), talk.number())
                            ? null
                            : conversations.last(talk.who());
            if (last != null) {
                send(last);
            }
        }
        heard.keySet().removeIf(who -> talking.stream().noneMatch(talk -> talk.who().equals(who)));
        if (!talking.equals(talks)) {
            talks = talking;
            send(new ToClient.Talking(talking));
        }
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
