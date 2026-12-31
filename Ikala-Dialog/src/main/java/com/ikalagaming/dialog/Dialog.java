package com.ikalagaming.dialog;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;

/**
 * A conversation: who can say what, when, and what comes of it. The words are elsewhere, see {@link
 * Words}. It never changes.
 *
 * @param id Its ID.
 * @param parent The ID of the dialog whose entries it also has, or null.
 * @param cast Who takes part besides {@link #ACTOR}, by role. The first is whom the conversation is
 *     with.
 * @param start The lines it can start with. The first that fits counts.
 * @param lines What the others say, by name.
 * @param replies What can be answered, by name.
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
public record Dialog<T, E>(
        @NonNull String id,
        String parent,
        @NonNull SequencedMap<String, Member> cast,
        @NonNull List<Branch<T>> start,
        @NonNull SequencedMap<String, Line<T, E>> lines,
        @NonNull SequencedMap<String, Reply<T, E>> replies) {

    /** The role of whoever started the conversation and picks the replies. */
    public static final String ACTOR = "actor";

    /** In where something leads, between another dialog's ID and the line in it. */
    public static final char INTO = '/';

    /** Makes the collections unchangeable. */
    public Dialog {
        cast = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(cast));
        start = List.copyOf(start);
        lines = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(lines));
        replies = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(replies));
    }

    /**
     * Someone who takes part.
     *
     * @param who The ID of who it is.
     * @param isOptional Whether the conversation can go on without them.
     * @param isPartner Whether this is whom the conversation is with. Roles that come from a parent
     *     can be the same person under another name.
     */
    public record Member(@NonNull String who, boolean isOptional, boolean isPartner) {}

    /**
     * A way on.
     *
     * @param test What has to be true for it, or null if nothing.
     * @param go The name of the line, after the ID of its dialog and {@link #INTO} if that is
     *     another.
     * @param <T> What conditions are.
     */
    public record Branch<T>(T test, @NonNull String go) {}

    /**
     * Something that is said to the actor.
     *
     * @param from The ID of the dialog it was written in, which is a parent's if it was inherited.
     * @param by The role of who says it, or null for whom the conversation is with.
     * @param pool The ID of a shared pool that has the words for it, or null if it has its own.
     * @param facts What the words can ask for that only this line knows.
     * @param effects What happens when it is said.
     * @param next Where it goes on by itself. The first that fits counts.
     * @param replies The names of what can be answered. Without these and {@code next}, the
     *     conversation ends.
     * @param todo What is still to be done about it, or null.
     * @param <T> What conditions are.
     * @param <E> What effects are.
     */
    public record Line<T, E>(
            @NonNull String from,
            String by,
            String pool,
            @NonNull List<String> facts,
            @NonNull List<E> effects,
            @NonNull List<Branch<T>> next,
            @NonNull List<String> replies,
            String todo) {
        /** Makes the lists unchangeable. */
        public Line {
            facts = List.copyOf(facts);
            effects = List.copyOf(effects);
            next = List.copyOf(next);
            replies = List.copyOf(replies);
        }
    }

    /**
     * Something that has to be true to pick a reply, which players are told if it isn't.
     *
     * @param test What has to be true.
     * @param say The ID of what to say if it isn't.
     * @param <T> What conditions are.
     */
    public record Need<T>(@NonNull T test, @NonNull String say) {}

    /**
     * Something that is tried by picking a reply, where the game decides how well it goes.
     *
     * @param check What the game calls the kind of check.
     * @param difficulty How hard it is.
     * @param helps What makes it easier if it is true, and what players are told about it.
     * @param hurts What makes it harder if it is true, and what players are told about it.
     * @param canRetry Whether it can be tried again after it didn't go as hoped.
     * @param then Where each way it can go leads, as hoped first. The first way on that fits
     *     counts, and without any, the conversation ends.
     * @param <T> What conditions are.
     */
    public record Trial<T>(
            @NonNull String check,
            @NonNull T difficulty,
            @NonNull List<Need<T>> helps,
            @NonNull List<Need<T>> hurts,
            boolean canRetry,
            @NonNull SequencedMap<String, List<Branch<T>>> then) {
        /** Makes the collections unchangeable. */
        public Trial {
            helps = List.copyOf(helps);
            hurts = List.copyOf(hurts);
            then = Collections.unmodifiableSequencedMap(new LinkedHashMap<>(then));
        }

        /**
         * Whether there is no trying again after it went some way.
         *
         * @param way How it went.
         * @return True if so.
         */
        public boolean isSettledBy(@NonNull String way) {
            return !canRetry || way.equals(then.firstEntry().getKey());
        }
    }

    /**
     * Something the actor can answer.
     *
     * @param from The ID of the dialog it was written in, which is a parent's if it was inherited.
     * @param test What has to be true for it to be offered, or null if nothing.
     * @param with The roles of those who have to be there for it to be offered.
     * @param isOnce Whether it is offered only until it is picked.
     * @param needs What has to be true to pick it. The first that isn't is told.
     * @param price What it costs to pick it, or null if nothing.
     * @param trial What is tried by it, or null if nothing can go wrong.
     * @param pool The ID of a shared pool that has the words for it, or null if it has its own.
     * @param use What finds more to say when the game is played, or null. Each is offered in a menu
     *     of this name, and then it goes on from here.
     * @param menu The names of the replies in a menu, of which this is only the name. Empty for
     *     other replies.
     * @param effects What happens when it is picked.
     * @param next Where it leads. The first that fits counts, and without any, the conversation
     *     ends. Empty if there is a trial, which has its own ways on.
     * @param todo What is still to be done about it, or null.
     * @param <T> What conditions are.
     * @param <E> What effects are.
     */
    public record Reply<T, E>(
            @NonNull String from,
            T test,
            @NonNull List<String> with,
            boolean isOnce,
            @NonNull List<Need<T>> needs,
            T price,
            Trial<T> trial,
            String pool,
            String use,
            @NonNull List<String> menu,
            @NonNull List<E> effects,
            @NonNull List<Branch<T>> next,
            String todo) {
        /** Makes the lists unchangeable. */
        public Reply {
            with = List.copyOf(with);
            needs = List.copyOf(needs);
            menu = List.copyOf(menu);
            effects = List.copyOf(effects);
            next = List.copyOf(next);
        }

        /**
         * Whether this is only the name of a menu, so that something in it is picked instead.
         *
         * @return True if so.
         */
        public boolean isMenu() {
            return use != null || !menu.isEmpty();
        }

        /**
         * Whether it is always there for whoever is offered its line. A menu could still be empty.
         *
         * @return False if something could keep it back.
         */
        public boolean isAlways() {
            return test == null
                    && with.isEmpty()
                    && !isOnce
                    && needs.isEmpty()
                    && price == null
                    && use == null
                    && trial == null;
        }

        /**
         * Everywhere it can lead.
         *
         * @return The ways on, whatever has to be true for them.
         */
        public List<Branch<T>> ways() {
            return trial == null
                    ? next
                    : trial.then().values().stream().flatMap(List::stream).toList();
        }
    }

    /**
     * The role of whom the conversation is with.
     *
     * @return The first of the cast.
     */
    public String partner() {
        return cast.firstEntry().getKey();
    }

    /**
     * Who says a line.
     *
     * @param line The line, which is one of this dialog's.
     * @return Their role.
     */
    public String speaker(@NonNull Line<T, E> line) {
        return line.by() == null ? partner() : line.by();
    }

    /**
     * Everything that can be answered to a line, with what is in menus after the menu.
     *
     * @param line The line, which is one of this dialog's.
     * @return The names of the replies.
     */
    public List<String> answers(@NonNull Line<T, E> line) {
        final List<String> out = new ArrayList<>();
        for (String name : line.replies()) {
            out.add(name);
            if (replies.containsKey(name)) {
                out.addAll(replies.get(name).menu());
            }
        }
        return out;
    }

    /**
     * Whether something leads to a line of another dialog.
     *
     * @param go Where it leads.
     * @return True if so.
     */
    public static boolean isElsewhere(@NonNull String go) {
        return go.indexOf(INTO) >= 0;
    }

    /**
     * Find a line.
     *
     * @param go Where something in this dialog leads.
     * @param all Every dialog by ID.
     * @return The line, or null if there is none.
     */
    public Line<T, E> find(@NonNull String go, @NonNull Map<String, Dialog<T, E>> all) {
        final int into = go.lastIndexOf(INTO);
        final Dialog<T, E> other = into < 0 ? this : all.get(go.substring(0, into));
        return other == null ? null : other.lines().get(go.substring(into + 1));
    }
}
