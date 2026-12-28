package com.ikalagaming.music.compose;

import com.ikalagaming.music.genre.Borrowing;
import com.ikalagaming.music.genre.Family;
import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.music.genre.Part;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.genre.Style;
import com.ikalagaming.music.theory.Chord;
import com.ikalagaming.music.theory.Scale;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Composes music a bar at a time, without an end. Nothing past the current phrase is ever planned:
 * at each phrase it looks at what is playing, what is wanted and what the listener has heard, and
 * decides what comes next. A big change in what is wanted cuts the current phrase short.
 *
 * <p>The same seed, with the same changes at the same bars, gives the same music. Not safe to use
 * from more than one thread.
 */
public final class Composer {
    /** How far energy or tension has to move for the phrase to be cut short. */
    public static final double JUMP = 3;

    /** Phrases a role stays for at least, unless the target jumps. */
    private static final int STAY = 2;

    /** The most roles that change at an ordinary phrase line. */
    private static final int CHANGES = 2;

    /** Decisions kept for looking at. */
    private static final int KEPT = 60;

    /** The energy from which the tune plays without a rest. */
    private static final double LOUD = 8;

    /** How much calmer a band starts when it follows another band's ending. */
    private static final double EASED = 2.5;

    /** How much slower it starts, and how quietly its first player does. */
    private static final double SLOWER = 0.85;

    private static final double GENTLE = 0.25;

    /** Who can be the first player, best first. */
    private static final List<Role> STARTERS =
            List.of(Role.KEYS, Role.PAD, Role.ARP, Role.BASS, Role.LEAD);

    /** Who joins the first player, before everyone else does. */
    private static final Set<Role> JOINERS = Set.of(Role.BASS, Role.HATS);

    /** Bars from each player's start until they are at full strength. */
    private static final int GATHER = 2;

    /** Tries at finding chords unlike the last theme's. */
    private static final int CHORD_TRIES = 6;

    /** The most themes remembered. */
    private static final int THEMES = 12;

    /** Motifs tried for each theme. */
    private static final int TRIES = 40;

    /**
     * Motifs made at most while looking for new rhythms. Far more than it takes when there are any
     * left, but bars of a beat or two only have a few.
     */
    private static final int SEARCHES = 100 * TRIES;

    /** Bars in a phrase while the genre is changing. */
    private static final int BLEND_BARS = 4;

    /** The lowest home note: C below middle C. */
    private static final double LOWEST_HOME = 48;

    /** Seconds in a minute. */
    private static final double MINUTE = 60;

    /** The cost of playing a part meant to rest, which only being told to play outweighs. */
    private static final double RESTING = 12;

    /** The most energy or tension there is. */
    private static final double MOST = 10;

    /** The energy music starts from silence with. */
    private static final double QUIET = 2;

    /** How much energy each phrase may add after that. */
    private static final double BUILD = 1.5;

    /** How much fuller a lift is. */
    private static final double LIFTED = 1.3;

    /** How often a theme lifts after a phrase that did not. */
    private static final double LIFTS = 0.4;

    /** The least energy a loop needs for its beat to drop out and come back. */
    private static final double BREAKS = 3.5;

    /** How closed a new layer's filter starts. */
    private static final double MUFFLED = 0.45;

    /** How far off its goal the tempo is when new drums would sound unsteady. */
    private static final double SLIDING = 0.06;

    /** Quieter than this, a layer is gone. */
    private static final double GONE = 0.01;

    /** Bars drums and hit chords take to leave, and what waits for them to be gone waits. */
    private static final int HANDOVER = 2;

    /** Phrases without a new theme until one is twice as likely. */
    private static final double RESTLESS = 10;

    /** Themes that may share a rhythm before the next has to find another. */
    private static final int SHARED_RHYTHM = 2;

    /** Phrases a theme has played in before it need not be stated plainly when it returns. */
    private static final int WELL_KNOWN = 4;

    /** Bars an ending takes. */
    private static final int OUTRO = 8;

    /** The order parts leave in as music ends, lightest drums first and the pad last. */
    private static final List<Role> LEAVING =
            List.of(
                    Role.PERC,
                    Role.SNARE,
                    Role.HATS,
                    Role.KICK,
                    Role.ARP,
                    Role.BASS,
                    Role.LEAD,
                    Role.KEYS,
                    Role.PAD);

    /** The sixth chord, which can stand in for the home chord. */
    private static final int SUBMEDIANT = 5;

    /** How often a well-known phrase ends somewhere unexpected. */
    private static final double SURPRISES = 0.22;

    /** Semitones up to the key a new theme arrives in. All but one of its notes are the same. */
    private static final double DOMINANT_KEY = 7;

    /** How often a new form starts with only hits from the band. */
    private static final double STOP_TIME = 0.22;

    /** The home chord. */
    private static final int HOME = 0;

    private static final int DOMINANT = 4;

    /** The seed everything is decided from. */
    @Getter private final long seed;

    /** The genres there are. */
    private GenreLibrary library;

    /** What the music should be. */
    @Getter private Target target;

    /** How to work. */
    private Controls controls = Controls.DEFAULT;

    /** The genre, or the old one while changing. */
    @Getter private Genre genre;

    /** The genre each role comes from. Differs from {@link #genre} only while changing. */
    private final Map<Role, Genre> sources = new EnumMap<>(Role.class);

    /** The genre that chords and scales come from. */
    private Genre harmony;

    /** Phrases each playing role has played for. */
    private final Map<Role, Integer> playing = new EnumMap<>(Role.class);

    /** Every layer sounding, by its key, as it was at the last bar line. */
    private final Map<String, Layer> held = new LinkedHashMap<>();

    /** How stretched each genre's rhythms are, by its ID, since tempos double under old layers. */
    private final Map<String, Double> stretches = new HashMap<>();

    /** Roles sitting this phrase out, whatever the energy. */
    private final Set<Role> sitsOut = EnumSet.noneOf(Role.class);

    /** What the phrase does in the music's shape. */
    private Section section = Section.GROOVE;

    /** Phrases in a row it has done so. */
    private int sectionPhrases;

    /** The most energy allowed yet, since music that starts from silence builds up. */
    private double ceiling = MOST;

    /** The tempo now. */
    private double bpm;

    /** The tempo it is drifting toward. */
    private double bpmGoal;

    /** The home note's pitch. */
    private double home;

    /** The home note music started with, which key changes come back to. */
    private double firstHome;

    /** The scale's place in the harmony genre's list. */
    private int scaleIndex;

    /** Bars each chord lasts, which doubles when the tempo does. */
    private int barsPerChord;

    /** Bars the tune's motif takes. */
    private int leadSpan;

    /** Bars since the chords last started over. */
    private int chordBar;

    /** Every theme so far, newest last. */
    private final List<Theme> themes = new ArrayList<>();

    /** The theme playing. */
    private Theme theme;

    /** Themes made so far, for naming them. */
    private int made;

    /** The phrase the latest theme was made for. */
    private long madeAt;

    /** The phrase playing. */
    private Phrase phrase;

    /** The next bar's place in the phrase. */
    private int position;

