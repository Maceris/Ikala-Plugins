package com.ikalagaming.music.play;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.music.compose.Controls;
import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.compose.Way;
import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.music.synth.Synth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

/** Tests the sound that comes out. */
class TestMusicEngine {
    private static final GenreLibrary LIBRARY = GenreLibrary.load(null);

    private static Stream<String> genres() {
        return LIBRARY.genres().keySet().stream();
    }

    private static double peak(float[] samples) {
        double peak = 0;
        for (float sample : samples) {
            assertTrue(Float.isFinite(sample));
            peak = Math.max(peak, Math.abs(sample));
        }
        return peak;
    }

    private static double loudness(float[] samples) {
        double sum = 0;
        for (float sample : samples) {
            sum += sample * sample;
        }
        return 10 * Math.log10(sum / samples.length + 1e-12);
    }

    /** Every genre can be heard and doesn't distort, calm or busy. */
    @ParameterizedTest
    @MethodSource("genres")
    void isAudibleAndUnclipped(String genre) {
        for (double energy : new double[] {2, 9}) {
            final MusicEngine engine =
                    new MusicEngine(LIBRARY, 3, new Target(genre, energy, 2, false));
            final float[] sound = Recorder.record(engine, List.of(), 20);
            final double peak = peak(sound);
            final double loudness = loudness(sound);
            System.out.printf(
                    "%-14s energy %.0f peak %.2f loudness %.1f dB%n",
                    genre, energy, peak, loudness);
            assertTrue(peak < 1, genre + " clips at " + peak);
            assertTrue(loudness > -42, genre + " is too quiet at " + loudness);
        }
    }

    /** A crossfade keeps playing throughout and lets the old music go. */
    @Test
    void crossfades() {
        final MusicEngine engine = new MusicEngine(LIBRARY, 3, new Target("pastoral", 4, 2, false));
        engine.setControls(Controls.DEFAULT.withWay(Way.CROSSFADE));
        final Target after = new Target("techno", 6, 2, false);
        Recorder.record(engine, List.of(new Recorder.Change(6, after)), 20);
        assertEquals("techno", engine.getView().genre());
        final float[] rest = Recorder.record(engine, List.of(), 10);
        assertTrue(loudness(rest) > -42);
        assertTrue(!engine.getView().fading());
    }

    /** A genre picked before anything is heard is where it starts, not somewhere to change to. */
    @Test
    void startsInTheGenrePickedFirst() {
        final MusicEngine engine = new MusicEngine(LIBRARY, 3, new Target("pastoral", 4, 2, false));
        engine.setTarget(new Target("techno", 6, 2, false));
        assertEquals("techno", engine.getView().genre());
        assertEquals(1, engine.getView().played().size());
    }

    /** The view's playing bar is the one the beat is in. */
    @Test
    void beatMatchesTheView() {
        final MusicEngine engine = new MusicEngine(LIBRARY, 3, new Target("jazz", 5, 2, false));
        final float[] block = new float[Synth.SAMPLE_RATE / 10 * 2];
        for (int i = 0; i < 200; ++i) {
            engine.render(block, block.length / 2);
            final var bar = engine.getView().played().getLast();
            final double into = engine.getBeat() - bar.startBeat();
            assertTrue(into >= -1e-6 && into <= bar.beats(), "Beat " + into);
        }
    }

    /** Recordings are saved whole. */
    @Test
    void savesRecordings(@TempDir Path folder) throws IOException {
        final Path file = folder.resolve("deeper/test.wav");
        Recorder.save(new float[Synth.SAMPLE_RATE * 2], file);
        assertEquals(44 + Synth.SAMPLE_RATE * 4L, Files.size(file));
    }
}
