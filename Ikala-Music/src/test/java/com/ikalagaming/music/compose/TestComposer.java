package com.ikalagaming.music.compose;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.music.genre.Role;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Tests what gets composed. */
class TestComposer {
    private static final GenreLibrary LIBRARY = GenreLibrary.load(null);
    private static final int SEEDS = 6;
    private static final String BLUES = "blues";
    private static final int FIFTH = 4;

    private static Stream<String> genres() {
        return LIBRARY.genres().keySet().stream();
    }

    private static Target target(String genre, double energy) {
        return new Target(genre, energy, 2, false);
    }

    private static List<Bar> bars(Composer composer, int count) {
        final List<Bar> bars = new ArrayList<>();
        for (int i = 0; i < count; ++i) {
            bars.add(composer.next());
        }
        return bars;
    }

    /** The same seed and changes give the same music, and another seed doesn't. */
    @ParameterizedTest
    @MethodSource("genres")
    void repeatsFromItsSeed(String genre) {
        final List<Bar> first = bars(new Composer(LIBRARY, 5, target(genre, 5)), 40);

        assertEquals(first, bars(new Composer(LIBRARY, 5, target(genre, 5)), 40));
        assertNotEquals(first, bars(new Composer(LIBRARY, 6, target(genre, 5)), 40));
    }

    /** Bars too short for many rhythms still get new themes, instead of searching forever. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void findsThemesForShortBars(int beats, @TempDir Path folder) throws IOException {
        Files.writeString(
                folder.resolve("short" + GenreLibrary.GENRE_SUFFIX),
                        """
                        tempo: [80, 90]
                        beats: %d
                        scales: [minor]
                        parts: {pad: {patch: upright, range: [50, 70]}}
                        """
                        .formatted(beats));
        final GenreLibrary library = GenreLibrary.load(folder);
        assertEquals(List.of(), library.problems());
        final Composer composer = new Composer(library, 1, target("short", 5));

        assertTimeoutPreemptively(
                Duration.ofSeconds(20),
                () -> {
                    for (int i = 0; i < 30; ++i) {
                        composer.next();
                        composer.askForContrast();
                    }
                });
        assertTrue(composer.getThemes().size() > 4, "More themes than there are rhythms");
    }

    /** Notes fit their bars and are playable, at every energy and tension. */
    @ParameterizedTest
    @MethodSource("genres")
    void writesPlayableNotes(String genre) {
        for (int level = 0; level <= 10; level += 2) {
            final Composer composer =
                    new Composer(LIBRARY, level, new Target(genre, level, level, false));
            composer.setControls(Controls.DEFAULT.withGaps(false));
            for (Bar bar : bars(composer, 64)) {
                assertFalse(bar.sources().isEmpty(), genre + " went silent at " + level);
                for (Note note : bar.notes()) {
                    assertTrue(note.beat() >= 0 && note.beat() < bar.beats(), note.toString());
                    assertTrue(note.length() > 0, note.toString());
                    assertTrue(note.velocity() > 0 && note.velocity() <= 1, note.toString());
                    assertTrue(LIBRARY.patches().containsKey(note.patch()), note.toString());
                    if (!note.role().isDrum()) {
                        assertTrue(note.pitch() > 20 && note.pitch() < 110, note.toString());
                    }
                }
            }
        }
    }

    /** Genres whose tunes follow the chords. Blues licks lean on notes outside them. */
    private static Stream<String> tuneful() {
        return genres().filter(genre -> !BLUES.equals(genre));
    }

    /** The tune starts each bar on a chord note, which is what makes it sound meant. */
    @ParameterizedTest
    @MethodSource("tuneful")
    void tuneStartsOnChordNotes(String genre) {
        int downbeats = 0;
        for (int seed = 0; seed < SEEDS; ++seed) {
            for (Bar bar : bars(new Composer(LIBRARY, seed, target(genre, 7)), 64)) {
                for (Note note : bar.notes()) {
                    if (note.role() == Role.LEAD && note.beat() == 0) {
                        ++downbeats;
                        assertTrue(onChord(bar, note.pitch()), bar.toString());
                    }
                }
            }
        }
        assertTrue(downbeats > 0, "The tune never plays a downbeat");
    }