    /** The notes of a phrase's bars written so far, by their place in it. */
    private final Map<Integer, List<Note>> notes = new HashMap<>();

    /** The phrase they are from. */
    private Phrase notesFor;

    /** The energy at the end of the last phrase. */
    private double energy;

    /** The change of genre under way, or null. */
    private Blend blend;

    /** The next step of it. */
    private int blendStep;

    /** Bars written so far. */
    private long bar;

    /** Beats written so far. */
    private double beats;

    /** Phrases started so far. */
    private long phrases;

    /** The bar music last started from silence. */
    private long startedAt;

    /** Whether it is silent. */
    private boolean resting;

    /** Bars of silence left, when it isn't silent for good. */
    private int restLeft;

    /** Whether the last phrase wound down, so silence is next. */
    private boolean woundDown;

    /** Whether it is on its way out, because other music is fading in over it. */
    private boolean leaving;

    /** The target the current phrase was made for. */
    private Target madeFor;

    /** The genre a crossfade should start, until it is taken. */
    private Genre crossfade;

    /** The genre to start once this music has ended, until it is taken. */
    private Genre segue;

    /** Whether its last chord has rung, after which it stays silent. */
    private boolean ended;

    /** Whether it follows an ending, so it comes in at once instead of fading in. */
    @Getter private final boolean entrance;

    /** Whether nothing of an entrance has been written yet. */
    private boolean entering;

    /** Whether a new band is still coming in one by one after another band's ending. */
    private boolean gathering;

    /** The latest decisions, newest first. */
    private final Deque<Decision> decisions = new ArrayDeque<>();

    /**
     * Start composing.
     *
     * @param library The genres.
     * @param seed Decides everything the target doesn't.
     * @param target What the music should be.
     */
    public Composer(@NonNull GenreLibrary library, long seed, @NonNull Target target) {
        this.library = library;
        this.seed = seed;
        this.target = target;
        entrance = false;
        resting = target.silent();
        if (!resting) {
            start("the music begins");
        }
    }

    /** Make the music a crossfade brings in: a new genre with the old key, tune and history. */
    private Composer(Composer old, Genre to, boolean entrance) {
        this.entrance = entrance;
        entering = entrance;
        library = old.library;
        seed = old.seed;
        target = old.target;
        controls = old.controls;
        bar = old.bar;
        phrases = old.phrases;
        made = old.made;
        startedAt = bar;
        home = old.home;
        firstHome = home;
        // Unless there is a fight on, the new band starts easy and builds over its first phrase
        energy = Math.max(0, target.energy() - (entrance && !hurried() ? EASED : 0));
        decisions.addAll(old.decisions);
        settle(to);
        scaleIndex = nearestScale(to, old.scale());
        keepTheme = true;
        final double ratio = Blend.ratio(old.bpm, to);
        bpm = ratio == 0 ? to.tempo() : old.bpm * ratio;
        bpmGoal = within(to, bpm);
        if (entrance && !hurried()) {
            bpm = bpmGoal * SLOWER;
        }
        final int slots = to.beats() * Motif.PER_BEAT;
        for (Theme known : old.themes) {
            final boolean usable =
                    known.chords.size() > 1
                            && known.chords.stream().allMatch(root -> root < scale().size());
            final List<Integer> chords =
                    usable && to.loopLength() > 1 && !to.cadence() && to.forms().isEmpty()
                            ? known.chords
                            : chordsFor(known.name);
            final Theme copy = known.within(slots, chords);
            themes.add(copy);
            if (known == old.theme) {
                theme = copy;
            }
        }
    }

    // What to aim for

    /**
     * Change what the music should be. It answers from the next bar.
     *
     * @param wanted What it should be. An unknown genre is ignored.
     */
    public void setTarget(@NonNull Target wanted) {
        target =
                library.genres().containsKey(wanted.genre())
                        ? wanted
                        : new Target(
                                target.genre(), wanted.energy(), wanted.tension(), wanted.silent());
    }

    /**
     * Change how the composer works.
     *
     * @param changed The settings.
     */
    public void setControls(@NonNull Controls changed) {
        controls = changed;
    }

    /**
     * Use genres that were read again. Those in use are swapped for their new versions.
     *
     * @param changed The genres.
     */
    public void setLibrary(@NonNull GenreLibrary changed) {
        library = changed;
        if (genre == null) {
            return;
        }
        genre = changed.genres().getOrDefault(genre.id(), genre);
        harmony = changed.genres().getOrDefault(harmony.id(), harmony);
        sources.replaceAll((role, source) -> changed.genres().getOrDefault(source.id(), source));
        playing.keySet().removeIf(role -> !hasPart(role));
        scaleIndex = Math.min(scaleIndex, harmony.scales().size() - 1);
        cutShort("the genre files changed");
    }

    /** Change to a new theme at the next bar line that allows it. */
    public void askForContrast() {
        if (phrase != null && !phrase.silent()) {
            theme = invent(theme);
            cutShort("asked for a new theme");
        }
    }

    // Writing bars

    /**
     * Write the next bar.
     *
     * @return The bar, with its notes.
     */
    public Bar next() {
        if (phrase == null || position >= phrase.bars()) {
            begin();
        } else {
            reconsider();
        }
        final Bar written = write(position);
        ++position;
        ++bar;
        beats += written.beats();
        bpm = phrase.tempo(position - 1);
        return written;
    }

    /**
     * What the rest of the phrase would be if nothing changed.
     *
     * @return The bars not yet written.
     */
    public List<Bar> draft() {
        final List<Bar> draft = new ArrayList<>();
        double start = beats;
        for (int i = position; phrase != null && i < phrase.bars(); ++i) {
            final Bar drafted = write(i);
            draft.add(
                    new Bar(
                            bar + i - position,
                            start,
                            drafted.phrase(),
                            i,
                            drafted.phraseBars(),
                            drafted.beats(),
                            drafted.bpm(),
                            drafted.home(),
                            drafted.scale(),
                            drafted.chord(),
                            drafted.energy(),
                            drafted.tension(),
                            drafted.theme(),
                            drafted.section(),
                            drafted.sources(),
                            drafted.mix(),
                            drafted.notes()));
            start += drafted.beats();
        }
        return draft;
    }

    private Bar write(int at) {
        return new Bar(
                bar,
                beats,
                phrase.number(),
                at,
                phrase.bars(),
                phrase.beats(),
                phrase.tempo(at) * phrase.push(at) * controls.tempoScale(),
                phrase.home(),
                phrase.scale(at),
                phrase.chord(at),
                phrase.silent() ? 0 : phrase.energy(at),
                phrase.tension(),
                phrase.silent() ? "" : phrase.theme().name,
                phrase.silent() ? "" : phrase.section().label,
                phrase.silent() ? Map.of() : phrase.sources(),
                mix(at),
                notes(at));
    }

    /** A bar's notes, written once though every bar before it drafts it again. */
    private List<Note> notes(int at) {
        if (notesFor != phrase) {
            notes.clear();
            notesFor = phrase;
        }
        return notes.computeIfAbsent(at, place -> PartWriter.write(phrase, place));
    }

