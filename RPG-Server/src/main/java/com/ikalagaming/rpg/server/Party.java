package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.Predicate;

/** The characters players are in charge of. */
@RequiredArgsConstructor
final class Party {

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Whether a player isn't here. */
    private final Predicate<String> absence;

    /** Tells players what happened. */
    private final Narrator narrator;

    /**
     * Everyone in the party.
     *
     * @return The characters, sorted.
     */
    List<Long> members() {
        return surroundings.sorted(state.having(Parts.CONTROL));
    }

    /**
     * Everyone a player is in charge of.
     *
     * @param player The player.
     * @return The characters, sorted.
     */
    List<Long> of(@NonNull String player) {
        final List<Long> out = members();
        out.removeIf(who -> !isOf(who, player));
        return out;
    }

    /**
     * Whether a player is in charge of a character.
     *
     * @param who The character.
     * @param player The player.
     * @return True if they are.
     */
    boolean isOf(long who, @NonNull String player) {
        final Control control = state.get(Parts.CONTROL, who);
        return control != null && control.player().equals(player);
    }

    /**
     * Whether a character's player isn't here, so nobody should have to wait for it.
     *
     * @param who The character.
     * @return True if so.
     */
    boolean isAway(long who) {
        final Control control = state.get(Parts.CONTROL, who);
        return control != null && absence.test(control.player());
    }

    /**
     * Whether someone is there to roll for a character.
     *
     * @param who The character.
     * @return False if it is nobody's, or its player isn't here.
     */
    boolean isPlayed(long who) {
        return state.get(Parts.CONTROL, who) != null && !isAway(who);
    }

    /**
     * Find a party member by an ID that may be anything.
     *
     * @param id The ID.
     * @return The character, or null if there is none.
     */
    Long find(@NonNull ThingId id) {
        return members().stream()
                .filter(who -> surroundings.id(who).equals(id))
                .findFirst()
                .orElse(null);
    }

    /**
     * Stop a character until it is told to carry on.
     *
     * @param who The character.
     */
    void hold(long who) {
        state.attach(Parts.ORDERS, who, state.get(Parts.ORDERS, who).hold());
    }

    /**
     * Which step of time it is.
     *
     * @return The step.
     */
    long time() {
        final Session session = state.shared(Parts.SESSION);
        return session == null ? 0 : session.time();
    }

    /**
     * Tell a character's player something about it. Nobody hears it about others.
     *
     * @param who The character.
     * @param message The ID of the message.
     * @param more What else it is about.
     */
    void tell(long who, @NonNull String message, @NonNull ToClient.Value... more) {
        final Control control = state.get(Parts.CONTROL, who);
        if (control == null) {
            return;
        }
        final List<ToClient.Value> values = new ArrayList<>();
        values.add(new ToClient.Value(MessageIds.WHO, surroundings.id(who).toString()));
        values.addAll(List.of(more));
        narrator.tell(control.player(), ToClient.Told.at(message, values, time()));
    }

    /**
     * Tell every player about something that is done, if a character of theirs does it or sees it.
     *
     * @param actor Who does it.
     * @param thing What it is done to.
     * @param message The ID of the message.
     * @param more What else it is about.
     */
    void tellAround(
            long actor, long thing, @NonNull String message, @NonNull List<ToClient.Value> more) {
        final List<ToClient.Value> values = new ArrayList<>();
        values.add(new ToClient.Value(MessageIds.WHO, surroundings.id(actor).toString()));
        values.addAll(more);
        watching(actor, thing)
                .forEach(
                        player -> narrator.tell(player, ToClient.Told.at(message, values, time())));
    }

    /**
     * Tell players what was said, or how something went that was tried by saying it.
     *
     * @param listeners The characters who hear it.
     * @param said What.
     */
    void tellSaid(@NonNull List<Long> listeners, @NonNull ToClient said) {
        listeners.stream()
                .map(one -> state.get(Parts.CONTROL, one))
                .filter(Objects::nonNull)
                .map(Control::player)
                .distinct()
                .forEach(player -> narrator.tell(player, said));
    }

    /**
     * Tell every player who sees it that a thing lost some of what tells how well it is.
     *
     * @param thing The thing.
     * @param amount How much, in thousandths.
     * @param why What was done to it, or empty.
     */
    void tellLost(long thing, int amount, @NonNull String why) {
        final ToClient lost = new ToClient.Lost(surroundings.id(thing), amount, why);
        watching(thing, thing).forEach(player -> narrator.tell(player, lost));
    }

    /**
     * The players with a character that does something or sees it.
     *
     * @param actor Who does it.
     * @param thing What it is done to.
     * @return Their IDs, sorted.
     */
    private SortedSet<String> watching(long actor, long thing) {
        final SortedSet<String> out = new TreeSet<>();
        for (long member : members()) {
            if (member == actor || isWatching(member, actor) || isWatching(member, thing)) {
                out.add(state.get(Parts.CONTROL, member).player());
            }
        }
        return out;
    }

    /**
     * Have the other characters of the same player tell one of them about a thing. The player is
     * shown what all of them know, so any of them can be sent there.
     *
     * @param who The character.
     * @param thing What the thing is called.
     * @param isRemembered Whether they also tell what they only remember, and not just what they
     *     see right now.
     */
    void inform(long who, @NonNull ThingId thing, boolean isRemembered) {
        final Control control = state.get(Parts.CONTROL, who);
        if (control == null) {
            return;
        }
        final Knowledge own = state.get(Parts.KNOWLEDGE, who);
        ThingView best = own.view(thing);
        if (best != null && best.inSight()) {
            return;
        }
        Knowledge source = own;
        for (long other : of(control.player())) {
            final Knowledge knowledge = state.get(Parts.KNOWLEDGE, other);
            final ThingView view = knowledge.view(thing);
            if (view != null
                    && (isRemembered || view.inSight())
                    && (best == null || Knowledge.better(best, view) != best)) {
                best = view;
                source = knowledge;
            }
        }
        if (source != own) {
            state.attach(Parts.KNOWLEDGE, who, own.told(source, thing, time()));
        }
    }

    /**
     * Whether a character sees something.
     *
     * @param who The character.
     * @param thing The thing.
     * @return True if so.
     */
    boolean isWatching(long who, long thing) {
        final ThingView view = state.get(Parts.KNOWLEDGE, who).view(surroundings.id(thing));
        return view != null && view.inSight();
    }
}
