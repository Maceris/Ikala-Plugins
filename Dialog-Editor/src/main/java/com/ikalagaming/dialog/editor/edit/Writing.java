package com.ikalagaming.dialog.editor.edit;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogReader;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.Maker;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.util.schema.Nested;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Changes one conversation: how it goes and its words, which are in different files. It works on a
 * {@link Draft}, so nothing is written yet.
 */
public final class Writing {

    /** How deep in the files of conversations everything has a line of its own. */
    private static final int LOGIC_SPREAD = 2;

    /** The same for the files with their words. */
    private static final int WORDS_SPREAD = 1;

    /** How hard something is until somebody says otherwise. */
    private static final int USUAL_DIFFICULTY = 10;

    /** The first line of a new conversation. */
    public static final String FIRST_LINE = "hello";

    private static final List<String> TOP_FIELDS =
            List.of(
                    DialogReader.KEY_PARENT,
                    DialogReader.KEY_CAST,
                    DialogReader.KEY_START,
                    DialogReader.KEY_LINES,
                    DialogReader.KEY_REPLIES,
                    DialogReader.KEY_TODO);

    private static final List<String> WORD_FIELDS =
            List.of(
                    Words.KEY_PICK,
                    Words.KEY_ALSO,
                    Words.KEY_NOTE,
                    Words.KEY_LINES,
                    Words.KEY_TODO);

    private final Project<?, ?> project;
    private final Draft draft;
    private final String dialog;
    private final String language;

    /** How the conversation goes, as its file says it. */
    private final Map<String, Object> logic;

    /** Its words, as their file says them. */
    private final Map<String, Object> words;

    /**
     * Get ready to change a conversation.
     *
     * @param project Everything there is.
     * @param draft The files.
     * @param dialog The ID of the conversation, which there may not be yet.
     * @param language The language of the words to change.
     * @throws IllegalArgumentException If its files are broken.
     */
    public Writing(
            @NonNull Project<?, ?> project,
            @NonNull Draft draft,
            @NonNull String dialog,
            @NonNull String language) {
        this.project = project;
        this.draft = draft;
        this.dialog = dialog;
        this.language = language;
        logic = draft.open(project.logic(dialog), LOGIC_SPREAD);
        words = draft.open(project.words(dialog, language), WORDS_SPREAD);
    }

    /**
     * The files that are changed.
     *
     * @return They.
     */
    public Draft draft() {
        return draft;
    }

    /**
     * Make something new that conversations can name.
     *
     * @param maker Makes it.
     * @param values The values of its fields.
     * @return What the file has to say for it.
     */
    public String make(@NonNull Maker maker, @NonNull List<String> values) {
        return maker.how().make(draft, dialog, language, values);
    }

    // What is there

    /**
     * What the file says about a line or a reply.
     *
     * @param entry Which.
     * @return Its fields, none if it isn't in this file.
     */
    public Map<String, Object> fields(@NonNull Entry entry) {
        return Nested.fields(Nested.fields(logic.get(entry.section())).get(entry.name()));
    }

    /**
     * What the file says about the whole conversation.
     *
     * @param key The field.
     * @return What is in it, none if it isn't there or is a text.
     */
    public Map<String, Object> top(@NonNull String key) {
        return Nested.fields(logic.get(key));
    }

    /**
     * What the file says about the whole conversation in a few words.
     *
     * @param key The field.
     * @return The text, or null if there is none.
     */
    public String topText(@NonNull String key) {
        return text(logic.get(key));
    }

    /**
     * Where something leads.
     *
     * @param from What.
     * @return The ways, of which the first that fits is taken. None if the conversation ends there.
     */
    public List<Way> ways(@NonNull Source from) {
        return ways(raw(from));
    }

    private Object raw(Source from) {
        if (from.from() == null) {
            return logic.get(DialogReader.KEY_START);
        }
        final Map<String, Object> fields = fields(from.from());
        return from.result() == null
                ? fields.get(DialogReader.KEY_GO)
                : Nested.fields(fields.get(DialogReader.KEY_THEN)).get(from.result());
    }

