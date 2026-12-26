package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.theory.Chord;
import com.ikalagaming.music.theory.Scale;

import lombok.NonNull;

import java.util.List;
import java.util.Map;

/**
 * One bar of finished music, with what it was made from.
 *
 * @param index Its number since the music began.
 * @param startBeat Beats played before it.
 * @param phrase The number of its phrase.
 * @param inPhrase Its place in the phrase, from 0.
 * @param phraseBars Bars in the phrase.
 * @param beats Beats it has.
 * @param bpm Beats per minute.
 * @param home The home note's pitch.
 * @param scale The scale.
 * @param chord The chord.
 * @param energy How much is going on, from 0 to 10.
 * @param tension How unsettled it is, from 0 to 10.
 * @param theme The theme's name, or empty in a gap.
 * @param section What the phrase does, like "breakdown"; empty in a gap.
 * @param sources The genre each playing role comes from, leaving out layers on their way out.
 * @param mix How every layer sits in the sound.
 * @param notes Its notes, in order.
 */
public record Bar(
        long index,
        double startBeat,
        long phrase,
        int inPhrase,
        int phraseBars,
        int beats,
        double bpm,
        double home,
        @NonNull Scale scale,
        @NonNull Chord chord,
        double energy,
        double tension,
        @NonNull String theme,
        @NonNull String section,
        @NonNull Map<Role, Genre> sources,
        @NonNull List<Mix> mix,
        @NonNull List<Note> notes) {}
