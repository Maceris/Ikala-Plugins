package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.edit.Entry;
import com.ikalagaming.dialog.editor.edit.Row;
import com.ikalagaming.dialog.editor.edit.Source;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.flags.SelectableFlags;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Shows a conversation the way people read one, and lets them type into it. Enter goes on with a
 * new line, and Tab with a new reply.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
final class ScriptPane<T, E> {

    /** What goes before the name of a line or reply in the ID of its row. */
    static final String ROW_ID = "##row ";

    /** What goes before the name in the ID of a text to click on. */
    static final String TEXT_ID = "##text ";

    /** The ID of the box for something new. */
    static final String NEW_ID = "##new";

    /** What goes before the name in the ID of a box that is typed into. */
    static final String EDIT_ID = "##edit ";

    /** How far each step goes in, in pixels. */
    private static final float STEP = 18;

    /** The part of the pane that something is shown at after scrolling to it. */
    private static final float SCROLL_TO = 0.3f;

    /** The name of what a menu calls a reply, among its texts. */
    private static final String PICK = "pick";

    /** A text that is typed into. */
    private record Spot(@NonNull Entry entry, @NonNull String field, int part) {}

    /**
     * Something new that isn't in the files until it has some words.
     *
     * @param isLine Whether it is a line.
     * @param after The line or reply it is shown below.
     * @param isBelowAll Whether it is shown below everything that belongs to that, too.
     * @param from For a line, what leads there.
     * @param under For a reply, what offers it.
     * @param at For a reply, where among the others it goes.
     */
    private record Fresh(
            boolean isLine,
            @NonNull Entry after,
            boolean isBelowAll,
            Source from,
            Entry under,
            int at) {}

    private final Desk<T, E> desk;
    private final Boxes boxes;
    private final Phrases<T, E> phrases;

    /** What is typed into, or null. */
    private Spot spot;

    /** What is new, or null. */
    private Fresh fresh;

    /** Whether the box still has to be typed into. */
    private boolean isToFocus;

    /**
     * Make the pane.
     *
     * @param desk What it shows.
     * @param boxes The text boxes.
     */
    ScriptPane(@NonNull Desk<T, E> desk, @NonNull Boxes boxes) {
        this.desk = desk;
        this.boxes = boxes;
        phrases = new Phrases<>(desk);
    }

    /** Draw it. */
    void draw() {
        if (desk.current() == null) {
            IkGui.textWrapped("There is no conversation yet.");
            return;
        }
        drawStart();
        final List<Row> rows = desk.getRows();
        final int freshAt = freshAt(rows);
        for (int i = 0; i < rows.size(); ++i) {
            final Row row = rows.get(i);
            // The same reply can be in several places
            IkGui.pushID(i);
            final float in = row.depth() * STEP + 1;
            IkGui.indent(in);
            switch (row.kind()) {
                case LINE -> drawLine(row);
                case REPLY -> drawReply(row);
                case WAY -> drawWay(row);
            }
            IkGui.unindent(in);
            IkGui.popID();
            if (i == freshAt) {
                drawFresh(row.depth() + 1);
            }
        }
        IkGui.spacing();
        Look.wrapped(
                Look.QUIET,
                "Click a text to change it. Enter goes on with what is said next, Tab with a reply.");
    }

    private void drawStart() {
        if (IkGui.selectable("Starts with" + ROW_ID, desk.getSelected() == null)) {
            desk.select(desk.getDialog(), null);
        }
        IkGui.indent(STEP);
        for (Dialog.Branch<T> way : desk.current().start()) {
            final String test =
                    way.test() == null ? "" : "if " + desk.project().describe(way.test()) + "  ";
            if (!test.isEmpty()) {
                IkGui.textColored(Look.NEEDS, test);
                IkGui.sameLine();
            }
            link(way.go());
        }
        IkGui.unindent(STEP);
        IkGui.spacing();
    }

    /** A name to click on that leads somewhere, also into another conversation. */
    private void link(String go) {
        final int into = go.lastIndexOf(Dialog.INTO);
        IkGui.textColored(Look.LINK, "->");
        IkGui.sameLine();
        IkGui.textColored(Look.LINK, phrases.target(go));
        if (IkGui.isItemClicked()) {
            desk.select(
                    into < 0 ? desk.getDialog() : go.substring(0, into),
                    Entry.line(go.substring(into + 1)));
        }
    }

