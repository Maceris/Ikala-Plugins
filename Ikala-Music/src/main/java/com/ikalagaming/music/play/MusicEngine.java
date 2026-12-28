package com.ikalagaming.music.play;

import com.ikalagaming.music.compose.Bar;
import com.ikalagaming.music.compose.Composer;
import com.ikalagaming.music.compose.Controls;
import com.ikalagaming.music.compose.Note;
import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.music.genre.Part;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.synth.Synth;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Composes and plays music into buffers of samples. It knows nothing of audio devices, so it can
 * run faster than real time for tests and recordings. Not safe to use from more than one thread.
 */
public final class MusicEngine {
    /** Bars kept for looking at. */
    private static final int KEPT = 24;

    /** Seconds a crossfade takes. */
    private static final double FADE = 14;

    /** Seconds it takes between two beats, which only clash for longer the longer it is. */
    private static final double SHORT_FADE = 5;

    /** Seconds the echoes of music that has ended may take. */
    private static final double TAIL = 6;

    /** The most seconds music already fading out takes once yet other music comes in over it. */
    private static final double QUICK_FADE = 1;

    /** How much louder the target's energy has to be for a hit on the next beat. */
    private static final double HIT = Composer.JUMP;

    /** Beats apart at which two kicks sound like one louder one. */
    private static final double NEAR = 0.2;

    /** The level from which peaks are squeezed, so a crowded moment can't crackle. */
    private static final float SQUEEZED = 0.8f;

    /** One composer with its instruments. There is more than one only while crossfading. */
    private static final class Deck {
        final Composer composer;
        final Synth synth;
        Bar bar;
        int note;
        double beat;
        float gain = 1;
        float fade;

        Deck(Composer composer, Synth synth) {
            this.composer = composer;
            this.synth = synth;
        }
    }

    /** The genres and instruments. */
    @Getter private GenreLibrary library;

    /** The music playing. */
    private Deck current;

    /** Older music fading out, oldest first. Usually one, unless a change interrupts another. */
    private final List<Deck> old = new ArrayList<>();

    /** What the music should be. */
    private Target target;

    /** How the composer works. */
    private Controls controls = Controls.DEFAULT;

    /** The latest bars, ending with the one playing. */
    private final Deque<Bar> played = new ArrayDeque<>();

    /** What the music is doing. */
    @Getter private volatile MusicView view;

    /** The beat to play a hit at, or below 0 for none. */
    private double hitAt = -1;

    /** Whether any of this music has been heard. */
    private boolean heard;

    /** Whether the view is out of date. */
    private boolean changed = true;

    /**
     * Get music ready.
     *
     * @param library The genres and instruments.
     * @param seed Decides everything the target doesn't.
     * @param target What the music should be.
     */
    public MusicEngine(@NonNull GenreLibrary library, long seed, @NonNull Target target) {
        this.library = library;
        this.target = target;
        restart(seed);
    }

    /**
     * Start over.
     *
     * @param seed The seed.
     */
    public void restart(long seed) {
        final Composer composer = new Composer(library, seed, target);
        composer.setControls(controls);
        current = new Deck(composer, new Synth(library.patches()));
        old.clear();
        hitAt = -1;
        heard = false;
        played.clear();
        advance(current);
        look();
    }

    /**
     * Change what the music should be. If none has been heard yet it starts as that, instead of
     * changing to it.
     *
     * @param wanted What it should be.
     */
    public void setTarget(@NonNull Target wanted) {
        if (!heard) {
            target = wanted;
            restart(current.composer.getSeed());
            return;
        }
        if (wanted.energy() - target.energy() >= HIT && !wanted.silent()) {
            hitAt = Math.floor(current.beat) + 1;
        }
        target = wanted;
        current.composer.setTarget(wanted);
        changed = true;
    }

    /**
     * Get what the music should be.
     *
     * @return The target.
     */
    public Target getTarget() {
        return target;
    }

    /**
     * Change how the composer works.
     *
     * @param wanted The settings.
     */
    public void setControls(@NonNull Controls wanted) {
        controls = wanted;
        current.composer.setControls(wanted);
        changed = true;
    }

    /**
     * Get how the composer works.
     *
     * @return The settings.
     */
    public Controls getControls() {
        return controls;
    }

    /**
     * Use genres and instruments that were read again, without stopping.
     *
     * @param wanted The genres and instruments.
     */
    public void setLibrary(@NonNull GenreLibrary wanted) {
        library = wanted;
        current.composer.setLibrary(wanted);
        current.synth.setPatches(wanted.patches());
        changed = true;
    }

    /** Move on to a new theme soon. */
    public void askForContrast() {
        current.composer.askForContrast();
        changed = true;
    }

    /**
     * Where the music is, in beats since it started, for lining up with {@link Bar#startBeat()}.
     *
     * @return The beat.
     */
    public double getBeat() {
        return current.bar.startBeat() + current.beat;
    }

    /**
     * How loud a role is.
     *
     * @param role The role.
     * @return About 0 to 1.
     */
    public float meter(@NonNull Role role) {
        return current.synth.meter(role);
    }

