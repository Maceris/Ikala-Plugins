package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.textcommand.Language;

import lombok.NonNull;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * Something a character can do to a thing it can touch, with whatever it holds or with bare hands.
 *
 * @param id Its ID.
 * @param file The file it is in.
 * @param said Which part of a sentence the patient and the instrument are when someone tells a
 *     character to do this. One that isn't in here is never said.
 * @param patient What it can be done to.
 * @param self Whether a character can do it to itself.
 * @param instrument What it takes to do it, or null if bare hands will do as well as anything.
 * @param needs What has to be true, the first that isn't being told.
 * @param cost How many of a round's actions it takes.
 * @param takes How long it has to go on before anything comes of it, or null for not at all.
 * @param move How much of what a creature can walk in a round it takes, in thousandths.
 * @param until The state after which there is no point in going on. Null for doing it once.
 * @param check The ID of the check that says how it goes, or null.
 * @param outcomes What comes of it, for each degree of the check, or {@link #ALWAYS} without one.
 * @param aim How it is done from further away, or null for what takes touching.
 * @param click How much a click on a thing means this rather than anything else that can be done
 *     with it, or null if it never does. If it comes to 0, it doesn't for that thing.
 * @param drag How much dragging something onto a thing means this, with what is dragged as the
 *     instrument. Null if it never does.
 * @param best How good something in hand is for it. The best is used unless someone says with what,
 *     and bare hands if nothing is better than those. Null if bare hands are what is usual.
 * @param menu Where menus offer it.
 * @param offered How much menus should offer it for a thing, or null if always. If it comes to 0,
 *     they don't, but it can still be said.
 * @param inHand Whether the instrument has to be in one's hands, rather than anywhere on oneself.
 * @param harms Whether it does harm, so that nobody should do it by accident.
 * @param bar Where it is among what characters have at hand all the time, the lowest first, or 0 if
 *     it isn't.
 * @param isUse Whether it is what its instrument is for.
 */
public record ActionKind(
        @NonNull String id,
        @NonNull PackFile file,
        @NonNull SortedMap<String, String> said,
        @NonNull Selector patient,
        @NonNull Self self,
        Selector instrument,
        @NonNull List<Need> needs,
        int cost,
        Takes takes,
        int move,
        State until,
        String check,
        @NonNull SortedMap<String, Outcome> outcomes,
        Aim aim,
        Formula click,
        Formula drag,
        Formula best,
        @NonNull Menu menu,
        Formula offered,
        boolean inHand,
        boolean harms,
        int bar,
        boolean isUse) {

    /** What the outcome is under if there is no check. */
    public static final String ALWAYS = "";

    /** The parts a sentence can have. Each language says how it marks them. */
    public static final Set<String> PARTS =
            Set.of(Language.OBJECT, Language.TOOL, Language.FROM, "in", "on", "receiver", "at");

    /**
     * Something that has to be true before anyone can do this.
     *
     * @param test What.
     * @param say The ID of the message for whoever tries without it.
     */
    public record Need(@NonNull Formula test, @NonNull String say) {}

    /**
     * Where menus offer something. What takes an instrument is offered for that, and anything else
     * for what it is done to.
     */
    public enum Menu {
        /** Nowhere, as there is another way to do it. */
        NEVER,
        /** For instruments, only if one carries them. */
        CARRIED,
        /** For instruments, also if they have to be picked up first. */
        ALWAYS
    }

    /** Whether characters can do something to themselves. */
    public enum Self {
        /** Only to others. */
        NEVER,
        /** To others and themselves. */
        ALSO,
        /** Only to themselves. */
        ONLY
    }

    /**
     * That something takes longer than one go.
     *
     * @param rounds How many times its cost has to be spent before it is done.
     * @param say The ID of the message for when someone starts on it, or null.
     */
    public record Takes(@NonNull Formula rounds, String say) {}

    /**
     * That something is done from further away.
     *
     * @param near How far it goes well, in meters.
     * @param far How far it goes at all.
     * @param lands Whether the instrument flies there. What comes of it comes after that.
     * @param place What comes of doing it to a place instead of a thing, or null if one can't. The
     *     patient is the instrument then.
     */
    public record Aim(@NonNull Formula near, @NonNull Formula far, boolean lands, Outcome place) {}

    /**
     * Whether it can be done with something in hand as well as without.
     *
     * @return True if so.
     */
    public boolean mayHaveInstrument() {
        return instrument == null && said.containsKey(Rules.INSTRUMENT);
    }

    /**
     * Whether it is how things are put somewhere else, which is what dragging them to a place on
     * the floor means.
     *
     * @return True if so.
     */
    public boolean isMoving() {
        return drag != null && aim != null && aim.place() != null;
    }

    /** Makes the collections unchangeable. */
    public ActionKind {
        said = Collections.unmodifiableSortedMap(new TreeMap<>(said));
        needs = List.copyOf(needs);
        outcomes = Collections.unmodifiableSortedMap(new TreeMap<>(outcomes));
    }

    /**
     * Every message it can lead to by itself.
     *
     * @return The IDs.
     */
    public List<String> messages() {
        return Stream.of(
                        needs.stream().map(Need::say),
                        Stream.ofNullable(takes).map(Takes::say),
                        outcomes.values().stream().map(Outcome::say),
                        Stream.ofNullable(aim)
                                .map(Aim::place)
                                .filter(Objects::nonNull)
                                .map(Outcome::say))
                .flatMap(Function.identity())
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * What comes of it.
     *
     * @param degree How the check went, or {@link #ALWAYS}.
     * @return What happens, which may be nothing.
     */
    public Outcome outcome(@NonNull String degree) {
        return ((Map<String, Outcome>) outcomes).getOrDefault(degree, Outcome.NOTHING);
    }
}
