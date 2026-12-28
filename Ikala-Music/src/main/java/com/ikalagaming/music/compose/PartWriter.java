package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Borrowing;
import com.ikalagaming.music.genre.Family;
import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.Part;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.genre.Style;
import com.ikalagaming.music.theory.Chord;
import com.ikalagaming.music.theory.Scale;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

/** Writes the notes of a bar from its phrase. The same phrase always gives the same notes. */
final class PartWriter {
    /** Below this energy, drums don't play fills. */
    private static final double FILL_ENERGY = 3.5;

    /** From this tension, the bass stays home whatever the chord. */
    private static final double PEDAL_TENSION = 8;

    /** How often a hit marked as optional is played. */
    private static final double OPTIONAL = 0.55;

    /** How much energy it takes for two instruments to play the tune together. */
    private static final double TOGETHER = 6.5;

    private static final double ALWAYS_TOGETHER = 9.7;

    /** Notes a lick moves among, in semitones from home. */
    private static final int[] BLUES = {-2, 0, 3, 5, 6, 7, 10, 12, 15, 17};

    /** The flattened fifth's place among them, which is only passed through. */
    private static final int PASSING = 4;

    /** When notes start within a beat, in thirds of it, from sparse to busy. */
    private static final int[][] CELLS = {{}, {0}, {2}, {0, 2}, {1, 2}, {0, 1, 2}};

    /** How likely each is, before energy. */
    private static final double[] CELL_ODDS = {2, 3, 1.5, 4, 1, 1};

    /** The instrument that marks a rise in energy. */
    private static final String CRASH = "crash";

    /** The instrument that sweeps up into a change. */
    private static final String RISER = "riser";

    /** The instrument that rolls through a build. */
    private static final String ROLL = "snare_roll";

    /** Phrases a small change to a rhythm or figure lasts, so it drifts without getting lost. */
    private static final int KEPT = 4;

    /** Most seconds a player is late, as a part of a beat. */
    private static final double LOOSE = 0.02;

    /** The instrument drum fills end on. */
    private static final String TOM = "tom";

    /** How much of its time a short note sounds. */
    private static final double DETACHED = 0.85;

    /** The phrase being written. */
    private final Phrase phrase;

    /** The bar being written, by its place in the phrase. */
    private final int bar;

    /** The layer being written. */
    private Layer layer;

    /** The bar's notes so far. */
    private final List<Note> notes = new ArrayList<>();

    private PartWriter(Phrase phrase, int bar) {
        this.phrase = phrase;
        this.bar = bar;
    }

    /**
     * Write a bar.
     *
     * @param phrase The phrase.
     * @param bar The bar's place in it.
     * @return Its notes in the order they start.
     */
    static List<Note> write(Phrase phrase, int bar) {
        final PartWriter writer = new PartWriter(phrase, bar);
        if (!phrase.silent()) {
            for (Layer layer : phrase.layers()) {
                if (layer.level(bar) > 0 || layer.level(bar + 1.0) > 0) {
                    writer.layer = layer;
                    final int before = writer.notes.size();
                    writer.write(layer.role(), layer.genre().parts().get(layer.role()));
                    writer.stop(before);
                }
            }
            writer.effects();
            writer.swell();
        }
        writer.notes.sort(Comparator.comparingDouble(Note::beat).thenComparing(Note::role));
        return List.copyOf(writer.notes);
    }

    /** Everyone draws back, then grows into the phrase to come, whose first beat is the loudest. */
    private void swell() {
        final double done = bar - (phrase.bars() - SWELLS);
        final boolean arriving = phrase.orchestral() && phrase.lift() && bar == 0;
        if (!arriving && (!phrase.building() || done < 0)) {
            return;
        }
        notes.replaceAll(
                note -> {
                    final double grown = (done + note.beat() / phrase.beats()) / SWELLS;
                    final double by = arriving ? note.beat() < 0.1 ? 1.25 : 1 : 0.6 + 0.5 * grown;
                    return new Note(
                            note.role(),
                            note.layer(),
                            note.patch(),
                            note.beat(),
                            note.length(),
                            note.pitch(),
                            Math.min(1, note.velocity() * by),
                            note.bend());
                });
    }

    /** In stop-time the band only hits the start of the bar, leaving the rest to the tune. */
    private void stop(int before) {
        if (phrase.section() == Section.END) {
            notes.subList(before, notes.size())
                    .removeIf(note -> note.beat() > 0.1 || note.length() <= 0);
            notes.subList(before, notes.size())
                    .replaceAll(
                            note ->
                                    new Note(
                                            note.role(),
                                            note.layer(),
                                            ringing(note),
                                            note.beat(),
                                            phrase.beats() * 0.9,
                                            note.pitch(),
                                            note.velocity()));
            return;
        }
        if (phrase.section() == Section.STOP && !solo(layer)) {
            notes.subList(before, notes.size()).removeIf(note -> note.beat() > 0.1);
            notes.subList(before, notes.size())
                    .replaceAll(
                            note ->
                                    new Note(
                                            note.role(),
                                            note.layer(),
                                            note.patch(),
                                            note.beat(),
                                            Math.min(note.length(), 0.5),
                                            note.pitch(),
                                            Math.min(1, note.velocity() * 1.15)));
        }
    }

    /** What plays a last note: never a muted string. */
    private String ringing(Note note) {
        final Part part = layer.genre().parts().get(note.role());
        return note.role().isDrum() ? note.patch() : part.patch();
    }

    private static boolean solo(Layer layer) {
        final Part part = layer.genre().parts().get(layer.role());
        return layer.role() == Role.LEAD || part.style() == Style.ANSWER;
    }

    private void write(Role role, Part part) {
        switch (role) {
            case PAD -> pad(part);
            case KEYS, ARP -> chords(part);
            case BASS -> bass(part);
            case LEAD -> {
                if (part.style() == Style.LICK && phrase.formBars() > 0) {
                    licks(part, false);
                } else {
                    tune(part);
                }
            }
            case KICK, SNARE, HATS, PERC -> drum(part);
            case FX -> throw new IllegalArgumentException("Effects have no part");
        }
    }

    private Random random(Object... names) {
        final Object[] all = new Object[names.length + 1];
        all[0] = phrase.number();
        System.arraycopy(names, 0, all, 1, names.length);
        return Rand.of(phrase.seed(), all);
    }

    /** A random stream for something that belongs to the theme rather than the phrase. */
    private Random themed(Object... names) {
        final Object[] all = new Object[names.length + 2];
        all[0] = phrase.theme().name;
        all[1] = layer.key();
        System.arraycopy(names, 0, all, 2, names.length);
        return Rand.of(phrase.seed(), all);
    }

    /** Loudness for a place in the bar: louder with energy, on stronger beats and mid-phrase. */
    private double velocity(double beat) {
        final double accent;
        if (beat == 0) {
            accent = 1;
        } else if (beat == Math.rint(beat)) {
            accent = 0.9;
        } else {
            accent = 0.78;
        }
        final double depth = 0.08 + 0.22 * layer.genre().expression();
        final double swell =
                1
                        - depth
                        + depth
                                * Math.sin(
                                        Math.PI * (bar + beat / phrase.beats()) / phrase.planned());
        return Math.min(1, (0.55 + 0.045 * phrase.energy(bar)) * accent * swell);
    }

    /** Moves offbeats later for swing, and loosens parts that people would play. */
    private double swung(double beat) {
        final Genre genre = layer.genre();
        double played = beat;
        if (genre.swing() > 1) {
            final double late = genre.swing() / (genre.swing() + 1);
            if (genre.stepsPerBeat() == 3) {
                // Its grids are triplets already; only even eighths need moving
                played = beat - Math.floor(beat) == 0.5 ? Math.floor(beat) + late : beat;
            } else {
                final double pair = 2.0 / genre.stepsPerBeat();
                final double into = beat % pair;
                played = Math.abs(into - pair / 2) < 1e-6 ? beat - into + pair * late : beat;
            }
        }
        if (beat > 0 && genre.family() != Family.LOOP) {
            played += random(layer.key(), bar, beat).nextDouble() * LOOSE;
        }
        return played;
    }

    private void add(Part part, double beat, double length, double pitch, double loud) {
        add(part.patch(), beat, length, pitch, loud);
    }

