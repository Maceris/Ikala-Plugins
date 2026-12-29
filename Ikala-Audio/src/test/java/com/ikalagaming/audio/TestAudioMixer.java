package com.ikalagaming.audio;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginInfo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Tests for {@link AudioMixer} and {@link AudioStream}. */
class TestAudioMixer {
    /** How long the mixer's thread may take to bring its first block. */
    private static final int WAIT_SECONDS = 30;

    /** Holds the mixer's own thread at its first block, so tests can mix by hand. */
    private static final class HeldOutput implements AudioOutput {
        /** Reached when the first block arrives. */
        final CountDownLatch arrived = new CountDownLatch(1);

        /** Opened to let the thread go on. */
        final CountDownLatch release = new CountDownLatch(1);

        @Override
        public void write(float[] samples, int frames) {
            arrived.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public String describe() {
            return "Held";
        }

        @Override
        public void close() {
            // Nothing to release
        }
    }

    private HeldOutput output;
    private AudioMixer mixer;

    /** The plugins that count as loaded. */
    private final Set<Plugin> loaded = ConcurrentHashMap.newKeySet();

    private final Plugin mine = plugin("mine");
    private final Plugin other = plugin("other");

    private static Plugin plugin(String name) {
        return new Plugin() {
            @Override
            public String getName() {
                return name;
            }
        };
    }

    /** Open a stream on a channel of its own. */
    private AudioStream openOne(Plugin owner, int capacity) {
        return mixer.open(owner, mixer.claimChannels(owner, 1).getFirst(), capacity);
    }

    @BeforeEach
    void setUp() throws InterruptedException {
        output = new HeldOutput();
        loaded.addAll(List.of(mine, other));
        mixer = new AudioMixer(output, loaded::contains);
        assertTrue(output.arrived.await(WAIT_SECONDS, TimeUnit.SECONDS), "The mixer never started");
    }

    @AfterEach
    void tearDown() {
        output.release.countDown();
        mixer.close();
    }

    @Test
    void streamsAddUpThroughTheirChannels() {
        final List<AudioChannel> channels = mixer.claimChannels(mine, 2);
        final AudioStream music = mixer.open(mine, channels.get(0), 4);
        final AudioStream effects = mixer.open(other, channels.get(1), 4);
        channels.get(0).setGain(0.5f);
        assertEquals(2, music.write(new float[] {0.2f, 0.4f, 0.2f, 0.4f}, 2));
        assertEquals(1, effects.write(new float[] {0.1f, 0.1f}, 1));
        final float[] mix = new float[4];
        mixer.mix(mix, 2);
        assertArrayEquals(new float[] {0.2f, 0.3f, 0.1f, 0.2f}, mix, 1e-6f);
        assertEquals(2, music.getPlayed());
        assertEquals(0, music.getUnderruns());
    }

    @Test
    void masterVolumeAppliesToEverything() {
        final AudioStream stream = openOne(mine, 4);
        mixer.setMasterGain(0.5f);
        assertEquals(0.5f, mixer.getMasterGain());
        stream.write(new float[] {0.4f, 0.2f}, 1);
        final float[] mix = new float[2];
        mixer.mix(mix, 1);
        assertArrayEquals(new float[] {0.2f, 0.1f}, mix, 1e-6f);
    }

    @Test
    void streamsTakeOnlyWhatFitsAndWrapAround() {
        final AudioStream stream = openOne(mine, 3);
        assertEquals(3, stream.write(new float[] {1, 1, 2, 2, 3, 3, 4, 4}, 4));
        final float[] first = new float[4];
        stream.mixInto(first, 2, 1);
        assertEquals(2, stream.write(new float[] {5, 5, 6, 6, 7, 7}, 3));
        final float[] rest = new float[6];
        stream.mixInto(rest, 3, 1);
        assertArrayEquals(new float[] {3, 3, 5, 5, 6, 6}, rest);
        stream.mixInto(rest, 3, 1);
        assertEquals(1, stream.getUnderruns());
    }

    @Test
    void pausingIsNotAGap() {
        final AudioStream stream = openOne(mine, 4);
        final float[] mix = new float[4];
        stream.write(new float[4], 2);
        stream.finish();
        stream.mixInto(mix, 2, 1);
        stream.mixInto(mix, 2, 1);
        assertEquals(0, stream.getUnderruns());

        stream.write(new float[4], 2);
        stream.mixInto(mix, 2, 1);
        stream.mixInto(mix, 2, 1);
        assertEquals(1, stream.getUnderruns(), "Running dry after carrying on is a gap again");
    }

    @Test
    void channelsRunOutAndComeBack() {
        final List<AudioChannel> most = mixer.claimChannels(mine, AudioMixer.MAX_CHANNELS - 1);
        assertThrows(IllegalStateException.class, () -> mixer.claimChannels(other, 2));
        assertEquals(1, mixer.claimChannels(other, 1).size(), "A failed claim takes nothing");
        assertThrows(IllegalStateException.class, () -> mixer.claimChannels(other, 1));
        most.getFirst().close();
        most.getFirst().close();
        assertEquals(1, mixer.claimChannels(other, 1).size());
        assertThrows(IllegalStateException.class, () -> mixer.claimChannels(other, 1));
        assertThrows(IllegalArgumentException.class, () -> mixer.claimChannels(other, 0));
    }

    @Test
    void closingAChannelClosesItsStreams() {
        final AudioChannel channel = mixer.claimChannels(mine, 1).getFirst();
        final AudioStream playing = mixer.open(other, channel, 4);
        final AudioStream elsewhere = openOne(mine, 4);
        channel.close();
        assertTrue(playing.isClosed());
        assertEquals(0, playing.room(), "A closed stream must not look ready for more");
        assertEquals(0, playing.write(new float[2], 1));
        assertFalse(elsewhere.isClosed());
        assertTrue(mixer.open(mine, channel, 4).isClosed());
    }

    /** A plugin that reloads has the same name as before, and must keep what it just opened. */
    @Test
    void unloadingClosesOnlyTheOldInstance() {
        final AudioStream before = openOne(mine, 4);
        final Plugin again = plugin("mine");
        loaded.remove(mine);
        loaded.add(again);
        final AudioStream after = openOne(again, 4);
        mixer.closeOrphans();
        assertTrue(before.isClosed());
        assertTrue(before.getChannel().isClosed());
        assertFalse(after.isClosed());
        assertFalse(after.getChannel().isClosed());
        assertEquals(1, after.write(new float[2], 1));
    }

    @Test
    void channelsOfUnloadedPluginsCanBeClaimed() {
        mixer.claimChannels(mine, AudioMixer.MAX_CHANNELS);
        loaded.remove(mine);
        assertEquals(1, mixer.claimChannels(other, 1).size());
    }

    @Test
    void loudSamplesNeverClip() {
        for (float sample = -4; sample <= 4; sample += 0.01f) {
            assertTrue(Math.abs(AudioMixer.limit(sample)) <= 1);
        }
        assertEquals(0.5f, AudioMixer.limit(0.5f));
    }

    @Test
    void pluginInfoMatches() throws Exception {
        try (InputStream stream =
                AudioPlugin.class.getClassLoader().getResourceAsStream("plugin.yml")) {
            final PluginInfo info = new PluginInfo(stream);
            assertEquals(AudioPlugin.PLUGIN_NAME, info.getName());
            assertEquals(AudioPlugin.class.getName(), info.getMainClass());
        }
    }
}