    private static List<Way> ways(Object raw) {
        if (raw instanceof String go) {
            return List.of(new Way(null, go));
        }
        return Nested.oneOrMore(raw).stream()
                .map(Nested::fields)
                .map(
                        way ->
                                new Way(
                                        text(way.get(DialogReader.KEY_IF)),
                                        String.valueOf(way.get(DialogReader.KEY_GO))))
                .toList();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    // How it goes

    /**
     * Begin a new conversation.
     *
     * @param role What the one it is with is called in it.
     * @param who Who that is.
     * @param parent What it builds on, or null if nothing.
     * @param replies What of that can be answered from the start.
     * @param text What is said first.
     */
    public void begin(
            @NonNull String role,
            @NonNull String who,
            String parent,
            @NonNull List<String> replies,
            @NonNull String text) {
        if (parent != null) {
            logic.put(DialogReader.KEY_PARENT, parent);
        }
        logic.put(DialogReader.KEY_CAST, map(role, who));
        logic.put(DialogReader.KEY_START, list(map(DialogReader.KEY_GO, FIRST_LINE)));
        logic.put(
                DialogReader.KEY_LINES,
                map(
                        FIRST_LINE,
                        replies.isEmpty()
                                ? new LinkedHashMap<>()
                                : map(DialogReader.KEY_REPLIES, new ArrayList<>(replies))));
        words.put(FIRST_LINE, text);
    }

    /**
     * Change something about the whole conversation.
     *
     * @param key The field.
     * @param value What it is to be, or null to take it away.
     */
    public void top(@NonNull String key, Object value) {
        put(logic, TOP_FIELDS, key, value);
    }

    /**
     * Change a field of a line or a reply.
     *
     * @param entry Which.
     * @param key The field.
     * @param value What it is to be, or null to take it away.
     */
    public void field(@NonNull Entry entry, @NonNull String key, Object value) {
        put(
                own(entry),
                entry.isLine() ? DialogReader.LINE_FIELDS : DialogReader.REPLY_FIELDS,
                key,
                value);
    }

    /** What the file says about an entry, which has to be in it. */
    private Map<String, Object> own(Entry entry) {
        final Map<String, Object> section = section(entry.section());
        if (!section.containsKey(entry.name())) {
            throw new IllegalArgumentException("there is no " + entry.name());
        }
        // Without any fields, there is nothing after the colon
        return inner(section, entry.name());
    }

    private Map<String, Object> section(String key) {
        if (!logic.containsKey(key)) {
            top(key, new LinkedHashMap<String, Object>());
        }
        return inner(logic, key);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> inner(Map<String, Object> from, String key) {
        if (!(from.get(key) instanceof Map<?, ?>)) {
            from.put(key, new LinkedHashMap<String, Object>());
        }
        return (Map<String, Object>) from.get(key);
    }

    /** Set or take away a field, with those there can be in a certain order. */
    private static void put(
            Map<String, Object> fields, List<String> order, String key, Object value) {
        if (value == null) {
            fields.remove(key);
            return;
        }
        if (fields.containsKey(key)) {
            fields.put(key, value);
            return;
        }
        final Map<String, Object> old = new LinkedHashMap<>(fields);
        fields.clear();
        boolean isIn = false;
        for (Map.Entry<String, Object> one : old.entrySet()) {
            if (!isIn && order.indexOf(one.getKey()) > order.indexOf(key)) {
                fields.put(key, value);
                isIn = true;
            }
            fields.put(one.getKey(), one.getValue());
        }
        fields.putIfAbsent(key, value);
    }

    /** Add something after one of the others, or at the end. */
    private static void putAfter(Map<String, Object> all, String before, String key, Object value) {
        if (!all.containsKey(before)) {
            all.put(key, value);
            return;
        }
        final Map<String, Object> old = new LinkedHashMap<>(all);
        all.clear();
        old.forEach(
                (name, one) -> {
                    all.put(name, one);
                    if (name.equals(before)) {
                        all.put(key, value);
                    }
                });
    }

    /**
     * Change where something leads.
     *
     * @param from What.
     * @param ways The ways, none to end the conversation there.
     */
    public void lead(@NonNull Source from, @NonNull List<Way> ways) {
        final Object raw = written(ways, from.from() != null);
        if (from.from() == null) {
            top(DialogReader.KEY_START, raw);
        } else if (from.result() == null) {
            field(from.from(), DialogReader.KEY_GO, raw);
        } else {
            final Map<String, Object> fields = own(from.from());
            if (!fields.containsKey(DialogReader.KEY_THEN)) {
                field(from.from(), DialogReader.KEY_THEN, new LinkedHashMap<String, Object>());
            }
            inner(fields, DialogReader.KEY_THEN)
                    .put(from.result(), raw == null ? new ArrayList<>() : raw);
        }
    }

    private static Object written(List<Way> ways, boolean canBeShort) {
        if (ways.isEmpty()) {
            return null;
        }
        if (canBeShort && ways.size() == 1 && ways.getFirst().test() == null) {
            return ways.getFirst().go();
        }
        final List<Object> out = new ArrayList<>();
        for (Way way : ways) {
            final Map<String, Object> one = new LinkedHashMap<>();
            if (way.test() != null) {
                one.put(DialogReader.KEY_IF, way.test());
            }
            one.put(DialogReader.KEY_GO, way.go());
            out.add(one);
        }
        return out;
    }

    /**
     * Add a line that something leads to from now on.
     *
     * @param from What leads there. Wherever it led before, it no longer does.
     * @param near The line it goes behind in the file, or null.
     * @param text What is said.
     * @return What it is called.
     */
    public String addLine(@NonNull Source from, String near, @NonNull String text) {
        final String name = Names.suggest(text, "line", taken());
        putAfter(section(DialogReader.KEY_LINES), near, name, new LinkedHashMap<String, Object>());
        lead(from, List.of(new Way(null, name)));
        if (!text.isBlank()) {
            say(Entry.line(name), text);
        }
        return name;
    }

    /**
     * Add a reply.
     *
     * @param under The line or menu it is for.
     * @param at Where among its replies it goes.
     * @param pick What the menu calls it.
     * @return What it is called.
     */
    public String addReply(@NonNull Entry under, int at, @NonNull String pick) {
        final String name = Names.suggest(pick, "reply", taken());
        final List<String> before = offered(under);
        final Map<String, Object> replies = section(DialogReader.KEY_REPLIES);
        String near = null;
        for (int i = Math.min(at, before.size()) - 1; i >= 0 && near == null; --i) {
            near = replies.containsKey(before.get(i)) ? before.get(i) : null;
        }
        putAfter(replies, near, name, new LinkedHashMap<String, Object>());
        offer(under, name, at);
        if (!pick.isBlank()) {
            wordField(Entry.reply(name), Words.KEY_PICK, pick);
        }
        return name;
    }

    private Set<String> taken() {
        final Set<String> out = new HashSet<>();
        out.addAll(Nested.fields(logic.get(DialogReader.KEY_LINES)).keySet());
        out.addAll(Nested.fields(logic.get(DialogReader.KEY_REPLIES)).keySet());
        final Dialog<?, ?> now = project.dialogs().get(dialog);
        if (now != null) {
            // Those of the parent too, whose place it would take
            out.addAll(now.lines().keySet());
            out.addAll(now.replies().keySet());
        }
        return out;
    }

    private static String offers(Entry under) {
        return under.isLine() ? DialogReader.KEY_REPLIES : DialogReader.KEY_MENU;
    }

    /**
     * What can be answered to a line, or is in a menu.
     *
     * @param under The line or menu.
     * @return The names of the replies, in order.
     */
    public List<String> offered(@NonNull Entry under) {
        return Nested.oneOrMoreTexts(fields(under).get(offers(under)));
    }

    /**
     * Have a reply that there is be offered somewhere.
     *
     * @param under The line or menu.
     * @param reply The name of the reply.
     * @param at Where among the replies it goes.
     */
    public void offer(@NonNull Entry under, @NonNull String reply, int at) {
        final List<Object> all = new ArrayList<>(offered(under));
        all.remove(reply);
        all.add(Math.clamp(at, 0, all.size()), reply);
        // Whoever can answer something no longer has it go on by itself
        if (under.isLine()) {
            field(under, DialogReader.KEY_GO, null);
        }
        field(under, offers(under), all);
    }

    /**
     * Have a reply no longer be offered somewhere.
     *
     * @param under The line or menu.
     * @param reply The name of the reply.
     */
    public void withdraw(@NonNull Entry under, @NonNull String reply) {
        final List<Object> all = new ArrayList<>(offered(under));
        all.remove(reply);
        field(under, offers(under), all.isEmpty() ? null : all);
    }

    /**
     * Have something be tried by a reply, or no longer.
     *
     * @param reply The reply.
     * @param check What is tried, or null for nothing.
     */
    public void check(@NonNull Entry reply, String check) {
        final Map<String, Object> fields = own(reply);
        final Map<String, Object> then = Nested.fields(fields.get(DialogReader.KEY_THEN));
        if (check == null) {
            final Object first = then.isEmpty() ? null : then.values().iterator().next();
            for (String key :
                    List.of(
                            DialogReader.KEY_CHECK,
                            DialogReader.KEY_DIFFICULTY,
                            DialogReader.KEY_HELPS,
                            DialogReader.KEY_HURTS,
                            DialogReader.KEY_RETRY,
                            DialogReader.KEY_THEN)) {
                fields.remove(key);
            }
            lead(Source.of(reply), ways(first));
            return;
        }
        if (!fields.containsKey(DialogReader.KEY_CHECK)) {
            final Object before = fields.remove(DialogReader.KEY_GO);
            field(reply, DialogReader.KEY_DIFFICULTY, USUAL_DIFFICULTY);
            final Map<String, Object> ways = new LinkedHashMap<>();
            for (String result : project.results(check)) {
                ways.put(
                        result,
                        ways.isEmpty() && before != null ? before : new ArrayList<Object>());
            }
            field(reply, DialogReader.KEY_THEN, ways);
        }
        field(reply, DialogReader.KEY_CHECK, check);
    }

    // The words

    /** The words of an entry with fields, whatever they were written as. */
    private Map<String, Object> wordsOf(Entry entry) {
        final Object now = words.get(entry.name());
        if (!words.containsKey(entry.name())) {
            putAfter(words, before(entry), entry.name(), new LinkedHashMap<String, Object>());
        } else if (now instanceof String text) {
            words.put(entry.name(), map(Words.KEY_LINES, list(text)));
        }
        return inner(words, entry.name());
    }

    /** The closest entry before one in the other file that has words, or null. */
    private String before(Entry entry) {
        final List<String> all = new ArrayList<>();
        all.addAll(Nested.fields(logic.get(DialogReader.KEY_LINES)).keySet());
        all.addAll(Nested.fields(logic.get(DialogReader.KEY_REPLIES)).keySet());
        for (int i = all.indexOf(entry.name()) - 1; i >= 0; --i) {
            if (words.containsKey(all.get(i))) {
                return all.get(i);
            }
        }
        return null;
    }

    private void tidy(Entry entry) {
        if (Nested.fields(words.get(entry.name())).isEmpty()
                && !(words.get(entry.name()) instanceof String)) {
            words.remove(entry.name());
        }
    }

    /**
     * Change something about the words of a line or a reply.
     *
     * @param entry Which.
     * @param key The field.
     * @param value What it is to be, or null to take it away.
     */
    public void wordField(@NonNull Entry entry, @NonNull String key, Object value) {
        put(wordsOf(entry), WORD_FIELDS, key, value);
        tidy(entry);
    }

    /**
     * Add a way to say something.
     *
     * @param entry The line or reply.
     * @param text What is said.
     */
    public void say(@NonNull Entry entry, @NonNull String text) {
        if (entry.isLine() && !words.containsKey(entry.name())) {
            putAfter(words, before(entry), entry.name(), text);
            return;
        }
        final List<Object> all =
                new ArrayList<>(Nested.oneOrMore(wordsOf(entry).get(Words.KEY_LINES)));
        all.add(text);
        wordField(entry, Words.KEY_LINES, all);
    }

    /**
     * Change one way to say something.
     *
     * @param field Where it is, as {@link Words.Way} has it.
     * @param when The facts it needs.
     * @param said What is said, one after the other. If that is nothing, there is no such way any
     *     more.
     */
    public void way(
            @NonNull String field, @NonNull List<String> when, @NonNull List<Words.Said> said) {
        final int dot = field.indexOf('.');
        final String name = dot < 0 ? field : field.substring(0, dot);
        final Entry entry =
                Nested.fields(logic.get(DialogReader.KEY_REPLIES)).containsKey(name)
                        ? Entry.reply(name)
                        : Entry.line(name);
        final List<String> asked = new ArrayList<>(when);
        if (dot < 0) {
            final Object now = said.isEmpty() ? null : way(asked, said);
            if (now == null) {
                words.remove(name);
            } else {
                words.put(name, now instanceof String ? now : map(Words.KEY_LINES, list(now)));
            }
            return;
        }
        Map<String, Object> holder = wordsOf(entry);
        final String[] steps = field.substring(dot + 1).split("\\.");
        for (int i = 0; i < steps.length; ++i) {
            final int at =
                    Integer.parseInt(
                            steps[i].substring(steps[i].indexOf('[') + 1, steps[i].length() - 1));
            final List<Object> all = new ArrayList<>(Nested.oneOrMore(holder.get(Words.KEY_LINES)));
            holder.put(Words.KEY_LINES, all);
            if (i < steps.length - 1) {
                final Map<String, Object> group = Draft.copied(Nested.fields(all.get(at)));
                all.set(at, group);
                holder = group;
                // What a whole group asks for doesn't have to be said again in it
                asked.removeAll(Nested.oneOrMoreTexts(group.get(Words.KEY_WHEN)));
            } else if (said.isEmpty()) {
                all.remove(at);
                if (all.isEmpty()) {
                    holder.remove(Words.KEY_LINES);
                }
            } else {
                all.set(at, way(asked, said));
            }
        }
        tidy(entry);
    }

    private static Object way(List<String> when, List<Words.Said> said) {
        final boolean isPlain = said.size() == 1 && said.getFirst().who() == null;
        if (isPlain && when.isEmpty()) {
            return said.getFirst().text();
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        if (!when.isEmpty()) {
            out.put(
                    Words.KEY_WHEN,
                    when.size() == 1 ? when.getFirst() : new ArrayList<Object>(when));
        }
        if (isPlain) {
            out.put(Words.KEY_TEXT, said.getFirst().text());
        } else {
            final List<Object> script = new ArrayList<>();
            said.forEach(one -> script.add(map(Objects.requireNonNull(one.who()), one.text())));
            out.put(Words.KEY_SCRIPT, script);
        }
        return out;
    }

    // All files

    /**
     * Call a line or a reply something else, in every file that says its name.
     *
     * @param entry Which.
     * @param name What to call it.
     * @throws IllegalArgumentException If it can't be called that, or something else is.
     */
    public void rename(@NonNull Entry entry, @NonNull String name) {
        if (!Names.isGood(name)) {
            throw new IllegalArgumentException(
                    "names are small letters, digits and _, and start with a letter");
        }
        if (taken().contains(name)) {
            throw new IllegalArgumentException("there is a " + name + " already");
        }
        own(entry);
        everywhere(entry, name);
        if (entry.isLine()) {
            for (Project.Use use : project.uses(dialog, entry.name())) {
                Map<String, Object> at = draft.open(use.file(), WORDS_SPREAD);
                for (String key : use.path().subList(0, use.path().size() - 1)) {
                    at = inner(at, key);
                }
                at.put(use.path().getLast(), name);
            }
        }
        for (String id : withThis()) {
            for (String code : project.languages()) {
                if (id.equals(dialog) || project.find(id, name, code) == null) {
                    draft.rename(
                            project.words(id, code), WORDS_SPREAD, List.of(entry.name()), name);
                }
            }
        }
        draft.rename(
                project.logic(dialog), LOGIC_SPREAD, List.of(entry.section(), entry.name()), name);
    }

    /**
     * Take a line or a reply away. Whatever led there ends the conversation instead.
     *
     * @param entry Which.
     */
    public void delete(@NonNull Entry entry) {
        own(entry);
        everywhere(entry, null);
        section(entry.section()).remove(entry.name());
        for (String code : project.languages()) {
            draft.open(project.words(dialog, code), WORDS_SPREAD).remove(entry.name());
        }
    }

    /** This conversation and those that build on it. */
    private List<String> withThis() {
        final List<String> out = new ArrayList<>(List.of(dialog));
        for (String id : project.dialogs().keySet()) {
            String at = id;
            for (int left = project.dialogs().size(); at != null && left > 0; --left) {
                at = project.dialogs().containsKey(at) ? project.dialogs().get(at).parent() : null;
                if (dialog.equals(at)) {
                    out.add(id);
                    break;
                }
            }
        }
        return out;
    }

    /** Have everything that names an entry name another one, or null for none. */
    private void everywhere(Entry entry, String name) {
        final List<String> owners = withThis();
        for (Dialog<?, ?> other : project.dialogs().values()) {
            final Map<String, Object> file = draft.open(project.logic(other.id()), LOGIC_SPREAD);
            if (entry.isLine()) {
                final Set<String> elsewhere = new HashSet<>();
                for (String owner : owners) {
                    if (isMeant(owner, entry)) {
                        elsewhere.add(owner);
                        elsewhere.add(project.within(other.id(), owner));
                    }
                }
                final boolean isHere = owners.contains(other.id()) && isMeant(other.id(), entry);
                rewrite(
                        file,
                        go -> {
                            final int into = go.lastIndexOf(Dialog.INTO);
                            final boolean isIt =
                                    go.substring(into + 1).equals(entry.name())
                                            && (into < 0
                                                    ? isHere
                                                    : elsewhere.contains(go.substring(0, into)));
                            return !isIt
                                    ? go
                                    : name == null ? null : go.substring(0, into + 1) + name;
                        });
            } else if (owners.contains(other.id()) && isMeant(other.id(), entry)) {
                replaceOffers(file, DialogReader.KEY_LINES, DialogReader.KEY_REPLIES, entry, name);
                replaceOffers(file, DialogReader.KEY_REPLIES, DialogReader.KEY_MENU, entry, name);
            }
        }
    }

    /** Whether a conversation means this one's entry by its name, and has none of its own. */
    private boolean isMeant(String id, Entry entry) {
        final Dialog<?, ?> other = project.dialogs().get(id);
        if (other == null) {
            return id.equals(dialog);
        }
        final String from;
        if (entry.isLine()) {
            final Dialog.Line<?, ?> line = other.lines().get(entry.name());
            from = line == null ? null : line.from();
        } else {
            final Dialog.Reply<?, ?> reply = other.replies().get(entry.name());
            from = reply == null ? null : reply.from();
        }
        return dialog.equals(from);
    }

    private static void replaceOffers(
            Map<String, Object> file, String section, String key, Entry entry, String name) {
        for (Object one : Nested.fields(file.get(section)).values()) {
            if (!(one instanceof Map<?, ?>)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            final Map<String, Object> fields = (Map<String, Object>) one;
            final List<String> old = Nested.oneOrMoreTexts(fields.get(key));
            if (!old.contains(entry.name())) {
                continue;
            }
            final List<Object> now = new ArrayList<>();
            for (String reply : old) {
                final String next = reply.equals(entry.name()) ? name : reply;
                if (next != null) {
                    now.add(next);
                }
            }
            if (now.isEmpty()) {
                fields.remove(key);
            } else {
                fields.put(key, now);
            }
        }
    }

    /** Change where everything in a file leads. */
    @SuppressWarnings("unchecked")
    private static void rewrite(Map<String, Object> file, UnaryOperator<String> to) {
        rewrite(file, DialogReader.KEY_START, to, false);
        for (String section : List.of(DialogReader.KEY_LINES, DialogReader.KEY_REPLIES)) {
            for (Object one : Nested.fields(file.get(section)).values()) {
                if (one instanceof Map<?, ?>) {
                    final Map<String, Object> fields = (Map<String, Object>) one;
                    rewrite(fields, DialogReader.KEY_GO, to, false);
                    if (fields.get(DialogReader.KEY_THEN) instanceof Map<?, ?> then) {
                        for (String result : List.copyOf((Collection<String>) then.keySet())) {
                            rewrite((Map<String, Object>) then, result, to, true);
                        }
                    }
                }
            }
        }
    }

    private static void rewrite(
            Map<String, Object> fields, String key, UnaryOperator<String> to, boolean isKept) {
        final Object raw = fields.get(key);
        final List<Way> old = ways(raw);
        final List<Way> now = new ArrayList<>();
        for (Way way : old) {
            final String go = to.apply(way.go());
            if (go != null) {
                now.add(new Way(way.test(), go));
            }
        }
        if (now.equals(old)) {
            return;
        }
        final Object out = written(now, raw instanceof String);
        if (out != null) {
            fields.put(key, out);
        } else if (isKept) {
            fields.put(key, new ArrayList<>());
        } else {
            fields.remove(key);
        }
    }

    /**
     * What leads to a line, or offers a reply.
     *
     * @param project Everything there is.
     * @param dialog The conversation.
     * @param entry The line or reply.
     * @param <T> What conditions are.
     * @param <E> What effects are.
     * @return The lines and replies in the same conversation.
     */
    public static <T, E> List<Entry> leading(
            @NonNull Project<T, E> project, @NonNull String dialog, @NonNull Entry entry) {
        final List<Entry> out = new ArrayList<>();
        final Dialog<T, E> now = project.dialogs().get(dialog);
        if (now == null) {
            return out;
        }
        now.lines()
                .forEach(
                        (name, line) -> {
                            if (entry.isLine()
                                    ? leads(line.next(), entry)
                                    : line.replies().contains(entry.name())) {
                                out.add(Entry.line(name));
                            }
                        });
        now.replies()
                .forEach(
                        (name, reply) -> {
                            if (entry.isLine()
                                    ? leads(reply.ways(), entry)
                                    : reply.menu().contains(entry.name())) {
                                out.add(Entry.reply(name));
                            }
                        });
        return out;
    }

    private static <T> boolean leads(List<Dialog.Branch<T>> ways, Entry entry) {
        return ways.stream().anyMatch(way -> way.go().equals(entry.name()));
    }

    /**
     * What a file has under a single key.
     *
     * @param key The key.
     * @param value What is under it.
     * @return It.
     */
    public static Map<String, Object> map(@NonNull String key, Object value) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(key, value);
        return out;
    }

    private static List<Object> list(Object value) {
        final List<Object> out = new ArrayList<>();
        out.add(value);
        return out;
    }
}