    private List<Mix> mix(int at) {
        if (phrase.silent()) {
            return List.of();
        }
        return phrase.layers().stream()
                .map(
                        layer ->
                                new Mix(
                                        layer.role(),
                                        layer.genre(),
                                        layer.level(at),
                                        layer.level(at + 1.0),
                                        phrase.tone(layer, at),
                                        phrase.tone(layer, at + 1.0)))
                .toList();
    }

    /** Whether the music has yet to come down to a much lower energy, from the next phrase. */
    private boolean calming;

    /** Whether this phrase comes down, so parts leave it one after another. */
    private boolean falling;

    /** Whether what is wanted has moved too far to wait for the phrase to end. */
    private boolean jumped() {
        return madeFor != null
                && (Math.abs(target.energy() - madeFor.energy()) >= JUMP
                        || Math.abs(target.tension() - madeFor.tension()) >= JUMP
                        || target.silent() != madeFor.silent());
    }

    /** Looks at the target between bars, and cuts the phrase short if it has jumped. */
    private void reconsider() {
        if (target.equals(madeFor)) {
            return;
        }
        if (phrase.silent()) {
            // Nothing is playing, so nothing has to be finished
            if (!target.silent() && (jumped() || !target.genre().equals(madeFor.genre()))) {
                begin();
            }
            return;
        }
        if (jumped()) {
            cutShort(target.silent() ? "silence is wanted" : "the energy or tension jumped");
        } else if (!target.genre().equals(madeFor.genre())) {
            cutShort("the genre changed");
        }
    }

    /** Ends the phrase within two bars, changing the layers at once if the energy jumped. */
    private void cutShort(String why) {
        if (phrase == null || phrase.silent() || position == 0) {
            madeFor = target;
            return;
        }
        final int bars = Math.min(phrase.bars(), position % 2 == 0 ? position + 2 : position + 1);
        // The chords go on from where the phrase really ends
        chordBar -= phrase.bars() - bars;
        final boolean louder = jumped() && target.energy() - madeFor.energy() >= JUMP;
        calming = !target.silent() && madeFor.energy() - target.energy() >= JUMP;
        // A new genre alone comes in gradually, so the energy stays where it was going
        Phrase.PhraseBuilder changed = phrase.toBuilder().bars(bars).building(false);
        if (target.silent()) {
            changed = phrase.toBuilder().bars(bars).building(false).ending(true);
        } else if (jumped() && !calming) {
            hold();
            ceiling = MOST;
            sitsOut.clear();
            section = Section.GROOVE;
            sectionPhrases = 0;
            chooseRoles(target.energy(), true, "a sudden change");
            energy = target.energy();
            changed.section(section)
                    .energyTo(energy)
                    .layers(layers(louder, position, bars - position))
                    .sources(playingSources())
                    .tension(target.tension());
        }
        phrase = changed.build();
        madeFor = target;
        decide("Phrase", "ends after bar " + bars + " of " + phrase.planned(), why, List.of());
        if (louder) {
            decide("Accent", "hit on the next beat", why, List.of());
        }
    }

    // Phrases

    private void begin() {
        final boolean jump = jumped() || calming;
        calming = false;
        madeFor = target;
        if (segue != null || ended) {
            ended = true;
            rest();
            return;
        }
        if (resting) {
            if (target.silent() || restLeft > 0 && !jump) {
                rest();
                return;
            }
            start(jump ? "wanted at once" : "the silence is over");
        } else if (woundDown) {
            woundDown = false;
            resting = true;
            final double barSeconds = genre.beats() * MINUTE / bpm;
            restLeft =
                    target.silent() || jump
                            ? 0
                            : (int) Math.ceil(controls.gapSeconds() / barSeconds);
            playing.clear();
            blend = null;
            if (target.silent() || restLeft > 0) {
                rest();
                return;
            }
            start("the silence is over");
        }
        ++phrases;
        final boolean promised = phrase != null && phrase.building();
        if (target.silent() || !leaving && !promised && timeForAGap()) {
            windDown(
                    target.silent()
                            ? "silence is wanted"
                            : String.format(
                                    Locale.ROOT,
                                    "it has played for %.0f minutes, so it takes a rest",
                                    controls.playMinutes()));
            return;
        }
        final double before = energy;
        if (jump) {
            ceiling = MOST;
        }
        final Blend.Step step = blendStep();
        if (segue != null) {
            end();
            return;
        }
        falling = jump && energy - target.energy() >= JUMP;
        final Section last = section;
        chooseSection(jump);
        final double raised = section == Section.LIFT ? LIFTED : 0;
        final double aim = Math.min(ceiling, Math.min(MOST, wander() + raised));
        ceiling = Math.min(MOST, ceiling + BUILD);
        if (step != null) {
            take(step);
        } else {
            chooseScale();
            // Coming down to a new tune would sound like another piece
            keepTheme |= falling;
            chooseTheme();
        }
        chooseRests(jump, aim);
        final boolean turned =
                section != last && (section == Section.BREAK || last == Section.BREAK);
        chooseRoles(
                aim,
                jump || step != null || turned,
                blend == null ? "energy" : "the genre is changing");
        final boolean cut = blend != null && blend.way() == Way.CUT;
        finishBlend();
        final int length = blend == null && step == null ? length(aim) : BLEND_BARS;
        energy = aim;
        final boolean lift =
                section == Section.LIFT && last != Section.LIFT || jump && aim > before;
        // Only a drop or a fight arrives all at once
        gathering = entering && !hurried();
        final boolean immediate =
                cut
                        || entering
                        || jump && aim > before
                        || last == Section.BREAK && section != Section.BREAK;
        entering = false;
        make(length, before, aim, lift, immediate);
        falling = false;
        startCrossfade();
    }

    /** One bar in which everyone lands on the home chord and lets it ring. */
    private void end() {
        section = Section.END;
        make(1, energy, energy, false, false);
        final Chord last = new Chord(HOME, harmony.chordSize());
        phrase =
                phrase.toBuilder()
                        .chords(List.of(last))
                        .layers(phrase.layers().stream().filter(l -> l.levelFrom() > GONE).toList())
                        .build();
        decide("Ending", "one last chord", segue.name() + " comes next", List.of());
    }

    /** Whether kettledrums play, which mark where the music arrives instead of keeping a beat. */
    private boolean orchestral() {
        final Genre source = playingSources().get(Role.KICK);
        return source != null && source.parts().get(Role.KICK).style() == Style.TIMPANI;
    }

    /**
     * Whether the next phrase lifts, if nothing changes before then. It uses the same roll of the
     * dice as choosing that phrase will, so a build always leads to something.
     */
    private boolean willLift() {
        return genre.family() == Family.THEME
                && harmony.forms().isEmpty()
                && orchestral()
                && section != Section.LIFT
                && blend == null
                && !leaving
                && ceiling >= target.energy()
                && Rand.of(seed, "section", phrases + 1).nextDouble() < LIFTS;
    }

    private int length(double aim) {
        return section == Section.BREAK && aim >= 7 ? BLEND_BARS : harmony.phraseBars();
    }

