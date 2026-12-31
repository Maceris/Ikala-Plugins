package com.ikalagaming.dialog;

import static com.ikalagaming.util.schema.Nested.fields;
import static com.ikalagaming.util.schema.Nested.oneOrMore;
import static com.ikalagaming.util.schema.Nested.oneOrMoreTexts;

import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/**
 * Reads dialogs, one file at a time, and then puts them together with their parents by {@link
 * #join}. Whatever is wrong is noted and left out.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
@RequiredArgsConstructor
public final class DialogReader<T, E> {

    /** In a file, the start. */
    public static final String KEY_START = "start";

    /** In a file, what the others say. */
    public static final String KEY_LINES = "lines";

    /** In a file, what can be answered. */
    public static final String KEY_REPLIES = "replies";

    /** In a file, who takes part. */
    public static final String KEY_CAST = "cast";

    /** In a file, where something leads. */
    public static final String KEY_GO = "go";

    /** In a file, the dialog whose entries it also has. */
    public static final String KEY_PARENT = "parent";

    /** In a file, who has to be there. */
    public static final String KEY_WITH = "with";

    /** In a file, who a role is. */
    public static final String KEY_WHO = "who";

    /** In a file, whether it goes on without someone. */
    public static final String KEY_OPTIONAL = "optional";

    /** In a file, who says a line. */
    public static final String KEY_BY = "by";

    /** In a file, what has to be true. */
    public static final String KEY_IF = "if";

    /** In a file, what happens. */
    public static final String KEY_DO = "do";

    /** In a file, whether a reply is gone once it is picked. */
    public static final String KEY_ONCE = "once";

    /** In a file, what it takes to pick a reply. */
    public static final String KEY_NEEDS = "needs";

    /** In a file, what a reply costs. */
    public static final String KEY_PRICE = "price";

    /** In a file, what matters. */
    public static final String KEY_TEST = "test";

    /** In a file, what is said about that. */
    public static final String KEY_SAY = "say";

    /** In a file, what is still to be done. */
    public static final String KEY_TODO = "todo";

    /** In a file, what is tried. */
    public static final String KEY_CHECK = "check";

    /** In a file, how hard that is. */
    public static final String KEY_DIFFICULTY = "difficulty";

    /** In a file, what makes it easier. */
    public static final String KEY_HELPS = "helps";

    /** In a file, what makes it harder. */
    public static final String KEY_HURTS = "hurts";

    /** In a file, whether it can be tried again. */
    public static final String KEY_RETRY = "retry";

    /** In a file, where each way it can go leads. */
    public static final String KEY_THEN = "then";

    /** In a file, the shared words. */
    public static final String KEY_POOL = "pool";

    /** In a file, what words can know besides what is so. */
    public static final String KEY_FACTS = "facts";

    /** In a file, what finds more to say. */
    public static final String KEY_USE = "use";

    /** In a file, the replies in a menu. */
    public static final String KEY_MENU = "menu";

    /** The fields of a line, in the order people read them best. */
    public static final List<String> LINE_FIELDS =
            List.of(KEY_BY, KEY_POOL, KEY_FACTS, KEY_DO, KEY_GO, KEY_REPLIES, KEY_TODO);

    /** The fields of a reply, in the order people read them best. */
    public static final List<String> REPLY_FIELDS =
            List.of(
                    KEY_IF,
                    KEY_WITH,
                    KEY_ONCE,
                    KEY_NEEDS,
                    KEY_PRICE,
                    KEY_CHECK,
                    KEY_DIFFICULTY,
                    KEY_HELPS,
                    KEY_HURTS,
                    KEY_RETRY,
                    KEY_THEN,
                    KEY_MENU,
                    KEY_USE,
                    KEY_POOL,
                    KEY_DO,
                    KEY_GO,
                    KEY_TODO);

    /** What only means something with a check. */
    private static final List<String> TRIAL =
            List.of(KEY_DIFFICULTY, KEY_HELPS, KEY_HURTS, KEY_RETRY, KEY_THEN);

    /** What means nothing for a menu, where something else is picked instead. */
    private static final List<String> PICKED =
            List.of(KEY_USE, KEY_POOL, KEY_ONCE, KEY_PRICE, KEY_CHECK, KEY_DO, KEY_GO);

    /** The most a number can be. */
    private static final int MOST = 1_000_000;

    /** What roles, lines and replies can be called. */
    private static final String NAME_FORMAT = "[a-z][a-z0-9_]*";

    /** The ID of the dialog. */
    private final String id;

    /** Reads conditions and effects. */
    private final DialogGame<T, E> game;

    /** What the file means by the ID of a person or another dialog. */
    private final UnaryOperator<String> within;

    /** Told about whatever is wrong. */
    private final Told told;

    /**
     * What a file with a dialog can hold.
     *
     * @param effect The effects of the game, of which each has one.
     * @return The schema.
     */
    public static Schema schema(@NonNull Schema effect) {
        final Field whether = Field.text(KEY_IF, null, "What has to be true for it");
        final Field todo = Field.text(KEY_TODO, null, "What is still to be done");
        final Field does = oneOrMany(KEY_DO, "What happens", Field.object("effect", effect, "One"));
        final Field branch =
                Field.object(
                        "way",
                        Schema.of(
                                "a way on",
                                whether,
                                Field.text(KEY_GO, null, "The line").asRequired()),
                        "A line, if something is true");
        final Field go = go(KEY_GO, branch);
        final Field pool = Field.text(KEY_POOL, null, "A shared pool with the words for it");
        return Schema.of(
                "a dialog",
                Field.text(KEY_PARENT, null, "The dialog whose lines and replies it also has"),
                Field.map(
                        KEY_CAST,
                        Field.union(
                                "member",
                                "Who it is",
                                Field.text("id", null, "Who"),
                                Field.object(
                                        "someone",
                                        Schema.of(
                                                "someone",
                                                Field.text(KEY_WHO, null, "Who").asRequired(),
                                                Field.flag(KEY_OPTIONAL, false, "Goes on without")),
                                        "Who, and more about them")),
                        "Who takes part"),
                Field.list(KEY_START, branch, "Where it starts, the first that fits"),
                Field.map(
                        KEY_LINES,
                        Field.object(
                                "line",
                                Schema.of(
                                        "a line",
                                        Field.text(KEY_BY, null, "Who says it"),
                                        pool,
                                        Field.textList(KEY_FACTS, null, "What the words can know"),
                                        does,
                                        go,
                                        Field.textList(KEY_REPLIES, null, "What can be answered"),
                                        todo),
                                "A line"),
                        "What others say"),
                Field.map(
                        KEY_REPLIES,
                        Field.object(
                                "reply",
                                Schema.of(
                                        "a reply",
                                        whether,
                                        Field.textList(KEY_WITH, null, "Who has to be there"),
                                        Field.flag(KEY_ONCE, false, "Gone once it is picked"),
                                        needs(KEY_NEEDS, "What it takes to pick it", "if not"),
                                        amount(KEY_PRICE, "What it costs to pick it"),
                                        Field.text(KEY_CHECK, null, "What is tried"),
                                        amount(KEY_DIFFICULTY, "How hard that is"),
                                        needs(KEY_HELPS, "What makes it easier", "then"),
                                        needs(KEY_HURTS, "What makes it harder", "then"),
                                        Field.flag(KEY_RETRY, false, "Can be tried again"),
                                        Field.map(
                                                KEY_THEN,
                                                go("result", branch),
                                                "Where each way it can go leads"),
                                        pool,
                                        Field.text(KEY_USE, null, "What finds more to say"),
                                        Field.textList(KEY_MENU, null, "Replies in a menu"),
                                        does,
                                        go,
                                        todo),
                                "A reply"),
                        "What the player can say"),
                todo);
    }

    private static Field go(@NonNull String key, @NonNull Field branch) {
        return Field.union(
                key,
                "Where it leads",
                Field.text("line", null, "A line"),
                Field.list("ways", branch, "The first that fits"));
    }

    /**
     * A field for a number, or for how to work one out.
     *
     * @param key The key of the field.
     * @param description What it is for.
     * @return The field.
     */
    public static Field amount(@NonNull String key, @NonNull String description) {
        return Field.union(
                key,
                description,
                Field.number("number", 0, 0, MOST, "It"),
                Field.text("formula", null, "How to work it out"));
    }

    /**
     * What a file says in an {@link #amount}, as text.
     *
     * @param given A number or a text.
     * @return The text.
     */
    public static String amountText(@NonNull Object given) {
        return given instanceof Number number
                ? BigDecimal.valueOf(number.doubleValue()).stripTrailingZeros().toPlainString()
                : String.valueOf(given);
    }

    private static Field needs(
            @NonNull String key, @NonNull String description, @NonNull String when) {
        return Field.list(
                key,
                Field.object(
                        "one",
                        Schema.of(
                                "something that matters",
                                Field.text(KEY_TEST, null, "What").asRequired(),
                                Field.text(KEY_SAY, null, "What to say " + when).asRequired()),
                        "One thing"),
                description);
    }

    private static Field oneOrMany(
            @NonNull String key, @NonNull String description, @NonNull Field one) {
        return Field.union(key, description, one, Field.list("several", one, "Several, in order"));
    }

    /**
     * Read a dialog without what it gets from its parent.
     *
     * @param given What the file says, once {@link #schema} has gone over it.
     * @return What is good.
     */
    public Dialog<T, E> read(@NonNull Map<String, Object> given) {
        final SequencedMap<String, Dialog.Member> cast = new LinkedHashMap<>();
        fields(given.get(KEY_CAST))
                .forEach(
                        (role, who) -> {
                            final String field = KEY_CAST + "." + role;
                            if (Dialog.ACTOR.equals(role)) {
                                told.error(id, field, "CAST_ACTOR", Dialog.ACTOR);
                            } else if (isName(field, role)) {
                                final Map<String, Object> more = fields(who);
                                cast.put(
                                        role,
                                        new Dialog.Member(
                                                within.apply(
                                                        String.valueOf(
                                                                more.isEmpty()
                                                                        ? who
                                                                        : more.get(KEY_WHO))),
                                                Boolean.TRUE.equals(more.get(KEY_OPTIONAL)),
                                                cast.isEmpty()));
                            }
                        });
        if (cast.isEmpty()) {
            told.error(id, KEY_CAST, "CAST_EMPTY");
        } else if (cast.firstEntry().getValue().isOptional()) {
            told.error(id, KEY_CAST + "." + cast.firstEntry().getKey(), "CAST_FIRST_OPTIONAL");
        }
        final Set<String> roles = new LinkedHashSet<>(List.of(Dialog.ACTOR));
        roles.addAll(cast.keySet());
        final SequencedMap<String, Dialog.Line<T, E>> lines = new LinkedHashMap<>();
        fields(given.get(KEY_LINES))
                .forEach(
                        (name, line) -> {
                            if (isName(KEY_LINES + "." + name, name)) {
                                lines.put(name, line(name, fields(line), roles));
                            }
                        });
        final SequencedMap<String, Dialog.Reply<T, E>> replies = new LinkedHashMap<>();
        fields(given.get(KEY_REPLIES))
                .forEach(
                        (name, reply) -> {
                            final String field = KEY_REPLIES + "." + name;
                            if (lines.containsKey(name)) {
                                told.error(id, field, "NAME_TWICE", name);
                            } else if (isName(field, name)) {
                                replies.put(name, reply(name, fields(reply), roles));
                            }
                        });
        final String parent = (String) given.get(KEY_PARENT);
        return new Dialog<>(
                id,
                parent == null ? null : within.apply(parent),
                cast,
                branches(KEY_START, given.get(KEY_START), roles),
                lines,
                replies);
    }

    private boolean isName(@NonNull String field, @NonNull String name) {
        if (!name.matches(NAME_FORMAT)) {
            told.error(id, field, "NAME_BAD", name);
            return false;
        }
        return true;
    }

    private Dialog.Line<T, E> line(
            @NonNull String name, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final String field = KEY_LINES + "." + name + ".";
        final String by = (String) given.get(KEY_BY);
        final boolean isGood = by == null || isRole(field + KEY_BY, by, roles);
        final List<Dialog.Branch<T>> next = branches(field + KEY_GO, given.get(KEY_GO), roles);
        final List<String> replies = oneOrMoreTexts(given.get(KEY_REPLIES));
        if (!next.isEmpty() && !replies.isEmpty()) {
            told.error(id, field + KEY_GO, "GO_AND_REPLIES");
        }
        return new Dialog.Line<>(
                id,
                isGood ? by : null,
                pool(given),
                oneOrMoreTexts(given.get(KEY_FACTS)).stream()
                        .filter(fact -> isName(field + KEY_FACTS, fact))
                        .toList(),
                effects(field, given, roles),
                next,
                replies,
                (String) given.get(KEY_TODO));
    }

    private String pool(@NonNull Map<String, Object> given) {
        final String pool = (String) given.get(KEY_POOL);
        return pool == null ? null : within.apply(pool);
    }

    /**
     * Read what is in a menu.
     *
     * @param field What goes before the names of the reply's fields.
     * @param given What the file says about the reply.
     * @return The names of the replies in it, none if it isn't one.
     */
    private List<String> menu(@NonNull String field, @NonNull Map<String, Object> given) {
        final List<String> out = oneOrMoreTexts(given.get(KEY_MENU));
        final String used = out.isEmpty() ? KEY_USE : KEY_MENU;
        if (given.get(used) == null) {
            return List.of();
        }
        for (String key : PICKED) {
            final boolean isFine = KEY_USE.equals(used) && List.of(KEY_USE, KEY_GO).contains(key);
            if (!isFine && given.get(key) != null && !Boolean.FALSE.equals(given.get(key))) {
                told.error(id, field + key, "MENU_NOT_PICKED", used);
            }
        }
        return out;
    }

    private Dialog.Reply<T, E> reply(
            @NonNull String name, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final String field = KEY_REPLIES + "." + name + ".";
        final String use = (String) given.get(KEY_USE);
        return new Dialog.Reply<>(
                id,
                test(field + KEY_IF, given.get(KEY_IF), roles),
                oneOrMoreTexts(given.get(KEY_WITH)).stream()
                        .filter(role -> isRole(field + KEY_WITH, role, roles))
                        .toList(),
                Boolean.TRUE.equals(given.get(KEY_ONCE)),
                needs(field + KEY_NEEDS, given.get(KEY_NEEDS), roles),
                number(field + KEY_PRICE, given.get(KEY_PRICE), roles),
                trial(field, given, roles),
                pool(given),
                use != null && game.canFind(field + KEY_USE, use) ? use : null,
                menu(field, given),
                effects(field, given, roles),
                branches(field + KEY_GO, given.get(KEY_GO), roles),
                (String) given.get(KEY_TODO));
    }

    private List<Dialog.Need<T>> needs(
            @NonNull String field, Object given, @NonNull Set<String> roles) {
        final List<Dialog.Need<T>> out = new ArrayList<>();
        final List<?> all = oneOrMore(given);
        for (int i = 0; i < all.size(); ++i) {
            final Map<String, Object> need = fields(all.get(i));
            final T test = test(field + "[" + i + "]." + KEY_TEST, need.get(KEY_TEST), roles);
            if (test != null) {
                out.add(new Dialog.Need<>(test, within.apply(String.valueOf(need.get(KEY_SAY)))));
            }
        }
        return out;
    }

    /**
     * Read what is tried by a reply.
     *
     * @param field What goes before the names of its fields.
     * @param given What the file says about the reply.
     * @param roles Whom conditions can be about.
     * @return It, or null if it is nothing, or is no good, which is noted.
     */
    private Dialog.Trial<T> trial(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final String check = (String) given.get(KEY_CHECK);
        if (check == null) {
            for (String key : TRIAL) {
                if (given.get(key) != null && !Boolean.FALSE.equals(given.get(key))) {
                    told.error(id, field + key, "TRIAL_NO_CHECK");
                }
            }
            return null;
        }
        if (given.get(KEY_GO) != null) {
            told.error(id, field + KEY_GO, "TRIAL_AND_GO");
        }
        if (given.get(KEY_DIFFICULTY) == null) {
            told.error(id, field + KEY_DIFFICULTY, "TRIAL_NO_DIFFICULTY");
        }
        final T difficulty = number(field + KEY_DIFFICULTY, given.get(KEY_DIFFICULTY), roles);
        final List<String> results = game.check(field + KEY_CHECK, check);
        final Map<String, Object> ways = fields(given.get(KEY_THEN));
        if (results.isEmpty()) {
            return null;
        }
        final SequencedMap<String, List<Dialog.Branch<T>>> then = new LinkedHashMap<>();
        for (String result : results) {
            if (ways.get(result) == null) {
                told.error(id, field + KEY_THEN, "THEN_MISSING", result);
            }
            then.put(result, branches(field + KEY_THEN + "." + result, ways.get(result), roles));
        }
        for (String result : ways.keySet()) {
            if (!results.contains(result)) {
                told.error(
                        id,
                        field + KEY_THEN + "." + result,
                        "THEN_UNKNOWN",
                        result,
                        String.join(", ", results));
            }
        }
        if (then.size() > 1 && new HashSet<>(then.values()).size() == 1) {
            told.warn(id, field + KEY_THEN, "THEN_SAME");
        }
        return difficulty == null
                ? null
                : new Dialog.Trial<>(
                        check,
                        difficulty,
                        needs(field + KEY_HELPS, given.get(KEY_HELPS), roles),
                        needs(field + KEY_HURTS, given.get(KEY_HURTS), roles),
                        Boolean.TRUE.equals(given.get(KEY_RETRY)),
                        then);
    }

    private boolean isRole(
            @NonNull String field, @NonNull String role, @NonNull Collection<String> roles) {
        if (!roles.contains(role)) {
            told.error(id, field, "ROLE_UNKNOWN", role, String.join(", ", roles));
            return false;
        }
        return true;
    }

    private T test(@NonNull String field, Object given, @NonNull Set<String> roles) {
        return given == null ? null : game.test(field, String.valueOf(given), roles);
    }

    private T number(@NonNull String field, Object given, @NonNull Set<String> roles) {
        return given == null ? null : game.test(field, amountText(given), roles);
    }

    private List<E> effects(
            @NonNull String field, @NonNull Map<String, Object> given, @NonNull Set<String> roles) {
        final Object raw = given.get(KEY_DO);
        final List<?> all = oneOrMore(raw);
        final List<E> out = new ArrayList<>();
        for (int i = 0; i < all.size(); ++i) {
            final E effect =
                    game.effect(
                            field + KEY_DO + (raw instanceof List<?> ? "[" + i + "]" : ""),
                            fields(all.get(i)),
                            roles);
            if (effect == null) {
                continue;
            }
            out.add(effect);
            final DialogGame.After after = game.after(effect);
            if (after != DialogGame.After.ANYTHING && i < all.size() - 1) {
                told.error(id, field + KEY_DO + "[" + i + "]", "EFFECT_LAST");
            }
            if (after == DialogGame.After.NOTHING) {
                for (String key : List.of(KEY_GO, KEY_REPLIES, KEY_CHECK)) {
                    if (given.get(key) != null) {
                        told.error(id, field + key, "EFFECT_ENDS");
                    }
                }
            }
        }
        return out;
    }

    private List<Dialog.Branch<T>> branches(
            @NonNull String field, Object given, @NonNull Set<String> roles) {
        if (given instanceof String go) {
            return List.of(new Dialog.Branch<>(null, target(go)));
        }
        final List<Dialog.Branch<T>> out = new ArrayList<>();
        final List<?> all = oneOrMore(given);
        for (int i = 0; i < all.size(); ++i) {
            final Map<String, Object> way = fields(all.get(i));
            final String at = field + "[" + i + "]";
            final boolean isLast = i == all.size() - 1;
            if (way.get(KEY_IF) == null && !isLast) {
                told.warn(id, at, "WAY_HIDES");
            }
            final T test = test(at + "." + KEY_IF, way.get(KEY_IF), roles);
            if (test != null || way.get(KEY_IF) == null) {
                out.add(new Dialog.Branch<>(test, target(String.valueOf(way.get(KEY_GO)))));
            }
        }
        return out;
    }

    private String target(@NonNull String go) {
        final int into = go.lastIndexOf(Dialog.INTO);
        return into < 0 ? go : within.apply(go.substring(0, into)) + go.substring(into);
    }

    /**
     * Put dialogs together with their parents, and check that everything in them leads somewhere.
     *
     * @param own Each dialog as its file has it, by ID.
     * @param told Told about whatever is wrong.
     * @param <T> What conditions are.
     * @param <E> What effects are.
     * @return The dialogs.
     */
    public static <T, E> SortedMap<String, Dialog<T, E>> join(
            @NonNull Map<String, Dialog<T, E>> own, @NonNull Told told) {
        final SortedMap<String, Dialog<T, E>> out = new TreeMap<>();
        own.keySet().forEach(id -> join(id, own, new LinkedHashSet<>(), out, told));
        out.values().forEach(dialog -> checkTargets(dialog, out, told));
        return out;
    }

    private static <T, E> Dialog<T, E> join(
            @NonNull String id,
            @NonNull Map<String, Dialog<T, E>> own,
            @NonNull Set<String> path,
            @NonNull Map<String, Dialog<T, E>> done,
            @NonNull Told told) {
        final Dialog<T, E> dialog = own.get(id);
        if (dialog == null || done.containsKey(id)) {
            return done.get(id);
        }
        if (!path.add(id)) {
            told.error(id, KEY_PARENT, "PARENT_LOOP", String.join(" -> ", path) + " -> " + id);
            return null;
        }
        final Dialog<T, E> parent =
                dialog.parent() == null ? null : join(dialog.parent(), own, path, done, told);
        if (done.containsKey(id)) {
            return done.get(id);
        }
        if (dialog.parent() != null && !own.containsKey(dialog.parent())) {
            told.error(id, KEY_PARENT, "DIALOG_UNKNOWN", dialog.parent());
        }
        final Dialog<T, E> out = parent == null ? dialog : join(dialog, parent);
        done.put(id, out);
        return out;
    }

    private static <T, E> Dialog<T, E> join(
            @NonNull Dialog<T, E> dialog, @NonNull Dialog<T, E> parent) {
        final SequencedMap<String, Dialog.Member> cast = new LinkedHashMap<>(dialog.cast());
        parent.cast()
                .forEach(
                        (role, member) ->
                                // The parent is about whoever this one is with
                                cast.putIfAbsent(
                                        role,
                                        member.isPartner() && !dialog.cast().isEmpty()
                                                ? dialog.cast().firstEntry().getValue()
                                                : member));
        // Its own names count for both, so that a reply can take the place of a parent's line
        final SequencedMap<String, Dialog.Line<T, E>> lines = new LinkedHashMap<>(dialog.lines());
        parent.lines()
                .forEach(
                        (name, line) -> {
                            if (!dialog.replies().containsKey(name)) {
                                lines.putIfAbsent(name, line);
                            }
                        });
        final SequencedMap<String, Dialog.Reply<T, E>> replies =
                new LinkedHashMap<>(dialog.replies());
        parent.replies()
                .forEach(
                        (name, reply) -> {
                            if (!dialog.lines().containsKey(name)) {
                                replies.putIfAbsent(name, reply);
                            }
                        });
        return new Dialog<>(
                dialog.id(),
                dialog.parent(),
                cast,
                dialog.start().isEmpty() ? parent.start() : dialog.start(),
                lines,
                replies);
    }

    private static <T, E> void checkTargets(
            @NonNull Dialog<T, E> dialog,
            @NonNull Map<String, Dialog<T, E>> all,
            @NonNull Told told) {
        checkWays(dialog, KEY_START, dialog.start(), all, told);
        dialog.lines()
                .forEach(
                        (name, line) -> {
                            final String field = KEY_LINES + "." + name + ".";
                            checkWays(dialog, field + KEY_GO, line.next(), all, told);
                            for (String reply : line.replies()) {
                                if (!dialog.replies().containsKey(reply)) {
                                    told.error(
                                            dialog.id(),
                                            field + KEY_REPLIES,
                                            "REPLY_UNKNOWN",
                                            reply,
                                            names(dialog.replies().keySet()));
                                }
                            }
                        });
        dialog.replies()
                .forEach(
                        (name, reply) -> {
                            final String field = KEY_REPLIES + "." + name + ".";
                            checkWays(dialog, field + KEY_GO, reply.next(), all, told);
                            checkMenu(dialog, field + KEY_MENU, reply, told);
                            if (reply.trial() != null) {
                                reply.trial()
                                        .then()
                                        .forEach(
                                                (result, ways) ->
                                                        checkWays(
                                                                dialog,
                                                                field + KEY_THEN + "." + result,
                                                                ways,
                                                                all,
                                                                told));
                            }
                        });
        if (dialog.start().isEmpty()) {
            told.error(dialog.id(), KEY_START, "START_MISSING");
        }
        final Set<String> safe = new LinkedHashSet<>();
        for (String name : dialog.lines().keySet()) {
            checkLoop(dialog, name, new LinkedHashSet<>(), safe, told);
        }
    }

    private static <T, E> void checkMenu(
            @NonNull Dialog<T, E> dialog,
            @NonNull String field,
            @NonNull Dialog.Reply<T, E> menu,
            @NonNull Told told) {
        for (String name : menu.menu()) {
            final Dialog.Reply<T, E> reply = dialog.replies().get(name);
            if (reply == null) {
                told.error(
                        dialog.id(),
                        field,
                        "REPLY_UNKNOWN",
                        name,
                        names(dialog.replies().keySet()));
            } else if (reply.isMenu()) {
                told.error(dialog.id(), field, "MENU_NESTED", name);
            }
        }
    }

    private static <T, E> void checkWays(
            @NonNull Dialog<T, E> dialog,
            @NonNull String field,
            @NonNull List<Dialog.Branch<T>> ways,
            @NonNull Map<String, Dialog<T, E>> all,
            @NonNull Told told) {
        for (Dialog.Branch<T> way : ways) {
            if (dialog.find(way.go(), all) == null) {
                told.error(
                        dialog.id(),
                        field,
                        "LINE_UNKNOWN",
                        way.go(),
                        names(
                                Dialog.isElsewhere(way.go())
                                        ? all.keySet()
                                        : dialog.lines().keySet()));
            }
        }
    }

    /**
     * Check that lines that go on by themselves get to an end.
     *
     * @param dialog The dialog.
     * @param name The line to start at.
     * @param path The lines that led here.
     * @param safe The lines known to be fine, which this adds to.
     * @param told Told if there is a loop.
     */
    private static <T, E> void checkLoop(
            @NonNull Dialog<T, E> dialog,
            @NonNull String name,
            @NonNull Set<String> path,
            @NonNull Set<String> safe,
            @NonNull Told told) {
        if (safe.contains(name) || !dialog.lines().containsKey(name)) {
            return;
        }
        if (!path.add(name)) {
            told.error(
                    dialog.id(),
                    KEY_LINES + "." + name + "." + KEY_GO,
                    "LINE_LOOP",
                    String.join(" -> ", path) + " -> " + name);
            safe.addAll(path);
            return;
        }
        for (Dialog.Branch<T> way : dialog.lines().get(name).next()) {
            checkLoop(dialog, way.go(), path, safe, told);
        }
        path.remove(name);
        safe.add(name);
    }

    private static String names(@NonNull Collection<String> names) {
        return names.isEmpty() ? "-" : String.join(", ", Collections.unmodifiableCollection(names));
    }
}
