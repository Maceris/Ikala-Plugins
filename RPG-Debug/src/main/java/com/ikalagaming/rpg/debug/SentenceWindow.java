package com.ikalagaming.rpg.debug;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.InputTextFlags;
import com.ikalagaming.graphics.gui.flags.SelectableFlags;
import com.ikalagaming.graphics.gui.flags.TableColumnFlags;
import com.ikalagaming.graphics.gui.flags.TableFlags;
import com.ikalagaming.graphics.gui.flags.TreeNodeFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.Answer;
import com.ikalagaming.textcommand.Explanation;
import com.ikalagaming.textcommand.Explanation.Choice;
import com.ikalagaming.textcommand.Explanation.Miss;
import com.ikalagaming.textcommand.Explanation.Option;
import com.ikalagaming.textcommand.Explanation.Reading;
import com.ikalagaming.textcommand.Parser;

import lombok.NonNull;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Shows how something typed is understood while it is typed: what each word is for, every way to
 * read it with what makes it unlikely, and for each name what it could have been and why it isn't.
 * Whatever the mouse is over is marked on the map. Render thread only.
 */
final class SentenceWindow extends GuiWindow {

    /** The window's name. */
    static final String WINDOW_NAME = "Sentences";

    /** The ID of what is typed into. */
    static final String TEXT_ID = "##text";

    /** The label of the button to do it. */
    static final String DO_ID = "Do it";

    /** What goes before the number of a reading in the ID of its row. */
    static final String READING_ID = "##reading";

    /** What goes before the numbers of a step and a choice in the ID of its row. */
    static final String CHOICE_ID = "##choice";

    /** What goes before the numbers of a step, a choice and an option in the ID of its row. */
    static final String OPTION_ID = "##option";

    /** How wide the window starts, in pixels. */
    private static final float WIDTH = 760;

    /** How far it starts from the edges, in pixels. */
    private static final float EDGE = 12;

    /** The most readings listed. */
    private static final int MOST_READINGS = 12;

    /** The flags of every table. */
    private static final int TABLE =
            TableFlags.ROW_BACKGROUND | TableFlags.BORDERS_INNER_V | TableFlags.RESIZABLE;

    /** What everything is about. */
    private final Sentences sentences;

    private final IkString text = new IkString(Parser.LONGEST);
    private final int[] across = new int[1];
    private final int[] down = new int[1];

    /** The packs to choose from. */
    private List<String> packs;

    /** What the pieces and rows below are for. */
    private Explanation<ThingId> shown;

    /** Which way to understand it is looked at. */
    private int selected;

    /** What was typed, in pieces. */
    private List<Segment> segments = List.of();

    /** What to mark while the mouse is over nothing in particular. */
    private List<Highlight> usual = List.of();

    /** What to mark now. */
    private List<Highlight> highlights = List.of();

    /** What the mouse is over in the frame being drawn, or null. */
    private List<Highlight> hovered;

    /** Opens the window with things. */
    private final Runnable showThings;

    /**
     * Show sentences.
     *
     * @param sentences What everything is about.
     * @param showThings Opens the window with things.
     */
    SentenceWindow(@NonNull Sentences sentences, @NonNull Runnable showThings) {
        super(WINDOW_NAME, WindowFlags.NONE);
        this.sentences = sentences;
        this.showThings = showThings;
        text.set(sentences.getText());
        packs = sentences.packIds();
    }

    /**
     * What to mark on the map.
     *
     * @return The things.
     */
    List<Highlight> highlights() {
        return highlights;
    }

    @Override
    public void draw(final int width, final int height) {
        setNextWindowPosInMainWindow(EDGE, EDGE, Condition.FIRST_USE_EVER);
        IkGui.setNextWindowSize(WIDTH, height - 2 * EDGE, Condition.FIRST_USE_EVER);
        hovered = null;
        if (IkGui.begin(title, null, windowFlags)) {
            drawPlace();
            drawProblems();
            drawInput();
            update();
            if (shown != null) {
                drawSentence();
                drawReadings();
                drawSteps();
                drawWords();
            }
        }
        IkGui.end();
        highlights = hovered == null ? usual : hovered;
    }

    /** Work out what is shown, if that changed. */
    private void update() {
        if (shown == sentences.getExplanation()) {
            return;
        }
        shown = sentences.getExplanation();
        select(0);
    }

    private void select(int reading) {
        selected = reading;
        if (shown == null) {
            segments = List.of();
            usual = List.of();
            return;
        }
        segments = Segment.of(sentences.getText(), shown, reading());
        final Reading<ThingId> found = reading();
        usual = found == null ? Highlight.of(shown.answer()) : Highlight.of(found);
    }