    private static boolean onChord(Bar bar, double pitch) {
        for (int degree = -40; degree <= 40; ++degree) {
            if (Math.abs(bar.scale().pitch(bar.home(), degree) - pitch) < 0.01) {
                return bar.chord().holds(bar.scale(), degree);
            }
        }
        return false;
    }

    /**
     * Blues goes round its form without losing its place, even when a fight cuts a phrase short.
     */
    @Test
    void keepsItsPlaceInTheForm() {
        final List<List<Integer>> forms = LIBRARY.genres().get(BLUES).forms();
        for (int seed = 0; seed < SEEDS; ++seed) {
            final Composer composer = new Composer(LIBRARY, seed, target(BLUES, 2));
            composer.setControls(Controls.DEFAULT.withGaps(false));
            final List<Bar> bars = bars(composer, 17);
            composer.setTarget(target(BLUES, 9));
            bars.addAll(bars(composer, 60));

            final List<Integer> roots = bars.stream().map(bar -> bar.chord().root()).toList();
            assertTrue(isMadeOf(roots, forms), roots.toString());
        }
    }

    /** Whether chords are whole forms one after another, with the last perhaps unfinished. */
    private static boolean isMadeOf(List<Integer> roots, List<List<Integer>> forms) {
        return roots.isEmpty()
                || forms.stream()
                        .anyMatch(
                                form -> {
                                    final int count = Math.min(form.size(), roots.size());
                                    return roots.subList(0, count).equals(form.subList(0, count))
                                            && isMadeOf(roots.subList(count, roots.size()), forms);
                                });
    }

    /** The second guitar leaves the riff to the first, and neither stumbles over a downbeat. */
    @Test
    void guitarsStayOutOfEachOthersWay() {
        final Set<Role> heard = new HashSet<>();
        for (int seed = 0; seed < SEEDS; ++seed) {
            for (Bar bar : bars(new Composer(LIBRARY, seed, target("rock", 6)), 48)) {
                assertTrue(starts(bar, Role.ARP).size() <= 3, bar.toString());
                assertFalse(starts(bar, Role.KEYS).contains(1L), bar.toString());
                bar.notes().forEach(note -> heard.add(note.role()));
            }
        }
        assertTrue(heard.containsAll(List.of(Role.ARP, Role.KEYS)), "Only heard " + heard);
    }

    /** When a part's notes start, in sixteenths. */
    private static Set<Long> starts(Bar bar, Role role) {
        return bar.notes().stream()
                .filter(note -> note.role() == role)
                .map(note -> Math.round(note.beat() * 4))
                .collect(Collectors.toSet());
    }

    /** Beats that don't line up never sound together: one song ends, then the other starts. */
    @Test
    void endsBeforeABeatThatClashes() {
        final Composer composer = new Composer(LIBRARY, 3, target("rock", 6));
        bars(composer, 12);
        composer.setTarget(target(BLUES, 6));
        Composer after = null;
        Bar last = null;
        for (int i = 0; i < 8 && after == null; ++i) {
            final Bar bar = composer.next();
            after = composer.takeCrossfade();
            assertEquals(after != null, bar.notes().isEmpty(), "Bar " + i);
            last = after == null ? bar : last;
        }
        assertNotNull(after);
        assertTrue(after.isEntrance());
        assertEquals(BLUES, after.getGenre().id());
        assertEquals(0, last.chord().root());
        assertTrue(last.notes().stream().allMatch(note -> note.beat() < 0.2), last.toString());
        assertTrue(composer.next().notes().isEmpty(), "goes on after its ending");
        // One player starts it quietly, the rest join, and it grows and picks up speed
        final List<Bar> opening = bars(after, 8);
        for (Mix mix : opening.getFirst().mix()) {
            assertTrue(mix.levelStart() < 0.5, mix.toString());
            assertEquals(mix.role() == Role.KEYS, mix.levelEnd() > 0, mix.toString());
        }
        assertTrue(opening.get(4).mix().stream().allMatch(mix -> mix.levelStart() == 1));
        assertTrue(opening.getFirst().energy() < opening.get(4).energy());
        assertTrue(opening.getFirst().bpm() < 0.92 * opening.getLast().bpm());
    }

