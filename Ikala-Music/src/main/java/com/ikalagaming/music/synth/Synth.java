package com.ikalagaming.music.synth;

import com.ikalagaming.music.compose.Mix;
import com.ikalagaming.music.compose.Note;
import com.ikalagaming.music.genre.Part;
import com.ikalagaming.music.genre.Role;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Turns notes into sound. Not safe to use from more than one thread. */
public final class Synth {
    /** Frames in a second. */
    public static final int SAMPLE_RATE = 48_000;

    /** The most frames made at once. */
    public static final int BLOCK = 64;

    /** The most notes sounding at once in a role. */
    private static final int MOST = 14;

    /** The energy instruments sound as they were made at. */
    private static final double PLAIN_ENERGY = 5;

    /** Octaves brighter for each step of energy. */
    private static final double BRIGHTEN = 0.11;

    /** How much of a duck is left after each frame. */
    private static final float DUCK_BACK = Voice.fade(0.45);

    /** How much of a level meter is left after each block. */
    private static final float METER_FALL = 0.985f;

    /** The filter's cutoff when fully closed, in hertz. */
    private static final double CLOSED = 120;

    /** Octaves the filter opens. */
    private static final double OCTAVES = 7.2;

    /** How open the filter is when it no longer matters. */
    private static final float OPEN = 0.995f;

    /** How loud everything is, leaving room for loud moments. */
    private static final float HEADROOM = 0.34f;

    /** One layer's sounding notes and where they go. */
    private static final class Channel {
        final Role role;
        final List<Voice> voices = new ArrayList<>();
        final Amp[] amps = {new Amp(), new Amp()};
        Ringing ringing;
        float ring;
        final float[][] filter = new float[2][2];
        float amp;
        float fade = 1;
        float fadeTo = 1;
        float fadeStep;
        float tone = 1;
        float toneTo = 1;
        float toneStep;
        boolean fresh = true;
        boolean acoustic;
        float level = 0.8f;
        float left = 1;
        float right = 1;
        float reverb = 0.15f;
        float delay;
        float duck;
        float meter;

        Channel(Role role) {
            this.role = role;
        }

        /** Moves the fade and the filter on by a block. */
        void slide(int frames) {
            fade = toward(fade, fadeTo, fadeStep * frames);
            tone = toward(tone, toneTo, toneStep * frames);
        }

        private static float toward(float from, float to, float by) {
            return from < to ? Math.min(to, from + by) : Math.max(to, from - by);
        }
    }

    /** Instruments by name. */
    private Map<String, Patch> patches;

    /** The layers, by role and genre. */
    private final Map<String, Channel> channels = new LinkedHashMap<>();

    private final Effects.Reverb reverb = new Effects.Reverb();
    private final Effects.Echo echo = new Effects.Echo();
    private final float[] left = new float[BLOCK];
    private final float[] right = new float[BLOCK];
    private final float[] toReverb = new float[BLOCK];
    private final float[] toEcho = new float[BLOCK];
    private final float[] mixLeft = new float[BLOCK];
    private final float[] mixRight = new float[BLOCK];

    /** How hard the last kick is still pushing other parts down. */
    private float push;

    /** The waves of bowed and blown notes played lately. */
    private final Measured.Tables tables = new Measured.Tables();

    /** Counts drum hits, so no two are quite alike. */
    private long hits;

    /**
     * Make a synth.
     *
     * @param patches Instruments by name.
     */
    public Synth(@NonNull Map<String, Patch> patches) {
        this.patches = patches;
    }

    private Channel channel(Role role, String layer) {
        return channels.computeIfAbsent(role + "/" + layer, key -> new Channel(role));
    }

    /**
     * Use instruments that were read again, from the next note.
     *
     * @param changed Instruments by name.
     */
    public void setPatches(@NonNull Map<String, Patch> changed) {
        patches = changed;
    }

