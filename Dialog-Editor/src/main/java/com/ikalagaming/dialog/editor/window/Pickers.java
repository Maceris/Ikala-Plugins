package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.Question;
import com.ikalagaming.dialog.editor.edit.Entry;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.flags.ComboFlags;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;

/** Lists to pick things from, which can be searched. */
final class Pickers {

    /** What a line that isn't there yet is called while it is picked. */
    static final String NEW = "+";

    /** What the end of the conversation is called while it is picked. */
    static final String END = "";

    /** The ID of the box to search in. */
    static final String SEARCH_ID = "##search";

    /** How many choices there have to be to search them. */
    private static final int MANY = 10;

    private final Desk<?, ?> desk;
    private final IkString search = new IkString();

    /**
     * Make lists.
     *
     * @param desk What they are about.
     */
    Pickers(@NonNull Desk<?, ?> desk) {
        this.desk = desk;
    }

    /**
     * A list of choices.
     *
     * @param id What it is for, which is also its label.
     * @param now What it shows while it is closed.
     * @param from What there is to pick.
     * @param width How wide it is.
     * @return The value that was picked just now, or null.
     */
    String choice(
            @NonNull String id, @NonNull String now, @NonNull List<Choice> from, float width) {
        IkGui.setNextItemWidth(width);
        if (!IkGui.beginCombo(id, now, ComboFlags.HEIGHT_LARGE)) {
            return null;
        }
        String out = null;
        if (from.size() >= MANY) {
            search();
        }
        for (Choice one : from) {
            final String label =
                    one.label().equals(one.value())
                            ? one.label()
                            : one.label() + "  (" + one.value() + ")";
            if ((from.size() < MANY || fits(label))
                    && IkGui.selectable(label, one.label().equals(now))) {
                out = one.value();
            }
        }
        IkGui.endCombo();
        return out;
    }

    private void search() {
        if (IkGui.isWindowAppearing()) {
            search.set("");
            IkGui.setKeyboardFocusHere();
        }
        IkGui.setNextItemWidth(-1);
        IkGui.inputTextWithHint(SEARCH_ID, "Search", search);
    }

    private boolean fits(String text) {
        return text.toLowerCase(Locale.ROOT).contains(search.get().toLowerCase(Locale.ROOT));
    }

    /**
     * A list of lines, found by their names or by what is said.
     *
     * @param id What it is for, which is also its label.
     * @param now What it shows while it is closed.
     * @param canEnd Whether the end can be picked.
     * @param width How wide it is.
     * @return What the file has to say for the one that was picked just now, {@link #NEW}, {@link
     *     #END}, or null if nothing was.
     */
    String line(@NonNull String id, @NonNull String now, boolean canEnd, float width) {
        IkGui.setNextItemWidth(width);
        if (!IkGui.beginCombo(id, now, ComboFlags.HEIGHT_LARGE)) {
            return null;
        }
        search();
        String out = null;
        if (IkGui.selectable("A new line")) {
            out = NEW;
        }
        if (canEnd && IkGui.selectable("The end")) {
            out = END;
        }
        final String here = desk.getDialog();
        out = linesOf(here, "", out);
        if (!search.isEmpty()) {
            for (Dialog<?, ?> other : desk.project().dialogs().values()) {
                if (!other.id().equals(here)) {
                    out =
                            linesOf(
                                    other.id(),
                                    desk.project().within(here, other.id()) + Dialog.INTO,
                                    out);
                }
            }
        }
        IkGui.endCombo();
        return out;
    }

    private String linesOf(String dialog, String prefix, String before) {
        String out = before;
        for (String name : desk.project().dialogs().get(dialog).lines().keySet()) {
            final String label =
                    prefix + name + "  " + Look.shortened(desk.gist(dialog, Entry.line(name)), 60);
            if (fits(label) && IkGui.selectable(label)) {
                out = prefix + name;
            }
        }
        return out;
    }

    /**
     * A button for a list of everything conditions can ask.
     *
     * @param label What the button says.
     * @param id What it is for.
     * @return What was picked just now, or null.
     */
    String question(@NonNull String label, @NonNull String id) {
        final String popup = "Questions" + id;
        if (IkGui.smallButton(label + id)) {
            search.set("");
            IkGui.openPopup(popup);
        }
        IkGui.setItemTooltip("Lists what can be asked");
        String out = null;
        if (IkGui.beginPopup(popup)) {
            search();
            IkGui.beginChild("all", 560, 320);
            for (Question one : desk.project().questions(desk.getDialog())) {
                if (fits(one.text() + " " + one.help())) {
                    if (IkGui.selectable(one.text())) {
                        out = one.text();
                    }
                    IkGui.indent();
                    Look.wrapped(Look.QUIET, one.help());
                    IkGui.unindent();
                }
            }
            IkGui.endChild();
            if (out != null) {
                IkGui.closeCurrentPopup();
            }
            IkGui.endPopup();
        }
        return out;
    }
}