    /**
     * The way to understand it that is looked at.
     *
     * @return The reading, or null if there is none.
     */
    private Reading<ThingId> reading() {
        return selected < shown.readings().size() ? shown.readings().get(selected) : null;
    }

    private Answer<ThingId> answer() {
        final Reading<ThingId> reading = reading();
        return reading == null ? shown.answer() : reading.answer();
    }

    private void drawPlace() {
        final String map = sentences.getMap();
        final int end = Math.max(0, map.indexOf(':'));
        IkGui.setNextItemWidth(150);
        final String pack = pick("Pack", map.substring(0, end), packs);
        IkGui.sameLine();
        IkGui.setNextItemWidth(230);
        final String other = pick("Map", map, sentences.maps());
        IkGui.sameLine();
        if (IkGui.button("Read packs again")) {
            packs = sentences.packIds();
            sentences.open(map);
        }
        IkGui.setItemTooltip("Shows changes to the packs' files, and starts over");
        if (pack != null) {
            sentences.open(pack);
        } else if (other != null) {
            sentences.open(other);
        }

        final Point at = sentences.getAt();
        across[0] = at.x();
        down[0] = at.y();
        IkGui.setNextItemWidth(110);
        boolean isMoved = IkGui.dragInt("##across", across, 20);
        IkGui.sameLine();
        IkGui.setNextItemWidth(110);
        isMoved |= IkGui.dragInt("Standing at", down, 20);
        IkGui.setItemTooltip("In thousandths of a meter. What is closest depends on it");
        if (isMoved) {
            sentences.standAt(new Point(across[0], down[0]));
        }
        IkGui.sameLine();
        if (IkGui.button("Start over")) {
            sentences.startOver();
        }
        IkGui.setItemTooltip("Undoes everything done here, and forgets what \"it\" is");
        IkGui.sameLine();
        if (IkGui.button("Things")) {
            showThings.run();
        }
        IkGui.setItemTooltip("Shows what there is to tell about things");
    }

    /**
     * A list to pick from.
     *
     * @param label What it is.
     * @param now What is picked.
     * @param from Everything there is.
     * @return What was picked just now, or null.
     */
    private static String pick(
            @NonNull String label, @NonNull String now, @NonNull List<String> from) {
        String out = null;
        if (IkGui.beginCombo(label, now)) {
            for (String one : from) {
                if (IkGui.selectable(one, one.equals(now))) {
                    out = one;
                }
            }
            IkGui.endCombo();
        }
        return out;
    }

    private void drawProblems() {
        for (String problem : sentences.getProblems()) {
            IkGui.textColored(Segment.WRONG, problem);
        }
    }

    private void drawInput() {
        IkGui.setNextItemWidth(-90);
        final boolean isEntered =
                IkGui.inputTextWithHint(
                        TEXT_ID,
                        "What a player types, such as: light the scraps",
                        text,
                        InputTextFlags.ENTER_RETURNS_TRUE);
        if (!text.get().equals(sentences.getText())) {
            sentences.type(text.get());
        }
        update();
        IkGui.sameLine();
        final boolean canDo = shown != null && answer() instanceof Answer.Understood;
        IkGui.beginDisabled(!canDo);
        final boolean isPressed = IkGui.button(DO_ID);
        IkGui.setItemTooltip(
                "Goes on as if it had been done, to try out \"it\" and what is in hand");
        IkGui.endDisabled();
        if (canDo && (isEntered || isPressed)) {
            sentences.carryOut(answer());
        }
        final List<ThingId> mentioned = sentences.mentioned();
        if (!mentioned.isEmpty()) {
            note("\"it\" can be " + names(mentioned));
        }
    }

    /**
     * Write something that matters less.
     *
     * @param text What.
     */
    private static void note(@NonNull String text) {
        IkGui.pushStyleColor(ColorType.TEXT, Segment.REST);
        IkGui.textWrapped(text);
        IkGui.popStyleColor();
    }

    private static String names(@NonNull List<ThingId> things) {
        return things.stream().map(ThingId::id).collect(Collectors.joining(", "));
    }

    /**
     * Mark something if the mouse is over what was just drawn.
     *
     * @param marks What to mark.
     * @return Whether it is.
     */
    private boolean mark(@NonNull List<Highlight> marks) {
        final boolean out = IkGui.isItemHovered();
        if (out) {
            hovered = marks;
        }
        return out;
    }

