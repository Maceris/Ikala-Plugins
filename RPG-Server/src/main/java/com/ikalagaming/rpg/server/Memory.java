package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.Talks;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What someone remembers, or everyone together.
 *
 * @param quests How far the quests are that they have heard of, by ID, the oldest first.
 * @param facts The IDs of what packs have them remember, the oldest first.
 * @param heard What was said in their conversations, or for the party which replies are settled.
 * @param introduced Whom they were introduced to, and so know by name.
 */
record Memory(
        @NonNull Map<String, Progress> quests,
        @NonNull Set<String> facts,
        @NonNull Set<Heard> heard,
        @NonNull Set<ThingId> introduced) {

    /** Nothing yet. */
    static final Memory NONE = new Memory(Map.of(), Set.of(), Set.of(), Set.of());

    /** Makes the collections unchangeable. */
    Memory {
        quests = Collections.unmodifiableMap(new LinkedHashMap<>(quests));
        facts = Collections.unmodifiableSet(new LinkedHashSet<>(facts));
        heard = Collections.unmodifiableSet(new LinkedHashSet<>(heard));
        introduced = Collections.unmodifiableSet(new LinkedHashSet<>(introduced));
    }

    /**
     * How far a quest is.
     *
     * @param state The last state that something put it into.
     * @param isAchieved Whether what it is about is done right now, which it can stop being.
     * @param past The states it was shown as before, the first one first.
     */
    record Progress(@NonNull String state, boolean isAchieved, @NonNull List<String> past) {

        /** Makes the list unchangeable. */
        Progress {
            past = List.copyOf(past);
        }

        /**
         * This in a later state.
         *
         * @param to The state.
         * @param isAchievedThen Whether what it is about is done right then.
         * @return How far it is then.
         */
        Progress next(@NonNull String to, boolean isAchievedThen) {
            final List<String> out = new ArrayList<>(past);
            out.add(state);
            if (isAchieved && !isAchievedThen) {
                out.add(Quest.ACHIEVED);
            }
            return new Progress(to, isAchievedThen, out);
        }

        /**
         * This with what it is about done or not.
         *
         * @param isAchievedNow Whether it is.
         * @return How far it is.
         */
        Progress achieved(boolean isAchievedNow) {
            return new Progress(state, isAchievedNow, past);
        }

        /**
         * The state the quest counts as being in.
         *
         * @return The state.
         */
        String shown() {
            return isAchieved ? Quest.ACHIEVED : state;
        }
    }

    /**
     * Something that was said in a conversation.
     *
     * @param with Whom it was with.
     * @param dialog The ID of the dialog.
     * @param name The name of the line, or of the reply that was picked.
     */
    record Heard(@NonNull ThingId with, @NonNull String dialog, @NonNull String name) {}

    /**
     * This without what the packs no longer have.
     *
     * @param talks What they have.
     * @return What is left.
     */
    Memory without(@NonNull Talks talks) {
        final Map<String, Progress> known = new LinkedHashMap<>();
        quests.forEach(
                (id, progress) -> {
                    final Quest quest = talks.quests().get(id);
                    if (quest != null && quest.states().contains(progress.state())) {
                        final List<String> past = new ArrayList<>(progress.past());
                        past.retainAll(quest.states());
                        known.put(id, new Progress(progress.state(), progress.isAchieved(), past));
                    }
                });
        final Set<String> remembered = new LinkedHashSet<>(facts);
        remembered.retainAll(talks.memories().keySet());
        return new Memory(known, remembered, heard, introduced);
    }

    /**
     * This with a quest somewhere else.
     *
     * @param quest The ID of the quest.
     * @param progress How far it is.
     * @return What is remembered then.
     */
    Memory with(@NonNull String quest, @NonNull Progress progress) {
        final Map<String, Progress> out = new LinkedHashMap<>(quests);
        out.put(quest, progress);
        return new Memory(out, facts, heard, introduced);
    }

    /**
     * This with something more that packs have someone remember.
     *
     * @param fact Its ID.
     * @return What is remembered then.
     */
    Memory with(@NonNull String fact) {
        final Set<String> out = new LinkedHashSet<>(facts);
        out.add(fact);
        return new Memory(quests, out, heard, introduced);
    }

    /**
     * This with something more that was said.
     *
     * @param one What.
     * @return What is remembered then.
     */
    Memory with(@NonNull Heard one) {
        final Set<Heard> out = new LinkedHashSet<>(heard);
        out.add(one);
        return new Memory(quests, facts, out, introduced);
    }

    /**
     * This with someone more to know by name.
     *
     * @param who Who.
     * @return What is remembered then.
     */
    Memory introducedTo(@NonNull ThingId who) {
        final Set<ThingId> out = new LinkedHashSet<>(introduced);
        out.add(who);
        return new Memory(quests, facts, heard, out);
    }

    /**
     * Whether someone was talked to before.
     *
     * @param whom Who.
     * @return True if so.
     */
    boolean hasMet(@NonNull ThingId whom) {
        return heard.stream().anyMatch(one -> one.with().equals(whom));
    }
}
