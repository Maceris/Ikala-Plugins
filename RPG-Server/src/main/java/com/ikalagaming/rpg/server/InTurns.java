package com.ikalagaming.rpg.server;

/**
 * A character of the party that takes turns.
 *
 * @param encounter The number of the encounter it is in.
 * @param joined False while it waits for the round to end to join.
 * @param asked Whether its player wants turns, rather than just being close to someone who does.
 * @param ended Whether its player has ended the turn.
 * @param moveLeft How far it can still walk this turn, in thousandths of a meter.
 * @param actionsLeft How many actions it still has this turn.
 */
record InTurns(
        int encounter,
        boolean joined,
        boolean asked,
        boolean ended,
        int moveLeft,
        int actionsLeft) {

    /**
     * This with a different wish.
     *
     * @param now Whether its player wants turns.
     * @return The changed one.
     */
    InTurns asking(boolean now) {
        return new InTurns(encounter, joined, now, ended, moveLeft, actionsLeft);
    }

    /**
     * This with the turn ended.
     *
     * @return The changed one.
     */
    InTurns end() {
        return new InTurns(encounter, joined, asked, true, moveLeft, actionsLeft);
    }

    /**
     * This with the turn going on after all.
     *
     * @return The changed one.
     */
    InTurns resume() {
        return new InTurns(encounter, joined, asked, false, moveLeft, actionsLeft);
    }

    /**
     * This after walking.
     *
     * @param far How far.
     * @return The changed one.
     */
    InTurns walked(int far) {
        return new InTurns(encounter, joined, asked, ended, moveLeft - far, actionsLeft);
    }

    /**
     * This after doing something.
     *
     * @param cost How many actions it took.
     * @return The changed one.
     */
    InTurns acted(int cost) {
        return new InTurns(encounter, joined, asked, ended, moveLeft, actionsLeft - cost);
    }

    /**
     * This, waiting to join an encounter.
     *
     * @param other The encounter's number.
     * @return The changed one.
     */
    InTurns joining(int other) {
        return new InTurns(other, false, asked, false, 0, 0);
    }

    /**
     * This at the start of a turn.
     *
     * @param in The number of the encounter.
     * @param move How far it can walk.
     * @param actions How many actions it has.
     * @return The changed one.
     */
    InTurns fresh(int in, int move, int actions) {
        return new InTurns(in, true, asked, false, move, actions);
    }
}