    /** Decides what the next phrase does, from what the last ones did. */
    private void chooseSection(boolean jump) {
        final Section last = section;
        final double chance = Rand.of(seed, "section", phrases).nextDouble();
        final boolean settled = blend == null && !jump && !leaving && ceiling >= target.energy();
        if (settled && insideForm() && section != Section.STOP) {
            ++sectionPhrases;
            return;
        }
        if (!settled) {
            section = Section.GROOVE;
        } else if (section == Section.BREAK || section == Section.STOP) {
            section = Section.LIFT;
        } else if (!harmony.forms().isEmpty()
                && target.energy() >= BREAKS
                && Rand.of(seed, "stop-time", phrases).nextDouble() < STOP_TIME) {
            section = Section.STOP;
        } else {
            section =
                    switch (genre.family()) {
                        case LOOP -> loopSection(chance);
                        case SONG -> songSection(chance);
                        case THEME, SOLO -> chance < LIFTS ? Section.LIFT : Section.GROOVE;
                        case PROCESS -> Section.GROOVE;
                    };
        }
        sectionPhrases = section == last ? sectionPhrases + 1 : 1;
        if (section != last && settled) {
            decide("Section", section.label, "after a " + last.label, List.of());
        }
    }

    private Section loopSection(double chance) {
        if (section == Section.LIFT) {
            return chance < 0.6 ? Section.GROOVE : Section.LIFT;
        }
        final boolean ripe = target.energy() >= BREAKS && chance < 0.35 * (sectionPhrases - 1);
        return ripe ? Section.BREAK : Section.GROOVE;
    }

    private Section songSection(double chance) {
        if (section == Section.LIFT) {
            if (sectionPhrases < 2 && chance < 0.4) {
                return Section.LIFT;
            }
            return target.energy() >= BREAKS && chance > 0.8 ? Section.BREAK : Section.GROOVE;
        }
        return chance < 0.55 * sectionPhrases ? Section.LIFT : Section.GROOVE;
    }

    /** Leaves some parts out for a phrase, so that it isn't always the same players. */
    private void chooseRests(boolean jump, double aim) {
        sitsOut.clear();
        if (jump || blend != null) {
            return;
        }
        if (section == Section.BREAK) {
            sitsOut.addAll(
                    genre.family() == Family.LOOP
                            ? List.of(Role.KICK, Role.BASS, Role.SNARE)
                            : List.of(Role.KICK, Role.ARP, Role.LEAD));
            return;
        }
        if (aim < LOUD && section != Section.LIFT && tired()) {
            sitsOut.add(Role.LEAD);
        }
        if (genre.family() == Family.LOOP && section == Section.GROOVE && aim >= BREAKS) {
            final Random random = Rand.of(seed, "rotate", phrases / 2);
            sitsOut.add(ROTATED.get(random.nextInt(ROTATED.size())));
        }
    }

    /** Parts a loop can do without for a while. */
    private static final List<Role> ROTATED = List.of(Role.ARP, Role.KEYS, Role.PERC, Role.PAD);

    /** Whether the tune has played long enough that leaving it out for a phrase helps. */
    private boolean tired() {
        final int phrasesPlayed = playing.getOrDefault(Role.LEAD, 0);
        final double odds = Math.min(0.75, 0.25 * (phrasesPlayed - 1));
        return Rand.of(seed, "tune rests", phrases).nextDouble() < odds;
    }

    /** Fills in a phrase from the state. */
    private void make(int length, double from, double to, boolean lift, boolean immediate) {
        hold();
        final Treatment treatment = treatment();
        final List<Chord> chords = new ArrayList<>();
        for (int i = 0; i < length; ++i) {
            final int at = (chordBar + i) / barsPerChord % theme.chords.size();
            chords.add(chord(at));
        }
        final boolean building = section != Section.END && willLift();
        if (building) {
            // The chord that most wants to be followed by home
            chords.set(length - 1, new Chord(DOMINANT, harmony.chordSize()));
            decide("Build", "a roll and a swell", "the next phrase lifts", List.of());
        } else {
            surprise(chords, length);
        }
        final int formBars = formBars();
        final int formBar = formBars == 0 ? 0 : chordBar % formBars;
        chordBar += length;
        phrase =
                Phrase.builder()
                        .seed(seed)
                        .number(phrases)
                        .firstBar(bar)
                        .bars(length)
                        .planned(length)
                        .beats(harmony.beats())
                        .bpm(bpm)
                        .bpmGoal(bpmGoal)
                        .home(home)
                        .scale(scale())
                        .theme(theme)
                        .treatment(treatment)
                        .chords(List.copyOf(chords))
                        .leadSpan(leadSpan)
                        .energyFrom(lift ? to : from)
                        .energyTo(to)
                        .tension(target.tension())
                        .lift(lift)
                        .building(building)
                        .orchestral(orchestral())
                        .section(section)
                        .changing(blend != null)
                        .formBar(formBar)
                        .formBars(formBars)
                        .expression(harmony.expression())
                        .layers(layers(immediate, 0, length))
                        .sources(playingSources())
                        .build();
        position = 0;
        final boolean tune = playing.containsKey(Role.LEAD);
        theme.heard(bar, length, tune);
        theme.plays += tune ? 1 : 0;
    }

    private Chord chord(int at) {
        return Harmony.chord(
                theme.chords,
                at,
                harmony.chordSize() + (target.tension() >= 9 ? 1 : 0),
                harmony,
                scale(),
                Rand.of(seed, "borrow", theme.name, at));
    }

    /** Bars in the genre's form, or 0 if it has none. */
    private int formBars() {
        return harmony.forms().isEmpty() ? 0 : theme.chords.size() * barsPerChord;
    }

    /** Whether the form has more to go, so nothing about it should change yet. */
    private boolean insideForm() {
        return formBars() > 0 && chordBar % formBars() != 0;
    }

    /** Now and then a phrase that should end at home goes somewhere sadder instead. */
    private void surprise(List<Chord> chords, int length) {
        final boolean could =
                harmony.borrowing() == Borrowing.CLASSICAL
                        && scale().size() == Scale.SEVEN
                        && blend == null
                        && !target.silent()
                        && theme.plays > 1
                        && chords.getLast().root() == HOME
                        && length > 1
                        && chords.get(length - 2).dominant();
        if (could && Rand.of(seed, "surprise", phrases).nextDouble() < SURPRISES) {
            chords.set(length - 1, new Chord(SUBMEDIANT, harmony.chordSize()));
            decide("Cadence", "a surprise", "the ending is expected by now", List.of());
        }
    }

    /** Notes where each layer has got to, so the next phrase can go on from there. */
    private void hold() {
        if (phrase == null || phrase.silent()) {
            return;
        }
        held.clear();
        for (Layer layer : phrase.layers()) {
            final double level = layer.level(position);
            final double open = layer.open(position);
            if (level > GONE) {
                held.put(
                        layer.key(),
                        new Layer(
                                layer.role(),
                                layer.genre(),
                                layer.stretch(),
                                0,
                                1,
                                level,
                                level,
                                open,
                                open));
            }
        }
    }