    /** Show the row of a line or a reply, to click on. */
    private void head(Entry entry, int color, String text) {
        final boolean isSelected = entry.equals(desk.getSelected());
        if (isSelected && desk.isToScroll()) {
            IkGui.setScrollHereY(SCROLL_TO);
            desk.scrolled();
        }
        if (IkGui.selectable(ROW_ID + entry.name(), isSelected, SelectableFlags.ALLOW_OVERLAP)) {
            desk.select(desk.getDialog(), entry);
        }
        IkGui.sameLine();
        IkGui.setCursorPosX(IkGui.getCursorPosX() - IkGui.getStyle().variable.itemSpacing.x);
        IkGui.textColored(color, text);
        final var place = desk.getPlay().getPlace();
        if (entry.isLine()
                && place != null
                && place.dialog().equals(desk.getDialog())
                && place.line().equals(entry.name())) {
            Look.beside(Look.EFFECT, "(playing)");
        }
    }

    private void drawLine(Row row) {
        final Entry entry = row.entry();
        final Dialog.Line<T, E> line = desk.line(entry);
        head(entry, Look.SPEAKER, desk.current().speaker(line));
        Look.beside(Look.QUIET, entry.name());
        if (line.pool() != null) {
            Look.beside(Look.QUIET, "[" + line.pool() + "]");
        }
        extras(entry, line.from(), line.todo());
        drawWords(entry, line.pool() == null);
        phrases.effects(line.effects()).forEach(one -> Look.wrapped(Look.EFFECT, "> " + one));
    }

    private void extras(Entry entry, String from, String todo) {
        if (!from.equals(desk.getDialog())) {
            Look.beside(Look.QUIET, "from " + from);
        }
        if (todo != null) {
            Look.beside(Look.TODO, "! " + todo);
        }
        final Words words = desk.project().find(desk.getDialog(), entry.name(), desk.getLanguage());
        if (words != null && words.todo() != null) {
            Look.beside(Look.TODO, "! " + words.todo());
        }
    }

    private void drawReply(Row row) {
        final Entry entry = row.entry();
        final Dialog.Reply<T, E> reply = desk.reply(entry);
        head(entry, Look.REPLY, "- ");
        IkGui.sameLine();
        final String pick = desk.project().pick(desk.getDialog(), entry.name(), desk.getLanguage());
        final Spot here = new Spot(entry, PICK, 0);
        IkGui.beginGroup();
        text(here, pick == null ? "" : pick, Look.REPLY, desk.gist(desk.getDialog(), entry));
        IkGui.endGroup();
        IkGui.indent(STEP);
        final List<String> needs = phrases.needs(reply);
        if (!needs.isEmpty()) {
            Look.wrapped(Look.NEEDS, String.join(", ", needs));
        }
        final boolean isPlain = reply.from().equals(desk.getDialog()) && reply.todo() == null;
        if (!isPlain) {
            IkGui.textColored(Look.QUIET, entry.name());
            extras(entry, reply.from(), reply.todo());
        }
        drawWords(entry, false);
        phrases.effects(reply.effects()).forEach(one -> Look.wrapped(Look.EFFECT, "> " + one));
        if (row.go() != null) {
            link(row.go());
        } else if (!reply.isMenu() && reply.trial() == null && reply.next().isEmpty()) {
            IkGui.textColored(Look.QUIET, "ends");
        }
        IkGui.unindent(STEP);
    }

    private void drawWay(Row row) {
        final List<String> parts = new ArrayList<>();
        if (row.result() != null) {
            parts.add(row.result() + ":");
        }
        if (row.test() != null) {
            parts.add("if " + describe(row));
        }
        if (!parts.isEmpty()) {
            Look.wrapped(Look.NEEDS, String.join(" ", parts));
        }
        if (row.go() == null) {
            IkGui.textColored(Look.QUIET, "ends");
        } else if (!isNext(row)) {
            link(row.go());
        } else if (parts.isEmpty()) {
            IkGui.textColored(Look.QUIET, "goes on:");
        }
    }

    /** Whether the line a way leads to is right below it. */
    private boolean isNext(Row row) {
        final List<Row> rows = desk.getRows();
        final int next = rows.indexOf(row) + 1;
        return next < rows.size()
                && rows.get(next).kind() == Row.Kind.LINE
                && rows.get(next).depth() == row.depth() + 1
                && rows.get(next).entry().name().equals(row.go());
    }

    private String describe(Row row) {
        final Dialog.Line<T, E> line = desk.line(row.entry());
        final Dialog.Reply<T, E> reply = desk.reply(row.entry());
        final List<Dialog.Branch<T>> ways =
                line != null
                        ? line.next()
                        : row.result() == null
                                ? reply.next()
                                : reply.trial().then().getOrDefault(row.result(), List.of());
        return ways.stream()
                .filter(one -> one.test() != null && one.test().toString().equals(row.test()))
                .findFirst()
                .map(one -> desk.project().describe(one.test()))
                .orElse(row.test());
    }