    private void add(String patch, double beat, double length, double pitch, double loud) {
        add(patch, beat, length, pitch, loud, 0);
    }

    private void add(
            String patch, double beat, double length, double pitch, double loud, double bend) {
        if (beat < phrase.beats()) {
            final double at = Math.min(swung(beat), phrase.beats() - 1e-3);
            notes.add(
                    new Note(
                            layer.role(),
                            layer.genre().id(),
                            patch,
                            at,
                            length,
                            pitch,
                            Math.min(1, loud),
                            bend));
        }
    }

    // Rhythms

    /**
     * A step a rhythm plays.
     *
     * @param step Its number in the written rhythm.
     * @param beat When it falls.
     * @param mark How it is played.
     */
    private record Hit(int step, double beat, char mark) {}

    /** The rhythm that suits the energy for a bar as written, with its latest small changes. */
    private char[] grid(Part part, int written) {
        final double energy = phrase.energyTo();
        final String grid =
                part.patterns().stream()
                        .min(
                                Comparator.comparingDouble(
                                        pattern -> Math.abs(pattern.energy() - energy)))
                        .map(Part.Pattern::grid)
                        .orElse("x" + ".".repeat(layer.genre().stepsPerBar() - 1));
        final int steps = layer.genre().stepsPerBar();
        final int from = written % (grid.length() / steps) * steps;
        final char[] marks = grid.substring(from, from + steps).toCharArray();
        if (phrase.orchestral() && part.role().isDrum()) {
            // Each stroke means something, so none come and go by chance
            return marks;
        }
        final int most = part.style() == Style.STABS ? played(marks) + 1 : marks.length;
        for (int back = KEPT - 1; back >= 0; --back) {
            edit(part.role(), marks, phrase.number() - back, 0);
            thin(marks, most, phrase.number() - back);
        }
        if (written % 4 == 3) {
            // The bar that closes each group of four turns the corner
            edit(part.role(), marks, phrase.number(), 1);
            edit(part.role(), marks, phrase.number(), 2);
            thin(marks, most, phrase.number());
        }
        return marks;
    }

    private static int played(char[] marks) {
        int played = 0;
        for (char mark : marks) {
            played += mark == '.' ? 0 : 1;
        }
        return played;
    }

    /** Takes hits away until there are few enough, since small changes can pile up. */
    private void thin(char[] marks, int most, long generation) {
        final Random random = Rand.of(phrase.seed(), layer.key(), "thin", generation);
        while (played(marks) > most) {
            final int step = 1 + random.nextInt(marks.length - 1);
            if (marks[step] == 'x') {
                marks[step] = '.';
            }
        }
    }

    /** Adds or takes away one step. The first step and the drums that hold the beat stay. */
    private void edit(Role role, char[] marks, long generation, int which) {
        final boolean steady = role == Role.KICK || role == Role.SNARE;
        if (steady && which == 0) {
            return;
        }
        final Random random = Rand.of(phrase.seed(), layer.key(), "edit", generation, which);
        int step = 1 + random.nextInt(marks.length - 1);
        if (!role.isDrum() && layer.genre().family() == Family.SONG && marks.length % 8 == 0) {
            // A strummed chord a sixteenth after another only sounds like a stumble
            step = Math.max(2, step - step % (marks.length / 8));
        }
        if (marks[step] == '.') {
            marks[step] = role.isDrum() ? 'o' : 'x';
        } else if (!steady && marks[step] != 'X' && marks[step] != 'a') {
            marks[step] = '.';
        }
    }

    /** The steps a rhythm plays in this bar, with optional ones rolled. */
    private List<Hit> hits(Part part) {
        final Random random = random(layer.key(), "ghosts", bar);
        final double length = layer.stretch() / layer.genre().stepsPerBeat();
        final int steps = layer.genre().stepsPerBar();
        final List<Hit> hits = new ArrayList<>();
        // Steps from the layer's first bar, which stretching spreads out or packs in
        final int first = (int) Math.round(bar * steps / layer.stretch());
        final int last = (int) Math.round((bar + 1) * steps / layer.stretch());
        char[] marks = {};
        for (int at = first; at < last; ++at) {
            if (at == first || at % steps == 0) {
                marks = grid(part, at / steps);
            }
            final char mark = marks[at % steps];
            final boolean played = mark != 'o' || random.nextDouble() < OPTIONAL;
            if (mark != '.' && played) {
                hits.add(new Hit(at, (at - first) * length, mark));
            }
        }
        return hits;
    }

    private double stepLength() {
        return layer.stretch() / layer.genre().stepsPerBeat();
    }

    private double loudness(Hit hit) {
        return switch (hit.mark) {
            case 'X' -> Math.min(1, velocity(hit.beat) * 1.2);
            case 'o' -> velocity(hit.beat) * 0.5;
            default -> velocity(hit.beat);
        };
    }

    // Chords

    /** The chord spread over an instrument's range, following on from earlier in the phrase. */
    private double[] voicing(Part part) {
        double[] voicing = null;
        for (int i = 0; i <= bar; ++i) {
            if (phrase.changes(i)) {
                voicing =
                        Harmony.voice(
                                voicing,
                                phrase.chord(i),
                                phrase.scale(i),
                                phrase.home(),
                                part.low(),
                                part.high());
            }
        }
        return voicing;
    }

    private void pad(Part part) {
        if (part.style() == Style.CYCLE) {
            cycle(part);
            return;
        }
        final boolean entering = layer.start() == bar && layer.levelFrom() < layer.levelTo();
        if (!phrase.changes(bar) && !entering) {
            return;
        }
        final double length = (double) phrase.holds(bar) * phrase.beats();
        for (double pitch : voicing(part)) {
            add(part, 0, length, pitch, velocity(0));
        }
    }

    /** Gongs marking a cycle: the lowest starts it, a higher one halves it. */
    private void cycle(Part part) {
        final int half = Math.max(1, phrase.planned() / 2);
        if (bar % half == 0) {
            final double low = home(part);
            final boolean start = bar == 0;
            add(
                    part,
                    0,
                    (double) half * phrase.beats(),
                    start ? low : low + Scale.OCTAVE,
                    start ? 0.95 : 0.6);
        }
    }

    /** The lowest pitch of a degree in a part's range. */
    private double lowest(Part part, int degree) {
        return lowest(part, degree, bar);
    }

    /** The home note in an instrument's lowest octave, even while a chord borrows its place. */
    private double home(Part part) {
        return raise(part, phrase.home());
    }

    private double lowest(Part part, int degree, int at) {
        return raise(part, phrase.scale(at).pitch(phrase.home(), degree));
    }

    private static double raise(Part part, double found) {
        double pitch = found;
        while (pitch - Scale.OCTAVE >= part.low()) {
            pitch -= Scale.OCTAVE;
        }
        while (pitch < part.low()) {
            pitch += Scale.OCTAVE;
        }
        return pitch;
    }

    private void chords(Part part) {
        switch (part.style()) {
            case STABS -> stabs(part);
            case BACKING -> backing(part);
            case DROPS -> drops(part, voicing(part));
            case INTERLOCK -> interlock(part);
            case RIFF -> riff(part, RIFF);
            case UPDOWN -> updown(part, ladder(part), false);
            case REPEATED -> updown(part, ladder(part), true);
            case SHUFFLE -> shuffle(part);
            case ACCOMPANY -> accompany(part);
            case VOICE -> voice(part);
            case RUNS -> runs(part);
            case ANSWER -> {
                if (phrase.formBars() > 0) {
                    licks(part, true);
                }
            }
            default -> picked(part, ladder(part));
        }
    }

    /**
     * A second guitar that stays out of the first one's way: chords left to ring over its rhythm,
     * and three big strums a bar in a chorus.
     */
    private void backing(Part part) {
        final int root = phrase.chord(bar).root();
        final double low = lowest(part, root);
        final double fifth = fifthAbove(low, root);
        final double[] strums = phrase.section() == Section.LIFT ? STRUMS : new double[] {0};
        for (int i = 0; i < strums.length && strums[i] < phrase.beats(); ++i) {
            final double end = i + 1 < strums.length ? strums[i + 1] : phrase.beats();
            final double length = (end - strums[i]) * RINGING;
            add(part, strums[i], length, low, velocity(strums[i]));
            add(part, strums[i], length, fifth, velocity(strums[i]));
        }
    }

