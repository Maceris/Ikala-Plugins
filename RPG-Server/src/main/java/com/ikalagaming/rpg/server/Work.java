package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.Step;

import lombok.NonNull;

/**
 * Something a creature has begun that takes a while. It is lost when the creature does anything
 * else.
 *
 * @param step What it does.
 * @param rounds How many times it has spent on it what it costs.
 * @param steps For how many steps of time it has been moving for it, in real time.
 */
record Work(@NonNull Step step, int rounds, int steps) {}
