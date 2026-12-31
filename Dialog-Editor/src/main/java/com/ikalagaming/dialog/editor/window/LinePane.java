package com.ikalagaming.dialog.editor.window;

import com.ikalagaming.content.yaml.YamlText;
import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogReader;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.EffectKind;
import com.ikalagaming.dialog.editor.Maker;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.Question;
import com.ikalagaming.dialog.editor.edit.Entry;
import com.ikalagaming.dialog.editor.edit.Names;
import com.ikalagaming.dialog.editor.edit.Source;
import com.ikalagaming.dialog.editor.edit.Way;
import com.ikalagaming.dialog.editor.edit.Writing;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.flags.TreeNodeFlags;
import com.ikalagaming.util.schema.Nested;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Shows everything about the line or reply that is selected, to change it.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
final class LinePane<T, E> {

    /** The ID of the box with the name of what is selected. */
    static final String NAME_ID = "##name";

    /** The label of the button to play from there. */
    static final String PLAY = "Play from here";

    /** The label of the button to add an effect. */
    static final String ADD_EFFECT = "Add what happens";

    /** What goes before the number of a field of something new in its ID. */
    static final String MADE_ID = "##made";

    /** The label of the button to make something new. */
    static final String MAKE = "Make it";

    /** The longest text for something new. */
    private static final int LONGEST = 1000;

    /** How much room there is for labels, in pixels. */
    private static final float LABELS = 90;

    private static final String NOTHING = "-";

    private final Desk<T, E> desk;
    private final Boxes boxes;
    private final Pickers pickers;
    private final Phrases<T, E> phrases;
    private final ScriptPane<T, E> script;

    /** Whether the last frame asked whether to delete what is selected. */
    private boolean isAsking;

    /** The values for something new. */
    private final List<IkString> made = new ArrayList<>();

    /** What was drawn last. */
    private Entry last;

    /**
     * Make the pane.
     *
     * @param desk What it shows.
     * @param boxes The text boxes.
     * @param script Where new lines are written.
     */
    LinePane(@NonNull Desk<T, E> desk, @NonNull Boxes boxes, @NonNull ScriptPane<T, E> script) {
        this.desk = desk;
        this.boxes = boxes;
        this.script = script;
        pickers = new Pickers(desk);
        phrases = new Phrases<>(desk);
    }

    /** Draw it. */
    void draw() {
        final Entry entry = desk.getSelected();
        if (desk.current() == null) {
            return;
        }
        if (!Objects.equals(last, entry)) {
            isAsking = false;
            last = entry;
        }
        if (desk.getNow() == null) {
            Look.wrapped(
                    Look.WRONG, "Its files have a mistake that has to be fixed by hand first.");
            return;
        }
        if (entry == null) {
            drawWhole();
            return;
        }
        if (desk.from(entry) == null) {
            return;
        }
        drawHead(entry);
        if (!desk.canChange(entry)) {
            drawInherited(entry);
        } else if (entry.isLine()) {
            drawLine(entry);
        } else {
            drawReply(entry);
        }
        drawLeading(entry);
    }

    /** An ID for a box about something, different for each conversation and language. */
    private String id(String what, Entry entry) {
        return "##"
                + what
                + " "
                + (entry == null ? "" : entry.name())
                + " "
                + desk.getLanguage()
                + " "
                + desk.getDialog();
    }

    private static void label(String text) {
        IkGui.alignTextToFramePadding();
        IkGui.textColored(Look.QUIET, text);
        IkGui.sameLine(LABELS, 0);
    }

    // What both have

    private void drawHead(Entry entry) {
        IkGui.alignTextToFramePadding();
        IkGui.textColored(
                entry.isLine() ? Look.SPEAKER : Look.REPLY, entry.isLine() ? "Line" : "Reply");
        IkGui.sameLine();
        if (!desk.canChange(entry)) {
            IkGui.text(entry.name());
            return;
        }
        // Its label stays the same, so there is always the same way to it
        IkGui.pushID(id("head", entry));
        final String name = boxes.line(NAME_ID, entry.name(), "", -1);
        IkGui.popID();
        IkGui.setItemTooltip("What files call it. Every file that names it is changed");
        if (name != null) {
            desk.change(
                    NAME_ID,
                    "Rename " + entry.name(),
                    it -> {
                        it.rename(entry, name);
                        return new Entry(entry.isLine(), name);
                    },
                    null);
        }
        if (entry.isLine()) {
            playButton(entry);
            IkGui.sameLine();
        }
        if (!isAsking && IkGui.button("Delete")) {
            isAsking = true;
        }
        if (isAsking) {
            drawDeleting(entry);
        }
    }

    private void playButton(Entry entry) {
        if (IkGui.button(PLAY)) {
            desk.later(() -> desk.getPlay().startAt(desk.getDialog(), entry.name()));
        }
    }

