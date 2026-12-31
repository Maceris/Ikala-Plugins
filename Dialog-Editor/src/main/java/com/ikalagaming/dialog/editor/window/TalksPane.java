package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.Problem;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.edit.Entry;
import com.ikalagaming.dialog.editor.edit.Names;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.flags.TreeNodeFlags;

import lombok.NonNull;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Lists all conversations and what is still to be done in them, and begins new ones. */
final class TalksPane {

    /** The label of the button for a new conversation. */
    static final String NEW = "New conversation";

    /** The label of the button to write it. */
    static final String BEGIN = "Write it";

    /** The ID of the box for what is said first. */
    static final String FIRST_ID = "##first";

    /** The ID of the list of whom it is with. */
    static final String WHO_ID = "##who";

    private final Desk<?, ?> desk;
    private final Boxes boxes;
    private final Pickers pickers;
    private final IkString filter = new IkString();
    private final IkString name = new IkString();
    private final IkString first = new IkString(1000);

    /** What a new conversation is a part of, or null for that of the current one. */
    private String place;

    /** Whom a new conversation is with, or empty. */
    private String who = "";

    /**
     * Make the pane.
     *
     * @param desk What it shows.
     * @param boxes The text boxes.
     */
    TalksPane(@NonNull Desk<?, ?> desk, @NonNull Boxes boxes) {
        this.desk = desk;
        this.boxes = boxes;
        pickers = new Pickers(desk);
    }

    /** Draw it. */
    void draw() {
        IkGui.setNextItemWidth(-1);
        IkGui.inputTextWithHint("##filter", "Find", filter);
        final Map<String, Integer> todos = desk.todoCounts();
        final Set<String> wrong =
                desk.getEditor().getProblems().stream()
                        .filter(Problem::isError)
                        .map(Problem::dialog)
                        .filter(one -> one != null)
                        .collect(Collectors.toSet());
        String group = "";
        for (String id : desk.project().dialogs().keySet()) {
            if (!id.contains(filter.get())) {
                continue;
            }
            final int colon = id.indexOf(':');
            if (!id.substring(0, colon + 1).equals(group)) {
                group = id.substring(0, colon + 1);
                IkGui.textColored(Look.QUIET, id.substring(0, Math.max(0, colon)));
            }
            if (IkGui.selectable(
                    "  " + id.substring(colon + 1) + "##" + id, id.equals(desk.getDialog()))) {
                desk.select(id, null);
            }
            if (todos.containsKey(id)) {
                Look.beside(Look.TODO, todos.get(id) + "!");
            }
            if (wrong.contains(id)) {
                Look.beside(Look.WRONG, "wrong");
            }
        }
        IkGui.spacing();
        if (IkGui.button(NEW)) {
            name.set("");
            first.set("");
            who = "";
            place = null;
            IkGui.openPopup(NEW);
        }
        drawNew();
        if (!desk.getTodos().isEmpty()
                && IkGui.collapsingHeader(
                        "To do: " + desk.getTodos().size() + "###todo",
                        TreeNodeFlags.DEFAULT_OPEN)) {
            drawTodos();
        }
    }

    private void drawTodos() {
        int number = 0;
        for (Desk.Todo todo : desk.getTodos()) {
            IkGui.pushID(number);
            ++number;
            if (IkGui.textLink(todo.entry().name())) {
                desk.select(todo.dialog(), todo.entry());
            }
            IkGui.popID();
            Look.wrapped(Look.TODO, todo.text());
        }
    }

    private void drawNew() {
        if (!IkGui.beginPopup(NEW)) {
            return;
        }
        final String now = desk.getDialog();
        final List<String> places = desk.project().places();
        if (place == null) {
            final String same = now == null ? "" : now.substring(0, Math.max(0, now.indexOf(':')));
            place = places.contains(same) ? same : places.getFirst();
        }
        if (places.size() > 1) {
            final String picked =
                    pickers.choice("Part of", place, places.stream().map(Choice::of).toList(), 260);
            place = picked == null ? place : picked;
        }
        final String about = place + ":";
        final String picked =
                pickers.choice(
                        "With" + WHO_ID,
                        who.isEmpty() ? "Whom?" : who,
                        desk.project().choices(Project.PEOPLE, about),
                        260);
        if (picked != null) {
            who = picked;
            if (name.isEmpty()) {
                name.set(free(place));
            }
        }
        IkGui.setNextItemWidth(260);
        IkGui.inputText("Name", name);
        IkGui.setItemTooltip("What the files are called");
        IkGui.setNextItemWidth(420);
        IkGui.inputTextWithHint(FIRST_ID, "What they say first", first);
        final String id = about + name.get();
        final boolean isTaken = desk.project().dialogs().containsKey(id);
        final boolean isGood = Names.isGood(name.get());
        if (isTaken) {
            Look.wrapped(Look.WRONG, "There is one of that name already");
        } else if (!isGood && !name.isEmpty()) {
            Look.wrapped(
                    Look.WRONG, "Names are small letters, digits and _, and start with a letter");
        }
        IkGui.beginDisabled(isTaken || !isGood || who.isEmpty() || first.isEmpty());
        if (IkGui.button(BEGIN)) {
            begin(id);
        }
        IkGui.endDisabled();
        boxes.refusal(BEGIN);
        if (id.equals(now)) {
            IkGui.closeCurrentPopup();
        }
        IkGui.endPopup();
    }

    /** Names are taken from whom it is with. */
    private String free(String place) {
        final Set<String> taken =
                desk.project().dialogs().keySet().stream()
                        .filter(one -> one.startsWith(place + ":"))
                        .map(one -> one.substring(place.length() + 1))
                        .collect(Collectors.toSet());
        return Names.suggest(plain(who), "someone", taken);
    }

    private static String plain(String id) {
        return id.substring(id.indexOf(':') + 1);
    }

    private void begin(String id) {
        final String parent = desk.project().usualParent(id);
        // What can be said to anyone can be said here too
        final List<String> replies =
                parent == null
                        ? List.of()
                        : desk.project().dialogs().get(parent).lines().values().stream()
                                .findFirst()
                                .map(line -> line.replies())
                                .orElse(List.of());
        final String whom = who;
        final String text = first.get().strip();
        desk.begin(
                BEGIN,
                id,
                it ->
                        it.begin(
                                Names.suggest(plain(whom), "other", List.of()),
                                whom,
                                parent == null ? null : desk.project().within(id, parent),
                                replies,
                                text));
    }

    /**
     * Look at the line or reply a problem is about.
     *
     * @param problem The problem.
     */
    void goTo(@NonNull Problem problem) {
        final Entry entry = desk.about(problem);
        if (problem.dialog() != null) {
            desk.select(problem.dialog(), entry);
        }
    }
}
