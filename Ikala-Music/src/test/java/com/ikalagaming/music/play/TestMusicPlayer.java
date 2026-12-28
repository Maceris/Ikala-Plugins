package com.ikalagaming.music.play;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.audio.AudioMixer;
import com.ikalagaming.audio.AudioPlugin;
import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.compose.Way;
import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.plugins.Plugin;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Tests playing live, through a mixer that makes no sound. */
class TestMusicPlayer {
    /** How long to wait for the player's thread, in nanoseconds. */
    private static final long PATIENCE = 20_000_000_000L;

    @TempDir Path folder;

    private final AudioPlugin audio = new AudioPlugin();
    private final Plugin owner =
            new Plugin() {
                @Override
                public String getName() {
                    return "Test";
                }
            };
    private String enabled;
    private AudioMixer mixer;

    @BeforeEach
    void setUp() {
        enabled = System.getProperty(AudioMixer.ENABLED_PROPERTY);
        System.setProperty(AudioMixer.ENABLED_PROPERTY, "false");
        audio.onEnable();
        mixer = AudioPlugin.getMixer().orElseThrow();
    }

    @AfterEach
    void tearDown() {
        audio.onDisable();
        if (enabled == null) {
            System.clearProperty(AudioMixer.ENABLED_PROPERTY);
        } else {
            System.setProperty(AudioMixer.ENABLED_PROPERTY, enabled);
        }
    }

    private static void await(BooleanSupplier done, String what) throws InterruptedException {
        final long deadline = System.nanoTime() + PATIENCE;
        while (!done.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, what);
            Thread.sleep(5);
        }
    }

    private static void awaitProgress(MusicPlayer player) throws InterruptedException {
        final double from = player.getBeat();
        await(() -> player.getBeat() > from + 0.2, "The music should move on");
    }

    @Test
    void closingGivesItsChannelBack() {
        mixer.claimChannels(owner, AudioMixer.MAX_CHANNELS - 1);
        new MusicPlayer(mixer, owner, folder, 1).close();
        assertEquals(1, mixer.claimChannels(owner, 1).size());
    }

    /** A script that picks a seed and records at once must get that seed. */
    @Test
    void knowsItsSeedAtOnce() {
        try (MusicPlayer player = new MusicPlayer(mixer, owner, folder, 1)) {
            assertEquals(1, player.getSeed());
            player.restart(7);
            assertEquals(7, player.getSeed());
        }
    }

    /** What people change while music is paused shows at once, instead of with the next bar. */
    @Test
    void showsChangesWhilePaused() throws InterruptedException {
        try (MusicPlayer player = new MusicPlayer(mixer, owner, folder, 1)) {
            player.changeControls(old -> old.withWay(Way.CUT));
            await(
                    () -> player.getView().controls().way() == Way.CUT,
                    "The view should show the new settings before anything plays");

            player.setPlaying(true);
            awaitProgress(player);
            player.setPlaying(false);
            player.changeTarget(old -> new Target(MusicPlayer.FIRST_GENRE, 7, 2, false));
            await(
                    () -> player.getView().target().energy() == 7,
                    "The view should show the new target while paused");
        }
    }

    /** A genre that can't be played pauses the music, and picking another brings it back. */
    @Test
    void survivesAGenreThatFails() throws InterruptedException, IOException {
        Files.writeString(
                folder.resolve(GenreLibrary.INSTRUMENTS),
                "broken: {kind: measured, spectrum: missing}");
        Files.writeString(
                folder.resolve("bad" + GenreLibrary.GENRE_SUFFIX),
                """
                tempo: [100, 100]
                scales: [minor]
                parts: {pad: {patch: broken, range: [50, 70]}}
                """);
        try (MusicPlayer player = new MusicPlayer(mixer, owner, folder, 1)) {
            assertEquals(List.of(), player.getLibrary().problems());
            player.setPlaying(true);
            awaitProgress(player);

            player.changeTarget(old -> new Target("bad", 3, 2, false));
            player.restart(2);
            await(() -> !player.isPlaying(), "It should pause when it keeps failing");

            player.changeTarget(old -> new Target(MusicPlayer.FIRST_GENRE, 3, 2, false));
            player.restart(3);
            player.setPlaying(true);
            awaitProgress(player);
            assertTrue(player.isPlaying());
            assertEquals(MusicPlayer.FIRST_GENRE, player.getView().genre());
        }
    }
}