    private void drawSentence() {
        IkGui.separatorText("Sentence");
        final float room = IkGui.getContentRegionAvailableX();
        float used = 0;
        for (Segment segment : segments) {
            final float wide = IkGui.calcTextSize(segment.text()).x;
            // Long sentences go on in the next line
            if (used > 0 && used + wide <= room) {
                IkGui.sameLine(0, 0);
            } else {
                used = 0;
            }
            used += wide;
            IkGui.textColored(segment.color(), segment.text());
            if (mark(segment.marks())) {
                IkGui.setTooltip(segment.role() + uses(segment));
            }
        }
        final Answer<ThingId> answer = answer();
        IkGui.textWrapped(describe(answer));
        mark(usual);
        if (!sentences.getReply().isEmpty()) {
            note("The player is told: " + sentences.getReply());
        }
        final List<Step> steps = sentences.steps(answer);
        if (!steps.isEmpty()) {
            note(
                    "The game is told: "
                            + steps.stream()
                                    .map(SentenceWindow::describe)
                                    .collect(Collectors.joining(", then ")));
        }
        if (shown.isTied()) {
            IkGui.textColored(
                    Highlight.Look.OPTION.color,
                    "The first two readings cost the same, so only the order of the files decides");
        }
    }

    /**
     * What the words in a piece can be for.
     *
     * @param segment The piece.
     * @return A line for each use of each word.
     */
    private String uses(@NonNull Segment segment) {
        final int end = segment.at() + segment.text().length();
        return shown.words().stream()
                .filter(word -> word.at() >= segment.at() && word.at() < end)
                .map(word -> "\n  " + word.word() + ": " + word.use())
                .collect(Collectors.joining());
    }

    private static String describe(@NonNull Step step) {
        if (step instanceof Step.Act act) {
            return act.action()
                    + " "
                    + act.patient().id()
                    + (act.instrument() == null ? "" : " with " + act.instrument().id());
        }
        return step.toString();
    }

    private static String describe(@NonNull Answer<ThingId> answer) {
        return switch (answer) {
            case Answer.Understood<ThingId> clear ->
                    clear.orders().stream()
                            .map(
                                    order ->
                                            order.action()
                                                    + order.things().entrySet().stream()
                                                            .map(
                                                                    role ->
                                                                            role.getKey()
                                                                                    + " "
                                                                                    + role.getValue()
                                                                                            .id())
                                                            .collect(
                                                                    Collectors.joining(
                                                                            ", ", " (", ")")))
                            .collect(Collectors.joining(", then "));
            case Answer.Unclear<ThingId> unclear ->
                    DebugStrings.format(
                            "ASKS_" + unclear.reason(),
                            unclear.role(),
                            unclear.action(),
                            unclear.words(),
                            names(unclear.options()));
            case Answer.Unknown<ThingId> unknown ->
                    DebugStrings.format("ASKS_UNKNOWN", unknown.words());
            case Answer.Senseless<ThingId> senseless -> DebugStrings.format("ASKS_SENSELESS");
        };
    }

    private void drawReadings() {
        final List<Reading<ThingId>> readings = shown.readings();
        IkGui.separatorText("Ways to read it: " + readings.size());
        if (readings.isEmpty() || !IkGui.beginTable("Readings", 3, TABLE)) {
            return;
        }
        IkGui.tableSetupColumn("Cost", TableColumnFlags.WIDTH_FIXED, 45);
        IkGui.tableSetupColumn("Worse because", TableColumnFlags.WIDTH_FIXED, 190);
        IkGui.tableSetupColumn("What it would mean");
        IkGui.tableHeadersRow();
        int picked = -1;
        for (int i = 0; i < Math.min(readings.size(), MOST_READINGS); ++i) {
            final Reading<ThingId> reading = readings.get(i);
            IkGui.tableNextRow();
            IkGui.tableNextColumn();
            if (row(READING_ID + i, i == selected)) {
                picked = i;
            }
            if (mark(Highlight.of(reading))) {
                IkGui.setTooltip("Click to see how it comes about");
            }
            IkGui.sameLine();
            IkGui.text(Integer.toString(reading.cost()));
            IkGui.tableNextColumn();
            IkGui.text(costs(reading));
            IkGui.tableNextColumn();
            IkGui.textWrapped(describe(reading.answer()));
        }
        IkGui.endTable();
        if (readings.size() > MOST_READINGS) {
            note("and " + (readings.size() - MOST_READINGS) + " worse ones");
        }
        if (picked >= 0) {
            select(picked);
        }
    }

