package com.ikalagaming.dialog.editor.play;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogGame;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.edit.Entry;

import lombok.Getter;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plays a conversation the way the game would, but with {@link Rehearsal settings} for everything
 * else.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
public final class Play<T, E> {

    /** The most lines that can follow each other by themselves. More is a mistake. */
    private static final int LONGEST = 100;

    /**
     * Something that happened.
     *
     * @param kind What it is.
     * @param who Who said it, or null if nobody did.
     * @param text What was said, or what happened.
     * @param dialog The conversation it is from.
     * @param entry The line or reply it is from.
     */
    public record Moment(
            @NonNull Kind kind,
            String who,
            @NonNull String text,
            @NonNull String dialog,
            @NonNull Entry entry) {
        /** What there can be. */
        public enum Kind {
            /** Somebody said something. */
            SAID,
            /** Something was picked that isn't said aloud. */
            PICKED,
            /** Something came of it. */
            HAPPENED
        }
    }

    /**
     * Something that can be answered, or can't be.
     *
     * @param reply What to pick, as an {@link DialogRunner.Offer} has it.
     * @param menu The name of the menu it is in, or null.
     * @param text What the menu calls it.
     * @param note What else there is to know about it, such as its price, or empty.
     * @param why Why it isn't offered, or null if it is.
     * @param locked What players are told about why they can't pick it, or null if they can.
     */
    public record Answer(
            @NonNull String reply,
            String menu,
            @NonNull String text,
            @NonNull String note,
            DialogRunner.Why why,
            String locked) {
        /**
         * Whether it can be picked.
         *
         * @return True if so.
         */
        public boolean canPick() {
            return why == null && locked == null;
        }
    }

    /**
     * A way something can go that is tried.
     *
     * @param dialog The conversation.
     * @param reply The reply for it.
     * @param result How it went.
     */
    public record Result(@NonNull String dialog, @NonNull String reply, @NonNull String result) {}

    private final Project<T, E> project;
    private final DialogRunner<T, E> runner;

    /** How things are. */
    @Getter private final Rehearsal<T, E> rehearsal;

    /** What has happened so far. */
    private final List<Moment> moments = new ArrayList<>();

    /** The lines and replies that came up, each with its conversation in front. */
    private final Set<String> seen = new HashSet<>();

    /** How things that were tried have gone. */
    private final Set<Result> tried = new HashSet<>();

    /** Where it is, or null if it is over. */
    @Getter private DialogRunner.Place place;

    /** The reply that waits for how it goes, or null. */
    private String trying;

    /** What to do once somebody says that a script or a fight is over, or null. */
    private Runnable rest;

    /** How much was said. */
    private int number;

    /**
     * Get ready to play.
     *
     * @param project Everything there is.
     * @param language The language to play in.
     */
    public Play(@NonNull Project<T, E> project, @NonNull String language) {
        this.project = project;
        runner = new DialogRunner<>(project.dialogs());
        rehearsal = project.rehearse(language);
    }

    /**
     * Go on with what was played before some files changed.
     *
     * @param before What was played.
     */
    public void resume(@NonNull Play<T, E> before) {
        moments.addAll(before.moments);
        seen.addAll(before.seen);
        tried.addAll(before.tried);
        number = before.number;
        rehearsal.resume(before.rehearsal);
        final Map<String, String> values = new HashMap<>();
        before.rehearsal.settings().forEach(one -> values.put(one.getId(), one.getValue()));
        // Settings are there once somebody asks about their conversation
        before.moments.stream()
                .map(Moment::dialog)
                .distinct()
                .filter(project.dialogs()::containsKey)
                .forEach(rehearsal::on);
        if (before.place != null && runner.has(before.place)) {
            place = before.place;
            rehearsal.on(place.dialog());
            if (before.trying != null && reply(before.trying) != null) {
                trying = reply(before.trying).trial() == null ? null : before.trying;
            }
        }
        for (Setting one : rehearsal.settings()) {
            if (values.containsKey(one.getId())) {
                one.set(values.get(one.getId()));
            }
        }
    }

    /** Whether there is such a conversation to play. */
    private boolean has(String dialog) {
        return project.dialogs().containsKey(dialog);
    }

    /**
     * Start a conversation the way it usually does.
     *
     * @param dialog Its ID.
     */
    public void start(@NonNull String dialog) {
        clear();
        if (has(dialog)) {
            go(runner.start(dialog, rehearsal.on(dialog)));
        }
    }

    /**
     * Start at any line.
     *
     * @param dialog The ID of the conversation.
     * @param line The line.
     */
    public void startAt(@NonNull String dialog, @NonNull String line) {
        clear();
        final DialogRunner.Place at = new DialogRunner.Place(dialog, line);
        if (runner.has(at)) {
            go(at);
        }
    }