    /**
     * Set how the layers sit in the sound for the next bar. Layers left out fade away.
     *
     * @param mixes The layers.
     * @param seconds How long the bar is, which is how long levels and filters take to move.
     */
    public void setMix(@NonNull List<Mix> mixes, double seconds) {
        channels.values().removeIf(channel -> channel.fadeTo == 0 && channel.voices.isEmpty());
        channels.values().stream()
                .filter(channel -> channel.role != Role.FX)
                .forEach(channel -> slideTo(channel, 0, channel.tone, seconds));
        for (Mix mix : mixes) {
            final Channel channel = channel(mix.role(), mix.genre().id());
            if (channel.fresh || mix.levelStart() >= 1) {
                channel.fresh = false;
                channel.fade = (float) mix.levelStart();
                channel.tone = (float) mix.toneStart();
            }
            slideTo(channel, (float) mix.levelEnd(), (float) mix.toneEnd(), seconds);
            setPart(channel, mix.genre().parts().get(mix.role()), mix.genre().volume());
        }
    }

    private static void slideTo(Channel channel, float level, float tone, double seconds) {
        final float frames = (float) Math.max(1, seconds * SAMPLE_RATE);
        channel.fadeTo = level;
        channel.fadeStep = Math.abs(level - channel.fade) / frames;
        channel.toneTo = tone;
        channel.toneStep = Math.abs(tone - channel.tone) / frames;
    }

    /** Whether it copies a real instrument, which nobody can put a filter on while it plays. */
    private boolean isAcoustic(String name) {
        final Patch patch = patches.get(name);
        return patch != null
                && (patch.kind() == Patch.Kind.MEASURED || patch.kind() == Patch.Kind.PIANO);
    }

    private void setPart(Channel channel, Part part, double volume) {
        // A lead guitar that opens up like a synth twangs
        channel.acoustic = isAcoustic(part.patch()) || channel.role == Role.LEAD && part.amp() > 0;
        channel.level = (float) (part.level() * volume);
        // Equal power, so moving a part doesn't change how loud it is
        final double angle = (part.pan() + 1) * Math.PI / 4;
        channel.left = (float) (Math.cos(angle) * Math.sqrt(2));
        channel.right = (float) (Math.sin(angle) * Math.sqrt(2));
        channel.reverb = part.reverb();
        channel.delay = part.delay();
        channel.duck = part.duck();
        channel.amp = part.amp();
        channel.ring = part.ring();
        if (channel.ring > 0 && channel.ringing == null) {
            channel.ringing = new Ringing();
        }
    }

    /**
     * Start a note.
     *
     * @param note The note.
     * @param bpm The tempo.
     * @param energy The music's energy, which brightens instruments.
     */
    public void play(@NonNull Note note, double bpm, double energy) {
        final Patch patch = patches.get(note.patch());
        if (patch == null) {
            return;
        }
        final double seconds = note.length() * 60 / bpm;
        final double bright = Math.pow(2, (energy - PLAIN_ENERGY) * BRIGHTEN);
        final double loud = note.velocity();
        final Voice voice =
                switch (patch.kind()) {
                    case SUBTRACTIVE ->
                            new SubtractiveVoice(patch, note.pitch(), seconds, loud, bright, bpm);
                    case FM -> new OtherVoices.Fm(patch, note.pitch(), seconds, loud, bright);
                    case PLUCK ->
                            new OtherVoices.Pluck(
                                    patch, note.pitch(), seconds, loud, bright, note.bend());
                    case PIANO -> new Piano(patch, note.pitch(), seconds, loud, bright);
                    case MEASURED ->
                            new Measured(
                                    patch,
                                    note.pitch(),
                                    seconds,
                                    loud,
                                    bright,
                                    note.bend(),
                                    ++hits,
                                    tables);
                    case THUMP -> new OtherVoices.Thump(patch, note.pitch(), loud);
                    case KETTLEDRUM ->
                            new OtherVoices.Kettledrum(patch, note.pitch(), loud, ++hits);
                    case NOISE -> new OtherVoices.Noise(patch, seconds, loud, ++hits);
                };
        final Channel channel = channel(note.role(), note.layer());
        if (channel.voices.size() >= MOST) {
            channel.voices.getFirst().choke();
        }
        channel.voices.add(voice);
        if (note.role() == Role.KICK) {
            push = Math.max(push, (float) loud * channel.fade);
        }
    }

