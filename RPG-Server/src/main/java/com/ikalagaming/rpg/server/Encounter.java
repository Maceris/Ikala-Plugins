package com.ikalagaming.rpg.server;

/**
 * An area with a clock of its own, which is around the characters that take turns in it.
 *
 * @param id Its number.
 * @param round Which round it is, from 1.
 * @param worldTurn Whether everyone else is having their turn.
 * @param stepsLeft How many steps of time are left of the world's turn.
 */
record Encounter(int id, int round, boolean worldTurn, int stepsLeft) {}
