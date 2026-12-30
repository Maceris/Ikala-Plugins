package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.DrawList;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.Rolled;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Rolls;
import com.ikalagaming.rpg.language.KnownWorld;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Draws the dice that a character waits for, what they are for and how they fell. */
@RequiredArgsConstructor
final class DiceWindow {

    private static final float WIDTH = 300;

    /** How big a die is, in pixels. */
    private static final float DIE = 76;

    private static final float GAP = 12;

    /** How big numbers on dice are written, as a part of other text. */
    private static final float BIG = 1.8f;

    /** The corners of what dice with more sides than a cube look like. */
    private static final int CORNERS = 6;

    private static final int CUBE = 6;

    private static final int WINDOW =
            WindowFlags.NO_TITLE_BAR
                    | WindowFlags.NO_RESIZE
                    | WindowFlags.NO_MOVE
                    | WindowFlags.NO_SAVED_SETTINGS
                    | WindowFlags.NO_DOCKING
                    | WindowFlags.NO_FOCUS_ON_APPEARING
                    | WindowFlags.ALWAYS_AUTO_RESIZE
                    | WindowFlags.NO_NAV;

    private final TextPlayer player;
    private final Rolls rolls;
    private final Carrying carrying;

    /** What {@link #title} and {@link #lines} are about, or null. */
    private Rolls.Question told;

    private String title = "";
    private List<String> lines = List.of();

    /**
     * Draw it if there is anything to roll for.
     *
     * @param now What the player knows.
     * @param screen Where.
     * @param bottom How far down it may go, in pixels from the top of the screen.
     * @param seconds How long it has been.
     */
    void draw(@NonNull Moment now, @NonNull Viewport screen, float bottom, float seconds) {
        rolls.refresh(now, seconds);
        final Rolls.Question question = rolls.getQuestion();
        if (question == null) {
            told = null;
            return;
        }
        if (question != told) {
            told = question;
            title =
                    ClientStrings.format(
                            "ROLL_TITLE",
                            player.title(question.who()),
                            player.label(question.act().action()).name(),
                            player.title(question.act().patient()));
            lines = question.trial() == null ? List.of() : lines(question.trial());
        }
        IkGui.setNextWindowPos(
                screen.position.x + screen.size.x / 2,
                screen.position.y + bottom - GAP,
                Condition.ALWAYS,
                0.5f,
                1);
        if (IkGui.begin("##dice", null, WINDOW)) {
            carrying.cover();
            IkGui.dummy(WIDTH, 0);
            IkGui.pushTextWrapPos(WIDTH);
            IkGui.textUnformatted(title);
            lines.forEach(line -> IkGui.textColored(Tints.FAINT, line));
            IkGui.popTextWrapPos();
            drawDice(question.trial());
            drawResult();
            rolls.setAutomatic(checked(ClientStrings.format("ROLL_ALWAYS"), rolls.isAutomatic()));
            if (!rolls.isThrown()) {
                IkGui.sameLine();
                if (IkGui.smallButton(ClientStrings.format("ROLL_STOP"))) {
                    rolls.giveUp();
                }
            }
        }
        IkGui.end();
    }

    private static boolean checked(@NonNull String text, boolean isOn) {
        return IkGui.checkbox(text, isOn) != isOn;
    }

    private List<String> lines(@NonNull KnownWorld.Trial trial) {
        final List<String> out = new ArrayList<>();
        if (trial.chance() != null) {
            out.add(
                    ClientStrings.format(
                            "CHANCE_AGAINST", trial.chance().percent(), trial.chance().against()));
        }
        trial.adds()
                .forEach(
                        (add, much) ->
                                out.add(
                                        ClientStrings.format(
                                                "CARD_LINE", player.bonus(add), signed(much))));
        if (trial.keep() != KnownWorld.Keep.ALL) {
            out.add(
                    ClientStrings.format(
                            trial.keep() == KnownWorld.Keep.BEST ? "ROLL_BEST" : "ROLL_WORST"));
        }
        return out;
    }

    private static String signed(long thousandths) {
        final String out =
                BigDecimal.valueOf(thousandths, 3)
                        .setScale(0, RoundingMode.HALF_UP)
                        .toPlainString();
        return thousandths < 0 ? out : "+" + out;
    }

    private void drawDice(KnownWorld.Trial trial) {
        final int count = trial == null ? 1 : Math.max(1, trial.dice());
        final int sides = trial == null ? 0 : trial.sides();
        final float wide = count * (DIE + GAP) - GAP;
        final float left = IkGui.getCursorScreenPos().x + Math.max(0, (WIDTH - wide) / 2);
        final float top = IkGui.getCursorScreenPos().y;
        IkGui.setCursorScreenPos(left, top);
        if (IkGui.invisibleButton("##throw", wide, DIE)) {
            rolls.click();
        }
        final boolean isOver = IkGui.isItemHovered();
        if (isOver && !rolls.isThrown()) {
            IkGui.setTooltip(ClientStrings.format("ROLL_CLICK"));
        }
        final DrawList on = IkGui.getWindowDrawList();
        final int counts = counting(trial, count, sides);
        for (int i = 0; i < count; ++i) {
            final boolean isOut = counts >= 0 && i != counts;
            drawDie(
                    on,
                    left + i * (DIE + GAP) + DIE / 2,
                    top + DIE / 2,
                    sides,
                    rolls.face(i, sides),
                    isOver && !rolls.isThrown() ? Tints.ASKING : isOut ? Tints.FAINT : Tints.PAPER);
        }
    }

    /** Which of the dice counts once they lie still, or -1 for all. */
    private int counting(KnownWorld.Trial trial, int count, int sides) {
        if (trial == null || trial.keep() == KnownWorld.Keep.ALL || rolls.lying() == null) {
            return -1;
        }
        int out = 0;
        for (int i = 1; i < count; ++i) {
            final int more = Integer.compare(rolls.face(i, sides), rolls.face(out, sides));
            if (trial.keep() == KnownWorld.Keep.BEST ? more > 0 : more < 0) {
                out = i;
            }
        }
        return out;
    }

    private static void drawDie(
            @NonNull DrawList on, float x, float y, int sides, int face, int color) {
        final float half = DIE / 2 - 2;
        if (sides == CUBE) {
            on.addRectFilled(x - half, y - half, x + half, y + half, color, 8);
            on.addRect(x - half, y - half, x + half, y + half, Tints.INK, 8);
        } else {
            on.addNgonFilled(x, y, half, color, CORNERS);
            on.addNgon(x, y, half, Tints.INK, CORNERS, 2);
        }
        final int size = Math.round(IkGui.getFontSize() * BIG);
        final String text = face == 0 ? "?" : Integer.toString(face);
        on.addText(
                size, x - DrawList.calcTextWidth(size, text) / 2, y - size / 2f, Tints.INK, text);
    }

    private void drawResult() {
        final Rolled result = rolls.lying();
        if (result == null) {
            // As high as what comes, so that nothing jumps
            IkGui.textColored(
                    Tints.FAINT, rolls.isThrown() ? "" : ClientStrings.format("ROLL_CLICK"));
        } else {
            IkGui.textColored(
                    result.isGood() ? Tints.GOOD : Tints.BAD,
                    ClientStrings.format(
                            "ROLL_RESULT", result.word(), result.total(), result.against()));
        }
    }
}
