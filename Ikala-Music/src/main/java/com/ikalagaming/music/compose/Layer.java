package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.Role;

/**
 * One part playing in a phrase, coming in, staying or on its way out.
 *
 * @param role What it plays.
 * @param genre The genre it comes from.
 * @param stretch How much longer its rhythms are than written, so that they keep their speed when
 *     the tempo doubles or halves under them.
 * @param start The bar of the phrase its fade starts at.
 * @param bars Bars its fade takes, at least 1.
 * @param levelFrom Its level before the fade.
 * @param levelTo Its level after the fade.
 * @param openFrom How open its filter is before the fade.
 * @param openTo How open its filter is after the fade.
 */
record Layer(
        Role role,
        Genre genre,
        double stretch,
        int start,
        int bars,
        double levelFrom,
        double levelTo,
        double openFrom,
        double openTo) {
    /**
     * What tells it apart from other layers.
     *
     * @return The key.
     */
    String key() {
        return role + "/" + genre.id();
    }

    private double progress(double at) {
        return Math.max(0, Math.min(1, (at - start) / bars));
    }

    /**
     * Its level.
     *
     * @param at Bars since the phrase started.
     * @return From 0 to 1.
     */
    double level(double at) {
        return levelFrom + (levelTo - levelFrom) * progress(at);
    }

    /**
     * How open its filter is, before any slow movement.
     *
     * @param at Bars since the phrase started.
     * @return From 0 to 1.
     */
    double open(double at) {
        return openFrom + (openTo - openFrom) * progress(at);
    }
}
