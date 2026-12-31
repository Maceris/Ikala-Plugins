package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.edit.Entry;
import com.ikalagaming.dialog.editor.play.Play;
import com.ikalagaming.dialog.editor.play.Rehearsal;
import com.ikalagaming.dialog.editor.play.Setting;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.SelectableFlags;

import lombok.NonNull;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Plays the conversation, with everything it asks about beside it. */
final class PlayPane {

    /** The label of the button to start over. */
    static final String START = "Start";

    /** How many numbers a slider can have before it is typed instead. */
    private static final int WIDE = 500;

    /** The label of the button to forget everything. */
    static final String FORGET = "Forget everything";

    /** What goes before the name of a reply in the ID of what to click on for it. */
    static final String ANSWER_ID = "##answer ";

    /** What goes before the ID of a setting in the label of what changes it. */
    static final String SETTING_ID = "##set ";

    /** What goes before the name of a way something can go in the label of its button. */
    static final String RESULT = "It goes: ";

    /** How much of the pane what is said takes. */
    private static final float SAID = 0.62f;

    private final Desk<?, ?> desk;
    private final Pickers pickers;
    private final Map<String, int[]> numbers = new HashMap<>();

    /** How much there was to read in the last frame. */
    private int read;

    /**
     * Make the pane.
     *
     * @param desk What it shows.
     */
    PlayPane(@NonNull Desk<?, ?> desk) {
        this.desk = desk;
        pickers = new Pickers(desk);
    }

    /** Draw it. */
    void draw() {
        drawButtons();
        final float wide = IkGui.getContentRegionAvailableX() * SAID;
        if (IkGui.beginChild("said", wide, 0, ChildFlags.RESIZE_X)) {
            drawSaid();
        }
        IkGui.endChild();
        IkGui.sameLine();
        if (IkGui.beginChild("settings", 0, 0, ChildFlags.BORDERS)) {
            drawSettings();
            drawUntried();
        }
        IkGui.endChild();
    }

    /** What starts to play, which stays in place while the rest scrolls. */
    private void drawButtons() {
        if (IkGui.button(START) && desk.getDialog() != null) {
            desk.later(() -> desk.getPlay().start(desk.getDialog()));
        }
        IkGui.setItemTooltip("From the beginning, with the settings as they are now");
        IkGui.sameLine();
        if (IkGui.button(FORGET)) {
            desk.forget();
        }
        IkGui.setItemTooltip("As if nobody had talked yet, with all settings as they are at first");
        final Entry selected = desk.getSelected();
        if (selected != null && selected.isLine()) {
            IkGui.sameLine();
            if (IkGui.button("From " + selected.name())) {
                desk.later(() -> desk.getPlay().startAt(desk.getDialog(), selected.name()));
            }
        }
    }

    private void drawSaid() {
        final Play<?, ?> play = desk.getPlay();
        int number = 0;
        for (Play.Moment one : play.moments()) {
            IkGui.pushID(number);
            ++number;
            drawMoment(one);
            IkGui.popID();
        }
        IkGui.spacing();
        final Rehearsal.Attempt attempt = play.attempt();
        if (play.isWaiting()) {
            if (IkGui.button("It is over, go on")) {
                desk.later(() -> desk.getPlay().goOn());
            }
        } else if (attempt != null) {
            drawAttempt(attempt);
        } else if (play.getPlace() != null) {
            drawAnswers(play.answers());
        } else if (!play.moments().isEmpty()) {
            IkGui.textColored(Look.QUIET, "The conversation is over");
        }
        final int all = play.moments().size();
        if (all != read) {
            IkGui.setScrollHereY(1);
            read = all;
        }
    }

    private void drawMoment(Play.Moment one) {
        switch (one.kind()) {
            case SAID -> {
                IkGui.textColored(
                        one.entry().isLine() ? Look.SPEAKER : Look.REPLY, one.who() + ":");
                IkGui.sameLine();
                IkGui.textWrapped(one.text());
            }
            case PICKED -> Look.wrapped(Look.REPLY, "- " + one.text());
            case HAPPENED -> Look.wrapped(Look.EFFECT, "> " + one.text());
        }
        if (IkGui.isItemClicked()) {
            desk.select(one.dialog(), one.entry());
        }
        if (IkGui.isItemHovered()) {
            IkGui.setTooltip(one.entry().name() + ". Click to look at it");
        }
    }

    private void drawAnswers(List<Play.Answer> answers) {
        if (answers.isEmpty()) {
            IkGui.textColored(Look.QUIET, "There is nothing to answer, so it is over");
        }
        for (Play.Answer one : answers) {
            final String text =
                    (one.menu() == null ? "" : "    ")
                            + one.text()
                            + (one.note().isEmpty() ? "" : "  (" + one.note() + ")");
            IkGui.beginDisabled(!one.canPick());
            if (IkGui.selectable(ANSWER_ID + one.reply(), false, SelectableFlags.ALLOW_OVERLAP)) {
                desk.later(() -> desk.getPlay().pick(one.reply()));
            }
            IkGui.endDisabled();
            IkGui.sameLine(8, 0);
            IkGui.textColored(one.canPick() ? Look.REPLY : Look.QUIET, text);
            if (!one.canPick()) {
                IkGui.indent();
                Look.wrapped(Look.NEEDS, why(one));
                IkGui.unindent();
                if (IkGui.isItemClicked()) {
                    desk.select(
                            desk.getPlay().getPlace().dialog(),
                            Entry.reply(DialogRunner.named(one.reply())));
                }
            }
        }
    }