    /** Beats a second guitar strums on in a chorus. */
    private static final double[] STRUMS = {0, 1.5, 3};

    /** Notes no further apart than this rub against each other, in semitones. */
    private static final double RUBS = 1.5;

    /** Bars an orchestra swells over before it arrives. */
    private static final int SWELLS = 2;

    /** Beats a kettledrum roll lasts, and strokes in each. */
    private static final double ROLL_BEATS = 2;

    private static final double ROLLS = 7;

    /** How much of the time to the next strum a ringing chord takes. */
    private static final double RINGING = 0.97;

    private void stabs(Part part) {
        // Through an amplifier only the root, fifth and octave stay clear
        final double root = lowest(part, phrase.chord(bar).root());
        final double[] pitches =
                part.amp() > 0
                        ? new double[] {
                            root, fifthAbove(root, phrase.chord(bar).root()), root + Scale.OCTAVE
                        }
                        : clear(voicing(part));
        final List<Hit> hits = hits(part);
        for (int i = 0; i < hits.size(); ++i) {
            final Hit hit = hits.get(i);
            final double end = i + 1 < hits.size() ? hits.get(i + 1).beat : phrase.beats();
            final boolean alternate = hit.mark == 'a' && !part.alt().isEmpty();
            final String patch = alternate ? part.alt() : part.patch();
            for (double pitch : pitches) {
                if (alternate && pitch > pitches[0] + Scale.OCTAVE - 1) {
                    continue;
                }
                add(
                        patch,
                        hit.beat,
                        Math.min(4, (end - hit.beat) * DETACHED),
                        pitch,
                        loudness(hit));
            }
        }
    }

    /**
     * Leaves out a loop's chord notes that are right under another, usually a seventh under the
     * root. Held they are color, but hit again and again they are only harsh.
     */
    private double[] clear(double[] voicing) {
        if (layer.genre().family() != Family.LOOP) {
            return voicing;
        }
        return IntStream.range(0, voicing.length)
                .filter(i -> i + 1 == voicing.length || voicing[i + 1] - voicing[i] > RUBS)
                .mapToDouble(i -> voicing[i])
                .toArray();
    }

    private double fifthAbove(double pitch, int root) {
        final Scale scale = phrase.scale(bar);
        final int up = scale.size() < Scale.SEVEN ? 3 : 4;
        return pitch + scale.pitch(0, root + up) - scale.pitch(0, root);
    }

    /**
     * Every chord note in a part's range, with the note above the root added up high except in
     * classical music, where it would sound out of place.
     */
    private List<Double> ladder(Part part) {
        final Scale scale = phrase.scale(bar);
        final Chord chord = phrase.chord(bar);
        final List<Double> ladder = new ArrayList<>();
        final double middle = (part.low() + part.high()) / 2.0;
        for (int degree = -4 * scale.size(); degree < 6 * scale.size(); ++degree) {
            final double pitch = scale.pitch(phrase.home(), degree);
            final boolean color =
                    layer.genre().borrowing() != Borrowing.CLASSICAL
                            && pitch > middle
                            && Math.floorMod(degree - chord.root(), scale.size()) == 1;
            if (pitch >= part.low()
                    && pitch <= part.high()
                    && (chord.holds(scale, degree) || color)) {
                ladder.add(pitch);
            }
        }
        if (ladder.isEmpty()) {
            ladder.add(lowest(part, chord.root()));
        }
        return ladder;
    }

    /**
     * Fingerpicking: the thumb takes low notes on strong beats and the fingers wander above. The
     * wandering belongs to the theme, changes a step each phrase, and differs from bar to bar.
     */
    private void picked(Part part, List<Double> ladder) {
        final int root = ladder.indexOf(lowest(part, phrase.chord(bar).root()));
        final int thumb = Math.max(0, root);
        final int fingers = Math.min(ladder.size() - 1, Math.max(thumb + 2, ladder.size() / 3));
        final int span = Math.max(1, ladder.size() - fingers);
        final List<Hit> hits = hits(part);
        final int shape = bar % 4 == 3 ? 2 : bar % 2;
        int at = span / 2;
        for (int i = 0; i < hits.size(); ++i) {
            final Hit hit = hits.get(i);
            final Random usual = themed("path", shape, i);
            // One step of the path is new each phrase, and the closing bar is always fresh
            final boolean fresh =
                    shape == 2 || random(layer.key(), "fresh", shape).nextInt(hits.size()) == i;
            final Random random = fresh ? random(layer.key(), "path", shape, i) : usual;
            final int move = random.nextInt(2) + 1;
            at += random.nextBoolean() ? move : -move;
            at = at < 0 ? -at : at;
            at = at >= span ? Math.max(0, 2 * (span - 1) - at) : at;
            final boolean strong = hit.beat % 2 == 0;
            if (strong) {
                final int low = hit.beat == 0 ? thumb : Math.min(fingers, thumb + 1);
                add(part, hit.beat, 2, ladder.get(low), velocity(hit.beat) * 0.85);
            }
            if (!strong || random.nextDouble() < 0.35) {
                add(part, hit.beat, 1.5, ladder.get(fingers + at), loudness(hit) * 0.85);
            }
        }
    }

    /**
     * Runs along the chord, in a direction that changes from phrase to phrase. A string section
     * bows each note over and over for a beat before the next, where a keyboard changes every time.
     */
    private void updown(Part part, List<Double> ladder, boolean repeated) {
        final List<Hit> hits = hits(part);
        final int size = ladder.size();
        final int around = Math.max(1, size * 2 - 2);
        final int way = (int) (phrase.number() % 4);
        final int skip = way == 3 ? 2 : 1;
        for (int i = 0; i < hits.size(); ++i) {
            final int turn =
                    repeated
                            ? (int) hits.get(i).beat + bar % 4 * phrase.beats()
                            : i + bar % 4 * hits.size();
            int at = turn * skip % around;
            at = at < size ? at : around - at;
            if (way == 1) {
                at = turn % size;
            } else if (way == 2) {
                at = size - 1 - turn % size;
            }
            add(part, hits.get(i).beat, stepLength(), ladder.get(at), loudness(hits.get(i)));
        }
    }

    /** A few high notes at random, for places with no beat. */
    private void drops(Part part, double[] voicing) {
        final Random random = random(layer.key(), bar);
        final double odds = 0.12 + 0.04 * phrase.energy(bar);
        for (double beat = 0; beat < phrase.beats(); beat += 0.5) {
            if (random.nextDouble() < odds) {
                double pitch = voicing[random.nextInt(voicing.length)];
                if (pitch + Scale.OCTAVE <= part.high() && random.nextBoolean()) {
                    pitch += Scale.OCTAVE;
                }
                add(part, beat, 2, pitch, 0.4 + 0.4 * random.nextDouble());
            }
        }
    }

    /** Quick notes around the tune's main notes; two parts together fill every step. */
    private void interlock(Part part) {
        final double base = home(part);
        final List<Integer> contour = phrase.theme().motif.contour();
        final int core = Math.floorMod(contour.get(bar % contour.size()), 3);
        final int[] turn =
                part.role() == Role.KEYS ? new int[] {0, 1, 0, 2} : new int[] {3, 2, 3, 4};
        // The figure turns to start somewhere else every other bar, and a note strays each phrase
        final int from = bar / 2 + (int) phrase.number();
        final int stray = random("stray").nextInt(turn.length);
        final List<Hit> hits = hits(part);
        for (int i = 0; i < hits.size(); ++i) {
            final int place = (i + from) % turn.length;
            final int strayed = place == stray && bar % 2 == 1 ? 1 : 0;
            final double pitch = phrase.scale(bar).pitch(base, core + turn[place] + strayed);
            add(part, hits.get(i).beat, stepLength(), pitch, loudness(hits.get(i)));
        }
    }

    /** Degrees a riff picks from, home most often. */
    private static final int[] RIFF = {0, 0, 0, 0, 2, 3, 4, 6, 7};

    /** Degrees a moving bass picks from. */
    private static final int[] LOW_RIFF = {0, 0, 0, 0, 0, 0, 4, 6, 7};