    private void drawDeleting(Entry entry) {
        final List<Entry> leading = Writing.leading(desk.project(), desk.getDialog(), entry);
        final int others = desk.project().uses(desk.getDialog(), entry.name()).size();
        IkGui.newLine();
        if (!leading.isEmpty()) {
            Look.wrapped(
                    Look.TODO,
                    (entry.isLine()
                                    ? "The conversation ends there instead for: "
                                    : "It is no longer offered by: ")
                            + String.join(", ", leading.stream().map(Entry::name).toList()));
        }
        if (entry.isLine() && others > 0) {
            Look.wrapped(Look.TODO, "Other files start here, and have to be changed first.");
        }
        IkGui.beginDisabled(entry.isLine() && others > 0);
        if (IkGui.button("Delete " + entry.name())) {
            isAsking = false;
            desk.change(id("delete", entry), "Delete " + entry.name(), it -> it.delete(entry));
        }
        IkGui.endDisabled();
        IkGui.sameLine();
        if (IkGui.button("Keep it")) {
            isAsking = false;
        }
    }

    private void drawInherited(Entry entry) {
        final String from = desk.from(entry);
        IkGui.textWrapped("This is from " + from + ", and is changed there for all who use it.");
        if (IkGui.button("Go to " + from)) {
            desk.select(from, entry);
        }
        if (entry.isLine()) {
            IkGui.sameLine();
            playButton(entry);
        }
    }

    private void drawLeading(Entry entry) {
        IkGui.separatorText(entry.isLine() ? "Leads here" : "Offered by");
        final boolean isStart =
                entry.isLine()
                        && desk.current().start().stream()
                                .anyMatch(way -> way.go().equals(entry.name()));
        if (isStart) {
            IkGui.text("The start");
        }
        final List<Entry> all = Writing.leading(desk.project(), desk.getDialog(), entry);
        for (Entry one : all) {
            if (IkGui.textLink(one.name() + "##leads" + one.isLine())) {
                desk.select(desk.getDialog(), one);
            }
            IkGui.sameLine();
            IkGui.textColored(Look.QUIET, Look.shortened(desk.gist(desk.getDialog(), one), 40));
        }
        if (entry.isLine()) {
            desk.project()
                    .uses(desk.getDialog(), entry.name())
                    .forEach(
                            use ->
                                    IkGui.text(
                                            use.file().getFileName()
                                                    + ": "
                                                    + String.join(".", use.path())));
        }
        if (all.isEmpty()
                && !isStart
                && desk.project().uses(desk.getDialog(), entry.name()).isEmpty()) {
            IkGui.textColored(Look.TODO, "Nothing in this conversation");
        }
    }

    private void drawLine(Entry entry) {
        final Map<String, Object> fields = desk.getNow().fields(entry);
        final List<Choice> roles = desk.project().choices(Project.OTHERS, desk.getDialog());
        if (roles.size() > 1) {
            field(entry, DialogReader.KEY_BY, "Said by", roles, desk.current().partner());
        }
        drawWords(entry);
        drawPool(entry, fields);
        drawEffects(entry, fields);
        drawOffers(entry, "Can be answered with");
        if (desk.getNow().offered(entry).isEmpty()) {
            drawWays("Goes on with", Source.of(entry), desk.line(entry).next());
        }
        drawTodo(entry, fields);
    }

    private void drawReply(Entry entry) {
        final Map<String, Object> fields = desk.getNow().fields(entry);
        final Dialog.Reply<T, E> reply = desk.reply(entry);
        drawWords(entry);
        IkGui.separatorText("Only if");
        test(
                id("if", entry),
                text(fields.get(DialogReader.KEY_IF)),
                reply.test(),
                value -> set(entry, DialogReader.KEY_IF, value));
        drawWith(entry);
        final boolean isOnce = Boolean.TRUE.equals(fields.get(DialogReader.KEY_ONCE));
        if (IkGui.checkbox("Can be picked only once", isOnce)) {
            set(entry, DialogReader.KEY_ONCE, isOnce ? null : true);
        }
        IkGui.setItemTooltip("It is gone after that, for whoever picked it");
        if (!reply.isMenu()) {
            drawPrice(entry, fields);
        }
        drawNeeds(entry, DialogReader.KEY_NEEDS, "Shown, but locked, unless", reply.needs());
        if (!reply.isMenu()) {
            drawTrial(entry, fields, reply);
            drawPool(entry, fields);
            drawEffects(entry, fields);
        }
        if (reply.trial() == null && (!reply.isMenu() || reply.use() != null)) {
            drawWays("Leads to", Source.of(entry), reply.next());
        }
        final boolean isPlain =
                reply.trial() == null
                        && reply.price() == null
                        && reply.effects().isEmpty()
                        && reply.next().isEmpty();
        if (reply.isMenu() && reply.use() == null || isPlain) {
            drawOffers(entry, "Opens a menu with");
        }
        drawTodo(entry, fields);
    }

    // Fields

