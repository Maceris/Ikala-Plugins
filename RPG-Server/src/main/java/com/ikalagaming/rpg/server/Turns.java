package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.TurnRules;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;
import com.ikalagaming.rpg.state.Position;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Encounters: who takes turns, whose turn it is, and what follows which clock. In an encounter all
 * characters of the party share a turn, and then everything else around them has one.
 */
@RequiredArgsConstructor
final class Turns {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what happens to characters. */
    private final Party party;

    /** How many steps of time a round has. */
    private final int stepsPerRound;

    /**
     * How time and moving work.
     *
     * @return The rules.
     */
    private TurnRules rules() {
        return state.getPacks().definitions().turns();
    }

    /**
     * The encounters there are.
     *
     * @return The encounters.
     */
    Encounters encounters() {
        return state.shared(Parts.ENCOUNTERS);
    }

    /**
     * An encounter.
     *
     * @param id Its number.
     * @return The encounter.
     */
    Encounter encounter(int id) {
        return encounters().all().stream()
                .filter(encounter -> encounter.id() == id)
                .findFirst()
                .orElseThrow();
    }

    /**
     * Who is in an encounter.
     *
     * @param id Its number.
     * @return The characters, with those who wait to join.
     */
    List<Long> members(int id) {
        final List<Long> out = surroundings.sorted(state.having(Parts.IN_TURNS));
        out.removeIf(who -> state.get(Parts.IN_TURNS, who).encounter() != id);
        return out;
    }

    /**
     * Whether two things are close to each other.
     *
     * @param one The one.
     * @param other The other.
     * @param distance How close.
     * @return True if they are on the same map and no further apart.
     */
    private boolean isNear(long one, long other, double distance) {
        final Position here = state.whereIs(one);
        final Position there = state.whereIs(other);
        return here.map().equals(there.map()) && here.at().distance(there.at()) <= distance;
    }

    /**
     * Those who are close to someone, or to others who are.
     *
     * @param first Who to start with.
     * @param all Everyone to choose from.
     * @param distance How close.
     * @return Them, with the first.
     */
    private List<Long> group(long first, @NonNull Collection<Long> all, double distance) {
        final List<Long> out = new ArrayList<>(List.of(first));
        final List<Long> left = new ArrayList<>(all);
        left.remove(first);
        for (int i = 0; i < out.size(); ++i) {
            final long from = out.get(i);
            final List<Long> close =
                    left.stream().filter(other -> isNear(from, other, distance)).toList();
            out.addAll(close);
            left.removeAll(close);
        }
        return out;
    }

    /**
     * The encounter whose clock something follows because of where it is.
     *
     * @param entity A thing that doesn't take turns itself.
     * @return The encounter, or null if there is none around.
     */
    Encounter around(long entity) {
        for (Encounter encounter : encounters().all()) {
            for (long member : members(encounter.id())) {
                if (isNear(entity, member, rules().near())) {
                    return encounter;
                }
            }
        }
        return null;
    }

    /**
     * The encounter whose clock what happens to a thing by itself follows. For what a character
     * holds, that is the character's.
     *
     * @param entity The thing, which can be someone who takes turns.
     * @return The encounter, or null if time just passes for it.
     */
    Encounter clock(long entity) {
        final List<Held> holding = state.holding(entity);
        final long root = holding.isEmpty() ? entity : holding.getLast().holder();
        final InTurns own = state.get(Parts.IN_TURNS, root);
        return own == null ? around(root) : encounter(own.encounter());
    }

    /**
     * Start taking turns around a character. Party members close by are in it too.
     *
     * @param who The character.
     * @param player The player who wants to.
     */
    void start(long who, @NonNull String player) {
        final InTurns already = state.get(Parts.IN_TURNS, who);
        if (already != null) {
            ask(already.encounter(), player, true);
            return;
        }
        // Someone who walked up to others since the last step joins them instead
        gather();
        if (state.get(Parts.IN_TURNS, who) != null) {
            ask(state.get(Parts.IN_TURNS, who).encounter(), player, true);
            return;
        }
        final List<Long> free = party.members();
        free.removeIf(other -> state.get(Parts.IN_TURNS, other) != null);
        state.share(Parts.ENCOUNTERS, encounters().more());
        final int id = encounters().made();
        for (long member : group(who, free, rules().near())) {
            state.attach(
                    Parts.IN_TURNS,
                    member,
                    new InTurns(
                            id,
                            true,
                            party.isOf(member, player),
                            false,
                            rules().move(),
                            actions(member)));
            party.hold(member);
            party.tell(member, MessageIds.TURNS_STARTED);
        }
    }