    /**
     * Works out every layer: those that should play come in or stay, and the rest fade out.
     *
     * @param immediate Whether new layers come in at once.
     * @param start The bar of the phrase fades start at.
     * @param length The bars there are for them.
     * @return The layers.
     */
    private List<Layer> layers(boolean immediate, int start, int length) {
        final List<Layer> layers = new ArrayList<>();
        final Set<String> wanted = new HashSet<>();
        playingSources()
                .forEach(
                        (role, source) -> {
                            final Layer now = held.get(role + "/" + source.id());
                            final Layer layer =
                                    entering(role, source, now, immediate, start, length);
                            wanted.add(layer.key());
                            layers.add(layer);
                        });
        final List<Role> leavers =
                held.values().stream()
                        .map(Layer::role)
                        .filter(role -> falling && !playing.containsKey(role))
                        .distinct()
                        .sorted(Comparator.comparingInt(LEAVING::indexOf))
                        .toList();
        for (Layer old : held.values()) {
            if (wanted.contains(old.key())) {
                continue;
            }
            final boolean swapped =
                    Blend.LOWS.contains(old.role()) && playing.containsKey(old.role());
            if (swapped || immediate && old.role().isDrum()) {
                continue;
            }
            final Genre next = playing.containsKey(old.role()) ? sources.get(old.role()) : null;
            final boolean quick = old.role().isDrum() || clashes(old, next);
            final int bars = Math.max(1, Math.min(length, quick ? HANDOVER : 4));
            // All leaving together would sound like a cut
            final int turn = leavers.indexOf(old.role());
            final int wait = turn < 1 ? 0 : turn * (length - bars) / (leavers.size() - 1);
            layers.add(
                    new Layer(
                            old.role(),
                            old.genre(),
                            stretches.getOrDefault(old.genre().id(), 1.0),
                            start + wait,
                            bars,
                            old.levelFrom(),
                            0,
                            old.openFrom(),
                            MUFFLED));
        }
        return List.copyOf(layers);
    }

    /** Whether two versions of a part would hit chords in different rhythms if both played. */
    private static boolean clashes(Layer old, Genre next) {
        return next != null
                && next != old.genre()
                && old.genre().parts().get(old.role()).style() == Style.STABS
                && next.parts().get(old.role()).style() == Style.STABS;
    }

    /** Whether what is wanted is too urgent for a slow start. */
    private boolean hurried() {
        return target.energy() >= LOUD;
    }

    /** Who starts a band that comes in one by one. */
    private Role opener() {
        return STARTERS.stream()
                .filter(playing::containsKey)
                .findFirst()
                .orElseGet(() -> playing.keySet().iterator().next());
    }

    private Layer entering(
            Role role, Genre source, Layer now, boolean immediate, int start, int length) {
        // A kick or bass that takes over from another can't fade, or the beat would sag
        final boolean swaps =
                now == null
                        && Blend.LOWS.contains(role)
                        && held.values().stream().anyMatch(old -> old.role() == role);
        final double level = now == null ? 0 : now.levelFrom();
        final double open = now == null ? MUFFLED : now.openFrom();
        final int bars = role.isDrum() ? 2 : 4;
        // While the tempo slides, new drums wait until it has nearly settled
        final boolean sliding = role.isDrum() && Math.abs(bpmGoal / bpm - 1) > SLIDING;
        if (gathering && length > GATHER) {
            if (role == opener()) {
                return new Layer(role, source, 1, start, GATHER * 2, GENTLE, 1, 1, 1);
            }
            final int joins = JOINERS.contains(role) ? 1 : GATHER;
            return new Layer(role, source, 1, start + joins, GATHER, 0, 1, 1, 1);
        }
        final boolean clash =
                now == null
                        && held.values().stream()
                                .anyMatch(old -> old.role() == role && clashes(old, source));
        final int wait = now == null && !swaps && !immediate && (sliding || clash) ? HANDOVER : 0;
        return new Layer(
                role,
                source,
                stretches.getOrDefault(source.id(), 1.0),
                start + Math.min(wait, length - 1),
                Math.max(1, Math.min(length, bars)),
                immediate || swaps ? 1 : level,
                1,
                immediate ? 1 : open,
                1);
    }

    /** Starts from silence: a new key, and a new theme or one that has faded. */
    private void start(String why) {
        final Random random = Rand.of(seed, "start", bar);
        resting = false;
        blend = null;
        startedAt = bar;
        settle(library.genres().getOrDefault(target.genre(), first()));
        home = LOWEST_HOME + random.nextInt((int) Scale.OCTAVE);
        firstHome = home;
        bpm = genre.tempoLow() + random.nextDouble() * (genre.tempoHigh() - genre.tempoLow());
        bpmGoal = bpm;
        energy = target.energy();
        madeFor = target;
        playing.clear();
        held.clear();
        section = Section.GROOVE;
        sectionPhrases = 0;
        // Combat can't wait for a slow build
        ceiling = target.energy() >= LOUD ? MOST : QUIET;
        energy = Math.min(energy, ceiling);
        chordBar = 0;
        final int slots = genre.beats() * Motif.PER_BEAT;
        final List<Theme> faded =
                themes.stream()
                        .filter(known -> known.plays > 0 && known.peak() > 0.5)
                        .sorted((a, b) -> Double.compare(a.familiarity(bar), b.familiarity(bar)))
                        .toList();
        if (!faded.isEmpty() && random.nextDouble() < 0.4) {
            final Theme known = faded.getFirst();
            theme = known.within(slots, chordsFor(known.name));
            themes.set(themes.indexOf(known), theme);
            decide(
                    "Start",
                    genre.name() + " with theme " + theme.name,
                    why + "; an old theme",
                    List.of());
        } else {
            theme = invent(null);
            decide("Start", genre.name() + " with theme " + theme.name, why, List.of());
        }
        themes.replaceAll(
                known -> known == theme ? known : known.within(slots, chordsFor(known.name)));
    }

    private Genre first() {
        return library.genres().values().iterator().next();
    }

    /** Takes everything from one genre. */
    private void settle(Genre to) {
        genre = to;
        harmony = to;
        sources.clear();
        stretches.clear();
        to.parts().keySet().forEach(role -> sources.put(role, to));
        scaleIndex = to.scaleFor(target.tension());
        barsPerChord = to.barsPerChord();
        leadSpan = to.melodyBars();
    }

    private void rest() {
        ++phrases;
        --restLeft;
        held.clear();
        phrase =
                Phrase.builder()
                        .seed(seed)
                        .number(phrases)
                        .firstBar(bar)
                        .bars(1)
                        .planned(1)
                        .beats(genre == null ? 4 : genre.beats())
                        .bpm(bpm == 0 ? MINUTE : bpm)
                        .bpmGoal(bpm == 0 ? MINUTE : bpm)
                        .home(home)
                        .scale(genre == null ? Scale.named("major") : scale())
                        .chords(List.of(new Chord(HOME, 2)))
                        .silent(true)
                        .sources(Map.of())
                        .build();
        position = 0;
        madeFor = target;
    }

    private boolean timeForAGap() {
        final double seconds = (bar - startedAt) * genre.beats() * MINUTE / bpm;
        return controls.gaps()
                && blend == null
                && target.energy() <= 5
                && seconds >= controls.playMinutes() * MINUTE;
    }

