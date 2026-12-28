package com.ikalagaming.music.play;

import com.ikalagaming.audio.AudioChannel;
import com.ikalagaming.audio.AudioMixer;
import com.ikalagaming.audio.AudioStream;
import com.ikalagaming.music.compose.Bar;
import com.ikalagaming.music.compose.Controls;
import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.synth.Synth;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginThreads;

import lombok.Getter;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Plays music as it is composed, on a thread of its own. Everything here is safe to call from any
 * thread; changes are heard once the audio already waiting has played.
 */
@Slf4j
public final class MusicPlayer implements AutoCloseable {
    /** The genre music starts in. */
    public static final String FIRST_GENRE = "pastoral";

    /** Frames kept waiting to be played. More is safer from gaps, but slower to react. */
    private static final int AHEAD = Synth.SAMPLE_RATE / 12;

    /** Frames made at a time. */
    private static final int BLOCK = 512;

    /** How long to sleep when there is nothing to do, in nanoseconds. */
    private static final long NAP = 4_000_000;

    /** How quickly the load follows changes. */
    private static final double LOAD_BLEND = 0.05;

    /** Failures close together before giving up, since each one starts the music over. */
    private static final int MOST_FAILURES = 3;

    /** Blocks without a failure before earlier ones are forgotten, about ten seconds. */
    private static final int FORGIVEN = 10 * Synth.SAMPLE_RATE / BLOCK;

    /** Nanoseconds in a second. */
    private static final double SECOND = 1e9;

    /**
     * Where the music was when some audio was handed over.
     *
     * @param frames Frames handed over so far.
     * @param beat The beat after them.
     * @param bpm The tempo.
     */
    private record Clock(long frames, double beat, double bpm) {}

    /** Only the player's thread touches the engine. */
    private final MusicEngine engine;

    private final AudioChannel channel;
    private final AudioStream stream;
    private final Thread thread;
    private final Queue<Consumer<MusicEngine>> commands = new ConcurrentLinkedQueue<>();
    private final AtomicReference<Target> target;
    private final AtomicReference<Controls> controls = new AtomicReference<>(Controls.DEFAULT);

    /** The folder of genre files that replace the plugin's. */
    @Getter private final Path folder;

    /** The genres and instruments. */
    @Getter private volatile GenreLibrary library;

    /**
     * The seed, known as soon as it is asked for even if the music hasn't started over yet.
     *
     * @return The seed.
     */
    @Getter private volatile long seed;

    /** Whether music is playing, as opposed to paused. */
    @Getter private volatile boolean playing;

    /** How much of the time it has goes to making audio, from 0 to 1. */
    @Getter private volatile double load;

    /** Failures lately. Only for the player's thread. */
    private int failures;

    /** Blocks made since the last failure. Only for the player's thread. */
    private int working;

    private volatile boolean closed;
    private volatile Clock clock;

    /** Loudness of each role, by its place in {@link Role}. */
    private volatile float[] meters = new float[Role.values().length];

    /**
     * Get ready to play. Nothing plays until {@link #setPlaying}.
     *
     * @param mixer What to play through.
     * @param owner The plugin it belongs to.
     * @param folder The folder of genre files that replace the plugin's, which may be missing.
     * @param seed The seed.
     */
    public MusicPlayer(
            @NonNull AudioMixer mixer, @NonNull Plugin owner, @NonNull Path folder, long seed) {
        this.folder = folder;
        this.seed = seed;
        library = GenreLibrary.load(folder);
        if (library.genres().isEmpty()) {
            throw new IllegalStateException("There are no genres to play");
        }
        final String first =
                library.genres().containsKey(FIRST_GENRE)
                        ? FIRST_GENRE
                        : library.genres().keySet().iterator().next();
        target = new AtomicReference<>(new Target(first, 3, 2, false));
        engine = new MusicEngine(library, seed, target.get());
        clock = new Clock(0, 0, 1);
        channel = mixer.claimChannels(owner, 1).getFirst();
        stream = mixer.open(owner, channel, AHEAD);
        thread = PluginThreads.thread(owner.getName(), "music", this::run);
        thread.start();
    }

    // What to play

    /**
     * Play or pause.
     *
     * @param play Whether to play.
     */
    public void setPlaying(boolean play) {
        playing = play;
        LockSupport.unpark(thread);
    }

    /**
     * What the music should be.
     *
     * @return The target.
     */
    public Target getTarget() {
        return target.get();
    }

    /**
     * Change what the music should be. It gets there as soon as it can do so musically.
     *
     * @param change Makes the new target from the old.
     */
    public void changeTarget(@NonNull UnaryOperator<Target> change) {
        final Target wanted = target.updateAndGet(change);
        submit(music -> music.setTarget(wanted));
    }

    /**
     * How the composer works.
     *
     * @return The settings.
     */
    public Controls getControls() {
        return controls.get();
    }

    /**
     * Change how the composer works.
     *
     * @param change Makes the new settings from the old.
     */
    public void changeControls(@NonNull UnaryOperator<Controls> change) {
        final Controls wanted = controls.updateAndGet(change);
        submit(music -> music.setControls(wanted));
    }

