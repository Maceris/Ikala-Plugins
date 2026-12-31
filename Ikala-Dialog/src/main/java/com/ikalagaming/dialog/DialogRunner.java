package com.ikalagaming.dialog;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Works out how conversations go: how they start, what can be answered, and what comes next. It
 * keeps nothing, so where a conversation is and what was picked before is for the game to remember.
 *
 * @param <T> What conditions are.
 * @param <E> What effects are.
 */
@RequiredArgsConstructor
public final class DialogRunner<T, E> {

    /** Every dialog by ID, with what they have from their parents. */
    @NonNull private final Map<String, Dialog<T, E>> dialogs;

    /**
     * How things are for the people in one conversation.
     *
     * @param <T> What conditions are.
     */
    public interface Stage<T> {

        /**
         * Whether something is true now.
         *
         * @param test The condition, about the roles of the dialog it is in.
         * @return True if it is.
         */
        boolean isTrue(@NonNull T test);

        /**
         * Whether someone of the cast is close enough to take part.
         *
         * @param role Their role.
         * @return True if they are.
         */
        boolean isThere(@NonNull String role);

        /**
         * Whether the actor has given a reply before.
         *
         * @param reply The name of the reply.
         * @return True if so.
         */
        boolean wasPicked(@NonNull String reply);

        /**
         * Whether what is tried by a reply is {@link Dialog.Trial#isSettledBy settled}, whoever
         * tried it.
         *
         * @param reply The name of the reply.
         * @return True if so.
         */
        boolean isSettled(@NonNull String reply);

        /**
         * What is in the way of a reply that has all it needs, such as its price or something that
         * comes of it. Games without either don't need this.
         *
         * @param place Where the conversation is.
         * @param reply The name of the reply.
         * @return The ID of what to say about it, or null if nothing is.
         */
        default String obstacle(@NonNull Place place, @NonNull String reply) {
            return null;
        }

        /**
         * What there is to say of what the game finds by itself, for a reply that {@link
         * Dialog.Reply#use uses} that.
         *
         * @param use What it uses.
         * @return What the game calls each thing, in the order to show them.
         */
        default List<String> found(@NonNull String use) {
            return List.of();
        }
    }

    /**
     * Where a conversation is.
     *
     * @param dialog The ID of the dialog.
     * @param line The name of the line that was said last.
     */
    public record Place(@NonNull String dialog, @NonNull String line) {}

    /**
     * Something that can be answered.
     *
     * @param reply The name of the reply. For something the game found, that is the name of the
     *     reply that uses it, {@link Dialog#INTO} and what the game calls it.
     * @param menu The name of the menu it is in, or null if it isn't in one.
     * @param locked The ID of what to say about why it can't be picked, or null if it can.
     */
    public record Offer(@NonNull String reply, String menu, String locked) {}

    /**
     * What the game found that a reply is about.
     *
     * @param reply What was picked, as an {@link Offer} has it.
     * @return What the game calls it, or null if this is a reply like any other.
     */
    public static String found(@NonNull String reply) {
        final int into = reply.indexOf(Dialog.INTO);
        return into < 0 ? null : reply.substring(into + 1);
    }

    /**
     * The name of a reply in its dialog.
     *
     * @param reply What was picked, as an {@link Offer} has it.
     * @return The name, without what the game found.
     */
    public static String named(@NonNull String reply) {
        final int into = reply.indexOf(Dialog.INTO);
        return into < 0 ? reply : reply.substring(0, into);
    }

    /**
     * Whether there is still such a place, which there may not be after loading a save.
     *
     * @param place The place.
     * @return True if so.
     */
    public boolean has(@NonNull Place place) {
        final Dialog<T, E> dialog = dialogs.get(place.dialog());
        return dialog != null && dialog.lines().containsKey(place.line());
    }

    /**
     * The line that is said at a place.
     *
     * @param place The place.
     * @return The line.
     */
    public Dialog.Line<T, E> line(@NonNull Place place) {
        return dialogs.get(place.dialog()).lines().get(place.line());
    }

    /**
     * Start a conversation.
     *
     * @param dialog The ID of the dialog.
     * @param stage How things are.
     * @return What is said first, or null if nothing fits.
     */
    public Place start(@NonNull String dialog, @NonNull Stage<T> stage) {
        return first(dialog, dialogs.get(dialog).start(), stage);
    }

    /**
     * Go on from a line that nobody has to answer.
     *
     * @param place Where the conversation is.
     * @param stage How things are.
     * @return What is said next, or null if it is over.
     */
    public Place next(@NonNull Place place, @NonNull Stage<T> stage) {
        return first(place.dialog(), line(place).next(), stage);
    }

