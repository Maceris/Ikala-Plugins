package com.ikalagaming.music;

import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.compose.Way;
import com.ikalagaming.music.play.MusicPlayer;
import com.ikalagaming.music.play.MusicView;
import com.ikalagaming.music.play.Rating;
import com.ikalagaming.music.play.Recorder;

import lombok.NonNull;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * What scripts can call through the global {@code music}, like {@code music.genre("techno")}.
 * Static methods only, so the global is the class and scripts hold no plugin objects.
 */
public final class MusicScripts {
    /** The global's name. */
    public static final String GLOBAL = "music";

    /** The most energy or tension there is. */
    private static final double MOST = 10;

    private MusicScripts() {}

    private static MusicPlayer player() {
        return MusicPlugin.getPlayer()
                .orElseThrow(() -> new IllegalStateException("The music plugin is disabled"));
    }

    private static double held(double value) {
        return Math.max(0, Math.min(MOST, value));
    }

    private static String known(String genre) {
        if (!player().getLibrary().genres().containsKey(genre)) {
            throw new IllegalArgumentException(
                    "There is no genre " + genre + ", only " + String.join(", ", genres()));
        }
        return genre;
    }

    private static Way wayOf(String name) {
        try {
            return Way.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Unknown way " + name + ", use auto, morph, bridge, crossfade, segue or cut",
                    e);
        }
    }

    /** Play, or go on after stopping. */
    public static void play() {
        player().setPlaying(true);
    }

    /** Pause. */
    public static void stop() {
        player().setPlaying(false);
    }

    /**
     * Whether music is playing.
     *
     * @return False when paused.
     */
    public static boolean isPlaying() {
        return player().isPlaying();
    }

    /**
     * The genres there are.
     *
     * @return Their IDs.
     */
    public static List<String> genres() {
        return List.copyOf(player().getLibrary().genres().keySet());
    }

    /**
     * Change genre, in the way set by {@link #way}.
     *
     * @param id The genre's ID.
     */
    public static void genre(@NonNull String id) {
        final String genre = known(id);
        player().changeTarget(old -> new Target(genre, old.energy(), old.tension(), old.silent()));
    }

    /**
     * Change how much is going on.
     *
     * @param energy From 0 to 10.
     */
    public static void energy(double energy) {
        player().changeTarget(
                        old -> new Target(old.genre(), held(energy), old.tension(), old.silent()));
    }

    /**
     * Change how unsettled the music is.
     *
     * @param tension From 0 to 10.
     */
    public static void tension(double tension) {
        player().changeTarget(
                        old -> new Target(old.genre(), old.energy(), held(tension), old.silent()));
    }

    /**
     * Wind down to silence, or start again from it.
     *
     * @param silent Whether to be silent.
     */
    public static void silence(boolean silent) {
        player().changeTarget(old -> new Target(old.genre(), old.energy(), old.tension(), silent));
    }

    /**
     * Change how genres change.
     *
     * @param name One of auto, morph, bridge, crossfade, segue or cut.
     */
    public static void way(@NonNull String name) {
        final Way way = wayOf(name);
        player().changeControls(old -> old.withWay(way));
    }

    /**
     * Start over with a seed.
     *
     * @param seed The seed.
     */
    public static void seed(long seed) {
        player().restart(seed);
    }

    /** Move on to a new theme soon. */
    public static void newTheme() {
        player().askForContrast();
    }

    /**
     * Read the genre files again.
     *
     * @return Mistakes found in them.
     */
    public static List<String> reload() {
        return player().reload();
    }

    /**
     * Note how well the latest change of genre worked, in the music folder's ratings.csv.
     *
     * @param rating One of seamless, fine or forced.
     * @return What was rated, or an empty string if there was no change to rate.
     */
    public static String rate(@NonNull String rating) {
        try {
            return Rating.valueOf(rating.toUpperCase(Locale.ROOT))
                    .save(MusicPlugin.folder(), player().getView())
                    .map(change -> change.chosen() + " " + change.why())
                    .orElse("");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Describe what is playing.
     *
     * @return A line of text.
     */
    public static String status() {
        final MusicPlayer player = player();
        final MusicView view = player.getView();
        return String.format(
                Locale.ROOT,
                "%s, %s, energy %.1f, tension %.1f, seed %d, beat %.1f, load %.1f%%, %d gaps%s",
                player.isPlaying() ? "playing" : "stopped",
                view.genreName(),
                view.target().energy(),
                view.target().tension(),
                view.seed(),
                player.getBeat(),
                player.getLoad() * 100,
                player.getUnderruns(),
                view.blend().isEmpty() ? "" : ", changing " + view.blend());
    }

    /**
     * Record the current seed and settings from the beginning to a WAV file.
     *
     * @param file The file. Relative paths are in the music folder.
     * @param seconds How long.
     */
    public static void render(@NonNull String file, double seconds) {
        record(file, player().getTarget(), List.of(), seconds);
    }

    /**
     * Record a change of genre to a WAV file, with the current seed, to compare ways.
     *
     * @param file The file. Relative paths are in the music folder.
     * @param from The genre to start in.
     * @param to The genre to change to.
     * @param energy The energy to change to, from 0 to 10.
     * @param before Seconds before the change.
     * @param after Seconds after it.
     */
    public static void renderChange(
            @NonNull String file,
            @NonNull String from,
            @NonNull String to,
            double energy,
            double before,
            double after) {
        final Target now = player().getTarget();
        final Target start = new Target(known(from), now.energy(), now.tension(), false);
        final Target end = new Target(known(to), held(energy), now.tension(), false);
        record(file, start, List.of(new Recorder.Change(before, end)), before + after);
    }

    private static void record(
            String file, Target from, List<Recorder.Change> changes, double seconds) {
        final Path path = MusicPlugin.folder().resolve(file);
        try {
            player().record(path, player().getSeed(), from, changes, seconds);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
