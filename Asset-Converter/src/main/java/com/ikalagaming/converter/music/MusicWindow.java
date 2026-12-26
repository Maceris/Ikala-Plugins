package com.ikalagaming.converter.music;

import com.ikalagaming.converter.ConverterPlugin;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.data.IkInt;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.music.MusicPlugin;
import com.ikalagaming.music.compose.Bar;
import com.ikalagaming.music.compose.Controls;
import com.ikalagaming.music.compose.Decision;
import com.ikalagaming.music.compose.Mix;
import com.ikalagaming.music.compose.Target;
import com.ikalagaming.music.compose.ThemeView;
import com.ikalagaming.music.compose.Way;
import com.ikalagaming.music.genre.Genre;
import com.ikalagaming.music.genre.GenreLibrary;
import com.ikalagaming.music.genre.Role;
import com.ikalagaming.music.play.MusicPlayer;
import com.ikalagaming.music.play.MusicView;
import com.ikalagaming.music.play.Rating;
import com.ikalagaming.music.theory.Chord;
import com.ikalagaming.plugins.PluginThreads;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Plays music, steers it by hand and shows what the composer is doing and why. */
@Slf4j
final class MusicWindow extends GuiWindow {
    /** The window's title. */
    static final String WINDOW_NAME = "Music";

    /** The width of the controls. */
    private static final float SIDE = 330;

    /** Where the second column of genres starts. */
    private static final int SIDE_COLUMN = 165;

    /** The height of the timeline. */
    private static final float TIMELINE = 400;

    /** The most energy or tension there is. */
    private static final float MOST = 10;

    /** How many decisions are listed. */
    private static final int LISTED = 40;

    /** A few places and moments, for trying changes quickly. */
    private enum Moment {
        CALM("Calm", 2, 1),
        EXPLORE("Explore", 4, 2),
        TENSE("Tense", 5, 7),
        FIGHT("Fight", 9, 7);

        final String label;
        final double energy;
        final double tension;

        Moment(String label, double energy, double tension) {
            this.label = label;
            this.energy = energy;
            this.tension = tension;
        }
    }

    /** Choices for a role. */
    private static final String[] FORCES = {"Auto", "On", "Off"};

    /** Names of the ways to change genre, in order. */
    private static final String[] WAYS = {
        "Automatic", "Morph", "Bridge", "Crossfade", "End, then start", "Cut"
    };

    /** Hides the window. */
    private final Runnable close;

    private final Timeline timeline = new Timeline();
    private final float[] energy = new float[1];
    private final float[] tension = new float[1];
    private final float[] volume = new float[1];
    private final float[] minutes = new float[1];
    private final float[] silence = new float[1];
    private final float[] tempo = new float[1];
    private final IkInt way = new IkInt(0);
    private final IkInt seed = new IkInt(1);
    private final Map<Role, IkInt> forces = new EnumMap<>(Role.class);

    /** The view the lines of text below are for. */
    private MusicView described;

    /** The parts a genre can have. */
    private static final List<Role> ROLES =
            Arrays.stream(Role.values()).filter(role -> role != Role.FX).toList();

    private String now = "";
    private String detail = "";
    private String wanted = "";
    private Map<Role, String> shares = Map.of();
    private List<String> reasons = List.of();
    private Optional<Decision> change = Optional.empty();

    /** The change last rated, so it isn't asked about again. */
    private Decision rated;

    /** The result of the last work on files. */
    private volatile String fileNews = "";

    /**
     * Make the window.
     *
     * @param close Hides it.
     */
    MusicWindow(@NonNull Runnable close) {
        super(WINDOW_NAME, WindowFlags.NONE);
        this.close = close;
        for (Role role : ROLES) {
            forces.put(role, new IkInt(0));
        }
    }

    /**
     * A role's name for people.
     *
     * @param role The role.
     * @return The name.
     */
    static String label(Role role) {
        return switch (role) {
            case PAD -> "Pad";
            case KEYS -> "Keys";
            case ARP -> "Arp";
            case BASS -> "Bass";
            case LEAD -> "Lead";
            case KICK -> "Kick";
            case SNARE -> "Snare";
            case FX -> "Effects";
            case HATS -> "Hats";
            case PERC -> "Perc";
        };
    }

    @Override
    public void draw(final int width, final int height) {
        setNextWindowPosInMainWindow(40, 40, Condition.FIRST_USE_EVER);
        IkGui.setNextWindowSize(1400, 860, Condition.FIRST_USE_EVER);
        if (IkGui.begin(title, windowOpen, windowFlags)) {
            final Optional<MusicPlayer> player =
                    MusicTool.available() ? MusicPlugin.getPlayer() : Optional.empty();
            if (player.isEmpty()) {
                IkGui.text("The Ikala-Music plugin isn't running.");
            } else {
                contents(player.get());
            }
        }
        IkGui.end();
        if (!windowOpen.get()) {
            windowOpen.set(true);
            close.run();
        }
    }