    /** Someone always plays the first bar after another band's ending. */
    @ParameterizedTest
    @ValueSource(ints = {2, 4, 6, 9})
    void startsWithSomebody(int energy) {
        int entrances = 0;
        for (String from : List.of("rock", BLUES)) {
            for (String to : LIBRARY.genres().keySet()) {
                final Composer composer = new Composer(LIBRARY, 3, target(from, energy));
                bars(composer, 8);
                composer.setTarget(target(to, energy));
                Composer after = null;
                for (int i = 0; i < 8 && after == null; ++i) {
                    composer.next();
                    after = composer.takeCrossfade();
                }
                if (after != null && after.isEntrance()) {
                    ++entrances;
                    final Bar first = after.next();
                    final Set<Role> heard = new HashSet<>();
                    first.mix().stream()
                            .filter(mix -> mix.levelEnd() > 0)
                            .forEach(mix -> heard.add(mix.role()));
                    assertTrue(
                            first.notes().stream().anyMatch(note -> heard.contains(note.role())),
                            from + " to " + to + " at " + energy);
                }
            }
        }
        assertTrue(entrances > 0, "Nobody ended a song before another");
    }

    private static List<Note> drums(Bar bar) {
        return bar.notes().stream()
                .filter(note -> note.role() == Role.KICK)
                .sorted(Comparator.comparingDouble(Note::beat))
                .toList();
    }

    /** An orchestra's drums mark places instead of keeping a beat, and a roll always arrives. */
    @ParameterizedTest
    @ValueSource(longs = {3, 397_758, 731_858})
    void rollsLeadSomewhere(long seed) {
        for (int energy : new int[] {7, 9}) {
            final List<Bar> bars =
                    bars(new Composer(LIBRARY, seed, target("orchestra", energy)), 120);
            final Set<Long> gaps = new HashSet<>();
            int rolls = 0;
            for (int i = 0; i + 1 < bars.size(); ++i) {
                final List<Note> strokes = drums(bars.get(i));
                final long cymbals =
                        bars.get(i).notes().stream()
                                .filter(note -> "crash".equals(note.patch()))
                                .count();
                assertTrue(cymbals == 0 || bars.get(i).inPhrase() == 0, "A crash in bar " + i);
                if (strokes.size() < 12) {
                    assertTrue(strokes.size() < 4, "Bar " + i + " keeps a beat");
                    continue;
                }
                ++rolls;
                final Bar next = bars.get(i + 1);
                assertTrue(
                        next.notes().stream().anyMatch(note -> "crash".equals(note.patch())),
                        "The roll in bar " + i + " leads nowhere");
                assertTrue(drums(next).getFirst().beat() < 0.1);
                for (int j = strokes.size() - 10; j < strokes.size(); ++j) {
                    gaps.add(Math.round(500 * (strokes.get(j).beat() - strokes.get(j - 1).beat())));
                }
            }
            assertTrue(rolls >= 2 && rolls < 20, rolls + " rolls");
            assertTrue(gaps.size() > 6, "Gaps between strokes: " + gaps);
        }
    }

    /** The guitar and the harmonica take turns. */
    @Test
    void answersEachLick() {
        final List<Bar> bars = bars(new Composer(LIBRARY, 2, target(BLUES, 6)), 64);
        int calls = 0;
        int answers = 0;
        for (Bar bar : bars) {
            final boolean call = bar.notes().stream().anyMatch(note -> note.role() == Role.LEAD);
            final boolean answer = bar.notes().stream().anyMatch(note -> note.role() == Role.ARP);
            assertFalse(call && answer, bar.toString());
            calls += call ? 1 : 0;
            answers += answer ? 1 : 0;
        }
        assertTrue(calls > 10 && answers > 10, calls + " calls and " + answers + " answers");
    }