    /** A figure two bars long that belongs to the theme, with a few notes changing each phrase. */
    private void riff(Part part, int[] choices) {
        final int length = layer.genre().stepsPerBar() * 2;
        final int[] figure = new int[length];
        final Random made = themed("riff");
        for (int i = 0; i < length; ++i) {
            figure[i] = choices[made.nextInt(choices.length)];
        }
        for (int back = KEPT * 2 - 1; back >= 0; --back) {
            final Random random =
                    Rand.of(
                            phrase.seed(),
                            layer.key(),
                            "riff edit",
                            phrase.number() - back / 2,
                            back % 2);
            figure[random.nextInt(length)] = choices[random.nextInt(choices.length)];
        }
        final Scale scale = phrase.scale(bar);
        final int root = Math.floorMod(phrase.chord(bar).root(), scale.size());
        final double base = home(part);
        final List<Hit> hits = hits(part);
        for (int i = 0; i < hits.size(); ++i) {
            final Hit hit = hits.get(i);
            final int degree = hit.step % length == 0 ? 0 : figure[hit.step % length];
            double pitch = scale.pitch(base, root + Math.min(degree, scale.size()));
            while (pitch > part.high() && pitch - Scale.OCTAVE >= part.low()) {
                pitch -= Scale.OCTAVE;
            }
            final double end = i + 1 < hits.size() ? hits.get(i + 1).beat : phrase.beats();
            final double length2 = Math.min(end - hit.beat, stepLength() * 2) * DETACHED;
            final boolean alternate = hit.mark == 'a' && !part.alt().isEmpty();
            // Accents come and go, which is much of what makes a riff speak
            final double accent = themed("accent", hit.step % length).nextDouble() * 0.45 + 0.65;
            add(
                    alternate ? part.alt() : part.patch(),
                    hit.beat,
                    length2,
                    pitch,
                    loudness(hit) * accent);
        }
    }

    /**
     * Beats a shuffled chord rings: right up to the next, or it is too short to know as a guitar.
     */
    private static final double RINGS = 0.66;

    /**
     * The rocking guitar figure of a blues: root and fifth, then root and sixth, long and short.
     */
    private void shuffle(Part part) {
        final Chord chord = phrase.chord(bar);
        final double root = lowest(part, chord.root());
        final double high = chord.dominant() ? 9 : 10;
        final Random random = random(layer.key(), bar);
        final boolean full = phrase.energy(bar) >= 3;
        for (int beat = 0; beat < phrase.beats(); ++beat) {
            double upper = beat % 2 == 0 ? 7 : high;
            if (chord.dominant() && beat == 3 && bar % 2 == 1 && random.nextDouble() < 0.5) {
                upper = 10;
            }
            final double loud = velocity(beat) * (beat % 2 == 0 ? 0.9 : 1);
            add(part, beat, RINGS, root, loud);
            add(part, beat, RINGS, root + upper, loud * 0.95);
            if (full && random.nextDouble() > 0.12) {
                final String patch = part.alt().isEmpty() ? part.patch() : part.alt();
                add(patch, beat + 2.0 / 3, 0.32, root, loud * 0.75);
                add(patch, beat + 2.0 / 3, 0.32, root + upper, loud * 0.7);
            }
        }
    }

    /** Chord notes over several octaves from a low root: the fifth, the tenth and so on. */
    private double[] spread(Part part) {
        final int root = phrase.chord(bar).root();
        final double low = lowest(part, root);
        final Scale scale = phrase.scale(bar);
        final int[] steps = {0, 4, 7, 9, 11};
        final double[] spread = new double[steps.length];
        for (int i = 0; i < steps.length; ++i) {
            double pitch = low + scale.pitch(0, root + steps[i]) - scale.pitch(0, root);
            while (pitch > part.high()) {
                pitch -= Scale.OCTAVE;
            }
            spread[i] = pitch;
        }
        return spread;
    }

    /** A pianist's left hand, which keeps to one way of playing for a couple of phrases. */
    private void accompany(Part part) {
        final double energy = phrase.energy(0);
        final List<String> ways;
        if (energy < 2) {
            ways = List.of("chorale", "waves");
        } else if (energy < 5.5) {
            ways = List.of("waves", "alberti", "waves", "pulse");
        } else {
            ways = List.of("rush", "pulse", "rush");
        }
        final int turn = Rand.of(phrase.seed(), layer.key(), "ways").nextInt(ways.size());
        final String way = ways.get((int) ((phrase.number() / 2 + turn) % ways.size()));
        final double[] wide = spread(part);
        final double beats = phrase.beats();
        final boolean over = bar == phrase.bars() - 1;
        if (over && energy < 7 || "chorale".equals(way)) {
            // Let the end of a phrase breathe
            final double[] close = voicing(part);
            add(part, 0, beats, wide[0], velocity(0) * 0.8);
            for (double pitch : close) {
                if (pitch > wide[0]) {
                    add(part, over ? 0 : 1, beats - 1, pitch, velocity(1) * 0.6);
                }
            }
            return;
        }
        switch (way) {
            case "alberti" -> {
                final double[] close = voicing(part);
                final int[] turns = {0, 2, 1, 2};
                for (int i = 0; i < beats * 2; ++i) {
                    final double beat = i / 2.0;
                    final double loud = velocity(beat) * (i % 4 == 0 ? 0.75 : 0.55);
                    add(part, beat, 0.6, close[Math.min(turns[i % 4], close.length - 1)], loud);
                }
            }
            case "pulse" -> {
                final double[] close = voicing(part);
                add(part, 0, beats, wide[0], velocity(0) * 0.9);
                for (double beat = 0.5; beat < beats; beat += 0.5) {
                    for (double pitch : close) {
                        add(part, beat, 0.4, pitch, velocity(beat) * 0.5);
                    }
                }
            }
            default -> {
                // Notes ring on, as with the pedal down
                final int[] turns = {0, 1, 2, 3, 4, 3, 2, 1};
                final double step = "rush".equals(way) ? 0.25 : 0.5;
                for (int i = 0; i < beats / step; ++i) {
                    final double beat = i * step;
                    final double loud = velocity(beat) * (i % 8 == 0 ? 0.85 : 0.6);
                    final double rings = i % 8 == 0 ? beats - beat : 1.5;
                    add(part, beat, rings, wide[turns[i % turns.length]], loud);
                }
            }
        }
    }

    /** Quick scales that lead from one bar into the next. */
    private void runs(Part part) {
        final Random random = random(layer.key(), bar);
        if (random.nextDouble() > 0.15 + 0.07 * phrase.energy(bar)) {
            return;
        }
        final boolean up = random.nextBoolean();
        final Scale scale = phrase.scale(bar);
        final double base = home(part);
        final int count = random.nextInt(3) == 0 ? 16 : 8;
        final int goal =
                phrase.chord(bar + 1)
                        .nearest(phrase.scale(bar + 1), scale.size() + random.nextInt(5), up);
        for (int i = 0; i < count; ++i) {
            final int degree = up ? goal - count + i : goal + count - i;
            double pitch = scale.pitch(base, degree);
            while (pitch > part.high()) {
                pitch -= Scale.OCTAVE;
            }
            while (pitch < part.low()) {
                pitch += Scale.OCTAVE;
            }
            final double done = i / (double) count;
            add(
                    part,
                    phrase.beats() - (count - i) / 4.0,
                    0.3,
                    pitch,
                    velocity(0.5) * (0.6 + 0.4 * done));
        }
    }

    // Inner voices

    /**
     * One player of a group, with a line of their own. For a phrase at a time they hold, pulse, or
     * answer the tune with its own motif half a bar later; if nobody has the tune, the upper one
     * does.
     */
    private void voice(Part part) {
        final boolean upper = part.role() == Role.KEYS;
        final boolean noTune =
                phrase.layers().stream()
                        .noneMatch(other -> other.role() == Role.LEAD && other.levelTo() > 0);
        if (noTune && upper) {
            tune(part);
            return;
        }
        final double energy = phrase.energy(0);
        final double chance = random("texture").nextDouble();
        if (upper && energy >= 2 && chance < 0.45 && bar > 0 && bar < phrase.bars() - 1) {
            imitate(part);
        } else if (energy >= 6 || energy >= 3.5 && chance > 0.7) {
            pulse(part, energy >= 7.5 ? 0.25 : 0.5);
        } else {
            hold(part);
        }
    }

