package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.enums.Condition;
import com.ikalagaming.graphics.gui.flags.ChildFlags;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Conversation;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** The conversation in earshot that matters most, with what can be answered. */
@RequiredArgsConstructor
final class TalkWindow {

    private static final float WIDTH = 560;

    /** How high the part with what was said is. */
    private static final float SAID = 130;

    private static final float GAP = 12;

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
    private final Carrying carrying;

    /** What is shown, or null. */
    private Conversation shown;

    /** Whether the player answers in it, rather than only listening. */
    private boolean isOwn;

    private String title = "";
    private List<String> answers = List.of();

    /** Whether it stays as it is, since what comes next would give away how dice fall. */
    private boolean isHeld;

    /** Whether to go to what was said last. */
    private boolean isNew;

    /**
     * Draw it if anyone talks.
     *
     * @param now What the player knows.
     * @param screen Where.
     * @param bottom How far down it may go, in pixels from the top of the screen.
     * @param room How far to the right it may go, in pixels from the left of the screen.
     * @param isTumbling Whether dice are thrown and don't lie still yet.
     * @return How far down everything above it may go.
     */
    float draw(
            @NonNull Moment now,
            @NonNull Viewport screen,
            float bottom,
            float room,
            boolean isTumbling) {
        isHeld = isTumbling && shown != null;
        final Conversation talk = isHeld ? shown : now.talk();
        if (talk != shown) {
            isNew = talk != null;
            shown = talk;
            isOwn = talk != null && now.own().contains(talk.who());
            write();
        }
        if (talk == null) {
            return bottom;
        }
        final float width = Math.min(WIDTH, room - 2 * GAP);
        IkGui.setNextWindowPos(
                screen.position.x + Math.min(screen.size.x / 2, room - GAP - width / 2),
                screen.position.y + bottom - GAP,
                Condition.ALWAYS,
                0.5f,
                1);
        float high = 0;
        if (IkGui.begin("##talk", null, WINDOW)) {
            carrying.cover();
            IkGui.textColored(Tints.FAINT, title);
            if (IkGui.beginChild("##said", width, SAID, ChildFlags.NONE)) {
                talk.said().forEach(IkGui::textWrapped);
                if (isNew) {
                    IkGui.setScrollHereY(1);
                    isNew = false;
                }
            }
            IkGui.endChild();
            drawAnswers(talk);
            high = IkGui.getWindowHeight();
        }
        IkGui.end();
        return bottom - GAP - high;
    }

    /** Write down what doesn't change with every frame. */
    private void write() {
        if (shown == null) {
            title = "";
            answers = List.of();
            return;
        }
        title =
                ClientStrings.format(
                        "TALK_TITLE", player.title(shown.who()), player.title(shown.with()));
        final List<String> out = new ArrayList<>();
        for (Conversation.Answer answer : shown.answers()) {
            final String free = answer.check() == null ? answer.text() : answer.check().text();
            final String text =
                    answer.reason() == null
                            ? free
                            : ClientStrings.format("TALK_LOCKED", answer.text(), answer.reason());
            out.add(isOwn ? out.size() + 1 + ". " + text : text);
        }
        answers = out;
    }

    private void drawAnswers(@NonNull Conversation talk) {
        IkGui.separator();
        for (int i = 0; i < answers.size(); ++i) {
            IkGui.pushID(i);
            final Conversation.Answer answer = talk.answers().get(i);
            final boolean isPossible =
                    isOwn && !isHeld && talk.rolling() == null && answer.reason() == null;
            final boolean isTried = answer.reply().equals(talk.rolling());
            if (IkGui.menuItem(answers.get(i), null, isTried, isPossible)) {
                player.reply(talk.who(), i);
            }
            if (answer.reason() == null && answer.check() != null) {
                for (String note : answer.check().notes()) {
                    IkGui.indent();
                    IkGui.textColored(Tints.FAINT, note);
                    IkGui.unindent();
                }
            }
            IkGui.popID();
        }
        if (talk.isOver()) {
            if (IkGui.menuItem(ClientStrings.format("TALK_END"))) {
                player.endTalk(talk.who());
            }
        } else if (isOwn && answers.isEmpty()) {
            IkGui.textColored(Tints.FAINT, "...");
        }
    }

    /**
     * Pick an answer by its number.
     *
     * @param place Which, from 0. When there is nothing left to answer, the first ends it.
     * @return Whether the numbers are for the conversation now.
     */
    boolean use(int place) {
        if (shown == null || !isOwn) {
            return false;
        }
        if (isHeld || shown.rolling() != null) {
            return true;
        }
        if (shown.isOver()) {
            return place == 0 && close();
        }
        player.reply(shown.who(), place);
        return true;
    }

    /**
     * Close it if there is nothing left to answer.
     *
     * @return Whether that was so.
     */
    boolean close() {
        if (shown == null || !shown.isOver()) {
            return false;
        }
        player.endTalk(shown.who());
        return true;
    }
}