    private String why(Play.Answer one) {
        if (one.why() == null) {
            return "Shown, but locked: " + one.locked();
        }
        final String test = testOf(DialogRunner.named(one.reply()), one.menu());
        return switch (one.why()) {
            case TEST ->
                    test == null
                            ? "Not offered: there is nothing in it"
                            : "Not offered: only if " + test;
            case ALONE -> "Not offered: somebody isn't there";
            case SETTLED -> "Not offered: it was tried already";
            case PICKED -> "Not offered: it can be picked only once";
        };
    }

    /** What has to be true for a reply, or for the menu it is in. */
    private String testOf(String reply, String menu) {
        return testOf(desk, desk.getPlay().getPlace().dialog(), reply, menu);
    }

    private static <T, E> String testOf(Desk<T, E> desk, String dialog, String reply, String menu) {
        final var replies = desk.project().dialogs().get(dialog).replies();
        for (String name : menu == null ? List.of(reply) : List.of(menu, reply)) {
            if (replies.get(name).test() != null) {
                return desk.project().describe(replies.get(name).test());
            }
        }
        return null;
    }

    private void drawAttempt(Rehearsal.Attempt attempt) {
        Look.wrapped(Look.NEEDS, "Trying: " + attempt.text());
        if (IkGui.button("Roll")) {
            desk.later(() -> desk.getPlay().turnOut(rolled(attempt)));
        }
        attempt.chances()
                .forEach(
                        (result, chance) -> {
                            IkGui.sameLine();
                            if (IkGui.button(RESULT + result)) {
                                desk.later(() -> desk.getPlay().turnOut(result));
                            }
                            Look.beside(Look.QUIET, Math.round(chance * 100) + "%");
                        });
        IkGui.sameLine();
        if (IkGui.button("Don't")) {
            desk.later(() -> desk.getPlay().takeBack());
        }
    }

    private static String rolled(Rehearsal.Attempt attempt) {
        double left = ThreadLocalRandom.current().nextDouble();
        String out = attempt.chances().firstEntry().getKey();
        for (Map.Entry<String, Double> one : attempt.chances().entrySet()) {
            if (one.getValue() > 0) {
                out = one.getKey();
            }
            left -= one.getValue();
            if (left < 0) {
                break;
            }
        }
        return out;
    }

    private void drawSettings() {

        String group = "";
        final List<Setting> all =
                desk.current() == null
                        ? List.of()
                        : desk.getPlay().getRehearsal().settings(desk.getDialog());
        final List<String> groups = all.stream().map(Setting::getGroup).distinct().toList();
        final List<Setting> sorted =
                all.stream()
                        .sorted(Comparator.comparingInt(one -> groups.indexOf(one.getGroup())))
                        .toList();
        for (Setting one : sorted) {
            if (!one.getGroup().equals(group)) {
                group = one.getGroup();
                IkGui.separatorText(group);
            }
            drawSetting(one);
            if (!one.getNote().isEmpty()) {
                Look.beside(Look.NEEDS, one.getNote());
            }
        }
        if (group.isEmpty()) {
            IkGui.textColored(Look.QUIET, "It doesn't ask about anything");
        }
    }

    private void drawSetting(Setting one) {
        final String id = SETTING_ID + one.getId();
        if (one.isFlag()) {
            if (IkGui.checkbox(one.getLabel() + id, one.isOn())) {
                one.set(!one.isOn());
            }
        } else if (one.isNumber()) {
            final int[] value = numbers.computeIfAbsent(one.getId(), key -> new int[1]);
            value[0] = one.number();
            IkGui.setNextItemWidth(130);
            // Nobody can aim at one of a million
            final boolean isWide = one.getMost() - one.getLeast() > WIDE;
            final String label = one.getLabel() + id;
            if (isWide
                    ? IkGui.inputInt(label, value)
                    : IkGui.sliderInt(label, value, one.getLeast(), one.getMost())) {
                one.set(value[0]);
            }
        } else {
            final String picked =
                    pickers.choice(
                            one.getLabel() + id,
                            one.getValue(),
                            one.getOptions().stream().map(Choice::of).toList(),
                            130);
            if (picked != null) {
                one.set(picked);
            }
        }
    }

    private void drawUntried() {
        if (desk.getDialog() == null) {
            return;
        }
        final List<Play.Result> all = desk.getPlay().untried(desk.getDialog());
        if (all.isEmpty()) {
            return;
        }
        IkGui.separatorText("Not tried yet");
        int number = 0;
        for (Play.Result one : all) {
            IkGui.pushID(number);
            ++number;
            if (IkGui.textLink(one.reply())) {
                desk.select(one.dialog(), Entry.reply(one.reply()));
            }
            IkGui.popID();
            IkGui.sameLine();
            IkGui.text(one.result());
        }
    }
}