    /** A voice's note in a bar's chord: the second violin has the higher one. */
    private double inner(Part part, int at) {
        double last = (part.low() + part.high()) / 2.0;
        for (int i = 0; i <= at; ++i) {
            final Chord chord = phrase.chord(i);
            // The third says most, so one voice always has it
            final int[] wanted = part.role() == Role.KEYS ? new int[] {2, 0} : new int[] {4, 6};
            final int choice = chord.size() > 3 && wanted[1] == 6 ? 6 : wanted[0];
            double best = lowest(part, chord.root() + choice, i);
            while (best + Scale.OCTAVE <= part.high()
                    && Math.abs(best + Scale.OCTAVE - last) < Math.abs(best - last)) {
                best += Scale.OCTAVE;
            }
            last = best;
        }
        return last;
    }

    private void hold(Part part) {
        final double now = inner(part, bar);
        final double beats = phrase.beats();
        final double before = bar == 0 ? now : inner(part, bar - 1);
        final double fall = before - now;
        if (fall > 0.5 && fall < 2.5 && beats >= 4) {
            // Hangs on to the last note over the new chord, then gives way
            add(part, 0, 1, before, velocity(0) * 0.8);
            add(part, 1, beats - 1, now, velocity(1) * 0.7);
        } else {
            add(part, 0, beats * 0.97, now, velocity(0) * 0.75);
        }
    }

    /** How much of the time to the next stroke a bow is on the string. */
    private static final double STROKE = 0.9;

    private void pulse(Part part, double step) {
        final double now = inner(part, bar);
        final String patch = part.alt().isEmpty() ? part.patch() : part.alt();
        for (int i = 0; i < phrase.beats() / step; ++i) {
            final double beat = i * step;
            add(patch, beat, step * STROKE, now, velocity(beat) * (i % 4 == 0 ? 0.95 : 0.78));
        }
    }

    /** The tune's motif, moved to fit under it and starting halfway through the bar. */
    private void imitate(Part part) {
        final double half = phrase.beats() / 2.0;
        add(part, 0, half * 0.95, inner(part, bar), velocity(0) * 0.65);
        final int units = Math.max(1, phrase.planned() / phrase.leadSpan());
        final char heard = layout(units).charAt(bar / phrase.leadSpan() % units);
        final Motif motif = motif("MRVN".indexOf(heard) < 0 ? 'M' : heard, bar);
        final double base = home(part);
        final Scale scale = phrase.scale(bar);
        int high = 0;
        while (scale.pitch(base, high + 1) <= part.high()) {
            ++high;
        }
        final Chord chord = phrase.chord(bar);
        final Motif.Fitted fitted =
                motif.fit(new Motif.Place(scale, chord, chord, high / 2, 0, high, 0));
        for (int i = 0; i < motif.starts().size(); ++i) {
            final double beat = half + (double) motif.starts().get(i) / Motif.PER_BEAT;
            if (beat >= phrase.beats()) {
                break;
            }
            final double length =
                    Math.min(
                            phrase.beats() - beat,
                            (double) motif.lengths().get(i) / Motif.PER_BEAT);
            add(
                    part,
                    beat,
                    length * 0.95,
                    scale.pitch(base, fitted.degrees()[i]),
                    velocity(beat) * 0.85);
        }
    }

    // Bass

    private void bass(Part part) {
        final int root = phrase.tension() >= PEDAL_TENSION ? 0 : phrase.chord(bar).root();
        final double low = lowest(part, root);
        final double beats = phrase.beats();
        switch (part.style()) {
            case ROOT -> {
                add(part, 0, beats / (beats >= 4 ? 2 : 1) * DETACHED, low, velocity(0));
                if (beats >= 4) {
                    final double answer = bar % 2 == 0 ? fifth(part, root) : low;
                    add(part, 2, DETACHED, answer, velocity(2) * 0.8);
                    add(part, 3, DETACHED, approach(part), velocity(3) * 0.75);
                }
            }
            case OFFBEAT -> {
                for (double beat = 0.5; beat < beats; ++beat) {
                    add(part, beat, 0.45, low, velocity(0));
                }
            }
            case EIGHTHS -> {
                final Random random = random(layer.key(), "moves", bar);
                for (double beat = 0; beat < beats; beat += 0.5) {
                    final boolean leads = beat == beats - 0.5 && bar % 2 == 1;
                    double pitch = leads ? approach(part) : low;
                    if (!leads && beat % 1 != 0 && random.nextDouble() < 0.22) {
                        pitch = fifth(part, root);
                    }
                    add(part, beat, 0.42, pitch, velocity(beat));
                }
            }
            case RUMBLE -> {
                // Fills the holes between kicks, never on them
                final double[] shape = {0.6, 0.85, 0.7};
                for (int beat = 0; beat < beats; ++beat) {
                    for (int i = 0; i < shape.length; ++i) {
                        add(part, beat + (i + 1) / 4.0, 0.22, low, velocity(0) * shape[i]);
                    }
                }
            }
            case RIFF -> riff(part, LOW_RIFF);
            case KICK -> withKick(part, low);
            case WALK -> walk(part, root);
            case BOOGIE -> boogie(part, root);
            case LINE -> bassLine(part);
            case LONG -> {
                if (phrase.changes(bar)) {
                    add(part, 0, phrase.holds(bar) * beats * DETACHED, low, velocity(0));
                }
            }
            default -> {
                if (phrase.changes(bar)) {
                    add(part, 0, phrase.holds(bar) * beats, low, velocity(0));
                }
            }
        }
    }

    /** The scale note just under or over the next chord's root, whichever is nearer now. */
    private double approach(Part part) {
        final int next = phrase.chord(bar + 1).root();
        final double goal = lowest(part, next, bar + 1);
        final Scale scale = phrase.scale(bar + 1);
        final double now = lowest(part, phrase.chord(bar).root());
        final int side = goal > now ? -1 : 1;
        return goal + scale.pitch(0, next + side) - scale.pitch(0, next);
    }

    private double fifth(Part part, int root) {
        return lowest(part, phrase.scale(bar).size() < Scale.SEVEN ? root + 3 : root + 4);
    }

    /** Up the chord and back over two bars, with skips between beats as it gets louder. */
    private void boogie(Part part, int root) {
        final int[] steps = {0, 2, 4, 5, 6, 5, 4, 2};
        // The up and the down each get a bar when the chord stays, else only the up
        final boolean down =
                bar % 2 == 1 && phrase.chord(bar - 1).root() == phrase.chord(bar).root();
        final Random random = random(layer.key(), bar);
        final double low = lowest(part, root);
        final Scale scale = phrase.scale(bar);
        for (int beat = 0; beat < phrase.beats(); ++beat) {
            final int step = steps[(beat + (down ? 4 : 0)) % steps.length];
            double pitch = low + scale.pitch(0, root + step) - scale.pitch(0, root);
            if (beat == phrase.beats() - 1 && !phrase.chord(bar + 1).equals(phrase.chord(bar))) {
                pitch = approach(part);
            }
            add(part, beat, 0.62, pitch, velocity(beat));
            if (random.nextDouble() < 0.05 * phrase.energy(bar)) {
                add(part, beat + 2.0 / 3, 0.25, pitch, velocity(beat) * 0.7);
            }
        }
    }