    /**
     * Note whether a player wants turns.
     *
     * @param id The number of the encounter.
     * @param player The player.
     * @param asked Whether they do.
     */
    private void ask(int id, @NonNull String player, boolean asked) {
        for (long member : members(id)) {
            if (party.isOf(member, player)) {
                state.attach(
                        Parts.IN_TURNS, member, state.get(Parts.IN_TURNS, member).asking(asked));
            }
        }
    }

    /**
     * Whether there have to be turns because of a character. For one whose player isn't here, they
     * would never end.
     *
     * @param member The character.
     * @return True if so.
     */
    private boolean isAsking(long member) {
        return state.get(Parts.IN_TURNS, member).asked() && !party.isAway(member);
    }

    /**
     * No longer want turns. Once nobody in an encounter does, it is over, but not before the world
     * has had its turn if anyone has used theirs. Otherwise, starting and stopping again and again
     * would let the party walk while the world stands still.
     *
     * @param who One of the player's characters in the encounter.
     * @param player The player.
     */
    void stop(long who, @NonNull String player) {
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        if (turns == null) {
            return;
        }
        ask(turns.encounter(), player, false);
        final List<Long> members = members(turns.encounter());
        if (members.stream().anyMatch(this::isAsking)) {
            return;
        }
        final boolean untouched =
                !encounter(turns.encounter()).worldTurn()
                        && members.stream().allMatch(this::isUntouched);
        if (untouched) {
            release(members);
            state.share(Parts.ENCOUNTERS, encounters().with(turns.encounter(), null));
        } else {
            members.forEach(this::end);
        }
    }

    /**
     * Whether a character hasn't done anything in its turn.
     *
     * @param member The character.
     * @return True if so.
     */
    private boolean isUntouched(long member) {
        final InTurns turns = state.get(Parts.IN_TURNS, member);
        return !turns.joined()
                || !turns.ended()
                        && turns.moveLeft() == rules().move()
                        && turns.actionsLeft() == actions(member);
    }

    /**
     * How many actions a character has when it starts to take turns. What it did just before
     * counts.
     *
     * @param who The character.
     * @return The number.
     */
    private int actions(long who) {
        final Rest rest = state.get(Parts.REST, who);
        final int all = rules().actions();
        return rest == null ? all : all - Math.ceilDiv(rest.steps() * all, stepsPerRound);
    }

    /**
     * End the turn of a character, or take that back. Once everyone has ended theirs it is too late
     * for that.
     *
     * @param who The character.
     * @param on Whether to end it.
     */
    void endTurn(long who, boolean on) {
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        if (turns == null || encounter(turns.encounter()).worldTurn()) {
            return;
        }
        if (on) {
            end(who);
        } else if (turns.joined()) {
            state.attach(Parts.IN_TURNS, who, turns.resume());
        }
    }

    /**
     * End the turn of a player's characters.
     *
     * @param who One of them.
     * @param player The player.
     */
    void endTurns(long who, @NonNull String player) {
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        if (turns == null || encounter(turns.encounter()).worldTurn()) {
            return;
        }
        for (long member : members(turns.encounter())) {
            if (party.isOf(member, player)) {
                end(member);
            }
        }
    }

    /**
     * End a character's turn.
     *
     * @param who The character.
     */
    private void end(long who) {
        final InTurns turns = state.get(Parts.IN_TURNS, who);
        if (turns.joined() && !turns.ended()) {
            state.attach(Parts.IN_TURNS, who, turns.end());
            party.hold(who);
        }
    }

    /**
     * Let characters go back to real time.
     *
     * @param members The characters.
     */
    private void release(@NonNull List<Long> members) {
        for (long member : members) {
            state.detach(Parts.IN_TURNS, member);
            party.tell(member, MessageIds.TURNS_OVER);
        }
    }