    /**
     * What can be answered to a line. Menus themselves are left out, as what is in them says which
     * one it is in. So a menu with nothing in it isn't there.
     *
     * @param place Where the conversation is.
     * @param stage How things are.
     * @return What to show, in order. What isn't in here is nothing to tell players about.
     */
    public List<Offer> offers(@NonNull Place place, @NonNull Stage<T> stage) {
        final Dialog<T, E> dialog = dialogs.get(place.dialog());
        final List<Offer> out = new ArrayList<>();
        for (String name : line(place).replies()) {
            final Dialog.Reply<T, E> reply = dialog.replies().get(name);
            if (!isOffered(name, reply, stage)) {
                continue;
            }
            if (!reply.isMenu()) {
                out.add(new Offer(name, null, locked(place, name, reply, stage)));
                continue;
            }
            // What it takes to open a menu, it takes for all that is in it
            final String shut = locked(place, name, reply, stage);
            for (String one : reply.menu()) {
                final Dialog.Reply<T, E> inner = dialog.replies().get(one);
                if (isOffered(one, inner, stage)) {
                    out.add(
                            new Offer(
                                    one,
                                    name,
                                    shut == null ? locked(place, one, inner, stage) : shut));
                }
            }
            if (reply.use() != null) {
                stage.found(reply.use())
                        .forEach(one -> out.add(new Offer(name + Dialog.INTO + one, name, shut)));
            }
        }
        return out;
    }

    /**
     * Find a reply that is to be picked, looking again at whether it can be.
     *
     * @param place Where the conversation is.
     * @param name What to pick, as an {@link Offer} has it. It may be anything.
     * @param stage How things are.
     * @return The reply, or null if it can't be picked. For something the game found, it is the one
     *     that uses it.
     */
    public Dialog.Reply<T, E> pick(
            @NonNull Place place, @NonNull String name, @NonNull Stage<T> stage) {
        return offers(place, stage).stream()
                .filter(offer -> offer.reply().equals(name) && offer.locked() == null)
                .map(offer -> dialogs.get(place.dialog()).replies().get(named(name)))
                .findFirst()
                .orElse(null);
    }

    /**
     * Go on from a reply.
     *
     * @param place Where the conversation was when it was picked.
     * @param reply The reply.
     * @param stage How things are, after what the reply did.
     * @return What is said next, or null if the conversation is over.
     */
    public Place after(
            @NonNull Place place, @NonNull Dialog.Reply<T, E> reply, @NonNull Stage<T> stage) {
        return first(place.dialog(), reply.next(), stage);
    }

    /**
     * Go on from a reply where something was tried.
     *
     * @param place Where the conversation was when it was picked.
     * @param trial What was tried.
     * @param result How it went.
     * @param stage How things are, after what the reply did.
     * @return What is said next, or null if the conversation is over.
     */
    public Place after(
            @NonNull Place place,
            @NonNull Dialog.Trial<T> trial,
            @NonNull String result,
            @NonNull Stage<T> stage) {
        return first(place.dialog(), trial.then().get(result), stage);
    }

    /** Why a reply isn't offered. */
    public enum Why {
        /** Its condition isn't true. */
        TEST,
        /** Somebody isn't there. */
        ALONE,
        /** What is tried by it was settled before. */
        SETTLED,
        /** It was picked before, and can only be picked once. */
        PICKED
    }

    /**
     * Why something can't be answered now, which nobody who plays is told.
     *
     * @param place Where the conversation is.
     * @param name The name of a reply of the line there, or of one in a menu.
     * @param stage How things are.
     * @return Why, or null if it is offered. For one in a menu, that is about itself alone.
     */
    public Why whyNot(@NonNull Place place, @NonNull String name, @NonNull Stage<T> stage) {
        return whyNot(name, dialogs.get(place.dialog()).replies().get(name), stage);
    }

    private Why whyNot(
            @NonNull String name, @NonNull Dialog.Reply<T, E> reply, @NonNull Stage<T> stage) {
        if (reply.test() != null && !stage.isTrue(reply.test())) {
            return Why.TEST;
        }
        if (!reply.with().stream().allMatch(stage::isThere)) {
            return Why.ALONE;
        }
        if (reply.trial() != null && stage.isSettled(name)) {
            return Why.SETTLED;
        }
        return reply.isOnce() && stage.wasPicked(name) ? Why.PICKED : null;
    }

    private boolean isOffered(
            @NonNull String name, @NonNull Dialog.Reply<T, E> reply, @NonNull Stage<T> stage) {
        return whyNot(name, reply, stage) == null;
    }

    private String locked(
            @NonNull Place place,
            @NonNull String name,
            @NonNull Dialog.Reply<T, E> reply,
            @NonNull Stage<T> stage) {
        for (Dialog.Need<T> need : reply.needs()) {
            if (!stage.isTrue(need.test())) {
                return need.say();
            }
        }
        return stage.obstacle(place, name);
    }

    private Place first(
            @NonNull String dialog, @NonNull List<Dialog.Branch<T>> ways, @NonNull Stage<T> stage) {
        for (Dialog.Branch<T> way : ways) {
            if (way.test() == null || stage.isTrue(way.test())) {
                final int into = way.go().lastIndexOf(Dialog.INTO);
                return new Place(
                        into < 0 ? dialog : way.go().substring(0, into),
                        way.go().substring(into + 1));
            }
        }
        return null;
    }
}