    /** Classical phrases pull home with a dominant chord, in major and minor. */
    @ParameterizedTest
    @ValueSource(strings = {"piano", "quartet", "orchestra"})
    void pullsHome(String genre) {
        int cadences = 0;
        for (int seed = 0; seed < SEEDS; ++seed) {
            final Composer composer = new Composer(LIBRARY, seed, target(genre, 5));
            composer.setControls(Controls.DEFAULT.withGaps(false));
            final List<Bar> bars = bars(composer, 64);
            final Set<Double> homes = new HashSet<>();
            for (Bar bar : bars) {
                homes.add(bar.home());
                if (bar.chord().root() == FIFTH) {
                    final double leading = bar.scale().pitch(0, FIFTH + 2);
                    assertEquals(11, leading, 1e-6, bar.toString());
                }
                if (bar.inPhrase() == bar.phraseBars() - 2) {
                    ++cadences;
                    assertEquals(FIFTH, bar.chord().root(), bar.toString());
                }
            }
            assertTrue(homes.size() <= 2, homes.toString());
        }
        assertTrue(cadences > 0, "No phrase got to its end");
    }

    /** What is drafted is what gets played when nothing changes. */
    @Test
    void draftComesTrue() {
        final Composer composer = new Composer(LIBRARY, 3, target("jazz", 5));
        bars(composer, 9);
        final List<Bar> draft = composer.draft();

        assertFalse(draft.isEmpty());
        final List<Bar> played = bars(composer, draft.size());
        for (int i = 0; i < draft.size(); ++i) {
            assertEquals(draft.get(i).index(), played.get(i).index());
            assertEquals(draft.get(i).startBeat(), played.get(i).startBeat(), 1e-6);
            assertEquals(draft.get(i).notes(), played.get(i).notes());
        }
    }

    /** A fight adds layers from the next bar, keeping something of what was playing. */
    @ParameterizedTest
    @MethodSource("genres")
    void answersAJumpAtTheNextBar(String genre) {
        final Composer composer = new Composer(LIBRARY, 4, target(genre, 2));
        final Bar before = bars(composer, 11).getLast();
        composer.setTarget(target(genre, 9));
        final Bar after = composer.next();

        assertTrue(after.sources().size() > before.sources().size(), genre);
        final Set<Role> kept = new HashSet<>(before.sources().keySet());
        kept.retainAll(after.sources().keySet());
        assertFalse(kept.isEmpty(), genre + " replaced everything");
        assertEquals(before.home(), after.home());
        assertEquals(before.theme(), after.theme());
    }

    /** Every pair of genres can be changed between in every way, and ends up in the new one. */
    @ParameterizedTest
    @MethodSource("genres")
    void reachesEveryOtherGenre(String from) {
        for (Way way : Way.values()) {
            for (String to : LIBRARY.genres().keySet()) {
                if (from.equals(to)) {
                    continue;
                }
                final String name = from + " to " + to + " by " + way;
                Composer composer = new Composer(LIBRARY, 9, target(from, 5));
                composer.setControls(Controls.DEFAULT.withWay(way).withGaps(false));
                bars(composer, 10);
                composer.setTarget(target(to, 5));
                for (int i = 0; i < 30; ++i) {
                    final Bar bar = composer.next();
                    final Composer next = composer.takeCrossfade();
                    final boolean silent = bar.notes().isEmpty() && bar.sources().isEmpty();
                    assertFalse(silent && next == null, name);
                    if (next != null) {
                        composer = next;
                    }
                }
                assertEquals(to, composer.getGenre().id(), name);
                final double bpm = composer.next().bpm();
                assertTrue(
                        bpm >= composer.getGenre().tempoLow() * 0.9
                                && bpm <= composer.getGenre().tempoHigh() * 1.1,
                        name + " ends at " + bpm);
            }
        }
    }

