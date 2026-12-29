package com.ikalagaming.music.synth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.music.compose.Mix;
import com.ikalagaming.music.compose.Note;
import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.music.genre.Part;
import com.ikalagaming.music.genre.Role;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tests that instruments are in tune, bend to the right pitch and stop. */
class TestInstruments {
    private static final GenreLibrary LIBRARY = GenreLibrary.load(null);
    private static final int SECOND = Synth.SAMPLE_RATE;
    private static final double PITCH = 69;
    private static final double HERTZ = 440;
    private static final double SEMITONE = Math.pow(2, 1 / 12.0);

    private static Patch patch(String name) {
        return LIBRARY.patches().get(name);
    }

    private static float[] render(Voice voice, int blocks) {
        final float[] left = new float[blocks * Synth.BLOCK];
        final float[] block = new float[Synth.BLOCK];
        final float[] right = new float[Synth.BLOCK];
        for (int i = 0; i < blocks; ++i) {
            Arrays.fill(block, 0);
            voice.render(block, right, Synth.BLOCK);
            System.arraycopy(block, 0, left, i * Synth.BLOCK, Synth.BLOCK);
        }
        return left;
    }

    /** How strong a tone is in part of a sound. */
    private static double tone(float[] samples, int from, int count, double hertz) {
        double sine = 0;
        double cosine = 0;
        for (int i = 0; i < count; ++i) {
            final double turn = 2 * Math.PI * hertz * i / SECOND;
            final double window = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / count);
            sine += samples[from + i] * window * Math.sin(turn);
            cosine += samples[from + i] * window * Math.cos(turn);
        }
        return Math.hypot(sine, cosine);
    }

    private static void inTune(float[] samples, int from) {
        final double right = tone(samples, from, SECOND / 2, HERTZ);
        assertTrue(
                right > 2 * tone(samples, from, SECOND / 2, HERTZ / Math.sqrt(SEMITONE)), "flat");
        assertTrue(
                right > 2 * tone(samples, from, SECOND / 2, HERTZ * Math.sqrt(SEMITONE)), "sharp");
    }

    private static double loudness(float[] samples, int from, int count) {
        double sum = 0;
        for (int i = from; i < from + count; ++i) {
            sum += samples[i] * samples[i];
        }
        return Math.sqrt(sum / count);
    }

    /** Bowed notes are in tune, and swell instead of starting at full loudness. */
    @ParameterizedTest
    @ValueSource(strings = {"violin", "cello", "string_section"})
    void bowsSwell(String name) {
        final float[] samples =
                render(
                        new Measured(patch(name), PITCH, 2, 0.7, 1, 0, 3, new Measured.Tables()),
                        2 * SECOND / Synth.BLOCK);

        inTune(samples, SECOND / 2);
        final int part = SECOND / 20;
        final double middle = loudness(samples, SECOND * 3 / 4, SECOND / 2);
        assertTrue(middle > 1.5 * loudness(samples, 0, part), "starts at full loudness");
        assertTrue(middle > 1.1 * loudness(samples, 2 * SECOND - 2 * part, part), "never tapers");
    }

    /** Overtones come out about as loud as they were measured on the real instrument. */
    @ParameterizedTest
    @ValueSource(strings = {"violin", "viola", "cello", "oboe", "harmonica"})
    void matchesTheRealInstrument(String name) {
        final Patch real = patch(name);
        final Map<String, Object> values = new HashMap<>(real.values());
        // Held still, or its overtones can't be measured
        values.putAll(Map.of("vibrato", 0, "shimmer", 0, "tremolo", 0, "noise", 0));
        final Patch still = new Patch(name, real.kind(), values);
        final double pitch = 64;
        final float[] samples =
                render(
                        new Measured(still, pitch, 3, 1, 1.2, 0, 3, new Measured.Tables()),
                        SECOND * 2 / Synth.BLOCK);
        final double[] levels = Spectrum.named(name).levels(pitch);
        final double[] heard = new double[6];
        double loudest = 0;
        for (int i = 0; i < heard.length; ++i) {
            // Wide enough for the drift in its pitch
            for (double by = -6; by <= 6; by += 1) {
                final double hertz = Voice.hertz(pitch) * (i + 1) + by;
                heard[i] = Math.max(heard[i], tone(samples, SECOND, SECOND / 4, hertz));
            }
            loudest = Math.max(loudest, heard[i]);
        }
        for (int i = 0; i < heard.length; ++i) {
            final double decibels = 20 * Math.log10(heard[i] / loudest);
            assertEquals(levels[i], decibels, 5, "overtone " + (i + 1));
        }
    }

    /** Bows take a while to get a string going, though a quick note has to speak at once. */
    @ParameterizedTest
    @ValueSource(strings = {"violin", "viola", "cello"})
    void bowedNotesWakeSlowly(String name) {
        final int moment = SECOND / 20;
        final float[] slow =
                render(
                        new Measured(patch(name), 60, 3, 0.7, 1, 0, 3, new Measured.Tables()),
                        SECOND / Synth.BLOCK);
        final double settled = loudness(slow, SECOND * 3 / 4, SECOND / 5);
        final double early = loudness(slow, moment, moment) / settled;
        assertTrue(early > 0.08 && early < 0.4, name + " starts at " + early);

        final float[] quick =
                render(
                        new Measured(patch(name), 60, 0.5, 0.7, 1, 0, 3, new Measured.Tables()),
                        SECOND / Synth.BLOCK);
        final double spoken = loudness(quick, SECOND / 10, moment);
        assertTrue(spoken > 0.5 * loudness(quick, SECOND / 4, moment), name + " is late");
    }

    /** A bow pushes until it stops. A stroke that dies away at once sounds like a banjo. */
    @ParameterizedTest
    @ValueSource(strings = {"short_viola", "short_violin", "quick_strings"})
    void shortStrokesAreBowed(String name) {
        final int moment = SECOND / 25;
        final Voice stroke =
                new Measured(patch(name), 60, 0.24, 0.7, 1, 0, 3, new Measured.Tables());
        final float[] samples = render(stroke, SECOND * 7 / 10 / Synth.BLOCK);
        final double early = loudness(samples, moment, moment);
        final double late = loudness(samples, SECOND / 5, moment);
        assertTrue(late > 0.5 * early, name + " fades from " + early + " to " + late);
        // A whole section takes about 0.3 seconds to die away
        assertTrue(loudness(samples, SECOND * 3 / 5, moment) < 0.1 * early, name + " rings on");
    }

    /** A reed takes a moment to sound, while the air through it is heard at once. */
    @Test
    void harmonicaBreathesFirst() {
        final double hertz = Voice.hertz(60);
        final float[] samples =
                render(
                        new Measured(
                                patch("harmonica"), 60, 1, 0.7, 1, 0, 3, new Measured.Tables()),
                        SECOND / Synth.BLOCK);
        final int moment = SECOND / 50;
        final double tone =
                tone(samples, 0, moment, hertz) / tone(samples, SECOND / 2, moment, hertz);
        assertTrue(tone < 0.35, "The tone starts at " + tone);
        assertTrue(loudness(samples, 0, moment) > 0.02 * loudness(samples, SECOND / 2, moment));
    }

    /** Quick bow strokes in a row differ, or a run of them sounds like a machine. */
    @Test
    void bowStrokesDiffer() {
        final double hertz = Voice.hertz(55);
        final double[] share = new double[6];
        for (int i = 0; i < share.length; ++i) {
            final Voice stroke =
                    new Measured(
                            patch("short_viola"),
                            55,
                            0.12,
                            0.7,
                            1,
                            0,
                            i + 1L,
                            new Measured.Tables());
            final float[] samples = render(stroke, SECOND / 5 / Synth.BLOCK);
            final int from = SECOND / 25;
            share[i] =
                    tone(samples, from, SECOND / 10, hertz * 2)
                            / tone(samples, from, SECOND / 10, hertz);
        }
        final double least = Arrays.stream(share).min().orElseThrow();
        final double most = Arrays.stream(share).max().orElseThrow();
        assertTrue(most > 1.2 * least, "Strokes only range from " + least + " to " + most);
    }

    /** Part of a muffled layer's sound, playing one note. */
    private static double muffled(String name, double open) {
        final Genre genre = LIBRARY.genres().get("quartet");
        final Part part = genre.parts().get(Role.KEYS);
        final Synth synth = new Synth(Map.of(part.patch(), patch(name)));
        synth.setMix(List.of(new Mix(Role.KEYS, genre, 1, 1, open, open)), 1);
        synth.play(new Note(Role.KEYS, genre.id(), part.patch(), 0, 2, 64, 0.7), 60, 5);
        final float[] samples = new float[SECOND * 2];
        for (int at = 0; at < SECOND; at += Synth.BLOCK) {
            synth.render(samples, at, Synth.BLOCK, 1, 60);
        }
        return loudness(samples, SECOND, SECOND / 2);
    }

    /** Nobody can put a filter on a violin while it plays, but a synth is meant to have one. */
    @Test
    void realInstrumentsAreNeverMuffled() {
        assertEquals(muffled("violin", 1), muffled("violin", 0.1), 1e-6);
        assertTrue(muffled("wide_saws", 1) > 2 * muffled("wide_saws", 0.1));
    }

    /** A piano's overtones don't all fade together, which is what makes it warm. */
    @Test
    void pianoOvertonesWaver() {
        final float[] samples =
                render(new Piano(patch("grand_piano"), 55, 4, 0.7, 1), 3 * SECOND / Synth.BLOCK);
        int rises = 0;
        for (int n = 1; n <= 8; ++n) {
            final double hertz = Voice.hertz(55) * n * Math.sqrt(1 + 0.000_16 * n * n);
            double before = Double.MAX_VALUE;
            for (int at = 0; at < 10; ++at) {
                final double now = tone(samples, at * SECOND / 4, SECOND / 4, hertz);
                rises += now > before * 1.05 ? 1 : 0;
                before = now;
            }
        }
        assertTrue(rises > 5, rises + " rises");
    }

    /** No instrument with a pitch is so quiet that it would go missing. */
    @Test
    void everyInstrumentIsHeard() {
        final Map<String, Patch> patches = LIBRARY.patches();
        for (Patch patch : patches.values()) {
            if (patch.kind() == Patch.Kind.THUMP || patch.kind() == Patch.Kind.NOISE) {
                continue;
            }
            final Synth synth = new Synth(patches);
            synth.play(new Note(Role.LEAD, "test", patch.name(), 0, 2, 60, 0.7), 60, 5);
            final float[] samples = new float[SECOND * 2];
            for (int at = 0; at < SECOND; at += Synth.BLOCK) {
                synth.render(samples, at, Synth.BLOCK, 1, 60);
            }
            // Plucked notes are only loud for a moment
            double loudest = 0;
            for (int at = 0; at < samples.length; at += SECOND / 5) {
                loudest = Math.max(loudest, loudness(samples, at, SECOND / 5));
            }
            assertTrue(loudest > 0.01, patch.name() + " " + loudest);
        }
    }

    /** Blown notes settle on their pitch. */
    @ParameterizedTest
    @ValueSource(strings = {"oboe", "horns", "harmonica"})
    void ensemblesAreInTune(String name) {
        inTune(
                render(
                        new Measured(patch(name), PITCH, 2, 0.7, 1, 0, 3, new Measured.Tables()),
                        SECOND / 50),
                SECOND / 2);
    }

    /** A bend starts low and arrives. */
    @Test
    void bendsArrive() {
        final Voice voice = new OtherVoices.Pluck(patch("blues_guitar"), PITCH, 2, 0.7, 1, 2);
        final float[] samples = render(voice, SECOND / 50);

        final double low = HERTZ / (SEMITONE * SEMITONE);
        final int start = SECOND / 20;
        assertTrue(tone(samples, 0, start, low) > tone(samples, 0, start, HERTZ * SEMITONE));
        inTune(samples, SECOND / 2);
    }

    /** A piano is in tune, rings while held, and stops once let go. */
    @Test
    void pianoRingsThenStops() {
        final Piano piano = new Piano(patch("grand_piano"), PITCH, 1.2, 0.7, 1);
        inTune(render(piano, SECOND / 60), 0);

        final float[] left = new float[Synth.BLOCK];
        final float[] right = new float[Synth.BLOCK];
        boolean sounding = true;
        for (int i = 0; i < 5 * SECOND / Synth.BLOCK && sounding; ++i) {
            sounding = piano.render(left, right, Synth.BLOCK);
        }
        assertFalse(sounding);
    }
}