    /**
     * A bass that is a tune of its own: it picks the root or the third of each chord, whichever is
     * nearer, so that it moves by step, and always takes the root where a phrase rests.
     */
    private void bassLine(Part part) {
        double now = Double.NaN;
        double next = Double.NaN;
        for (int at = 0; at <= bar + 1; ++at) {
            final int root = phrase.chord(at).root();
            final double plain = lowest(part, root, at);
            final double third = lowest(part, root + 2, at);
            final double last = at == bar + 1 ? now : next;
            final boolean rests =
                    at == 0 || at >= phrase.bars() - 2 || at == phrase.planned() / 2 - 1;
            final boolean nearer = Math.abs(third - last) < Math.abs(plain - last);
            next = !rests && nearer ? third : plain;
            now = at == bar ? next : now;
        }
        final double beats = phrase.beats();
        final double energy = phrase.energy(bar);
        if (energy >= 6.5 && bar % 2 == 1 || energy >= 8) {
            for (double beat = 0; beat < beats; beat += 0.5) {
                add(part, beat, 0.4, now, velocity(beat));
            }
        } else if (energy >= 3 && beats >= 4 && Math.abs(next - now) > 2.5) {
            final Scale scale = phrase.scale(bar);
            final double side = next > now ? -1 : 1;
            final double close = nearestStep(scale, next + side * 1.5);
            double middle = nearestStep(scale, (now + next) / 2);
            if (phrase.chord(bar).dominant() && Math.abs(close - middle) == 3) {
                // Smooths the wide step beside a borrowed note
                middle -= side;
            }
            add(part, 0, middle == close ? 3 : 2, now, velocity(0));
            if (middle != close) {
                add(part, 2, 0.95, middle, velocity(2) * 0.85);
            }
            add(part, 3, 0.95, close, velocity(3) * 0.8);
        } else {
            add(part, 0, beats * 0.97, now, velocity(0));
        }
    }

    /** The note of a scale nearest a pitch. */
    private double nearestStep(Scale scale, double pitch) {
        double best = pitch;
        double gap = Double.MAX_VALUE;
        final int octave = (int) Math.floor((pitch - phrase.home()) / Scale.OCTAVE);
        for (int degree = -1; degree <= scale.size(); ++degree) {
            final double tried = scale.pitch(phrase.home(), degree + octave * scale.size());
            if (Math.abs(tried - pitch) < gap) {
                gap = Math.abs(tried - pitch);
                best = tried;
            }
        }
        return best;
    }

    /** Plays when the kick does, holding until it plays again. */
    private void withKick(Part part, double low) {
        final List<Double> starts = new ArrayList<>(List.of(0.0));
        final Layer bass = layer;
        phrase.layers().stream()
                .filter(other -> other.role() == Role.KICK && other.levelTo() > 0)
                .findFirst()
                .ifPresent(
                        kick -> {
                            layer = kick;
                            hits(kick.genre().parts().get(Role.KICK)).stream()
                                    .map(Hit::beat)
                                    .filter(beat -> beat > 0)
                                    .forEach(starts::add);
                            layer = bass;
                        });
        for (int i = 0; i < starts.size(); ++i) {
            final double end = i + 1 < starts.size() ? starts.get(i + 1) : phrase.beats();
            final double length = (end - starts.get(i)) * DETACHED;
            add(part, starts.get(i), length, low, velocity(starts.get(i)));
        }
    }

    /** A note a beat: the root, chord notes, then a step into the next root. */
    private void walk(Part part, int root) {
        final Random random = random(layer.key(), bar);
        final Scale scale = phrase.scale(bar);
        final double from = lowest(part, root);
        final double next = lowest(part, phrase.chord(bar + 1).root(), bar + 1);
        for (int beat = 0; beat < phrase.beats(); ++beat) {
            final double pitch;
            if (beat == 0) {
                pitch = from;
            } else if (beat == phrase.beats() - 1) {
                pitch = next + (random.nextBoolean() ? 1 : -1);
            } else {
                final int[] steps = {1, 2, 4, 5};
                pitch = lowest(part, root + steps[(beat - 1) * 2 % 4 + random.nextInt(2)]);
            }
            add(part, beat, 0.9, scaleSafe(scale, pitch), velocity(beat));
        }
    }

    /** Leaves approach notes alone in twelve-note tunings, and nowhere else are they used. */
    private double scaleSafe(Scale scale, double pitch) {
        return scale.size() < Scale.SEVEN ? phrase.home() : pitch;
    }

    // Drums

    private void drum(Part part) {
        if (part.style() == Style.TIMPANI) {
            timpani(part);
            return;
        }
        if (part.style() == Style.FIELD) {
            if (phrase.building() && bar == phrase.bars() - 1) {
                roll(part, 0);
            } else if (phrase.lift() && bar == 0) {
                add(part, 0, 1, 0, 0.8);
            }
            return;
        }
        final boolean last = bar == phrase.bars() - 1;
        final boolean fill =
                last
                        && !phrase.ending()
                        && phrase.section() != Section.BREAK
                        && phrase.energy(bar) >= FILL_ENERGY
                        && phrase.bars() > 1;
        final double fillFrom = phrase.beats() - (phrase.energy(bar) > 7 ? 2.0 : 1.0);
        for (Hit hit : hits(part)) {
            if (fill && hit.beat >= fillFrom && part.role() != Role.HATS) {
                continue;
            }
            final double loud =
                    switch (hit.mark) {
                        case 'X' -> 1;
                        case 'o' -> 0.4;
                        default -> velocity(hit.beat);
                    };
            final boolean alternate = hit.mark == 'a' && !part.alt().isEmpty();
            // No player hits twice quite alike
            final double touch =
                    0.9 + 0.1 * random(layer.key(), "touch", bar, hit.step).nextDouble();
            add(alternate ? part.alt() : part.patch(), hit.beat, stepLength(), 0, loud * touch);
        }
        if (fill && part.role() == Role.SNARE) {
            fill(part, stepLength(), fillFrom);
        }
    }

    /** A run of hits that says the phrase is ending. */
    private void fill(Part part, double step, double from) {
        final Random random = random("fill");
        final int hits = (int) Math.round((phrase.beats() - from) / step);
        for (int i = 0; i < hits; ++i) {
            if (i == 0 || i == hits - 1 || random.nextDouble() < 0.65) {
                final double beat = from + i * step;
                final boolean tom = i * 2 >= hits && random.nextBoolean();
                final String patch = tom ? TOM : part.patch();
                final double loud = 0.5 + 0.4 * i / hits;
                notes.add(new Note(Role.SNARE, layer.genre().id(), patch, beat, step, 0, loud));
            }
        }
    }

    /** Kettledrums, tuned to the home note and its fifth, which only play when one fits. */
    private void timpani(Part part) {
        final Chord chord = phrase.chord(bar);
        final double home = home(part);
        final double fifth = home + 7 > part.high() ? home - 5 : home + 7;
        final boolean homeFits =
                chord.holds(phrase.scale(bar), 0) && phrase.scale(bar).steps().get(0) == 0;
        if (!homeFits && !chord.holds(phrase.scale(bar), 4)) {
            return;
        }
        final double pitch = homeFits ? home : fifth;
        final boolean roll = phrase.building() && bar == phrase.bars() - 1;
        final double rollFrom = phrase.beats() - ROLL_BEATS;
        for (Hit hit : hits(part)) {
            final boolean landing = phrase.lift() && bar == 0 && hit.beat < 0.1;
            if (!landing && (!roll || hit.beat < rollFrom)) {
                add(part, hit.beat, stepLength(), pitch, loudness(hit));
            }
        }
        if (roll) {
            roll(part, pitch);
        }
        if (phrase.lift() && bar == 0) {
            add(part, 0, 1, pitch, 0.95);
        }
    }

    /** Two hands, never quite even, too fast to count and growing into the next phrase. */
    private void roll(Part part, double pitch) {
        final Random hands = random(layer.key(), "roll", bar, 0);
        final double from = phrase.beats() - ROLL_BEATS;
        final int strokes = (int) (ROLL_BEATS * ROLLS);
        for (int i = 0; i < strokes; ++i) {
            final double late = (i % 2 == 0 ? 0 : 0.12) + 0.2 * hands.nextDouble();
            final double hand = (i % 2 == 0 ? 1 : 0.85) * (0.9 + 0.2 * hands.nextDouble());
            final double grown = 0.12 + 0.45 * i / strokes;
            add(part, from + (i + late) / ROLLS, 0.15, pitch, grown * hand);
        }
    }

    // Effects

