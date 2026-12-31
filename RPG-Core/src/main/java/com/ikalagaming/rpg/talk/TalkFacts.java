package com.ikalagaming.rpg.talk;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Manners;

import lombok.NonNull;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * What the words of what people say can ask for. The server sends what is true along with what is
 * said. States are those of whoever says it.
 */
public final class TalkFacts {

    /** They have met before, or this was said before. */
    public static final String AGAIN = ToClient.Said.AGAIN;

    /** This is what starts the conversation. */
    public static final String FIRST = "first";

    /** This comes later in the conversation. */
    public static final String LATER = "later";

    /** Before a tag of whoever says it. */
    public static final String BY = "by:";

    /** Before a tag of whoever it is said to. */
    public static final String TO = "to:";

    /** Before a tag of what whoever it is said to has in hand. */
    public static final String HOLDS = "holds:";

    /** Before a tag of what whoever it is said to wears. */
    public static final String WEARS = "wears:";

    /** Before what whoever says it thinks of whoever it is said to. */
    public static final String ATTITUDE = "attitude:";

    /** Before how whoever says it speaks to whoever it is said to. */
    public static final String MANNER = "manner:";

    /**
     * The facts that decide which words are right. As long as there are some that need one of a
     * kind, those that don't aren't used.
     */
    public static final List<Predicate<String>> DECISIVE =
            List.of(
                    AGAIN::equals,
                    LATER::equals,
                    fact -> fact.startsWith(MANNER) || fact.startsWith(ATTITUDE));

    /**
     * Finds out what words can ask for.
     *
     * @param packs The packs.
     * @return Whether something is a fact there can be.
     */
    public static Predicate<String> known(@NonNull LoadedPacks packs) {
        final Set<String> out = new TreeSet<>(Set.of(AGAIN, FIRST, LATER));
        for (String tag : packs.definitions().tags().getNames()) {
            for (String before : Set.of(BY, TO, HOLDS, WEARS)) {
                out.add(before + tag);
            }
        }
        final Manners manners = packs.rules().manners();
        manners.attitudes().keySet().forEach(name -> out.add(ATTITUDE + name));
        manners.manners().forEach(manner -> out.add(MANNER + manner.name()));
        for (Dialog<Formula, Consequence> dialog : packs.talks().dialogs().values()) {
            dialog.lines().values().forEach(line -> out.addAll(line.facts()));
        }
        return fact ->
                out.contains(fact)
                        || State.parse(fact).filter(packs.definitions()::has).isPresent();
    }

    private TalkFacts() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
