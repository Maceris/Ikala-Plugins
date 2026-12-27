package com.ikalagaming.rpg.server;

/**
 * That a creature has just done something, and can't do the next thing yet. In real time this is
 * what limits how much it does in a round.
 *
 * @param steps How many steps of time are left.
 */
record Rest(int steps) {}