    /** Show what is said, and let it be typed. */
    private void drawWords(Entry entry, boolean isNeeded) {
        final Words own = desk.project().find(desk.getDialog(), entry.name(), desk.getLanguage());
        final boolean isOwn = own != null && !own.ways().isEmpty();
        final List<Words.Way> ways =
                isOwn
                        ? own.ways()
                        : desk.project().said(desk.getDialog(), entry.name(), desk.getLanguage());
        final boolean isOpen = entry.equals(desk.getSelected());
        IkGui.indent(STEP);
        if (ways.isEmpty() && isNeeded) {
            final String original = desk.gist(desk.getDialog(), entry);
            text(
                    new Spot(entry, "", 0),
                    "",
                    Look.QUIET,
                    original.isEmpty() ? "(no words)" : original);
        }
        for (int i = 0; i < (isOpen ? ways.size() : Math.min(1, ways.size())); ++i) {
            final Words.Way way = ways.get(i);
            if (!way.when().isEmpty()) {
                IkGui.textColored(Look.NEEDS, "when " + String.join(", ", way.when()));
            }
            for (int part = 0; part < way.said().size(); ++part) {
                final Words.Said said = way.said().get(part);
                if (said.who() != null) {
                    IkGui.textColored(Look.SPEAKER, said.who() + ":");
                    IkGui.sameLine();
                }
                IkGui.beginGroup();
                if (isOwn) {
                    text(new Spot(entry, way.field(), part), said.text(), -1, "");
                } else {
                    Look.wrapped(Look.QUIET, said.text());
                }
                IkGui.endGroup();
            }
        }
        if (!isOpen && ways.size() > 1) {
            IkGui.textColored(Look.QUIET, "+" + (ways.size() - 1) + " more");
        }
        IkGui.unindent(STEP);
    }

    private String id(Spot at) {
        return String.join(
                " ",
                at.entry().name(),
                at.field(),
                String.valueOf(at.part()),
                desk.getLanguage(),
                desk.getDialog());
    }

    /** Show a text to click on, or a box while it is typed. */
    private void text(Spot at, String text, int color, String instead) {
        final boolean canChange = desk.canChange(at.entry());
        if (canChange && at.equals(spot)) {
            edit(at, text);
            return;
        }
        final float x = IkGui.getCursorPosX();
        final float y = IkGui.getCursorPosY();
        final String shown = text.isEmpty() ? instead : text;
        final float width = IkGui.getContentRegionAvailableX();
        final float height = IkGui.calcTextSize(shown.isEmpty() ? " " : shown, false, width).y;
        if (IkGui.selectable(
                TEXT_ID + at.entry().name() + " " + at.field() + " " + at.part(),
                false,
                SelectableFlags.ALLOW_OVERLAP,
                width,
                height)) {
            desk.select(desk.getDialog(), at.entry());
            if (canChange) {
                type(at);
            }
        }
        IkGui.setCursorPos(x, y);
        if (text.isEmpty()) {
            Look.wrapped(Look.QUIET, shown);
        } else if (color == -1) {
            IkGui.textWrapped(shown);
        } else {
            Look.wrapped(color, shown);
        }
    }

    private void type(Spot at) {
        desk.later(
                () -> {
                    spot = at;
                    fresh = null;
                    isToFocus = true;
                });
    }

    private void focus() {
        if (isToFocus) {
            IkGui.setKeyboardFocusHere();
            isToFocus = false;
        }
    }

    private void edit(Spot at, String text) {
        focus();
        final Boxes.Typed typed = boxes.tall(EDIT_ID + id(at), text);
        if (typed.text() != null) {
            desk.change(
                    EDIT_ID + id(at),
                    "Text of " + at.entry().name(),
                    it -> {
                        if (PICK.equals(at.field())) {
                            it.wordField(
                                    at.entry(),
                                    Words.KEY_PICK,
                                    typed.text().isEmpty() ? null : typed.text());
                        } else if (at.field().isEmpty()) {
                            it.say(at.entry(), typed.text());
                        } else {
                            it.way(at.field(), whenOf(at), said(at, typed.text()));
                        }
                    });
        }
        if (typed.isEnter() || typed.isTab()) {
            goOn(at.entry(), typed.isTab());
        } else if (typed.isLeft()) {
            desk.later(
                    () -> {
                        // What was wrong stays there to be put right
                        if (at.equals(spot) && desk.getRefusedAt() == null) {
                            spot = null;
                        }
                    });
        }
    }

    private Words.Way wayOf(Spot at) {
        return desk
                .project()
                .find(desk.getDialog(), at.entry().name(), desk.getLanguage())
                .ways()
                .stream()
                .filter(one -> one.field().equals(at.field()))
                .findFirst()
                .orElseThrow();
    }