    /** What marks the edges of phrases: a crash into a lift, and a build toward one. */
    private void effects() {
        if (phrase.layers().stream().noneMatch(playing -> playing.role().isDrum())) {
            // A string quartet has nobody to play a cymbal
            return;
        }
        if (bar == 0 && (phrase.lift() || phrase.section() == Section.END)) {
            effect(CRASH, 0, 1, 0.6);
        }
        final int left = phrase.bars() - bar;
        final int beats = phrase.beats();
        if (phrase.section() == Section.BREAK) {
            if (left == 2) {
                effect(RISER, 0, 2.0 * beats, 0.55);
            }
            if (left <= 2) {
                // Eighths, then sixteenths, getting louder
                final double step = left == 2 ? 0.5 : 0.25;
                for (double beat = 0; beat < beats - (left == 1 ? 0.5 : 0); beat += step) {
                    final double done = (2 - left + beat / beats) / 2;
                    effect(ROLL, beat, step, 0.12 + 0.4 * done);
                }
            }
        } else if (phrase.changing() && left == 1 && bar > 0) {
            effect(RISER, 0, beats, 0.28);
        }
    }

    private void effect(String patch, double beat, double length, double loud) {
        notes.add(new Note(Role.FX, "", patch, beat, length, 0, loud));
    }

    // The tune

    /** Plays the tune, passing it between two instruments, or giving it to both when it is loud. */
    private void tune(Part part) {
        final boolean second = !part.alt().isEmpty() && part.role() == Role.LEAD;
        // An orchestra saves playing together for when it arrives, or it has nowhere left to go
        final boolean together =
                phrase.orchestral()
                        ? phrase.section() == Section.LIFT || phrase.energy(0) >= ALWAYS_TOGETHER
                        : phrase.energy(0) >= TOGETHER;
        if (second && together) {
            tune(part, part.patch(), 0);
            tune(part, part.alt(), -Scale.OCTAVE);
        } else {
            final boolean turn = Rand.of(phrase.seed(), "turns", phrase.number() / 2).nextBoolean();
            tune(part, second && turn ? part.alt() : part.patch(), 0);
        }
    }

    private void tune(Part part, String patch, double shift) {
        final int span = phrase.leadSpan();
        final int unit = bar / span;
        final Line line = line(part, unit);
        if (line == null) {
            return;
        }
        // A tune spread over two bars plays at half speed, a half in each
        final double from = bar % span * (double) phrase.beats();
        if (part.style() == Style.SUNG) {
            sing(part, line, span, from);
            return;
        }
        for (int i = 0; i < line.starts.size(); ++i) {
            final double beat = line.starts.get(i) * span - from;
            if (beat < 0 || beat >= phrase.beats()) {
                continue;
            }
            final double length = line.lengths.get(i) * span * 0.95;
            final double pitch = sung(line, i) + shift;
            add(patch, beat, length, pitch, velocity(beat));
            if (phrase.treatment() == Treatment.DOUBLED) {
                final double below = phrase.scale(bar).pitch(line.base, below(line.degrees[i]));
                add(patch, beat, length, below + shift, velocity(beat) * 0.6);
            }
        }
    }