    /** One last phrase that parts leave one by one, ending at home. */
    private void windDown(String why) {
        final double before = energy;
        section = Section.GROOVE;
        sitsOut.clear();
        final int length = target.silent() ? BLEND_BARS : OUTRO;
        make(length, before, Math.min(energy, 1), false, false);
        energy = Math.min(energy, 1);
        final List<Chord> chords = new ArrayList<>(phrase.chords());
        chords.set(length - 1, new Chord(HOME, harmony.chordSize()));
        final List<Layer> going =
                phrase.layers().stream()
                        .sorted(Comparator.comparingInt(layer -> LEAVING.indexOf(layer.role())))
                        .toList();
        final List<Layer> layers = new ArrayList<>();
        for (int i = 0; i < going.size(); ++i) {
            final Layer layer = going.get(i);
            final int start = i * (length - 2) / going.size();
            // The last to leave takes all the time that is left
            final int bars = i == going.size() - 1 ? length - start : 2;
            final double open = layer.openFrom();
            layers.add(
                    new Layer(
                            layer.role(),
                            layer.genre(),
                            layer.stretch(),
                            start,
                            bars,
                            layer.levelFrom(),
                            0,
                            open,
                            MUFFLED));
        }
        phrase =
                phrase.toBuilder()
                        .chords(chords)
                        .treatment(Treatment.THIN)
                        .ending(true)
                        .layers(List.copyOf(layers))
                        .build();
        woundDown = true;
        decide("Wind down", "parts leave one by one, then silence", why, List.of());
    }

    // Energy

    /** Where the energy should be, with a slow drift of its own when nothing changes. */
    private double wander() {
        if (!controls.wander() || blend != null) {
            return target.energy();
        }
        final double drift = Rand.of(seed, "wander", phrases / 2).nextDouble() * 2 - 1;
        return Math.max(0, Math.min(10, target.energy() + drift));
    }

    private boolean hasPart(Role role) {
        final Genre source = sources.get(role);
        return source != null && source.parts().containsKey(role);
    }

    private Map<Role, Genre> playingSources() {
        final Map<Role, Genre> on = new EnumMap<>(Role.class);
        playing.keySet().stream()
                .filter(this::hasPart)
                .forEach(role -> on.put(role, sources.get(role)));
        return on;
    }

    /** Chooses who plays, near the energy each part is made for, without changing too much. */
    private void chooseRoles(double aim, boolean free, String why) {
        final List<Role> open = new ArrayList<>();
        for (Role role : Role.values()) {
            if (hasPart(role)) {
                open.add(role);
            }
        }
        final Set<Role> now = EnumSet.noneOf(Role.class);
        playing.keySet().stream().filter(open::contains).forEach(now::add);
        final Random random = Rand.of(seed, "roles", phrases, position);
        final double[] whims = random.doubles(Role.values().length, -0.15, 0.15).toArray();
        Set<Role> best = null;
        double bestCost = Double.MAX_VALUE;
        for (int mask = 0; mask < 1 << open.size(); ++mask) {
            final Set<Role> tried = EnumSet.noneOf(Role.class);
            for (int i = 0; i < open.size(); ++i) {
                if ((mask >> i & 1) == 1) {
                    tried.add(open.get(i));
                }
            }
            final double cost = rolesCost(tried, now, open, aim, free) + whims(tried, whims);
            if (cost < bestCost) {
                bestCost = cost;
                best = tried;
            }
        }
        final List<String> moves = new ArrayList<>();
        for (Role role : Role.values()) {
            final boolean on = best.contains(role);
            if (on != playing.containsKey(role)) {
                moves.add((on ? "+" : "-") + label(role));
            }
            if (on) {
                playing.merge(role, 1, Integer::sum);
            } else {
                playing.remove(role);
            }
        }
        if (!moves.isEmpty()) {
            final String aimed = String.format(Locale.ROOT, "%s, now %.1f", why, aim);
            decide("Layers", String.join(" ", moves), aimed, List.of());
        }
    }

    private static double whims(Set<Role> roles, double[] whims) {
        return roles.stream().mapToDouble(role -> whims[role.ordinal()]).sum();
    }

    private double rolesCost(
            Set<Role> tried, Set<Role> now, List<Role> open, double aim, boolean free) {
        double cost = 0;
        int changes = 0;
        for (Role role : open) {
            final boolean on = tried.contains(role);
            final Boolean forced = controls.forced().get(role);
            final Part part = sources.get(role).parts().get(role);
            final double outside = part.outside(aim);
            if (forced != null) {
                cost += forced == on ? 0 : 1000;
            } else if (on) {
                cost += outside + (sitsOut.contains(role) ? RESTING : 0);
            } else if (outside == 0) {
                cost += Math.min(2, 0.5 + Math.min(aim - part.from(), part.to() - aim));
            }
            if (on != now.contains(role)) {
                ++changes;
                cost += 0.25;
                if (!free && forced == null && !on && playing.getOrDefault(role, 0) < STAY) {
                    cost += 100;
                }
            }
        }
        if (!free && !now.isEmpty()) {
            cost += 100.0 * Math.max(0, changes - CHANGES);
        }
        if (!now.isEmpty() && tried.stream().noneMatch(now::contains)) {
            // Something always carries over
            cost += 50;
        }
        if (tried.stream().allMatch(Role::isDrum)) {
            cost += 5;
        }
        return cost;
    }

    // Themes

    private Scale scale() {
        return harmony.scales().get(scaleIndex);
    }

    private List<Integer> chordsFor(String name) {
        return Harmony.progression(Rand.of(seed, "chords", name, harmony.id()), harmony, scale());
    }

    /** Makes a theme: new chords, and the best of many motifs tried over them. */
    private Theme invent(Theme parent) {
        ++made;
        madeAt = phrases;
        final String name = name(made);
        final Random random = Rand.of(seed, "theme", made);
        final boolean keepChords = parent != null && random.nextDouble() < 0.15;
        List<Integer> found = keepChords ? parent.chords : chordsFor(name);
        for (int i = 0; i < CHORD_TRIES && !keepChords && parent != null; ++i) {
            if (!found.equals(parent.chords)) {
                break;
            }
            found = chordsFor(name + i);
        }
        final List<Integer> chords = found;
        final int slots = harmony.beats() * Motif.PER_BEAT;
        final List<Motif> tries = new ArrayList<>();
        String origin = "invented";
        if (parent == null) {
            for (int i = 0; i < TRIES; ++i) {
                tries.add(Motif.invent(random, slots));
            }
        } else if (themes.stream()
                        .filter(known -> known.motif.starts().equals(parent.motif.starts()))
                        .count()
                >= SHARED_RHYTHM) {
            // Tunes that all move alike are heard as one tune
            for (int i = 0; i < SEARCHES && tries.size() < TRIES; ++i) {
                final Motif tried = Motif.invent(random, slots);
                if (themes.stream()
                        .noneMatch(known -> known.motif.starts().equals(tried.starts()))) {
                    tries.add(tried);
                }
            }
            origin = "with a new rhythm";
        }
        if (tries.isEmpty()) {
            // Also when every rhythm is taken: sharing one is better than no new tune
            tries.add(parent.motif.inverted());
            tries.add(parent.reply);
            for (int i = 0; i < TRIES / 2; ++i) {
                tries.add(parent.motif.sameRhythm(random));
            }
            origin = "from " + parent.name;
        }
        final Motif motif =
                Rand.best(random, tries, tried -> tried.score() - 0.1 * fit(tried, chords));
        final List<Motif> replies = new ArrayList<>(List.of(motif.inverted()));
        for (int i = 0; i < TRIES / 8; ++i) {
            replies.add(motif.sameRhythm(random));
            replies.add(motif.nearbyRhythm(random));
        }
        final Motif reply =
                Rand.best(random, replies, tried -> tried.score() - 0.1 * fit(tried, chords));
        final Theme invented = new Theme(name, origin, motif, reply, chords);
        themes.add(invented);
        if (themes.size() > THEMES) {
            themes.stream()
                    .filter(known -> known != invented && known != theme)
                    .min((a, b) -> Double.compare(a.familiarity(bar), b.familiarity(bar)))
                    .ifPresent(themes::remove);
        }
        return invented;
    }