    /**
     * Make the next audio.
     *
     * @param out Filled with interleaved stereo.
     * @param frames How many frames.
     */
    public void render(float @NonNull [] out, int frames) {
        heard = true;
        Arrays.fill(out, 0, frames * 2, 0);
        for (int done = 0; done < frames; ) {
            final int block = Math.min(Synth.BLOCK, frames - done);
            for (int i = 0; i < old.size(); ) {
                final Deck fading = old.get(i);
                play(fading, out, done, block);
                if (fading.gain <= 0) {
                    old.remove(i);
                    changed = true;
                } else {
                    ++i;
                }
            }
            play(current, out, done, block);
            done += block;
        }
        for (int i = 0; i < frames * 2; ++i) {
            out[i] = squeezed(out[i]);
        }
        refresh();
    }

    /**
     * Bring the view up to date with changes made since the last audio. Making audio does this too,
     * so it is only needed while none is being made.
     */
    public void refresh() {
        if (changed) {
            look();
        }
    }

    private static float squeezed(float sample) {
        final float size = Math.abs(sample);
        if (size <= SQUEEZED) {
            return sample;
        }
        final double room = 1 - SQUEEZED;
        final double held = SQUEEZED + room * Math.tanh((size - SQUEEZED) / room);
        return (float) Math.copySign(held, sample);
    }

    private void play(Deck deck, float[] out, int offset, int frames) {
        final double beats = frames * deck.bar.bpm() / 60 / Synth.SAMPLE_RATE;
        final double end = deck.beat + beats;
        final List<Note> notes = deck.bar.notes();
        while (deck.note < notes.size() && notes.get(deck.note).beat() < end) {
            deck.synth.play(notes.get(deck.note), deck.bar.bpm(), deck.bar.energy());
            ++deck.note;
        }
        if (deck == current && hitAt >= 0 && end >= hitAt) {
            hit(deck);
        }
        // Equal power, or the middle of a crossfade dips
        final float gain = (float) Math.sin(deck.gain * Math.PI / 2);
        deck.synth.render(out, offset, frames, gain, deck.bar.bpm());
        deck.gain = Math.max(0, Math.min(1, deck.gain + deck.fade * frames));
        deck.beat = end;
        if (deck.beat >= deck.bar.beats()) {
            deck.beat -= deck.bar.beats();
            if (deck == current && hitAt >= 0) {
                hitAt = Math.max(0, hitAt - deck.bar.beats());
            }
            advance(deck);
        }
    }

    /**
     * The genre's own kick and a cymbal, to answer a sudden change at once. Music without drums
     * answers with its next bar instead.
     */
    private void hit(Deck deck) {
        hitAt = -1;
        final Genre genre = deck.composer.getGenre();
        final Part kick = genre == null ? null : genre.parts().get(Role.KICK);
        if (kick == null) {
            return;
        }
        final double bpm = deck.bar.bpm();
        final double loud = Math.min(1, kick.level() * genre.volume());
        final boolean kicks =
                deck.bar.notes().stream()
                        .anyMatch(
                                note ->
                                        note.role() == Role.KICK
                                                && Math.abs(note.beat() - deck.beat) < NEAR);
        if (!kicks) {
            // On top of a kick already there it would be twice as loud
            deck.synth.play(
                    new Note(Role.FX, "", kick.patch(), 0, 1, 0, loud), bpm, target.energy());
        }
        deck.synth.play(new Note(Role.FX, "", "crash", 0, 1, 0, 0.4), bpm, target.energy());
    }

    /** Moves a deck to its next bar. */
    private void advance(Deck deck) {
        deck.bar = deck.composer.next();
        deck.note = 0;
        deck.synth.setMix(deck.bar.mix(), deck.bar.beats() * 60 / deck.bar.bpm());
        if (deck != current) {
            return;
        }
        played.addLast(deck.bar);
        while (played.size() > KEPT) {
            played.removeFirst();
        }
        changed = true;
        final Composer next = deck.composer.takeCrossfade();
        if (next != null) {
            next.setControls(controls);
            final Genre before = deck.composer.getGenre();
            final boolean clash = before != null && before.drummed() && next.getGenre().drummed();
            final double seconds = next.isEntrance() ? TAIL : clash ? SHORT_FADE : FADE;
            // Cutting off what still fades would click, and letting many play on would be slow
            final float quick = (float) (-1 / (QUICK_FADE * Synth.SAMPLE_RATE));
            old.forEach(fading -> fading.fade = Math.min(fading.fade, quick));
            deck.fade = (float) (-1 / (seconds * Synth.SAMPLE_RATE));
            old.add(deck);
            current = new Deck(next, new Synth(library.patches()));
            if (!next.isEntrance()) {
                current.gain = 0.05f;
                current.fade = (float) (1.5 / (seconds * Synth.SAMPLE_RATE));
            }
            played.clear();
            advance(current);
        }
    }

    private void look() {
        changed = false;
        final Composer composer = current.composer;
        final String genre = composer.getGenre() == null ? "" : composer.getGenre().id();
        final String name = composer.getGenre() == null ? "" : composer.getGenre().name();
        view =
                new MusicView(
                        genre,
                        name,
                        target,
                        controls,
                        composer.describeBlend(),
                        !old.isEmpty(),
                        composer.isResting(),
                        composer.getSeed(),
                        new ArrayList<>(played),
                        composer.draft(),
                        composer.getDecisions(),
                        composer.getThemes());
    }
}