    private void contents(MusicPlayer player) {
        final MusicView view = player.getView();
        describe(view);
        transport(player, view);
        if (IkGui.beginChild("controls", SIDE, 0, ChildFlags.BORDERS)) {
            target(player);
            genres(player, view);
            changes(player, view);
            layers(player, view);
            composer(player);
            files(player);
        }
        IkGui.endChild();
        IkGui.sameLine();
        if (IkGui.beginChild("view", 0, 0, ChildFlags.NONE)) {
            IkGui.text(now);
            faint(detail);
            final float wide = IkGui.getContentRegionAvailableX();
            timeline.draw(view, player.getBeat(), wide, TIMELINE);
            themes(view);
            decisions(view);
        }
        IkGui.endChild();
    }

    /** Makes the lines of text once for each view, not every frame. */
    private void describe(MusicView view) {
        if (view == described) {
            return;
        }
        if (described == null || described.seed() != view.seed()) {
            seed.set((int) view.seed());
        }
        described = view;
        change = Rating.lastChange(view);
        final var bar = view.played().getLast();
        now = view.resting() ? resting(view) : view.genreName();
        if (!view.blend().isEmpty()) {
            now += "   changing: " + view.blend();
        }
        if (view.fading()) {
            now += "   the old music is fading out";
        }
        detail =
                String.format(
                        Locale.ROOT,
                        "%s %s   %.0f bpm   phrase %d, bar %d of %d   %s   theme %s   energy %.1f"
                                + "   seed %d",
                        Chord.pitchName(bar.home()),
                        bar.scale().name(),
                        bar.bpm(),
                        bar.phrase(),
                        bar.inPhrase() + 1,
                        bar.phraseBars(),
                        bar.section().isEmpty() ? "gap" : bar.section(),
                        bar.theme().isEmpty() ? "none" : bar.theme(),
                        bar.energy(),
                        view.seed());
        shares = shares(bar);
        wanted = change.map(made -> made.chosen() + ", " + made.why()).orElse("");
        reasons = view.decisions().stream().limit(LISTED).map(MusicWindow::reason).toList();
    }

    private static String resting(MusicView view) {
        return view.target().silent()
                ? "Silence, as asked"
                : "Silence for a moment, then it comes back quietly";
    }

    /** Which genres each part comes from, and how far each has faded in or out. */
    private static Map<Role, String> shares(Bar bar) {
        final Map<Role, String> shares = new EnumMap<>(Role.class);
        for (Mix mix : bar.mix()) {
            final long percent = Math.round(mix.levelEnd() * 100);
            final String share =
                    percent == 100 ? mix.genre().name() : mix.genre().name() + " " + percent + "%";
            shares.merge(mix.role(), share, (one, two) -> one + ", " + two);
        }
        return shares;
    }

    private static String reason(Decision made) {
        final StringBuilder text = new StringBuilder(made.why());
        String before = "   scores: ";
        for (Decision.Option option : made.options()) {
            text.append(before)
                    .append(String.format(Locale.ROOT, "%s %.2f", option.name(), option.score()));
            before = ", ";
        }
        return text.toString();
    }

    private void transport(MusicPlayer player, MusicView view) {
        if (IkGui.button(player.isPlaying() ? "Pause###play" : "Play###play", 80, 0)) {
            player.setPlaying(!player.isPlaying());
        }
        IkGui.sameLine();
        if (IkGui.button("New music")) {
            seed.set((int) (System.nanoTime() >>> 12 & 0xFFFFF));
            player.restart(seed.get());
        }
        IkGui.setItemTooltip("Start over with a random seed");
        IkGui.sameLine();
        IkGui.setNextItemWidth(130);
        IkGui.inputInt("Seed", seed);
        IkGui.sameLine();
        if (IkGui.button("Restart")) {
            player.restart(seed.get());
        }
        IkGui.setItemTooltip("Start over with this seed. The same seed starts the same music");
        IkGui.sameLine();
        if (IkGui.button("New theme")) {
            player.askForContrast();
        }
        IkGui.sameLine();
        final boolean silent = view.target().silent();
        if (IkGui.button(silent ? "End silence###silence" : "Wind down###silence")) {
            player.changeTarget(
                    old -> new Target(old.genre(), old.energy(), old.tension(), !silent));
        }
        IkGui.setItemTooltip("Finish the phrase and stop, or start again");
        IkGui.sameLine();
        IkGui.setNextItemWidth(140);
        volume[0] = player.getVolume();
        if (IkGui.sliderFloat("Volume", volume, 0, 1)) {
            player.setVolume(volume[0]);
        }
        if (player.getUnderruns() > 0) {
            IkGui.sameLine();
            faint("Gaps in the audio: " + player.getUnderruns());
        }
    }