    private void clear() {
        moments.clear();
        place = null;
        trying = null;
        rest = null;
        number = 0;
    }

    private Dialog.Reply<T, E> reply(String name) {
        return project.dialogs().get(place.dialog()).replies().get(DialogRunner.named(name));
    }

    /** Say a line, and what follows by itself. */
    private void go(DialogRunner.Place first) {
        place = first;
        for (int left = LONGEST; place != null && left > 0; --left) {
            final DialogRunner.Place here = place;
            final Dialog.Line<T, E> line = runner.line(here);
            say(here.dialog(), Entry.line(here.line()), here.line());
            final boolean isOver =
                    carryOut(
                            here.dialog(),
                            Entry.line(here.line()),
                            line.effects(),
                            () -> next(here));
            if (isOver || !line.replies().isEmpty() && isAsking(here)) {
                return;
            }
            place = runner.next(here, rehearsal.on(here.dialog()));
        }
    }

    private void next(DialogRunner.Place from) {
        if (!runner.has(from) || !runner.line(from).replies().isEmpty() && isAsking(from)) {
            return;
        }
        go(runner.next(from, rehearsal.on(from.dialog())));
    }

    private boolean isAsking(DialogRunner.Place at) {
        return !runner.offers(at, rehearsal.on(at.dialog())).isEmpty();
    }

    private void say(String dialog, Entry entry, String name) {
        seen.add(dialog + Dialog.INTO + entry.name());
        final List<Rehearsal.Spoken> all = rehearsal.say(dialog, name, number);
        ++number;
        all.forEach(
                one ->
                        moments.add(
                                new Moment(
                                        Moment.Kind.SAID, one.who(), one.text(), dialog, entry)));
        if (all.isEmpty() && !entry.isLine()) {
            moments.add(
                    new Moment(
                            Moment.Kind.PICKED, null, rehearsal.pick(dialog, name), dialog, entry));
        }
    }

    /**
     * Have come true what comes of something.
     *
     * @return Whether the conversation is over, or waits.
     */
    private boolean carryOut(String dialog, Entry entry, List<E> effects, Runnable then) {
        for (E effect : effects) {
            moments.add(
                    new Moment(
                            Moment.Kind.HAPPENED,
                            null,
                            rehearsal.carryOut(dialog, effect),
                            dialog,
                            entry));
        }
        final DialogGame.After after =
                effects.isEmpty() ? DialogGame.After.ANYTHING : rehearsal.after(effects.getLast());
        if (after == DialogGame.After.NOTHING) {
            place = null;
            return true;
        }
        if (after == DialogGame.After.CONVERSATION) {
            rest = then;
            return true;
        }
        return false;
    }

    /**
     * What has happened so far.
     *
     * @return It, in order.
     */
    public List<Moment> moments() {
        return Collections.unmodifiableList(moments);
    }

    /**
     * Whether it waits for somebody to say that a script is done.
     *
     * @return True if so.
     */
    public boolean isWaiting() {
        return rest != null;
    }

    /** Go on after a script. */
    public void goOn() {
        final Runnable then = rest;
        rest = null;
        if (then != null) {
            then.run();
        }
    }

    /**
     * What can be answered now, and what can't be and why.
     *
     * @return Every reply of the line, in order. None while something is tried or it waits.
     */
    public List<Answer> answers() {
        if (place == null || rest != null || trying != null) {
            return List.of();
        }
        final Dialog<T, E> dialog = project.dialogs().get(place.dialog());
        final DialogRunner.Stage<T> stage = rehearsal.on(place.dialog());
        final List<DialogRunner.Offer> offers = runner.offers(place, stage);
        final List<Answer> out = new ArrayList<>();
        for (String name : runner.line(place).replies()) {
            final Dialog.Reply<T, E> reply = dialog.replies().get(name);
            final DialogRunner.Why why = runner.whyNot(place, name, stage);
            if (!reply.isMenu()) {
                out.add(answer(name, null, why, offers));
                continue;
            }
            for (String one : reply.menu()) {
                out.add(
                        answer(
                                one,
                                name,
                                why == null ? runner.whyNot(place, one, stage) : why,
                                offers));
            }
            final int before = out.size();
            offers.stream()
                    .filter(one -> name.equals(one.menu()))
                    .filter(one -> DialogRunner.found(one.reply()) != null)
                    .forEach(one -> out.add(answer(one.reply(), name, null, offers)));
            if (out.size() == before && reply.use() != null) {
                // Nobody sees a menu that has nothing in it
                out.add(
                        new Answer(
                                name,
                                null,
                                rehearsal.pick(place.dialog(), name),
                                "",
                                why == null ? DialogRunner.Why.TEST : why,
                                null));
            }
        }
        return out;
    }