    /** How badly a motif fits a set of chords, on average. */
    private double fit(Motif motif, List<Integer> chords) {
        int last = 4;
        int before = 0;
        double cost = 0;
        for (int root : chords) {
            final Chord chord = new Chord(root, 3);
            final Motif.Fitted fitted =
                    motif.fit(
                            new Motif.Place(
                                    scale(),
                                    chord,
                                    chord,
                                    last,
                                    0,
                                    9,
                                    Integer.signum(root - before)));
            cost += fitted.cost();
            last = fitted.degrees()[fitted.degrees().length - 1];
            before = root;
        }
        return cost * 4 / chords.size();
    }

    private static String name(int number) {
        final String letter = String.valueOf((char) ('A' + (number - 1) % 26));
        return number > 26 ? letter + (number - 1) / 26 : letter;
    }

    /** Decides whether to go on with the theme, bring one back, or make a new one. */
    private void chooseTheme() {
        if (insideForm()
                || keepTheme
                || blend != null
                || theme.plays == 0 && theme.familiarity(bar) < 0.5) {
            keepTheme = false;
            return;
        }
        final Random random = Rand.of(seed, "next theme", phrases);
        final double known = theme.familiarity(bar);
        final List<Decision.Option> options = new ArrayList<>();
        options.add(
                new Decision.Option(
                        "stay", genre.stay() * (1.3 - known) + random.nextDouble() * 0.25));
        // The longer nothing new has come, the likelier it gets
        final double crowd = themes.size() < 3 ? 1 : 0.5 + (phrases - madeAt) / RESTLESS;
        options.add(
                new Decision.Option(
                        "new", genre.contrast() * known * crowd + random.nextDouble() * 0.25));
        for (Theme old : themes) {
            if (old != theme && old.plays > 0) {
                final double faded = old.peak() - old.familiarity(bar);
                options.add(
                        new Decision.Option(
                                old.name,
                                genre.comeBack() * (known * 0.6 + faded)
                                        + random.nextDouble() * 0.25));
            }
        }
        options.sort((a, b) -> Double.compare(b.score(), a.score()));
        final String picked = options.getFirst().name();
        final String knownText =
                String.format(Locale.ROOT, "%s is %.0f%% known", theme.name, known * 100);
        if ("stay".equals(picked)) {
            decide("Theme", "stay on " + theme.name, knownText, options);
            return;
        }
        if ("new".equals(picked)) {
            changeKey(false);
            theme = invent(theme);
            decide("Theme", "new: " + theme.name + " " + theme.origin, knownText, options);
        } else {
            theme =
                    themes.stream()
                            .filter(old -> old.name.equals(picked))
                            .findFirst()
                            .orElse(theme);
            changeKey(true);
            decide("Theme", "return to " + theme.name, knownText, options);
        }
        chordBar = 0;
        barsPerChord = harmony.barsPerChord();
        // Just arrived, so it is stated plainly
        returned = true;
    }

    /** Moves to a neighboring key for a new theme, or back to the first key for an old one. */
    private void changeKey(boolean back) {
        if (!harmony.modulates()) {
            return;
        }
        final double before = home;
        if (back || home != firstHome) {
            home = firstHome;
        } else {
            home += DOMINANT_KEY;
            if (home >= LOWEST_HOME + Scale.OCTAVE) {
                home -= Scale.OCTAVE;
            }
        }
        if (home != before) {
            decide(
                    "Key",
                    Chord.pitchName(before) + " to " + Chord.pitchName(home),
                    back ? "going home with an old theme" : "a new theme brings a new key",
                    List.of());
        }
    }

    /**
     * Whether the next phrase has to stay on the theme, which is what ties a crossfade together.
     */
    private boolean keepTheme;

    /** Whether the theme just changed, so it should be played as it was made. */
    private boolean returned;

    private Treatment treatment() {
        final boolean plain =
                theme.plays < 2 || returned && theme.plays < WELL_KNOWN || blend != null;
        returned = false;
        if (plain) {
            return Treatment.PLAIN;
        }
        if (theme.familiarity(bar) < 0.6) {
            return Treatment.NEW_ENDING;
        }
        final List<Treatment> bigger =
                List.of(
                        Treatment.ORNAMENT,
                        Treatment.THIN,
                        Treatment.FRAGMENT,
                        Treatment.DOUBLED,
                        Treatment.NEW_ENDING);
        final double busy = target.energy() / 10;
        final Treatment picked =
                Rand.weighted(
                        Rand.of(seed, "treatment", phrases),
                        bigger,
                        treatment ->
                                switch (treatment) {
                                    case THIN -> 1.2 - busy;
                                    case FRAGMENT, ORNAMENT -> 0.3 + busy;
                                    default -> 0.7;
                                });
        decide("Tune", picked.label, theme.name + " is well known", List.of());
        return picked;
    }

    /** Moves one step toward the scale the tension asks for. */
    private void chooseScale() {
        final int wanted = harmony.scaleFor(target.tension());
        if (wanted == scaleIndex) {
            return;
        }
        final boolean darker = wanted > scaleIndex;
        scaleIndex += darker ? 1 : -1;
        decide("Scale", scale().name(), darker ? "tension is up" : "tension is down", List.of());
    }

    // Changing genre

    /** The next step of a change of genre, starting one if a new genre is wanted. */
    private Blend.Step blendStep() {
        final Genre wanted = library.genres().getOrDefault(target.genre(), genre);
        final boolean started = blend != null && blend.to() == wanted;
        if (leaving || !started && wanted == genre && blend == null) {
            return null;
        }
        if (!started) {
            blend = Blend.plan(genre, wanted, bpm, controls.way());
            blendStep = 0;
            decide(
                    "Genre",
                    genre.name() + " to " + wanted.name(),
                    "by " + blend.way().name().toLowerCase(Locale.ROOT),
                    List.of());
            if (blend.way() == Way.CROSSFADE) {
                crossfade = wanted;
                blend = null;
                return null;
            }
            if (blend.way() == Way.SEGUE) {
                segue = wanted;
                blend = null;
                return null;
            }
        }
        return blend.steps().get(blendStep++);
    }

