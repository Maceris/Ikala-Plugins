package com.ikalagaming.rpg.content;

/**
 * How time and moving work in a ruleset. A round is as long in real time as in turns, so how far a
 * creature may go in one turn is also how fast it walks.
 *
 * @param round How long a round is, in thousandths of a second.
 * @param move How far a creature may walk in one turn, in thousandths of a meter.
 * @param climb The highest step a creature can take, in thousandths of a meter.
 * @param near How close to someone taking turns the world waits for them, in thousandths of a
 *     meter.
 * @param actions How many actions a creature has in a round.
 */
public record TurnRules(int round, int move, int climb, int near, int actions) {}