    /** A morph never changes everything at once. */
    @Test
    void morphOverlaps() {
        final Composer composer = new Composer(LIBRARY, 2, target("techno", 7));
        composer.setControls(Controls.DEFAULT.withWay(Way.MORPH));
        bars(composer, 16);
        composer.setTarget(target("rock", 8));

        final Set<Map<Role, String>> mixtures = new HashSet<>();
        for (Bar bar : bars(composer, 14)) {
            final Map<Role, String> mixture = new EnumMap<>(Role.class);
            bar.sources().forEach((role, genre) -> mixture.put(role, genre.id()));
            mixtures.add(mixture);
        }
        assertTrue(
                mixtures.stream()
                        .anyMatch(
                                mixture ->
                                        mixture.containsValue("techno")
                                                && mixture.containsValue("rock")));
    }

    /** Layers move smoothly from bar to bar, and something old plays under something new. */
    @ParameterizedTest
    @MethodSource("genres")
    void blendsWithoutJolts(String from) {
        for (String to : LIBRARY.genres().keySet()) {
            if (from.equals(to)) {
                continue;
            }
            for (Way way : List.of(Way.MORPH, Way.BRIDGE)) {
                final Composer composer = new Composer(LIBRARY, 7, target(from, 5));
                composer.setControls(Controls.DEFAULT.withWay(way).withGaps(false));
                Bar before = bars(composer, 18).getLast();
                composer.setTarget(target(to, 5));
                boolean both = false;
                for (Bar bar : bars(composer, 20)) {
                    final String name = from + " to " + to + " by " + way + ", bar " + bar.index();
                    final List<String> playing =
                            bar.mix().stream()
                                    .filter(mix -> mix.levelEnd() > 0.2)
                                    .map(mix -> mix.genre().id())
                                    .toList();
                    both |= playing.contains(from) && playing.contains(to);
                    assertTrue(playing.size() >= 2, name + " is nearly empty");
                    assertSmooth(before, bar, name);
                    before = bar;
                }
                assertTrue(both, from + " to " + to + " never overlaps");
            }
        }
    }

    private static void assertSmooth(Bar before, Bar bar, String name) {
        for (Mix mix : bar.mix()) {
            final boolean beat = mix.role() == Role.KICK || mix.role() == Role.BASS;
            final double was =
                    before.mix().stream()
                            .filter(old -> old.role() == mix.role() && old.genre() == mix.genre())
                            .mapToDouble(Mix::levelEnd)
                            .findFirst()
                            .orElse(0);
            assertTrue(
                    beat || Math.abs(mix.levelStart() - was) < 0.01,
                    name + ": " + mix.role() + " jumps from " + was + " to " + mix.levelStart());
        }
    }

    /** A new genre alone is not a surprise, so nothing marks it with a hit. */
    @Test
    void changesGenreWithoutAccent() {
        final Composer composer = new Composer(LIBRARY, 3, target("pastoral", 5));
        bars(composer, 2);
        composer.setTarget(target("techno", 5));
        final Bar bar = composer.next();

        assertTrue(bar.energy() < 5, "The energy must not leap to " + bar.energy());
        assertTrue(bar.notes().stream().noneMatch(note -> "crash".equals(note.patch())));
        assertTrue(
                composer.getDecisions().stream().noneMatch(made -> "Accent".equals(made.what())));
    }

    /** Playing on its own accord, music fades out in stages and comes back quietly. */
    @Test
    void restsGently() {
        final Composer composer = new Composer(LIBRARY, 3, target("techno", 5));
        composer.setControls(Controls.DEFAULT.withPlayMinutes(1));
        final List<Bar> bars = bars(composer, 300);
        int silent = 0;
        while (!bars.get(silent).section().isEmpty()) {
            ++silent;
        }
        final Bar last = bars.get(silent - 1);
        assertTrue(last.mix().stream().allMatch(mix -> mix.levelEnd() == 0), last.toString());
        assertTrue(bars.get(silent - 5).sources().size() > 1);

        int back = silent;
        while (bars.get(back).section().isEmpty()) {
            ++back;
        }
        final Bar first = bars.get(back);
        assertTrue(first.energy() <= 2, "Comes back at " + first.energy());
        assertTrue(first.mix().stream().allMatch(mix -> mix.levelStart() == 0), first.toString());
    }