    private void target(MusicPlayer player) {
        IkGui.separatorText("What to play");
        final Target target = player.getTarget();
        energy[0] = (float) target.energy();
        if (IkGui.sliderFloat("Energy", energy, 0, MOST)) {
            aim(player, energy[0], target.tension());
        }
        tension[0] = (float) target.tension();
        if (IkGui.sliderFloat("Tension", tension, 0, MOST)) {
            aim(player, target.energy(), tension[0]);
        }
        for (Moment moment : Moment.values()) {
            if (moment != Moment.CALM) {
                IkGui.sameLine();
            }
            if (IkGui.button(moment.label)) {
                aim(player, moment.energy, moment.tension);
            }
        }
    }

    private static void aim(MusicPlayer player, double energy, double tension) {
        player.changeTarget(old -> new Target(old.genre(), energy, tension, old.silent()));
    }

    private void genres(MusicPlayer player, MusicView view) {
        IkGui.separatorText("Genre");
        final String aimed = player.getTarget().genre();
        int column = 0;
        for (Genre genre : player.getLibrary().genres().values()) {
            if (column++ % 2 == 1) {
                IkGui.sameLine(SIDE_COLUMN);
            }
            if (IkGui.radioButton(genre.name(), genre.id().equals(aimed))) {
                player.changeTarget(
                        old -> new Target(genre.id(), old.energy(), old.tension(), old.silent()));
            }
        }
        way.set(view.controls().way().ordinal());
        if (IkGui.combo("Change by", way, WAYS)) {
            final Way picked = Way.values()[way.get()];
            player.changeControls(old -> old.withWay(picked));
        }
    }

    private void changes(MusicPlayer player, MusicView view) {
        if (change.isEmpty()) {
            return;
        }
        IkGui.separatorText("How did it sound?");
        IkGui.textWrapped(wanted);
        if (change.get().equals(rated)) {
            faint("Noted in " + Rating.FILE);
            return;
        }
        rate(player, view, "Seamless", Rating.SEAMLESS);
        IkGui.sameLine();
        rate(player, view, "Fine", Rating.FINE);
        IkGui.sameLine();
        rate(player, view, "Forced", Rating.FORCED);
    }

    private void rate(MusicPlayer player, MusicView view, String label, Rating rating) {
        if (IkGui.button(label)) {
            rated = change.orElse(null);
            work(
                    player,
                    () -> {
                        rating.save(MusicPlugin.folder(), view);
                        return "";
                    });
        }
    }

    private void layers(MusicPlayer player, MusicView view) {
        IkGui.separatorText("Layers");
        if (!IkGui.beginTable("layers", 4, TableFlags.SIZING_FIXED_FIT)) {
            return;
        }
        for (Role role : ROLES) {
            final String source = shares.get(role);
            IkGui.tableNextRow();
            IkGui.tableNextColumn();
            IkGui.alignTextToFramePadding();
            if (source == null) {
                faint(label(role));
            } else {
                IkGui.textColored(Timeline.color(role), label(role));
            }
            IkGui.tableNextColumn();
            IkGui.pushID(role.ordinal());
            IkGui.setNextItemWidth(70);
            final Boolean forced = view.controls().forced().get(role);
            final IkInt choice = forces.get(role);
            choice.set(forced == null ? 0 : forced ? 1 : 2);
            if (IkGui.combo("##force", choice, FORCES)) {
                force(player, role, choice.get());
            }
            IkGui.popID();
            IkGui.tableNextColumn();
            meter(player.getMeter(role), Timeline.color(role));
            IkGui.tableNextColumn();
            faint(source == null ? "" : source);
        }
        IkGui.endTable();
    }

    private static void faint(String text) {
        IkGui.textColored(Timeline.FAINT_TEXT, text);
    }

    private static void meter(float level, int color) {
        final var at = IkGui.getCursorScreenPos();
        final float wide = 56;
        final float y = at.y + 8;
        final var draw = IkGui.getWindowDrawList();
        draw.addRectFilled(at.x, y, at.x + wide, y + 6, Color.rgba(255, 255, 255, 24), 2);
        final float filled = wide * Math.min(1, (float) Math.sqrt(level));
        if (filled > 1) {
            draw.addRectFilled(at.x, y, at.x + filled, y + 6, color, 2);
        }
        IkGui.dummy(wide, 14);
    }

    private static void force(MusicPlayer player, Role role, int choice) {
        player.changeControls(
                old -> {
                    final Map<Role, Boolean> forced = new EnumMap<>(Role.class);
                    forced.putAll(old.forced());
                    if (choice == 0) {
                        forced.remove(role);
                    } else {
                        forced.put(role, choice == 1);
                    }
                    return old.withForced(Map.copyOf(forced));
                });
    }