    private Answer answer(
            String name, String menu, DialogRunner.Why why, List<DialogRunner.Offer> offers) {
        final Dialog.Reply<T, E> reply = reply(name);
        final String dialog = place.dialog();
        final String locked =
                offers.stream()
                        .filter(one -> one.reply().equals(name))
                        .map(DialogRunner.Offer::locked)
                        .filter(one -> one != null)
                        .findFirst()
                        .map(rehearsal::message)
                        .orElse(null);
        final List<String> notes = new ArrayList<>();
        if (DialogRunner.found(name) == null) {
            if (reply.price() != null) {
                notes.add(rehearsal.price(dialog, reply.price()));
            }
            if (reply.trial() != null) {
                notes.add(rehearsal.attempt(dialog, reply.trial()).text().replace("\n", ", "));
            }
        }
        return new Answer(
                name, menu, rehearsal.pick(dialog, name), String.join(", ", notes), why, locked);
    }

    /**
     * Give a reply. If something is tried by it, it waits for {@link #turnOut}.
     *
     * @param name What to pick, as an {@link Answer} has it. If it can't be picked, nothing
     *     happens.
     */
    public void pick(@NonNull String name) {
        if (place == null || rest != null || trying != null) {
            return;
        }
        final Dialog.Reply<T, E> reply = runner.pick(place, name, rehearsal.on(place.dialog()));
        if (reply == null) {
            return;
        }
        if (reply.trial() != null) {
            trying = name;
            return;
        }
        final DialogRunner.Place from = place;
        if (!give(from, name, reply, null)) {
            go(runner.after(from, reply, rehearsal.on(from.dialog())));
        }
    }

    private boolean give(
            DialogRunner.Place from, String name, Dialog.Reply<T, E> reply, String result) {
        final Entry entry = Entry.reply(DialogRunner.named(name));
        say(from.dialog(), entry, name);
        if (reply.price() != null) {
            rehearsal.pay(from.dialog(), reply.price());
        }
        if (result != null) {
            moments.add(new Moment(Moment.Kind.HAPPENED, null, result, from.dialog(), entry));
        }
        return carryOut(
                from.dialog(),
                entry,
                reply.effects(),
                () -> {
                    final DialogRunner.Stage<T> stage = rehearsal.on(from.dialog());
                    go(
                            result == null
                                    ? runner.after(from, reply, stage)
                                    : runner.after(from, reply.trial(), result, stage));
                });
    }

    /**
     * What is tried now.
     *
     * @return It, or null if nothing is.
     */
    public Rehearsal.Attempt attempt() {
        return trying == null ? null : rehearsal.attempt(place.dialog(), reply(trying).trial());
    }

    /** Don't try it after all. */
    public void takeBack() {
        trying = null;
    }

    /**
     * Say how it goes what is tried.
     *
     * @param result One of the ways it can go.
     */
    public void turnOut(@NonNull String result) {
        if (trying == null) {
            return;
        }
        final String name = trying;
        final DialogRunner.Place from = place;
        final Dialog.Reply<T, E> reply = reply(name);
        trying = null;
        if (!reply.trial().then().containsKey(result)) {
            return;
        }
        tried.add(new Result(from.dialog(), name, result));
        if (reply.trial().isSettledBy(result)) {
            rehearsal.settle(from.dialog(), name);
        }
        if (!give(from, name, reply, result)) {
            go(runner.after(from, reply.trial(), result, rehearsal.on(from.dialog())));
        }
    }

    /**
     * Whether a line or reply has come up since this began.
     *
     * @param dialog The conversation.
     * @param entry The line or reply.
     * @return True if so.
     */
    public boolean wasSeen(@NonNull String dialog, @NonNull Entry entry) {
        return seen.contains(dialog + Dialog.INTO + entry.name());
    }

    /**
     * The ways things can go that nobody has tried yet.
     *
     * @param dialog The conversation.
     * @return They, in the order of the file.
     */
    public List<Result> untried(@NonNull String dialog) {
        final List<Result> out = new ArrayList<>();
        if (has(dialog)) {
            project.dialogs()
                    .get(dialog)
                    .replies()
                    .forEach(
                            (name, reply) -> {
                                if (reply.trial() != null) {
                                    reply.trial()
                                            .then()
                                            .keySet()
                                            .forEach(way -> out.add(new Result(dialog, name, way)));
                                }
                            });
        }
        out.removeAll(tried);
        return out;
    }
}