    /**
     * Plays a tune as a singer would: only the notes that matter, each held until the next, sliding
     * up into some of the long ones.
     */
    private void sing(Part part, Line line, int span, double from) {
        final List<Integer> kept = new ArrayList<>();
        double last = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < line.starts.size(); ++i) {
            final double beat = line.starts.get(i) * span;
            if (beat - last >= SHORTEST && line.lengths.get(i) * span >= SHORTEST) {
                kept.add(i);
                last = beat;
            }
        }
        for (int i = 0; i < kept.size(); ++i) {
            final int note = kept.get(i);
            final double start = line.starts.get(note) * span;
            final double beat = start - from;
            if (beat < 0 || beat >= phrase.beats()) {
                continue;
            }
            final double own = line.lengths.get(note) * span;
            final double gap =
                    i + 1 < kept.size() ? line.starts.get(kept.get(i + 1)) * span - start : own;
            // Held to the next note, unless there is a real rest between them
            final double length = gap - own < 1 ? gap : own;
            final Random random = random(layer.key(), "slide", bar, note);
            final double bend = length >= 1 && random.nextDouble() < SLIDES ? 1 : 0;
            add(part.patch(), beat, length * 0.98, sung(line, note), velocity(beat), bend);
        }
    }

    /** The shortest note worth singing, in beats. */
    private static final double SHORTEST = 0.5;

    /** How often a long note is slid into. */
    private static final double SLIDES = 0.2;

    /** A tune's pitch, raising the sixth beside a borrowed seventh so the step isn't a leap. */
    private double sung(Line line, int note) {
        final Scale scale = phrase.scale(bar);
        final int degree = line.degrees[note];
        final double pitch = scale.pitch(line.base, degree);
        final boolean leads =
                note + 1 < line.degrees.length && line.degrees[note + 1] == degree + 1
                        || note > 0 && line.degrees[note - 1] == degree + 1;
        final double gap = scale.pitch(line.base, degree + 1) - pitch;
        return phrase.chord(bar).dominant() && leads && gap > 2.5 ? pitch + 1 : pitch;
    }

    // Blues licks

    /**
     * Two bars of blues, then two bars of room for the answer. The first line comes twice, over
     * different chords, and the last line replies to it.
     */
    private void licks(Part part, boolean answers) {
        final int inForm = phrase.inForm(bar);
        final int inLine = inForm % 4;
        final boolean mine = answers == (inLine >= 2);
        if (!mine) {
            return;
        }
        final boolean last = inForm / 4 == phrase.formBars() / 4 - 1;
        final long chorus = phrase.firstBar() + bar - inForm;
        final String line = answers ? "answer" + inForm / 4 : last ? "B" : "A";
        final double low = home(part);
        final double from = inLine % 2 * (double) phrase.beats();
        for (Lick note : lick(line, chorus, answers, last)) {
            final double beat = note.beat - from;
            if (beat >= 0 && beat < phrase.beats()) {
                double pitch = low + note.pitch;
                while (pitch > part.high()) {
                    pitch -= Scale.OCTAVE;
                }
                while (pitch - note.bend < part.low()) {
                    pitch += Scale.OCTAVE;
                }
                final double loud = velocity(Math.rint(beat)) * note.loud;
                add(part.patch(), beat, note.length, pitch, loud, note.bend);
                if (answers && note.loud == 1) {
                    // Harmonica players land on two holes at once
                    add(part.patch(), beat, note.length, under(pitch), loud * 0.75);
                }
            }
        }
    }

    /** The next chord note at least a third below. */
    private double under(double pitch) {
        final Scale scale = phrase.scale(bar);
        double best = pitch - Scale.OCTAVE;
        for (int degree : phrase.chord(bar).degrees(scale)) {
            final double below = pitch - 3 - (phrase.home() + scale.pitch(0, degree));
            final double gap = below - Scale.OCTAVE * Math.floor(below / Scale.OCTAVE);
            best = Math.max(best, pitch - 3 - gap);
        }
        return best;
    }

    /**
     * A note of a lick.
     *
     * @param beat When it starts, in beats from the lick's first bar.
     * @param length How long it lasts, in beats.
     * @param pitch Semitones above home.
     * @param bend How far below it starts.
     * @param loud How hard it is played.
     */
    private record Lick(double beat, double length, double pitch, double bend, double loud) {}

    /** Makes a lick, mostly from the theme's own, with some beats played anew each chorus. */
    private List<Lick> lick(String line, long chorus, boolean answers, boolean last) {
        final int beats = phrase.beats() * 2;
        final int first = answers ? 1 : 0;
        final int landing = beats - 3 + (answers ? 0 : themed(line, "landing").nextInt(2));
        final double[] odds = CELL_ODDS.clone();
        final double energy = Math.rint(phrase.energyTo());
        odds[0] = Math.max(0.3, 2.5 - 0.25 * energy);
        odds[5] = 0.3 + 0.3 * energy;
        final List<Integer> cells = List.of(0, 1, 2, 3, 4, 5);
        final List<Double> starts = new ArrayList<>();
        final List<Integer> places = new ArrayList<>();
        int at = 5 + themed(line, "start").nextInt(3);
        int way = -1;
        for (int beat = first; beat < landing; ++beat) {
            final Random fresh = Rand.of(phrase.seed(), layer.key(), line, "chorus", chorus, beat);
            final Random random = fresh.nextDouble() < 0.4 ? fresh : themed(line, "beat", beat);
            final int cell = Rand.weighted(random, cells, value -> odds[value]);
            for (int third : CELLS[cell]) {
                if (at != PASSING) {
                    // Licks tend to fall
                    way = random.nextDouble() < 0.62 ? -1 : 1;
                }
                at += way;
                if (at < 1 || at >= BLUES.length - 1) {
                    way = -way;
                    at += 2 * way;
                }
                starts.add(beat + third / 3.0);
                places.add(at);
            }
        }
        // Home at the end of an answer or a last line; hanging on the fifth or octave before
        final int goal = last || answers ? 1 : themed(line, "goal").nextBoolean() ? 5 : 7;
        starts.add((double) landing);
        places.add(Math.abs(at - 7) < Math.abs(at - goal) && goal == 1 ? 7 : goal);
        final List<Lick> notes = new ArrayList<>();
        for (int i = 0; i < starts.size(); ++i) {
            final boolean end = i == starts.size() - 1;
            final double length =
                    end ? 2 : Math.min(1.5, (starts.get(i + 1) - starts.get(i)) * 0.92);
            notes.add(bent(starts.get(i), length, BLUES[places.get(i)], end, line, i));
        }
        return notes;
    }

    /** Bends the notes guitarists bend: up to the fifth and the octave, and a sharpened third. */
    private Lick bent(double beat, double length, int pitch, boolean end, String line, int note) {
        final Random random = themed(line, "bend", note);
        final boolean room = length >= 0.6;
        final double loud = end ? 1 : 0.8 + 0.2 * random.nextDouble();
        if (pitch == 3 || pitch == 15) {
            // Between minor and major, where the blues lives
            return new Lick(beat, length, pitch + (room ? 0.45 : 0.2), room ? 0.6 : 0, loud);
        }
        final boolean bends = room && (pitch == 7 || pitch == 12) && random.nextDouble() < 0.6;
        return new Lick(beat, length, pitch, bends ? 2 : 0, loud);
    }

    /** A second line's note: a third below, or a little lower to stay on the chord. */
    private int below(int degree) {
        final Chord chord = phrase.chord(bar);
        final Scale scale = phrase.scale(bar);
        return chord.holds(scale, degree) && !chord.holds(scale, degree - 2)
                ? degree - 3
                : degree - 2;
    }

    /**
     * Part of the tune, placed.
     *
     * @param base The pitch of degree 0.
     * @param starts When notes start, in beats.
     * @param lengths How long they last, in beats.
     * @param degrees Their degrees.
     */
    private record Line(double base, List<Double> starts, List<Double> lengths, int[] degrees) {}

    /** Layouts for a tune, by how many motifs long it is. The first of each states it plainly. */
    private static final Map<Integer, List<String>> LAYOUTS =
            Map.of(
                    1, List.of("M", "V", "N"),
                    2, List.of("MC", "VC", "NC"),
                    4, List.of("MRVC", "MUDC", "MNFC", "MVRC", "MXNC", "NMUC"),
                    8,
                            List.of(
                                    "MRVQMUFC",
                                    "MRUQDRFC",
                                    "MXRQMUNC",
                                    "MRMQUDFC",
                                    "MUDQNRVC",
                                    "MVXQRUFC",
                                    "NRMQVUFC"));

    /** How the phrase's tune is laid out, a letter for each motif's length. */
    private String layout(int units) {
        final List<String> layouts = LAYOUTS.getOrDefault(units, LAYOUTS.get(8));
        // Stepping by one through the list means neighboring phrases never share a layout
        final int turn = Rand.of(phrase.seed(), "layout").nextInt(layouts.size());
        final int pick =
                phrase.theme().plays < 2 ? 0 : (int) ((phrase.number() + turn) % layouts.size());
        final String layout = layouts.get(pick);
        return layout.length() > units ? layout.substring(0, units - 1) + "C" : layout;
    }

    /** Places the tune from the start of the phrase, since each part follows on from the last. */
    private Line line(Part part, int wanted) {
        final int span = phrase.leadSpan();
        final int units = Math.max(1, (phrase.planned() + span - 1) / span);
        final int ends = (phrase.bars() + span - 1) / span - 1;
        final String layout = layout(units);
        final double base = home(part);
        int high = 0;
        while (phrase.scale(0).pitch(base, high + 1) <= part.high()) {
            ++high;
        }
        high = Motif.reach(high);
        int last = high / 2;
        int first = last;
        Line line = null;
        for (int unit = 0; unit <= wanted; ++unit) {
            final int at = unit * span;
            final Scale scale = phrase.scale(at);
            final Chord chord = phrase.chord(at);
            // A tune over two bars can meet two chords
            final Chord second = phrase.chord(at + span / 2);
            final int bass =
                    at == 0 ? 0 : Integer.signum(chord.root() - phrase.chord(at - 1).root());
            final char does = unit == ends ? 'C' : layout.charAt(unit % layout.length());
            if (does == 'X' || rests(unit, units)) {
                line = null;
                continue;
            }
            if (does == 'Q' || does == 'C') {
                line = ending(unit, base, at, second, last, does == 'C', high);
            } else {
                // A sequence repeats the motif a little higher or lower
                final int near = does == 'U' ? first + 2 : does == 'D' ? first - 2 : last;
                final Motif motif = motif(does, unit);
                final Motif.Fitted fitted =
                        motif.fit(new Motif.Place(scale, chord, second, near, 0, high, bass));
                line =
                        new Line(
                                base,
                                motif.starts().stream()
                                        .map(start -> (double) start / Motif.PER_BEAT)
                                        .toList(),
                                motif.lengths().stream()
                                        .map(length -> (double) length / Motif.PER_BEAT)
                                        .toList(),
                                fitted.degrees());
                if (does == 'M') {
                    first = fitted.degrees()[0];
                }
            }
            last = line.degrees[line.degrees.length - 1];
        }
        return line;
    }

    /** Whether the tune leaves a gap, so it breathes. */
    private boolean rests(int unit, int units) {
        return layer.genre().restful() && phrase.energy(bar) < 7 && units > 2 && unit % 4 == 2;
    }

    /** What a letter of the layout plays. */
    private Motif motif(char does, int unit) {
        final Theme theme = phrase.theme();
        final Random random = random("motif", unit);
        return switch (does) {
            case 'R' -> phrase.treatment().apply(theme.reply);
            case 'V' -> random.nextBoolean() ? theme.motif.ornamented() : theme.motif.inverted();
            case 'F' -> theme.motif.fragment();
            case 'N' -> theme.reply.sameRhythm(random);
            default -> phrase.treatment().apply(theme.motif);
        };
    }

    /** A pickup and a long note: home if the phrase is over, else a note that asks for more. */
    private Line ending(
            int unit, double base, int at, Chord landing, int last, boolean firm, int high) {
        final Scale scale = phrase.scale(at);
        final Chord chord = phrase.chord(at);
        final Random random = random("ending", unit);
        int goal;
        if (firm && landing.holds(scale, 0)) {
            goal = Math.round((float) last / scale.size()) * scale.size();
        } else {
            goal = landing.nearest(scale, last + (firm ? -1 : 1 + random.nextInt(2)), !firm);
        }
        goal = Math.max(0, Math.min(high, goal));
        if (!landing.holds(scale, goal)) {
            goal = landing.nearest(scale, goal, goal == 0);
        }
        if (phrase.beats() < 4) {
            return new Line(
                    base,
                    List.of(0.0),
                    List.of(Math.max(1.0, phrase.beats() - 1.0)),
                    new int[] {goal});
        }
        final int side = goal > last ? -1 : 1;
        final int from = chord.nearest(scale, goal + 2 * side, side > 0);
        return switch (random.nextInt(3)) {
            case 0 -> line(base, new double[] {0, 0.5, 1}, new int[] {from, goal + side, goal});
            case 1 -> line(base, new double[] {0, 1.5, 2}, new int[] {from, goal + side, goal});
            default ->
                    line(
                            base,
                            new double[] {0, 1, 1.5, 2},
                            new int[] {from, goal + 2 * side, goal + side, goal});
        };
    }

    private Line line(double base, double[] starts, int[] degrees) {
        final List<Double> begins = Arrays.stream(starts).boxed().toList();
        final List<Double> lengths = new ArrayList<>();
        for (int i = 0; i < starts.length; ++i) {
            final double end = i + 1 < starts.length ? starts[i + 1] : phrase.beats() - 0.5;
            lengths.add(end - starts[i]);
        }
        return new Line(base, begins, lengths, degrees);
    }
}