    private List<String> whenOf(Spot at) {
        return wayOf(at).when();
    }

    private List<Words.Said> said(Spot at, String text) {
        final List<Words.Said> out = new ArrayList<>(wayOf(at).said());
        if (text.isEmpty()) {
            out.remove(at.part());
        } else {
            out.set(at.part(), new Words.Said(out.get(at.part()).who(), text));
        }
        return out;
    }

    /**
     * Let the words of something be typed that has none yet.
     *
     * @param entry A line, or a reply for which the menu needs something.
     */
    void typeWords(@NonNull Entry entry) {
        type(new Spot(entry, entry.isLine() ? "" : PICK, 0));
    }

    // Something new

    /**
     * Begin to write a line or a reply that comes after something.
     *
     * @param after What it comes after.
     * @param isReply Whether it is a reply.
     */
    void goOn(@NonNull Entry after, boolean isReply) {
        desk.later(
                () -> {
                    if (desk.getRefusedAt() != null) {
                        return;
                    }
                    spot = null;
                    fresh = isReply ? freshReply(after) : freshLine(after);
                    isToFocus = fresh != null;
                });
    }

    private Fresh freshLine(Entry after) {
        final Dialog.Line<T, E> line = desk.line(after);
        final Dialog.Reply<T, E> reply = desk.reply(after);
        final boolean isEnd =
                line != null
                        ? line.next().isEmpty() && line.replies().isEmpty()
                        : reply != null
                                && reply.next().isEmpty()
                                && reply.trial() == null
                                && !reply.isMenu();
        // What leads somewhere already isn't cut off by pressing Enter
        return isEnd && desk.canChange(after)
                ? new Fresh(true, after, false, Source.of(after), null, 0)
                : null;
    }

    private Fresh freshReply(Entry after) {
        Entry under = after;
        int at;
        if (after.isLine()) {
            // What every conversation has, such as leaving, stays below
            final List<String> all = desk.line(after).replies();
            at = all.size();
            while (at > 0 && !desk.canChange(Entry.reply(all.get(at - 1)))) {
                --at;
            }
        } else {
            under =
                    desk.getRows().stream()
                            .filter(row -> row.kind() == Row.Kind.REPLY)
                            .filter(row -> row.entry().equals(after) && row.under() != null)
                            .map(Row::under)
                            .findFirst()
                            .orElse(null);
            if (under == null) {
                return null;
            }
            final List<String> all =
                    under.isLine() ? desk.line(under).replies() : desk.reply(under).menu();
            at = all.indexOf(after.name()) + 1;
        }
        return desk.canChange(under) ? new Fresh(false, after, true, null, under, at) : null;
    }

    /** The row that something new is shown below, or -1. */
    private int freshAt(List<Row> rows) {
        if (fresh == null) {
            return -1;
        }
        for (int i = 0; i < rows.size(); ++i) {
            final Row row = rows.get(i);
            if (row.kind() == Row.Kind.WAY || !row.entry().equals(fresh.after())) {
                continue;
            }
            int end = i;
            while (fresh.isBelowAll()
                    && end + 1 < rows.size()
                    && rows.get(end + 1).depth() > row.depth()) {
                ++end;
            }
            return end;
        }
        return -1;
    }

    private void drawFresh(int depth) {
        final float in = depth * STEP;
        final Fresh now = fresh;
        IkGui.indent(in);
        IkGui.textColored(
                now.isLine() ? Look.SPEAKER : Look.REPLY,
                now.isLine() ? "What is said next" : "What can be answered");
        focus();
        final Boxes.Typed typed = boxes.tall(NEW_ID, "");
        IkGui.unindent(in);
        if (!typed.isLeft()) {
            return;
        }
        if (typed.text() == null || typed.text().isEmpty()) {
            desk.later(
                    () -> {
                        if (now.equals(fresh) && desk.getRefusedAt() == null) {
                            stopFresh();
                        }
                    });
            return;
        }
        desk.change(
                NEW_ID,
                now.isLine() ? "New line" : "New reply",
                it ->
                        now.isLine()
                                ? Entry.line(
                                        it.addLine(now.from(), now.after().name(), typed.text()))
                                : Entry.reply(it.addReply(now.under(), now.at(), typed.text())),
                entry -> {
                    stopFresh();
                    if (typed.isEnter() || typed.isTab()) {
                        // After the script has the new one
                        goOn(entry, typed.isTab());
                    }
                });
    }

    private void stopFresh() {
        fresh = null;
        boxes.clear(NEW_ID);
    }
}