    /** Have party members who came close to an encounter wait for its round to end. */
    void gather() {
        for (long who : party.members()) {
            if (state.get(Parts.IN_TURNS, who) == null) {
                final Encounter near = around(who);
                if (near != null) {
                    state.attach(
                            Parts.IN_TURNS, who, new InTurns(near.id(), false, false, false, 0, 0));
                    party.hold(who);
                    party.tell(who, MessageIds.TURNS_JOINING);
                }
            }
        }
    }

    /** Give the world its turn wherever everyone who is here has ended theirs. */
    void passTurns() {
        for (Encounter encounter : encounters().all()) {
            final boolean done =
                    members(encounter.id()).stream()
                            .allMatch(
                                    member -> {
                                        final InTurns turns = state.get(Parts.IN_TURNS, member);
                                        return !turns.joined()
                                                || turns.ended()
                                                || party.isAway(member);
                                    });
            if (!encounter.worldTurn() && done) {
                state.share(
                        Parts.ENCOUNTERS,
                        encounters()
                                .with(
                                        encounter.id(),
                                        new Encounter(
                                                encounter.id(),
                                                encounter.round(),
                                                true,
                                                stepsPerRound)));
            }
        }
    }

    /**
     * Count a step of the world's turn, and start the next round after the last.
     *
     * @param id The number of the encounter.
     */
    void countDown(int id) {
        final Encounter before = encounter(id);
        final Encounter now = new Encounter(id, before.round(), true, before.stepsLeft() - 1);
        state.share(Parts.ENCOUNTERS, encounters().with(id, now));
        if (now.stepsLeft() == 0) {
            nextRound(now);
        }
    }

    /**
     * Start an encounter's next round. This is when characters join and leave, and when encounters
     * that have met become one.
     *
     * @param encounter The encounter.
     */
    private void nextRound(@NonNull Encounter encounter) {
        final List<Long> left = new ArrayList<>(members(encounter.id()));
        // A whole round has passed
        left.forEach(member -> state.detach(Parts.REST, member));
        final List<List<Long>> groups = new ArrayList<>();
        while (!left.isEmpty()) {
            // A bit further than for joining, so nobody goes in and out all the time
            final List<Long> group = group(left.getFirst(), left, rules().near() * 1.5);
            left.removeAll(group);
            if (group.stream().anyMatch(this::isAsking)) {
                groups.add(group);
            } else {
                release(group);
            }
        }
        if (groups.isEmpty()) {
            state.share(Parts.ENCOUNTERS, encounters().with(encounter.id(), null));
            return;
        }
        boolean isKept = false;
        for (List<Long> group : groups) {
            final int other = near(group, encounter.id());
            if (other > 0) {
                for (long member : group) {
                    state.attach(
                            Parts.IN_TURNS,
                            member,
                            state.get(Parts.IN_TURNS, member).joining(other));
                    party.tell(member, MessageIds.TURNS_JOINING);
                }
                continue;
            }
            int id = encounter.id();
            if (isKept) {
                state.share(Parts.ENCOUNTERS, encounters().more());
                id = encounters().made();
            } else {
                state.share(
                        Parts.ENCOUNTERS,
                        encounters().with(id, new Encounter(id, encounter.round() + 1, false, 0)));
                isKept = true;
            }
            for (long member : group) {
                state.attach(
                        Parts.IN_TURNS,
                        member,
                        state.get(Parts.IN_TURNS, member)
                                .fresh(id, rules().move(), rules().actions()));
            }
        }
        if (!isKept) {
            state.share(Parts.ENCOUNTERS, encounters().with(encounter.id(), null));
        }
    }

    /**
     * Another encounter that some characters have come close to.
     *
     * @param group The characters.
     * @param own The number of the one they are in.
     * @return The other's number, or 0 if there is none.
     */
    private int near(@NonNull List<Long> group, int own) {
        for (Encounter other : encounters().all()) {
            if (other.id() == own) {
                continue;
            }
            for (long member : members(other.id())) {
                if (group.stream().anyMatch(one -> isNear(one, member, rules().near()))) {
                    return other.id();
                }
            }
        }
        return 0;
    }
}
