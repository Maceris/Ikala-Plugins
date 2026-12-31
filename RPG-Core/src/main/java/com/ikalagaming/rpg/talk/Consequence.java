package com.ikalagaming.rpg.talk;

import com.ikalagaming.rpg.content.State;

import lombok.NonNull;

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
}