    private void set(Entry entry, String key, Object value) {
        desk.change(
                id(key, entry),
                "Change " + key + " of " + entry.name(),
                it -> it.field(entry, key, value));
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    /** A field with one of several choices, or none of them. */
    private void field(Entry entry, String key, String label, List<Choice> from, String usual) {
        final String now = text(desk.getNow().fields(entry).get(key));
        label(label);
        final String none = usual == null ? NOTHING : usual;
        final String picked =
                pickers.choice(id(key, entry), now.isEmpty() ? none : now, withNone(from), -1);
        if (picked != null) {
            set(entry, key, picked.isEmpty() ? null : picked);
        }
        boxes.refusal(id(key, entry));
    }

    private static List<Choice> withNone(List<Choice> from) {
        return Stream.concat(Stream.of(new Choice("", NOTHING)), from.stream()).toList();
    }

    private void drawTodo(Entry entry, Map<String, Object> fields) {
        IkGui.separatorText("Still to do");
        final String todo =
                boxes.line(
                        id(DialogReader.KEY_TODO, entry),
                        text(fields.get(DialogReader.KEY_TODO)),
                        "A note for later",
                        -1);
        if (todo != null) {
            set(entry, DialogReader.KEY_TODO, todo.isEmpty() ? null : todo);
        }
    }

    /** A condition, with what it means and a list of everything there is to ask. */
    private void test(String id, String now, T meaning, Consumer<String> change) {
        final float room = IkGui.getFrameHeight() + IkGui.getStyle().variable.itemSpacing.x;
        final String typed = boxes.line(id, now, "always", -room);
        String next = typed;
        IkGui.sameLine();
        final String asked = pickers.question("?", id);
        if (asked != null) {
            next = now.isEmpty() ? asked : now + " and " + asked;
        }
        if (next != null) {
            change.accept(next.isEmpty() ? null : next);
        }
        if (meaning != null) {
            final String words = desk.project().describe(meaning);
            if (!words.equals(now)) {
                Look.wrapped(Look.NEEDS, words);
            }
        }
    }

    /** A number, or a formula for one. */
    private static Object amount(String text) {
        return text.matches("\\d{1,9}") ? (Object) Integer.valueOf(text) : text;
    }

    private void drawPrice(Entry entry, Map<String, Object> fields) {
        label("Costs");
        final String price =
                boxes.line(
                        id(DialogReader.KEY_PRICE, entry),
                        text(fields.get(DialogReader.KEY_PRICE)),
                        "nothing",
                        -1);
        if (price != null) {
            set(entry, DialogReader.KEY_PRICE, price.isEmpty() ? null : amount(price));
        }
    }

    private void drawWith(Entry entry) {
        final List<Choice> others = desk.project().choices(Project.OTHERS, desk.getDialog());
        if (others.size() < 2) {
            return;
        }
        final List<String> now =
                Nested.oneOrMoreTexts(desk.getNow().fields(entry).get(DialogReader.KEY_WITH));
        label("Needs there");
        for (Choice one : others.subList(1, others.size())) {
            final boolean isIn = now.contains(one.value());
            if (IkGui.checkbox(one.label() + id("with", entry), isIn)) {
                final List<Object> next = new ArrayList<>(now);
                if (isIn) {
                    next.remove(one.value());
                } else {
                    next.add(one.value());
                }
                set(entry, DialogReader.KEY_WITH, next.isEmpty() ? null : next);
            }
        }
    }

    /** Conditions that each have something to say about them. */
    private void drawNeeds(Entry entry, String key, String title, List<Dialog.Need<T>> meanings) {
        IkGui.separatorText(title);
        final List<?> now = Nested.oneOrMore(desk.getNow().fields(entry).get(key));
        final List<Choice> messages = desk.project().choices(Project.MESSAGES, desk.getDialog());
        for (int i = 0; i < now.size(); ++i) {
            final int at = i;
            final Map<String, Object> need = Nested.fields(now.get(i));
            test(
                    id(key + i, entry),
                    text(need.get(DialogReader.KEY_TEST)),
                    i < meanings.size() ? meanings.get(i).test() : null,
                    value ->
                            setItem(
                                    entry,
                                    key,
                                    at,
                                    value == null
                                            ? null
                                            : with(need, DialogReader.KEY_TEST, value)));
            label("Says");
            final String say = text(need.get(DialogReader.KEY_SAY));
            final String picked =
                    pickers.choice(
                            id(key + " say " + i, entry), named(messages, say), messages, -1);
            if (picked != null) {
                setItem(entry, key, at, with(need, DialogReader.KEY_SAY, picked));
            }
        }
        final List<Question> questions = desk.project().questions(desk.getDialog());
        if (questions.isEmpty()) {
            return;
        }
        final String first = questions.getFirst().text();
        if (!messages.isEmpty()) {
            final String asked = pickers.question("Add ...", id(key + " add", entry));
            if (asked != null) {
                final Map<String, Object> need = new LinkedHashMap<>();
                need.put(DialogReader.KEY_TEST, asked);
                need.put(DialogReader.KEY_SAY, messages.getFirst().value());
                setItem(entry, key, now.size(), need);
            }
            IkGui.sameLine();
        }
        drawMaker(
                Project.MESSAGES,
                id(key + " new", entry),
                (it, say) -> {
                    final Map<String, Object> need = new LinkedHashMap<>();
                    need.put(DialogReader.KEY_TEST, first);
                    need.put(DialogReader.KEY_SAY, say);
                    putItem(it, entry, key, now.size(), need);
                });
        boxes.refusal(id(key, entry));
    }

    private static String named(List<Choice> from, String value) {
        return from.stream()
                .filter(one -> one.value().equals(value))
                .findFirst()
                .map(Choice::label)
                .orElse(value);
    }

    private static Map<String, Object> with(Map<String, Object> fields, String key, Object value) {
        final Map<String, Object> out = new LinkedHashMap<>(fields);
        out.put(key, value);
        return out;
    }

    /** Change, add or take away one of the things in a list. */
    private void setItem(Entry entry, String key, int at, Object value) {
        desk.change(
                id(key, entry),
                "Change " + key + " of " + entry.name(),
                it -> putItem(it, entry, key, at, value));
    }

    private static void putItem(Writing it, Entry entry, String key, int at, Object value) {
        final List<Object> next = new ArrayList<>(Nested.oneOrMore(it.fields(entry).get(key)));
        if (value == null) {
            next.remove(at);
        } else if (at < next.size()) {
            next.set(at, value);
        } else {
            next.add(value);
        }
        if (next.isEmpty()) {
            it.field(entry, key, null);
        } else {
            it.field(entry, key, next.size() == 1 && isOne(key) ? next.getFirst() : next);
        }
    }

    /** Whether a list with one thing is written without the list. */
    private static boolean isOne(String key) {
        return DialogReader.KEY_DO.equals(key);
    }

    // Words

    private void drawWords(Entry entry) {
        final Words words = desk.project().find(desk.getDialog(), entry.name(), desk.getLanguage());
        if (!entry.isLine()) {
            IkGui.separatorText("Also typed as");
            final String also =
                    boxes.line(
                            id(Words.KEY_ALSO, entry),
                            words == null ? "" : String.join(", ", words.also()),
                            "Other words for it, with commas between",
                            -1);
            if (also != null) {
                final List<Object> all = new ArrayList<>(listed(also));
                setWord(entry, Words.KEY_ALSO, all.isEmpty() ? null : all);
            }
        }
        IkGui.separatorText(entry.isLine() ? "Ways to say it" : "Said aloud");
        if (words != null) {
            for (int i = 0; i < words.ways().size(); ++i) {
                drawWay(entry, i, words.ways().get(i));
            }
        }
        final boolean isEmpty = words == null || words.ways().isEmpty();
        final Boxes.Typed more = moreBox(entry, isEmpty);
        if (more.text() != null && !more.text().isEmpty()) {
            final String id = id("more", entry);
            boxes.clear(id);
            desk.change(id, "Words of " + entry.name(), it -> it.say(entry, more.text()));
        }
        label("Note");
        final String note =
                boxes.line(
                        id(Words.KEY_NOTE, entry),
                        words == null ? "" : text(words.note()),
                        "What translators should know",
                        -1);
        if (note != null) {
            setWord(entry, Words.KEY_NOTE, note.isEmpty() ? null : note);
        }
    }

    private Boxes.Typed moreBox(Entry entry, boolean isEmpty) {
        IkGui.textColored(
                Look.QUIET,
                isEmpty
                        ? entry.isLine() ? "What is said:" : "What is said, if not nothing:"
                        : "Another way to say it:");
        return boxes.tall(id("more", entry), "");
    }

    private static List<String> listed(String text) {
        return Stream.of(text.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private void setWord(Entry entry, String key, Object value) {
        desk.change(
                id(key, entry),
                "Change " + key + " of " + entry.name(),
                it -> it.wordField(entry, key, value));
    }

    private void setWay(
            Entry entry, Words.Way way, List<String> when, List<Words.Said> said, String id) {
        desk.change(id, "Words of " + entry.name(), it -> it.way(way.field(), when, said));
    }

    private void drawWay(Entry entry, int number, Words.Way way) {
        final String id = id("way" + number, entry);
        label("When");
        final float room = 2 * IkGui.getFrameHeight() + 10;
        final String when = boxes.line(id, String.join(", ", way.when()), "always", -room);
        if (when != null) {
            setWay(entry, way, listed(when), way.said(), id);
        }
        IkGui.sameLine();
        final List<Choice> facts = desk.project().choices(Project.FACTS, desk.getDialog());
        final String fact = pickFact(id, facts);
        if (fact != null && !way.when().contains(fact)) {
            final List<String> next = new ArrayList<>(way.when());
            next.add(fact);
            setWay(entry, way, next, way.said(), id);
        }
        IkGui.sameLine();
        if (IkGui.smallButton("x" + id)) {
            setWay(entry, way, way.when(), List.of(), id);
        }
        IkGui.setItemTooltip("Take this way to say it out");
        for (int i = 0; i < way.said().size(); ++i) {
            drawSaid(entry, way, i, id);
        }
        final List<Choice> roles = desk.project().choices(Project.ROLES, desk.getDialog());
        final String next =
                pickers.choice("##answers" + id, "Then someone else says ...", roles, -1);
        if (next != null) {
            final List<Words.Said> said = new ArrayList<>();
            // What was said by whoever says the line needs a name now
            way.said()
                    .forEach(
                            one ->
                                    said.add(
                                            one.who() == null
                                                    ? new Words.Said(usual(entry), one.text())
                                                    : one));
            said.add(new Words.Said(next, "..."));
            setWay(entry, way, way.when(), said, id);
        }
        IkGui.spacing();
    }

    private String pickFact(String id, List<Choice> facts) {
        final String popup = "Facts" + id;
        if (IkGui.smallButton("+" + popup.substring(5))) {
            IkGui.openPopup(popup);
        }
        IkGui.setItemTooltip("Lists what words can be chosen by");
        String out = null;
        if (IkGui.beginPopup(popup)) {
            for (Choice one : facts) {
                if (IkGui.selectable(
                        one.label().equals(one.value())
                                ? one.value()
                                : one.value() + "  " + one.label())) {
                    out = one.value();
                }
            }
            IkGui.endPopup();
        }
        return out;
    }

    private String usual(Entry entry) {
        return entry.isLine() ? desk.current().speaker(desk.line(entry)) : Dialog.ACTOR;
    }

    private void drawSaid(Entry entry, Words.Way way, int at, String id) {
        final Words.Said said = way.said().get(at);
        if (said.who() != null) {
            IkGui.textColored(Look.SPEAKER, said.who() + ":");
        }
        final String here = id + " " + at;
        final String text = boxes.tall(here, said.text()).text();
        if (text == null) {
            return;
        }
        final List<Words.Said> next = new ArrayList<>(way.said());
        if (text.isEmpty()) {
            next.remove(at);
        } else {
            next.set(at, new Words.Said(said.who(), text));
        }
        setWay(entry, way, way.when(), next, here);
    }

    private void drawPool(Entry entry, Map<String, Object> fields) {
        final List<Choice> pools = desk.project().choices(Project.POOLS, desk.getDialog());
        if (!pools.isEmpty() || fields.containsKey(DialogReader.KEY_POOL)) {
            field(entry, DialogReader.KEY_POOL, "Shared words", pools, null);
        }
    }

    // What happens

    private void drawEffects(Entry entry, Map<String, Object> fields) {
        IkGui.separatorText("What happens");
        final List<?> now = Nested.oneOrMore(fields.get(DialogReader.KEY_DO));
        final List<E> meanings =
                entry.isLine() ? desk.line(entry).effects() : desk.reply(entry).effects();
        for (int i = 0; i < now.size(); ++i) {
            IkGui.pushID(i);
            drawEffect(
                    entry,
                    i,
                    Nested.fields(now.get(i)),
                    i < meanings.size() ? desk.project().describeEffect(meanings.get(i)) : "");
            IkGui.popID();
        }
        final List<EffectKind> kinds = desk.project().effects();
        IkGui.setNextItemWidth(-1);
        if (IkGui.beginCombo("##add effect", ADD_EFFECT)) {
            for (EffectKind kind : kinds) {
                if (IkGui.selectable(kind.label())) {
                    final List<String> values =
                            kind.fields().stream().map(this::usualValue).toList();
                    setItem(entry, DialogReader.KEY_DO, now.size(), kind.write().apply(values));
                }
                IkGui.setItemTooltip(kind.help());
            }
            IkGui.endCombo();
        }
        boxes.refusal(id(DialogReader.KEY_DO, entry));
    }

    private String usualValue(EffectKind.Part part) {
        if (!part.usual().isEmpty() || part.choices() == null) {
            return part.usual();
        }
        final List<Choice> from = desk.project().choices(part.choices(), desk.getDialog());
        return from.isEmpty() ? "" : from.getFirst().value();
    }

    private void drawEffect(Entry entry, int at, Map<String, Object> now, String meaning) {
        final boolean isOpen =
                IkGui.treeNodeEx(
                        "##effect",
                        TreeNodeFlags.DEFAULT_OPEN | TreeNodeFlags.ALLOW_OVERLAP,
                        meaning);
        IkGui.sameLine();
        IkGui.setCursorPosX(
                IkGui.getCursorPosX()
                        + IkGui.getContentRegionAvailableX()
                        - IkGui.getTextLineHeight());
        if (IkGui.smallButton("x")) {
            setItem(entry, DialogReader.KEY_DO, at, null);
        }
        if (!isOpen) {
            return;
        }
        EffectKind kind = null;
        List<String> values = null;
        for (EffectKind one : desk.project().effects()) {
            values = one.read().apply(now);
            if (values != null) {
                kind = one;
                break;
            }
        }
        if (kind == null) {
            drawRaw(entry, at, now);
        } else {
            for (int i = 0; i < kind.fields().size(); ++i) {
                final String next =
                        drawPart(
                                id("do" + at + " " + i, entry),
                                kind.fields().get(i),
                                values.get(i));
                if (next != null) {
                    final List<String> all = new ArrayList<>(values);
                    all.set(i, next);
                    setItem(entry, DialogReader.KEY_DO, at, kind.write().apply(all));
                }
                final EffectKind of = kind;
                final List<String> old = values;
                final int number = i;
                drawMaker(
                        kind.fields().get(i).choices(),
                        id("do" + at + " " + i, entry),
                        (it, value) -> {
                            final List<String> all = new ArrayList<>(old);
                            all.set(number, value);
                            putItem(it, entry, DialogReader.KEY_DO, at, of.write().apply(all));
                        });
            }
        }
        IkGui.treePop();
    }

    private String drawPart(String id, EffectKind.Part part, String value) {
        label(part.label());
        if (part.choices() == null) {
            return boxes.line(id, value, "", -1);
        }
        final List<Choice> from = desk.project().choices(part.choices(), desk.getDialog());
        return pickers.choice(id, named(from, value), from, -1);
    }

    /**
     * A button to make something new for a field, with what has to be said about it.
     *
     * @param what What the field picks from.
     * @param id What it is for.
     * @param use Has the field say it.
     */
    private void drawMaker(String what, String id, BiConsumer<Writing, String> use) {
        final Maker maker = what == null ? null : desk.project().maker(what);
        if (maker == null) {
            return;
        }
        final String popup = maker.label() + id;
        if (IkGui.smallButton(popup)) {
            made.clear();
            maker.fields().forEach(part -> made.add(new IkString(usualValue(part), LONGEST)));
            IkGui.openPopup(popup);
        }
        boxes.refusal(popup);
        if (!IkGui.beginPopup(popup)) {
            return;
        }
        boolean isFull = true;
        for (int i = 0; i < maker.fields().size(); ++i) {
            final EffectKind.Part part = maker.fields().get(i);
            final IkString value = made.get(i);
            if (part.choices() == null) {
                IkGui.setNextItemWidth(420);
                IkGui.inputText(part.label() + MADE_ID + i, value);
            } else {
                final List<Choice> from = desk.project().choices(part.choices(), desk.getDialog());
                final String picked =
                        pickers.choice(
                                part.label() + MADE_ID + i, named(from, value.get()), from, 420);
                if (picked != null) {
                    value.set(picked, true);
                }
            }
            isFull &= !value.get().isBlank();
        }
        IkGui.beginDisabled(!isFull);
        if (IkGui.button(MAKE)) {
            final List<String> values = made.stream().map(one -> one.get().strip()).toList();
            desk.change(popup, maker.label(), it -> use.accept(it, it.make(maker, values)));
            IkGui.closeCurrentPopup();
        }
        IkGui.endDisabled();
        IkGui.endPopup();
    }

    /** Something no list has, as the file says it. */
    private void drawRaw(Entry entry, int at, Map<String, Object> now) {
        final String prefix = DialogReader.KEY_DO + ": ";
        final String text =
                YamlText.of("", 0)
                        .with(Writing.map(DialogReader.KEY_DO, now))
                        .text()
                        .strip()
                        .substring(prefix.length());
        final String id = id("raw" + at, entry);
        final String typed = boxes.tall(id, text).text();
        if (typed == null) {
            return;
        }
        desk.change(
                id,
                "What happens at " + entry.name(),
                it -> {
                    final Object value = YamlText.of(prefix + typed, 0).value();
                    final List<Object> all =
                            new ArrayList<>(
                                    Nested.oneOrMore(it.fields(entry).get(DialogReader.KEY_DO)));
                    all.set(at, Nested.fields(value).get(DialogReader.KEY_DO));
                    it.field(entry, DialogReader.KEY_DO, all.size() == 1 ? all.getFirst() : all);
                });
    }

    // Trying something

    private void drawTrial(Entry entry, Map<String, Object> fields, Dialog.Reply<T, E> reply) {
        IkGui.separatorText("Something is tried");
        final List<Choice> checks = desk.project().choices(Project.CHECKS, desk.getDialog());
        final String now = text(fields.get(DialogReader.KEY_CHECK));
        final String id = id(DialogReader.KEY_CHECK, entry);
        final String picked =
                pickers.choice(
                        id, now.isEmpty() ? NOTHING : named(checks, now), withNone(checks), -1);
        if (picked != null) {
            desk.change(
                    id,
                    "What is tried by " + entry.name(),
                    it -> it.check(entry, picked.isEmpty() ? null : picked));
        }
        boxes.refusal(id);
        final Dialog.Trial<T> trial = reply.trial();
        if (trial == null) {
            return;
        }
        label("Difficulty");
        final String difficulty =
                boxes.line(
                        id(DialogReader.KEY_DIFFICULTY, entry),
                        text(fields.get(DialogReader.KEY_DIFFICULTY)),
                        "",
                        -1);
        if (difficulty != null) {
            set(
                    entry,
                    DialogReader.KEY_DIFFICULTY,
                    difficulty.isEmpty() ? null : amount(difficulty));
        }
        IkGui.textColored(
                Look.QUIET, desk.getPlay().getRehearsal().attempt(desk.getDialog(), trial).text());
        IkGui.setItemTooltip("For who is set below, in Play");
        final boolean canRetry = Boolean.TRUE.equals(fields.get(DialogReader.KEY_RETRY));
        if (IkGui.checkbox("Can be tried again", canRetry)) {
            set(entry, DialogReader.KEY_RETRY, canRetry ? null : true);
        }
        trial.then()
                .forEach(
                        (result, ways) ->
                                drawWays("After " + result, new Source(entry, result), ways));
        drawNeeds(entry, DialogReader.KEY_HELPS, "Easier if", trial.helps());
        drawNeeds(entry, DialogReader.KEY_HURTS, "Harder if", trial.hurts());
    }

    // Where it goes

    private void drawWays(String title, Source from, List<Dialog.Branch<T>> meanings) {
        IkGui.separatorText(title);
        final List<Way> now = desk.getNow().ways(from);
        final String about = id("ways " + from.result(), from.from());
        if (now.isEmpty()) {
            pickTarget(about, from, now, 0, "The end");
        }
        for (int i = 0; i < now.size(); ++i) {
            final int at = i;
            final Way way = now.get(i);
            IkGui.pushID(i);
            if (now.size() > 1 || way.test() != null) {
                IkGui.textColored(Look.QUIET, i == 0 ? "If" : "Otherwise, if");
                test(
                        about + i,
                        text(way.test()),
                        i < meanings.size() ? meanings.get(i).test() : null,
                        value -> lead(from, replaced(now, at, new Way(value, way.go()))));
            }
            pickTarget(about, from, now, i, phrases.target(way.go()));
            IkGui.popID();
        }
        boxes.refusal(about);
        final String asked =
                now.isEmpty() ? null : pickers.question("Somewhere else if ...", about);
        if (asked != null) {
            final List<Way> next = new ArrayList<>(now);
            next.addFirst(new Way(asked, now.getLast().go()));
            lead(from, next);
        }
    }

    private void lead(Source from, List<Way> ways) {
        desk.change(
                id("ways " + from.result(), from.from()),
                "Where " + (from.from() == null ? "it starts" : from.from().name() + " leads"),
                it -> it.lead(from, ways));
    }

    private static List<Way> replaced(List<Way> all, int at, Way way) {
        final List<Way> out = new ArrayList<>(all);
        out.set(at, way);
        return out;
    }

    private void pickTarget(String about, Source from, List<Way> now, int at, String shown) {
        final float room = 4 * IkGui.getFrameHeight();
        final String picked =
                pickers.line(about + " go", shown, true, at < now.size() ? -room : -1);
        if (at < now.size()) {
            IkGui.sameLine();
            if (IkGui.smallButton("Go" + about)) {
                final String go = now.get(at).go();
                final int into = go.lastIndexOf(Dialog.INTO);
                desk.select(
                        into < 0 ? desk.getDialog() : desk.whole(go.substring(0, into)),
                        Entry.line(go.substring(into + 1)));
            }
        }
        if (picked == null) {
            return;
        }
        if (Pickers.END.equals(picked)) {
            final List<Way> next = new ArrayList<>(now);
            if (at < next.size()) {
                next.remove(at);
            }
            lead(from, next);
            return;
        }
        if (!Pickers.NEW.equals(picked)) {
            final String test = at < now.size() ? now.get(at).test() : null;
            final List<Way> next = new ArrayList<>(now);
            if (at < next.size()) {
                next.remove(at);
            }
            next.add(at, new Way(test, picked));
            lead(from, next);
            return;
        }
        addLine(from, now, at);
    }

    /** Add a line without words, which are typed in the script right after. */
    private void addLine(Source from, List<Way> now, int at) {
        desk.change(
                id("ways " + from.result(), from.from()),
                "New line",
                it -> {
                    final String near =
                            from.from() != null && from.from().isLine() ? from.from().name() : null;
                    final String name = it.addLine(from, near, "");
                    final List<Way> next = new ArrayList<>(now);
                    final String test = at < next.size() ? next.remove(at).test() : null;
                    next.add(at, new Way(test, name));
                    it.lead(from, next);
                    return Entry.line(name);
                },
                script::typeWords);
    }

    // What can be answered

    private void drawOffers(Entry entry, String title) {
        IkGui.separatorText(title);
        final List<String> now = desk.getNow().offered(entry);
        for (int i = 0; i < now.size(); ++i) {
            final int at = i;
            final String name = now.get(i);
            IkGui.pushID(i);
            IkGui.beginDisabled(i == 0);
            if (IkGui.smallButton("^")) {
                desk.change(
                        id("offers", entry), "Move " + name, it -> it.offer(entry, name, at - 1));
            }
            IkGui.endDisabled();
            IkGui.sameLine();
            IkGui.beginDisabled(i == now.size() - 1);
            if (IkGui.smallButton("v")) {
                desk.change(
                        id("offers", entry), "Move " + name, it -> it.offer(entry, name, at + 1));
            }
            IkGui.endDisabled();
            IkGui.sameLine();
            if (IkGui.smallButton("x")) {
                desk.change(
                        id("offers", entry), "Don't offer " + name, it -> it.withdraw(entry, name));
            }
            IkGui.setItemTooltip("No longer offered here. It stays in the file");
            IkGui.sameLine();
            if (IkGui.textLink(name)) {
                desk.select(desk.getDialog(), Entry.reply(name));
            }
            IkGui.sameLine();
            IkGui.textColored(
                    Look.QUIET, Look.shortened(desk.gist(desk.getDialog(), Entry.reply(name)), 40));
            IkGui.popID();
        }
        boxes.refusal(id("offers", entry));
        final List<Choice> others =
                desk.current().replies().keySet().stream()
                        .filter(one -> !now.contains(one) && !one.equals(entry.name()))
                        .map(
                                one ->
                                        new Choice(
                                                one,
                                                one
                                                        + "  "
                                                        + Look.shortened(
                                                                desk.gist(
                                                                        desk.getDialog(),
                                                                        Entry.reply(one)),
                                                                40)))
                        .toList();
        if (IkGui.button("New reply")) {
            desk.change(
                    id("offers", entry),
                    "New reply",
                    it -> Entry.reply(it.addReply(entry, now.size(), "")),
                    script::typeWords);
        }
        if (!others.isEmpty()) {
            IkGui.sameLine();
            final String picked =
                    pickers.choice(id("offer", entry), "One there is ...", others, -1);
            if (picked != null) {
                desk.change(
                        id("offers", entry),
                        "Offer " + picked,
                        it -> it.offer(entry, picked, now.size()));
            }
        }
    }

    // The whole conversation

    private void drawWhole() {
        final String file = desk.project().logic(desk.getDialog()).getFileName().toString();
        IkGui.textColored(Look.SPEAKER, desk.getDialog());
        IkGui.sameLine();
        IkGui.textColored(Look.QUIET, file);
        if (IkGui.button("Play it")) {
            desk.later(() -> desk.getPlay().start(desk.getDialog()));
        }
        IkGui.separatorText("Who takes part");
        final Map<String, Object> cast = desk.getNow().top(DialogReader.KEY_CAST);
        final List<Choice> people = desk.project().choices(Project.PEOPLE, desk.getDialog());
        int number = 0;
        for (Map.Entry<String, Object> one : cast.entrySet()) {
            drawMember(cast, one.getKey(), one.getValue(), people, number == 0);
            ++number;
        }
        if (cast.isEmpty()) {
            desk.current().cast().forEach((role, member) -> IkGui.text(role + ": " + member.who()));
            IkGui.textColored(Look.QUIET, "As in " + desk.current().parent());
        } else {
            final String more = pickers.choice(id("cast", null), "Someone else ...", people, -1);
            if (more != null) {
                final Map<String, Object> next = new LinkedHashMap<>(cast);
                final Map<String, Object> member = new LinkedHashMap<>();
                member.put(DialogReader.KEY_WHO, more);
                member.put(DialogReader.KEY_OPTIONAL, true);
                next.put(
                        Names.suggest(
                                more.substring(more.indexOf(':') + 1), "other", cast.keySet()),
                        member);
                setTop(DialogReader.KEY_CAST, next);
            }
        }
        boxes.refusal(id(DialogReader.KEY_CAST, null));
        drawWays("Starts with", Source.START, desk.current().start());
        IkGui.separatorText("Also has everything from");
        final List<Choice> others =
                desk.project().dialogs().keySet().stream()
                        .filter(one -> !one.equals(desk.getDialog()))
                        .map(one -> desk.project().within(desk.getDialog(), one))
                        .map(Choice::of)
                        .toList();
        final String parent = desk.current().parent();
        final String picked =
                pickers.choice(
                        id(DialogReader.KEY_PARENT, null),
                        parent == null ? NOTHING : parent,
                        withNone(others),
                        -1);
        if (picked != null) {
            setTop(DialogReader.KEY_PARENT, picked.isEmpty() ? null : picked);
        }
        boxes.refusal(id(DialogReader.KEY_PARENT, null));
        IkGui.separatorText("Still to do");
        final String todo =
                boxes.line(
                        id(DialogReader.KEY_TODO, null),
                        text(desk.getNow().topText(DialogReader.KEY_TODO)),
                        "A note for later",
                        -1);
        if (todo != null) {
            setTop(DialogReader.KEY_TODO, todo.isEmpty() ? null : todo);
        }
    }

    private void setTop(String key, Object value) {
        desk.change(id(key, null), "Change " + key, it -> it.top(key, value));
    }

    private void drawMember(
            Map<String, Object> cast,
            String role,
            Object member,
            List<Choice> people,
            boolean isPartner) {
        final Map<String, Object> more = Nested.fields(member);
        final String who =
                member instanceof String text ? text : text(more.get(DialogReader.KEY_WHO));
        final boolean isOptional = Boolean.TRUE.equals(more.get(DialogReader.KEY_OPTIONAL));
        label(role);
        final String picked =
                pickers.choice("##who " + role, named(people, who), people, isPartner ? -1 : -110);
        String next = picked == null ? who : picked;
        boolean isOptionalNow = isOptional;
        if (!isPartner) {
            IkGui.sameLine();
            if (IkGui.checkbox("optional##" + role, isOptional)) {
                isOptionalNow = !isOptional;
            }
            IkGui.setItemTooltip("Whether it goes on without them");
            IkGui.sameLine();
            if (IkGui.smallButton("x##" + role)) {
                next = null;
            }
        }
        if (Objects.equals(next, who) && isOptionalNow == isOptional) {
            return;
        }
        final Map<String, Object> all = new LinkedHashMap<>(cast);
        if (next == null) {
            all.remove(role);
        } else if (isOptionalNow) {
            final Map<String, Object> fields = new LinkedHashMap<>();
            fields.put(DialogReader.KEY_WHO, next);
            fields.put(DialogReader.KEY_OPTIONAL, true);
            all.put(role, fields);
        } else {
            all.put(role, next);
        }
        setTop(DialogReader.KEY_CAST, all);
    }
}