    private void composer(MusicPlayer player) {
        IkGui.separatorText("Composer");
        final Controls controls = player.getControls();
        if (IkGui.checkbox("Energy wanders", controls.wander())) {
            player.changeControls(old -> old.withWander(!old.wander()));
        }
        IkGui.setItemTooltip("Drift a little by itself while nothing changes");
        IkGui.sameLine();
        if (IkGui.checkbox("Silences", controls.gaps())) {
            player.changeControls(old -> old.withGaps(!old.gaps()));
        }
        IkGui.setItemTooltip("Stop for a while now and then, when energy is 5 or less");
        IkGui.setNextItemWidth(150);
        minutes[0] = (float) controls.playMinutes();
        if (IkGui.sliderFloat("Minutes of music", minutes, 0.5f, 15)) {
            player.changeControls(old -> old.withPlayMinutes(minutes[0]));
        }
        IkGui.setNextItemWidth(150);
        silence[0] = (float) controls.gapSeconds();
        if (IkGui.sliderFloat("Seconds of silence", silence, 5, 180)) {
            player.changeControls(old -> old.withGapSeconds(silence[0]));
        }
        IkGui.setNextItemWidth(150);
        tempo[0] = (float) controls.tempoScale();
        if (IkGui.sliderFloat("Tempo", tempo, 0.6f, 1.5f)) {
            player.changeControls(old -> old.withTempoScale(tempo[0]));
        }
    }

    // Files

    /** Something done with files, off the render thread. */
    @FunctionalInterface
    private interface FileWork {
        String run() throws IOException;
    }

    private void work(MusicPlayer player, FileWork task) {
        PluginThreads.thread(
                        ConverterPlugin.PLUGIN_NAME,
                        "music files",
                        () -> {
                            try {
                                fileNews = task.run();
                            } catch (IOException | RuntimeException e) {
                                log.warn("Music file problem in {}", player.getFolder(), e);
                                fileNews = "Failed: " + e.getMessage();
                            }
                        })
                .start();
    }

    private void files(MusicPlayer player) {
        IkGui.separatorText("Genre files");
        if (IkGui.button("Copy to edit")) {
            work(
                    player,
                    () -> {
                        final int copied = GenreLibrary.copyTo(player.getFolder());
                        return copied + " files copied to " + player.getFolder();
                    });
        }
        IkGui.setItemTooltip(
                "Copy the built-in genres and instruments to a folder, to change them");
        IkGui.sameLine();
        if (IkGui.button("Reload")) {
            work(
                    player,
                    () -> {
                        final List<String> problems = player.reload();
                        return problems.isEmpty() ? "Reloaded" : String.join("\n", problems);
                    });
        }
        IkGui.setItemTooltip("Read the edited files again without stopping the music");
        if (!fileNews.isEmpty()) {
            IkGui.textWrapped(fileNews);
        }
    }

    // What the composer knows and decided

    private void themes(MusicView view) {
        IkGui.separatorText("Themes");
        if (!IkGui.beginTable("themes", 5, TableFlags.SIZING_FIXED_FIT | TableFlags.PAD_OUTER_X)) {
            return;
        }
        for (ThemeView theme : view.themes()) {
            IkGui.tableNextRow();
            IkGui.tableNextColumn();
            if (theme.playing()) {
                IkGui.textColored(Timeline.color(Role.LEAD), theme.name());
            } else {
                IkGui.text(theme.name());
            }
            IkGui.tableNextColumn();
            meter(
                    (float) (theme.familiarity() * theme.familiarity()),
                    Timeline.color(theme.playing() ? Role.LEAD : Role.PAD));
            IkGui.setItemTooltip("How well a listener knows it by now");
            IkGui.tableNextColumn();
            faint(theme.origin());
            IkGui.tableNextColumn();
            IkGui.text(theme.chords());
            IkGui.tableNextColumn();
            faint(theme.playing() ? "playing" : "");
        }
        IkGui.endTable();
    }

    private void decisions(MusicView view) {
        IkGui.separatorText("Decisions, newest first");
        final int flags =
                TableFlags.SIZING_FIXED_FIT | TableFlags.SCROLL_Y | TableFlags.ROW_BACKGROUND;
        if (!IkGui.beginTable("decisions", 4, flags)) {
            return;
        }
        for (int i = 0; i < reasons.size(); ++i) {
            final Decision made = view.decisions().get(i);
            IkGui.tableNextRow();
            IkGui.tableNextColumn();
            faint("bar " + (made.bar() + 1));
            IkGui.tableNextColumn();
            IkGui.text(made.what());
            IkGui.tableNextColumn();
            IkGui.text(made.chosen());
            IkGui.tableNextColumn();
            faint(reasons.get(i));
        }
        IkGui.endTable();
    }
}