    /** Nothing loops for long: across a few minutes, bars are rarely the same. */
    @ParameterizedTest
    @MethodSource("genres")
    void keepsChanging(String genre) {
        final Composer composer = new Composer(LIBRARY, 3, target(genre, 5));
        composer.setControls(Controls.DEFAULT.withGaps(false));
        final Set<String> bars = new HashSet<>();
        for (Bar bar : bars(composer, 96)) {
            final StringBuilder text = new StringBuilder();
            bar.notes()
                    .forEach(
                            note ->
                                    text.append(note.patch())
                                            .append(Math.round(note.beat() * 8))
                                            .append(':')
                                            .append(Math.round(note.pitch()))
                                            .append(' '));
            bars.add(text.toString());
        }
        assertTrue(bars.size() > 72, genre + " has only " + bars.size() + " different bars of 96");
    }

    /** A loop's beat drops out now and then and comes back fuller. */
    @Test
    void breaksDownAndLifts() {
        final Composer composer = new Composer(LIBRARY, 3, target("techno", 6));
        composer.setControls(Controls.DEFAULT.withGaps(false));
        final List<Bar> bars = bars(composer, 200);
        final int broken = firstWith(bars, Section.BREAK, 0);
        final int lifted = firstWith(bars, Section.LIFT, broken);

        assertFalse(bars.get(broken + 2).sources().containsKey(Role.KICK));
        assertTrue(bars.get(lifted).sources().containsKey(Role.KICK));
        assertTrue(bars.get(lifted).energy() > bars.get(broken).energy());
    }

    private static int firstWith(List<Bar> bars, Section section, int from) {
        for (int i = from; i < bars.size(); ++i) {
            if (bars.get(i).section().equals(section.label)) {
                return i;
            }
        }
        throw new AssertionError("No " + section.label);
    }

    /** Asking for silence winds down first, and asking for music ends it at the next bar. */
    @Test
    void windsDownAndComesBack() {
        final Composer composer = new Composer(LIBRARY, 1, target("lofi", 5));
        bars(composer, 10);
        composer.setTarget(new Target("lofi", 5, 2, true));
        final Bar next = composer.next();
        assertFalse(next.notes().isEmpty(), "It must not just stop");
        bars(composer, 8);
        assertTrue(composer.isResting());
        assertTrue(composer.next().notes().isEmpty());

        composer.setTarget(target("lofi", 5));
        assertFalse(composer.next().sources().isEmpty());
    }

    /** Over a long time it leaves gaps, uses several themes and brings old ones back. */
    @Test
    void variesOverALongTime() {
        final Composer composer = new Composer(LIBRARY, 8, target("downtempo", 4));
        final List<Bar> bars = bars(composer, 600);

        assertTrue(bars.stream().anyMatch(bar -> bar.theme().isEmpty()), "Never silent");
        final List<String> order = new ArrayList<>();
        for (Bar bar : bars) {
            if (!bar.theme().isEmpty()
                    && (order.isEmpty() || !order.getLast().equals(bar.theme()))) {
                order.add(bar.theme());
            }
        }
        assertTrue(new HashSet<>(order).size() >= 3, order.toString());
        assertTrue(new HashSet<>(order).size() < order.size(), "Nothing came back: " + order);
        assertNotNull(composer.getThemes().getFirst().chords());
    }

    /** Forced roles play or don't, whatever the energy. */
    @Test
    void obeysForcedRoles() {
        final Composer composer = new Composer(LIBRARY, 8, target("rock", 8));
        composer.setControls(Controls.DEFAULT.withForced(Map.of(Role.KICK, false, Role.PAD, true)));
        bars(composer, 8);
        final Bar bar = composer.next();
        assertFalse(bar.sources().containsKey(Role.KICK));
        assertTrue(bar.sources().containsKey(Role.PAD));
    }