    /** End every sounding note quickly. */
    public void silence() {
        channels.values().forEach(channel -> channel.voices.forEach(Voice::choke));
    }

    /**
     * Whether anything is sounding, apart from echoes.
     *
     * @return True if a note is.
     */
    public boolean isSounding() {
        return channels.values().stream().anyMatch(channel -> !channel.voices.isEmpty());
    }

    /**
     * A role's loudness, for a meter.
     *
     * @param role The role.
     * @return About 0 to 1.
     */
    public float meter(@NonNull Role role) {
        float loudest = 0;
        for (Channel channel : channels.values()) {
            if (channel.role == role) {
                loudest = Math.max(loudest, channel.meter);
            }
        }
        return loudest;
    }

    /**
     * Add the next audio to a mix.
     *
     * @param out Interleaved stereo.
     * @param offset The first frame to add to.
     * @param frames How many frames, up to {@link #BLOCK}.
     * @param gain How loud, from 0 to 1.
     * @param bpm The tempo, for echoes.
     */
    public void render(float @NonNull [] out, int offset, int frames, float gain, double bpm) {
        Arrays.fill(mixLeft, 0);
        Arrays.fill(mixRight, 0);
        Arrays.fill(toReverb, 0);
        Arrays.fill(toEcho, 0);
        final float pushed = push;
        for (Channel channel : channels.values()) {
            render(channel, frames, pushed);
        }
        for (int i = 0; i < frames; ++i) {
            push *= DUCK_BACK;
        }
        reverb.render(toReverb, mixLeft, mixRight, frames);
        echo.render(toEcho, mixLeft, mixRight, frames, bpm);
        for (int i = 0; i < frames; ++i) {
            out[(offset + i) * 2] += mixLeft[i] * gain * HEADROOM;
            out[(offset + i) * 2 + 1] += mixRight[i] * gain * HEADROOM;
        }
    }

    private void render(Channel channel, int frames, float pushed) {
        channel.meter *= METER_FALL;
        final float fadeBefore = channel.fade;
        channel.slide(frames);
        if (channel.voices.isEmpty() && channel.ring == 0) {
            return;
        }
        Arrays.fill(left, 0);
        Arrays.fill(right, 0);
        final Iterator<Voice> voices = channel.voices.iterator();
        while (voices.hasNext()) {
            if (!voices.next().render(left, right, frames)) {
                voices.remove();
            }
        }
        if (channel.amp > 0) {
            channel.amps[0].render(left, frames, channel.amp);
            channel.amps[1].render(right, frames, channel.amp);
        }
        if (channel.ring > 0) {
            channel.ringing.render(left, right, frames, channel.ring);
        }
        if (channel.tone < OPEN && !channel.acoustic) {
            filter(channel, frames);
        }
        final float fadeStep = (channel.fade - fadeBefore) / frames;
        float fade = fadeBefore;
        float down = pushed;
        float peak = 0;
        for (int i = 0; i < frames; ++i) {
            down *= DUCK_BACK;
            fade += fadeStep;
            final float level = channel.level * fade * (1 - channel.duck * down);
            final float l = left[i] * level * channel.left;
            final float r = right[i] * level * channel.right;
            mixLeft[i] += l;
            mixRight[i] += r;
            final float both = (l + r) / 2;
            toReverb[i] += both * channel.reverb;
            toEcho[i] += both * channel.delay;
            peak = Math.max(peak, Math.abs(both));
        }
        channel.meter = Math.max(channel.meter, peak);
    }

    /** Takes the top off a layer, as far as its filter is closed. */
    private void filter(Channel channel, int frames) {
        final double hertz = CLOSED * Math.pow(2, OCTAVES * channel.tone);
        final float by = (float) (1 - Math.exp(-2 * Math.PI * hertz / SAMPLE_RATE));
        for (int side = 0; side < 2; ++side) {
            final float[] samples = side == 0 ? left : right;
            final float[] low = channel.filter[side];
            for (int i = 0; i < frames; ++i) {
                low[0] += (samples[i] - low[0]) * by;
                low[1] += (low[0] - low[1]) * by;
                samples[i] = low[1];
            }
        }
    }
}
