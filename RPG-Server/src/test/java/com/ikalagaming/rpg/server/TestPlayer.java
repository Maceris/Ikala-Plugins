package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.RecordTrees;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A player that knows nothing but the messages it got, which were bytes on the way. */
final class TestPlayer implements Client {

    /** The player's ID. */
    final String name;

    /** Where requests go. */
    private Game game;

    /** The things the player was told about. */
    final Map<ThingId, ThingView> things = new HashMap<>();

    /** What the player's characters have to do. */
    final Map<ThingId, ToClient.Plan> plans = new HashMap<>();

    /** The IDs of the messages for the transcript, in order. */
    final List<String> told = new ArrayList<>();

    /** What the player was told that things lost, in order. */
    final List<ToClient.Lost> lost = new ArrayList<>();

    /** What was said in conversations, in order. */
    final List<ToClient.Said> said = new ArrayList<>();

    /** What people said without being spoken to, in order. */
    final List<ToClient.Barked> barked = new ArrayList<>();

    /** The conversations in earshot. */
    List<ToClient.Talk> talks = List.of();

    /** What the player's characters trade in. */
    List<ToClient.Trade> trades = List.of();

    /** Whose names the player knows. */
    List<ThingId> introduced = List.of();

    /** The quests. */
    List<ToClient.QuestState> quests = List.of();

    /** Every message, in order. */
    final List<ToClient> all = new ArrayList<>();

    /** The party and the clock. */
    ToClient.Situation situation;

    TestPlayer(@NonNull Game game, @NonNull String name) {
        this.name = name;
        join(game);
    }

    /**
     * Join a game, forgetting everything.
     *
     * @param other The game.
     */
    void join(@NonNull Game other) {
        game = other;
        things.clear();
        plans.clear();
        talks = List.of();
        trades = List.of();
        quests = List.of();
        introduced = List.of();
        game.join(name, this);
    }

    /** The last check that was answered. */
    int checked;

    @Override
    public void send(byte[] bytes) {
        final ToClient message = RecordTrees.fromBytes(ToClient.class, bytes);
        all.add(message);
        switch (message) {
            case ToClient.Welcome welcome -> {}
            case ToClient.Seen seen -> seen.things().forEach(view -> things.put(view.id(), view));
            case ToClient.Forgotten forgotten -> forgotten.things().forEach(things::remove);
            case ToClient.Situation now -> situation = now;
            case ToClient.Plan plan -> plans.put(plan.who(), plan);
            case ToClient.Checked(int number) -> checked = number;
            case ToClient.Lost one -> lost.add(one);
            case ToClient.Introduced(List<ThingId> all) -> introduced = all;
            case ToClient.Said one -> said.add(one);
            case ToClient.Barked one -> barked.add(one);
            case ToClient.Talking(List<ToClient.Talk> all) -> talks = all;
            case ToClient.Trades(List<ToClient.Trade> all) -> trades = all;
            case ToClient.Quests(List<ToClient.QuestState> all) -> quests = all;
            case ToClient.Told one -> told.add(one.message());
        }
    }

    void ask(@NonNull ToServer message) {
        game.receive(name, RecordTrees.toBytes(ToServer.class, message));
    }

    void walk(@NonNull ThingId who, int x, int y) {
        walk(who, x, y, false);
    }

    void walk(@NonNull ThingId who, int x, int y, boolean then) {
        ask(new ToServer.Order(who, new Step.WalkTo(TestPacks.HOUSE, new Point(x, y)), then));
    }

    void goTo(@NonNull ThingId who, @NonNull ThingId thing) {
        ask(new ToServer.Order(who, new Step.GoTo(thing), false));
    }

    ToClient.Member member(@NonNull ThingId who) {
        return situation.party().stream()
                .filter(member -> member.who().equals(who))
                .findFirst()
                .orElseThrow();
    }

    ToClient.Mode mode(@NonNull ThingId who) {
        return member(who).mode();
    }

    /**
     * Where the player thinks something is.
     *
     * @param thing The thing.
     * @return The place.
     */
    Point at(@NonNull ThingId thing) {
        return things.get(thing).at().at();
    }
}