    /** After a fight, parts leave one after another instead of all together. */
    @ParameterizedTest
    @ValueSource(ints = {30, 31, 32, 33})
    void calmsDownInStages(int fight) {
        final Composer composer = new Composer(LIBRARY, 448_829, target("techno", 9));
        composer.setControls(Controls.DEFAULT.withGaps(false));
        final Bar loudest = bars(composer, fight).getLast();
        composer.setTarget(target("techno", 2));
        final List<Bar> bars = bars(composer, 12);

        final Map<Role, Long> gone = new EnumMap<>(Role.class);
        for (Bar bar : bars) {
            bar.mix().stream()
                    .filter(mix -> mix.levelStart() > 0 && mix.levelEnd() == 0)
                    .forEach(mix -> gone.put(mix.role(), bar.index()));
        }
        assertTrue(gone.size() >= 4, "Too few leave: " + gone);
        assertTrue(new HashSet<>(gone.values()).size() >= 3, "Too many leave at once: " + gone);
        assertEquals(loudest.theme(), bars.get(4).theme());
        assertTrue(bars.getLast().energy() < 4, "Still loud at " + bars.getLast().energy());
    }

    /** Over ten minutes tunes don't all move alike. */
    @ParameterizedTest
    @ValueSource(strings = {"pastoral", "downtempo", "techno", "rock"})
    void tunesFindNewRhythms(String genre) {
        for (int seed = 0; seed < SEEDS; ++seed) {
            final Composer composer = new Composer(LIBRARY, seed, target(genre, 7));
            composer.setControls(Controls.DEFAULT.withGaps(false));
            final Map<List<Double>, Long> rhythms =
                    bars(composer, 240).stream()
                            .map(
                                    bar ->
                                            bar.notes().stream()
                                                    .filter(note -> note.role() == Role.LEAD)
                                                    .map(note -> Math.rint(note.beat() * 2) / 2)
                                                    .distinct()
                                                    .toList())
                            .filter(starts -> !starts.isEmpty())
                            .collect(
                                    Collectors.groupingBy(starts -> starts, Collectors.counting()));
            final long tunes = rhythms.values().stream().mapToLong(count -> count).sum();
            final long most = java.util.Collections.max(rhythms.values());
            assertTrue(most < tunes * 0.45, genre + " " + seed + ": " + most + " of " + tunes);
        }
    }

    /** Chords hit in rhythm stay sparse and clear on the way from one genre to another. */
    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 448_829})
    void hitChordsStayClear(long seed) {
        final Composer composer = new Composer(LIBRARY, seed, target("downtempo", 4));
        composer.setControls(Controls.DEFAULT.withGaps(false));
        bars(composer, 42);
        composer.setTarget(new Target("dnb", 9, 7, false));
        int fast = 0;
        int intervals = 0;
        for (Bar bar : bars(composer, 60)) {
            final Map<Double, List<Double>> hits =
                    bar.notes().stream()
                            .filter(note -> note.role() == Role.KEYS)
                            .collect(
                                    Collectors.groupingBy(
                                            Note::beat,
                                            Collectors.mapping(Note::pitch, Collectors.toList())));
            if (bar.bpm() >= 160 && !hits.isEmpty()) {
                ++fast;
                assertTrue(hits.size() <= 4, bar.index() + ": " + hits.keySet());
            }
            for (List<Double> chord : hits.values()) {
                final List<Double> rising = chord.stream().distinct().sorted().toList();
                for (int i = 1; i < rising.size(); ++i) {
                    ++intervals;
                    assertTrue(
                            rising.get(i) - rising.get(i - 1) > 1.5, bar.index() + ": " + rising);
                }
            }
        }
        assertTrue(fast > 0, "No chords hit in a fast bar");
        assertTrue(intervals > 0, "No chord had two notes");
    }
}