    private void take(Blend.Step step) {
        final Genre to = blend.to();
        final String before = String.format(Locale.ROOT, "%.0f", bpm);
        switch (step) {
            case GROUND -> {
                takeTempo(to);
                takeRoles(to, Blend.GROUND);
            }
            case TOPS -> {
                takeTempo(to);
                takeRoles(to, Blend.TOPS);
            }
            case LOWS -> {
                takeTempo(to);
                takeRoles(to, Blend.BEAT);
            }
            case CHORDS -> {
                takeHarmony(to);
                takeRoles(to, Blend.CHORDS);
            }
            case LEAD -> takeRoles(to, Set.of(Role.LEAD));
            case ALL -> {
                if (blend.way() == Way.CUT) {
                    takeTempo(to);
                }
                takeHarmony(to);
                takeRoles(to, Set.of(Role.values()));
            }
        }
        final String tempo =
                Math.abs(bpmGoal - bpm) > 1
                                || !before.equals(String.format(Locale.ROOT, "%.0f", bpm))
                        ? String.format(Locale.ROOT, "tempo %s to %.0f", before, bpmGoal)
                        : "theme " + theme.name + " carries on";
        decide("Blend", step.label, tempo, List.of());
    }

    private void takeRoles(Genre to, Set<Role> roles) {
        for (Role role : roles) {
            if (to.parts().containsKey(role)) {
                sources.put(role, to);
            } else {
                sources.remove(role);
                playing.remove(role);
            }
        }
    }

    private void takeTempo(Genre to) {
        final double ratio = Blend.nearestRatio(bpm, to);
        bpm *= ratio;
        bpmGoal = within(to, bpm);
        if (ratio != 1) {
            // Older layers keep the speed they had
            sources.values().stream()
                    .map(Genre::id)
                    .distinct()
                    .filter(id -> !id.equals(to.id()))
                    .forEach(id -> stretches.merge(id, ratio, (a, b) -> clampStretch(a * b)));
            stretches.putIfAbsent(genre.id(), clampStretch(ratio));
        }
        stretches.put(to.id(), 1.0);
        if (ratio == 2) {
            // The drums run twice as fast while the chords and tune keep their speed
            barsPerChord *= 2;
            leadSpan = 2;
        } else if (ratio == 0.5) {
            barsPerChord = Math.max(1, barsPerChord / 2);
            leadSpan = 1;
        }
    }

    private static double clampStretch(double stretch) {
        return Math.max(0.5, Math.min(2, stretch));
    }

    private static double within(Genre to, double tempo) {
        return Math.max(to.tempoLow(), Math.min(to.tempoHigh(), tempo));
    }

    /** Takes a genre's scales and chord sizes, keeping the scale if it has it too. */
    private void takeHarmony(Genre to) {
        final Scale now = scale();
        // A form can't take over another genre's chords, nor lend out its own
        final boolean formed =
                harmony != to && !(to.forms().isEmpty() && harmony.forms().isEmpty());
        harmony = to;
        firstHome = home;
        scaleIndex = nearestScale(to, now);
        final int slots = to.beats() * Motif.PER_BEAT;
        if (theme.motif.slots() != slots) {
            final Theme fitted = theme.within(slots, chordsFor(theme.name));
            themes.replaceAll(
                    known -> known == theme ? fitted : known.within(slots, chordsFor(known.name)));
            theme = fitted;
        } else if (formed) {
            final Theme fitted = theme.within(slots, chordsFor(theme.name));
            themes.replaceAll(known -> known == theme ? fitted : known);
            themes.replaceAll(
                    known -> known == fitted ? known : known.within(slots, chordsFor(known.name)));
            theme = fitted;
        }
        if (formed) {
            chordBar = 0;
            barsPerChord = to.barsPerChord();
        }
    }

    /** The scale with the most in common, so a genre doesn't turn minor to major as it arrives. */
    private static int nearestScale(Genre to, Scale now) {
        int best = 0;
        double bestApart = Double.MAX_VALUE;
        for (int i = 0; i < to.scales().size(); ++i) {
            final Scale tried = to.scales().get(i);
            double apart = tried.size() == now.size() ? 0 : Scale.OCTAVE;
            for (int degree = 0; degree < Math.min(tried.size(), now.size()); ++degree) {
                apart += Math.abs(tried.pitch(0, degree) - now.pitch(0, degree));
            }
            if (apart < bestApart) {
                bestApart = apart;
                best = i;
            }
        }
        return best;
    }

    private void finishBlend() {
        if (blend != null && blendStep >= blend.steps().size()) {
            genre = blend.to();
            harmony = genre;
            leadSpan = genre.melodyBars();
            sources.keySet().retainAll(genre.parts().keySet());
            blend = null;
            decide("Genre", "now " + genre.name(), "the change is finished", List.of());
        }
    }

    private void startCrossfade() {
        if (crossfade != null) {
            leaving = true;
        }
    }

    /**
     * Take the music that should come next, once, right after the bar it starts at. It fades in
     * over this music, or if it is an {@link #isEntrance() entrance}, this music is over.
     *
     * @return The new music, or null if none is due.
     */
    public Composer takeCrossfade() {
        if (segue != null && ended) {
            // The wanted genre may have changed again while the chord rang
            final Genre next = library.genres().getOrDefault(target.genre(), segue);
            segue = null;
            return new Composer(this, next, true);
        }
        if (crossfade == null) {
            return null;
        }
        final Genre to = crossfade;
        crossfade = null;
        return new Composer(this, to, false);
    }

    // For looking at

    private static String label(Role role) {
        return role.name().toLowerCase(Locale.ROOT);
    }

    private void decide(String what, String chosen, String why, List<Decision.Option> options) {
        decisions.addFirst(new Decision(bar, what, chosen, why, List.copyOf(options)));
        while (decisions.size() > KEPT) {
            decisions.removeLast();
        }
    }

    /**
     * The latest decisions.
     *
     * @return The decisions, newest first.
     */
    public List<Decision> getDecisions() {
        return List.copyOf(decisions);
    }

    /**
     * The themes there are.
     *
     * @return The themes, oldest first.
     */
    public List<ThemeView> getThemes() {
        final Scale scale = genre == null ? Scale.named("major") : scale();
        return themes.stream()
                .map(
                        known ->
                                new ThemeView(
                                        known.name,
                                        known.origin,
                                        known.chords.stream()
                                                .map(root -> new Chord(root, 3).describe(scale))
                                                .reduce((a, b) -> a + " " + b)
                                                .orElse(""),
                                        known.plays,
                                        known.familiarity(bar),
                                        known == theme && !resting))
                .toList();
    }

    /**
     * What is being changed to, while the genre is changing.
     *
     * @return A description, or an empty string.
     */
    public String describeBlend() {
        if (blend == null) {
            return "";
        }
        return blend.from().name()
                + " to "
                + blend.to().name()
                + " by "
                + blend.way().name().toLowerCase(Locale.ROOT)
                + ", step "
                + blendStep
                + " of "
                + blend.steps().size();
    }

    /**
     * Whether it is silent between pieces.
     *
     * @return True in a gap.
     */
    public boolean isResting() {
        return resting;
    }
}
