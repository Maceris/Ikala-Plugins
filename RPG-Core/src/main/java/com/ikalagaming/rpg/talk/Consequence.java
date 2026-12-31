package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.rules.Formula;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** What comes of something that is said. */
public sealed interface Consequence {

    /**
     * Move a quest on.
     *
     * @param quest The ID of the quest.
     * @param state The state it is in afterwards, unless it is further already.
     */
    record SetQuest(@NonNull String quest, @NonNull String state) implements Consequence {
        @Override
        public String toString() {
            return "set_quest " + quest + "!" + state;
        }
    }

    /**
     * Remember something. If it is a character's, that is the one who talks.
     *
     * @param memory The ID of what is remembered.
     */
    record Remember(@NonNull String memory) implements Consequence {
        @Override
        public String toString() {
            return "remember " + memory;
        }
    }

    /**
     * Have the whole party know from now on what someone is called.
     *
     * @param who Their role in the conversation.
     */
    record Introduce(@NonNull String who) implements Consequence {
        @Override
        public String toString() {
            return "introduce " + who;
        }
    }

    /**
     * Have people think better or worse of the one who talks.
     *
     * @param changes By how much, by their roles in the conversation.
     */
    record Attitude(@NonNull SortedMap<String, Integer> changes) implements Consequence {
        /** Makes the map unchangeable. */
        public Attitude {
            changes = Collections.unmodifiableSortedMap(new TreeMap<>(changes));
        }

        @Override
        public String toString() {
            return "attitude "
                    + changes.entrySet().stream()
                            .map(one -> one.getKey() + " " + SIGNED.formatted(one.getValue()))
                            .collect(Collectors.joining(", "));
        }

        private static final String SIGNED = "%+d";
    }

    /**
     * Put someone into a state.
     *
     * @param who Their role in the conversation.
     * @param state The state.
     */
    record SetState(@NonNull String who, @NonNull State state) implements Consequence {
        @Override
        public String toString() {
            return "set_state " + who + " " + state;
        }
    }

    /**
     * New things for someone.
     *
     * @param to Their role in the conversation.
     * @param kind The ID of the blueprint.
     * @param count How many.
     */
    record Gift(@NonNull String to, @NonNull String kind, int count) {}

    /**
     * Make things and give them to people.
     *
     * @param gifts What, and to whom.
     */
    record Give(@NonNull List<Gift> gifts) implements Consequence {
        /** Makes the list unchangeable. */
        public Give {
            gifts = List.copyOf(gifts);
        }

        @Override
        public String toString() {
            return "give "
                    + gifts.stream()
                            .map(gift -> gift.count() + " " + gift.kind() + " to " + gift.to())
                            .collect(Collectors.joining(", "));
        }
    }

    /**
     * Something that goes from one of those in a conversation to another.
     *
     * @param kind The ID of the blueprint it has to be or build on.
     * @param relation How it is on them then.
     * @param to The role of whoever gets it.
     */
    record Handover(@NonNull String kind, @NonNull Relation relation, @NonNull String to) {}

    /**
     * Have things change hands that somebody in the conversation has on them.
     *
     * @param things What, and who gets it.
     */
    record Move(@NonNull List<Handover> things) implements Consequence {
        /** Makes the list unchangeable. */
        public Move {
            things = List.copyOf(things);
        }

        @Override
        public String toString() {
            return "move "
                    + things.stream()
                            .map(one -> one.kind() + " " + one.relation().getKey() + " " + one.to())
                            .collect(Collectors.joining(", "));
        }
    }

    /**
     * Have someone get money.
     *
     * @param from The role of whoever it is from and who has to have it, or null if it comes from
     *     nowhere.
     * @param to The role of whoever gets it.
     * @param amount How much, in the smallest coin.
     */
    record Pay(String from, @NonNull String to, @NonNull Formula amount) implements Consequence {
        @Override
        public String toString() {
            return "pay " + to + " " + amount + (from == null ? "" : " from " + from);
        }
    }

    /**
     * End the conversation and have some of those in it attack the one who talks.
     *
     * @param who Their roles.
     */
    record Fight(@NonNull List<String> who) implements Consequence {
        /** Makes the list unchangeable. */
        public Fight {
            who = List.copyOf(who);
        }

        @Override
        public String toString() {
            return "fight " + String.join(", ", who);
        }
    }

    /**
     * End the conversation and have the one who talks trade with someone in it.
     *
     * @param who Their role.
     */
    record Trade(@NonNull String who) implements Consequence {
        @Override
        public String toString() {
            return "trade " + who;
        }
    }

    /**
     * Run a script. If the conversation goes on, that is when it is done.
     *
     * @param script The ID of the script.
     * @param label Where in it to start.
     */
    record Run(@NonNull String script, @NonNull String label) implements Consequence {
        @Override
        public String toString() {
            return "run " + written(script, label);
        }

        /**
         * How packs write it.
         *
         * @param script The ID of the script.
         * @param label The label to start at.
         * @return It.
         */
        public static String written(@NonNull String script, @NonNull String label) {
            return script + ScriptReader.EXTENSION + ScriptReader.LABEL + label;
        }
    }
}