    /**
     * Start over.
     *
     * @param seed The seed. The same seed and the same changes give the same music.
     */
    public void restart(long seed) {
        this.seed = seed;
        submit(music -> music.restart(seed));
    }

    /** Move on to a new theme soon. */
    public void askForContrast() {
        submit(MusicEngine::askForContrast);
    }

    /**
     * How loud music is.
     *
     * @return The volume, where 1 leaves it as composed.
     */
    public float getVolume() {
        return channel.getGain();
    }

    /**
     * Change how loud music is.
     *
     * @param volume The volume, where 1 leaves it as composed.
     */
    public void setVolume(float volume) {
        channel.setGain(volume);
    }

    /**
     * Read the genre files again and use them without stopping.
     *
     * @return Mistakes found in them, which leave those files out.
     */
    public List<String> reload() {
        final GenreLibrary read = GenreLibrary.load(folder);
        if (!read.genres().isEmpty()) {
            library = read;
            submit(music -> music.setLibrary(read));
        }
        return read.problems();
    }

    /**
     * Record music to a WAV file, without disturbing what is playing.
     *
     * @param file The file.
     * @param seed The seed.
     * @param from What the music starts as.
     * @param changes Changes to make on the way.
     * @param seconds How long to record.
     * @throws IOException If the file can't be written.
     */
    public void record(
            @NonNull Path file,
            long seed,
            @NonNull Target from,
            @NonNull List<Recorder.Change> changes,
            double seconds)
            throws IOException {
        final MusicEngine recorded = new MusicEngine(library, seed, from);
        recorded.setControls(controls.get());
        Recorder.save(Recorder.record(recorded, changes, seconds), file);
    }

    private void submit(Consumer<MusicEngine> command) {
        commands.add(command);
        LockSupport.unpark(thread);
    }

    // What is happening

    /**
     * What the music is doing.
     *
     * @return A picture of it, made at the last bar or change.
     */
    public MusicView getView() {
        return engine.getView();
    }

    /**
     * The beat being heard now, for lining up with the bars in the view.
     *
     * @return Beats since the music began.
     */
    public double getBeat() {
        final Clock at = clock;
        final long waiting = Math.max(0, at.frames() - stream.getPlayed());
        return at.beat() - waiting * at.bpm() / 60 / Synth.SAMPLE_RATE;
    }

    /**
     * How loud a role is.
     *
     * @param role The role.
     * @return About 0 to 1.
     */
    public float getMeter(@NonNull Role role) {
        return playing ? meters[role.ordinal()] : 0;
    }

    /**
     * How many times audio wasn't ready in time, which is heard as a gap.
     *
     * @return The count.
     */
    public int getUnderruns() {
        return stream.getUnderruns();
    }

    // The player's thread

    private void run() {
        final float[] block = new float[BLOCK * AudioMixer.FRAME_SAMPLES];
        long written = 0;
        while (!closed && !Thread.currentThread().isInterrupted()) {
            for (Consumer<MusicEngine> command = commands.poll();
                    command != null;
                    command = commands.poll()) {
                attempt(command);
            }
            if (!playing) {
                // No audio is made that would show what the commands changed
                attempt(MusicEngine::refresh);
                stream.finish();
            }
            if (!playing || stream.room() < BLOCK) {
                LockSupport.parkNanos(NAP);
                continue;
            }
            final long before = System.nanoTime();
            if (!attempt(music -> music.render(block, BLOCK))) {
                Arrays.fill(block, 0);
            } else if (++working >= FORGIVEN) {
                failures = 0;
            }
            final double spent = (System.nanoTime() - before) / SECOND;
            load += (spent * Synth.SAMPLE_RATE / BLOCK - load) * LOAD_BLEND;
            written += stream.write(block, BLOCK);
            look(written);
        }
    }

    /** One bad command or note shouldn't end the music. Returns whether it worked. */
    private boolean attempt(Consumer<MusicEngine> command) {
        try {
            command.accept(engine);
            return true;
        } catch (RuntimeException e) {
            log.error("The music engine failed, starting over", e);
        }
        working = 0;
        ++failures;
        try {
            seed = engine.getView().seed() + 1;
            engine.restart(seed);
        } catch (RuntimeException e) {
            log.error("The music engine can't start over", e);
            failures = MOST_FAILURES;
        }
        if (failures >= MOST_FAILURES) {
            // Still listening, so that another genre can be picked
            log.error("The music engine can't play {}, pausing", target.get().genre());
            failures = 0;
            playing = false;
        }
        return false;
    }

    private void look(long written) {
        final List<Bar> played = engine.getView().played();
        clock = new Clock(written, engine.getBeat(), played.getLast().bpm());
        final float[] levels = new float[Role.values().length];
        for (Role role : Role.values()) {
            levels[role.ordinal()] = engine.meter(role);
        }
        meters = levels;
    }

    @Override
    public void close() {
        closed = true;
        thread.interrupt();
        channel.close();
    }
}