    /**
     * Something to point at that is as wide as the table.
     *
     * @param id Its ID.
     * @param isSelected Whether it is picked.
     * @return Whether it was clicked.
     */
    private static boolean row(@NonNull String id, boolean isSelected) {
        return IkGui.selectable(
                id, isSelected, SelectableFlags.SPAN_ALL_COLUMNS | SelectableFlags.ALLOW_OVERLAP);
    }

    /**
     * What a reading costs, by reason.
     *
     * @param reading The reading.
     * @return The parts that aren't nothing.
     */
    static String costs(@NonNull Reading<ThingId> reading) {
        int names = 0;
        int against = 0;
        for (Explanation.Step<ThingId> step : reading.steps()) {
            names += step.choices().stream().mapToInt(Choice::cost).sum();
            against += step.against();
        }
        // Going on to the next thing to do counts as a word, and so does saying whom it is for
        final int words = reading.cost() - names - against;
        final StringBuilder out = new StringBuilder("words ").append(words);
        if (names > 0) {
            out.append(", names ").append(names);
        }
        if (against > 0) {
            out.append(", sense ").append(against);
        }
        return out.toString();
    }

    private void drawSteps() {
        final Reading<ThingId> reading = reading();
        if (reading == null) {
            return;
        }
        IkGui.separatorText("How reading " + (selected + 1) + " comes about");
        for (int i = 0; i < reading.steps().size(); ++i) {
            final Explanation.Step<ThingId> step = reading.steps().get(i);
            final boolean isOpen =
                    IkGui.collapsingHeader(
                            step.action() + "###step" + i, TreeNodeFlags.DEFAULT_OPEN);
            mark(Highlight.of(step));
            if (isOpen) {
                step.objections()
                        .forEach(
                                objection ->
                                        IkGui.textColored(
                                                Highlight.Look.MISS.color,
                                                "Against it: " + objection));
                for (int j = 0; j < step.choices().size(); ++j) {
                    drawChoice(i + "_" + j, step.choices().get(j));
                }
            }
        }
    }

    private void drawChoice(@NonNull String id, @NonNull Choice<ThingId> choice) {
        final String typed =
                choice.at() == null
                        ? "nobody said"
                        : '"'
                                + sentences.getText().substring(choice.at().at(), choice.at().end())
                                + '"';
        row(CHOICE_ID + id, false);
        mark(Highlight.of(choice));
        IkGui.sameLine();
        IkGui.textColored(Highlight.Look.of(choice.role()).color, choice.role());
        IkGui.sameLine();
        IkGui.text(
                typed
                        + ": "
                        + DebugStrings.format("WHY_" + choice.why())
                        + (choice.cost() == 0 ? "" : " (costs " + choice.cost() + ")"));
        // Nearly everything there is wouldn't do for something nobody mentioned
        final List<Option<ThingId>> others =
                choice.options().stream().filter(option -> option.miss() == Miss.UNFIT).toList();
        drawOptions(
                id,
                choice,
                choice.options().stream().filter(option -> option.miss() != Miss.UNFIT).toList());
        if (!others.isEmpty()) {
            IkGui.indent();
            if (IkGui.treeNode(others.size() + " others wouldn't do###others" + id)) {
                drawOptions(id + "_others", choice, others);
                IkGui.treePop();
            }
            IkGui.unindent();
        }
    }

    private void drawOptions(
            @NonNull String id,
            @NonNull Choice<ThingId> choice,
            @NonNull List<Option<ThingId>> options) {
        if (options.isEmpty() || !IkGui.beginTable("Options" + id, 2, TABLE)) {
            return;
        }
        IkGui.tableSetupColumn("Thing", TableColumnFlags.WIDTH_FIXED, 170);
        IkGui.tableSetupColumn("Why, or why not");
        for (int i = 0; i < options.size(); ++i) {
            final Option<ThingId> option = options.get(i);
            final Highlight highlight = Highlight.of(choice, option);
            IkGui.tableNextRow();
            IkGui.tableNextColumn();
            row(OPTION_ID + id + "_" + i, option.isChosen());
            mark(List.of(highlight));
            IkGui.sameLine();
            IkGui.textColored(highlight.look().color, option.thing().id());
            IkGui.tableNextColumn();
            IkGui.textWrapped(highlight.text());
        }
        IkGui.endTable();
    }

    private void drawWords() {
        if (!IkGui.collapsingHeader("Every word found: " + shown.words().size() + "###words")
                || !IkGui.beginTable("Words", 2, TABLE)) {
            return;
        }
        for (Explanation.Word word : shown.words()) {
            IkGui.tableNextRow();
            IkGui.tableNextColumn();
            IkGui.text(word.word());
            IkGui.tableNextColumn();
            IkGui.text(word.use());
        }
        IkGui.endTable();
    }
}
