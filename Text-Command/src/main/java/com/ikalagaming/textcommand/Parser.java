package com.ikalagaming.textcommand;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Understands what someone types in one language. It keeps nothing between texts: what was
 * mentioned before is up to whoever asks.
 */
@RequiredArgsConstructor
public final class Parser {

    /** The longest text to read. */
    public static final int LONGEST = 500;

    /** How many ways to understand it to follow at once. */
    private static final int MOST_ATTEMPTS = 32;

    /** How much worse it is if someone is told who doesn't take orders. */
    private static final int NOT_THEIRS = 20;

    /** The language. */
    @NonNull private final Language language;

    /**
     * Understand a text.
     *
     * @param typed The text.
     * @param world What whoever typed it knows.
     * @param mentioned What "it" could mean, from the last {@link Answer.Understood}.
     * @param <T> What the game calls things.
     * @return What it means.
     */
    public <T> Answer<T> understand(
            @NonNull String typed, @NonNull World<T> world, @NonNull List<List<T>> mentioned) {
        if (typed.length() > LONGEST) {
            return new Answer.Senseless<>();
        }
        final SentenceMatcher matcher = matcher(typed);
        final List<Attempt<T>> readings = readings(matcher, world, mentioned, false);
        return readings.isEmpty() ? nothing(matcher) : readings.getFirst().answer();
    }

    /**
     * Understand a text, and tell how.
     *
     * @param typed The text.
     * @param world What whoever typed it knows.
     * @param mentioned What "it" could mean.
     * @param <T> What the game calls things.
     * @return How it was understood.
     */
    public <T> Explanation<T> explain(
            @NonNull String typed, @NonNull World<T> world, @NonNull List<List<T>> mentioned) {
        final String text = typed.substring(0, Math.min(typed.length(), LONGEST));
        final SentenceMatcher matcher = matcher(text);
        final List<Attempt<T>> readings = readings(matcher, world, mentioned, true);
        return new Explanation<>(
                language.writing.word(text),
                matcher.words().stream()
                        .map(word -> new Explanation.Word(word.at(), word.word(), word.use()))
                        .toList(),
                readings.stream()
                        .map(
                                reading ->
                                        new Explanation.Reading<>(
                                                reading.answer(), reading.cost(), reading.steps()))
                        .toList(),
                matcher.readTo(),
                readings.isEmpty() ? nothing(matcher) : readings.getFirst().answer());
    }

    private SentenceMatcher matcher(@NonNull String typed) {
        return new SentenceMatcher(language, language.writing.even(typed));
    }

    private static <T> Answer<T> nothing(@NonNull SentenceMatcher matcher) {
        final String unknown = matcher.unknown();
        return unknown.isEmpty() ? new Answer.Senseless<>() : new Answer.Unknown<>(unknown);
    }

    /**
     * Every way to understand a text.
     *
     * @param matcher Reads the text.
     * @param world What whoever typed it knows.
     * @param mentioned What "it" could mean.
     * @param isExplained Whether to keep how each was found.
     * @param <T> What the game calls things.
     * @return The ways, the best first.
     */
    private <T> List<Attempt<T>> readings(
            @NonNull SentenceMatcher matcher,
            @NonNull World<T> world,
            @NonNull List<List<T>> mentioned,
            boolean isExplained) {
        final List<List<T>> known = mentioned.stream().filter(group -> !group.isEmpty()).toList();
        final List<Attempt<T>> start = new ArrayList<>();
        if (matcher.isSensible(0)) {
            start.add(new Attempt<>(0, world, known, List.of(), null, List.of(), 0));
        }
        matcher.addressed().forEach(who -> open(who, world, known).ifPresent(start::add));
        List<Attempt<T>> open = start;
        final List<Attempt<T>> done = new ArrayList<>();
        while (!open.isEmpty()) {
            final List<Attempt<T>> next = new ArrayList<>();
            for (Attempt<T> attempt : open) {
                for (Match<Clause> clause : matcher.clauses(attempt.at())) {
                    final boolean isEnd = matcher.isEnd(clause.end());
                    final List<Integer> places = matcher.next(clause);
                    if (!isEnd && places.isEmpty()) {
                        continue;
                    }
                    final Attempt<T> now =
                            new Chooser<>(language, clause.what(), attempt, isExplained)
                                    .choose(clause);
                    if (isEnd) {
                        done.add(now);
                    }
                    for (int place : places) {
                        next.add(
                                new Attempt<>(
                                        place,
                                        now.world(),
                                        now.mentioned(),
                                        now.orders(),
                                        now.unclear(),
                                        now.steps(),
                                        now.cost() + 1));
                    }
                }
            }
            open = best(next);
        }
        return best(done);
    }

    /**
     * Start with what someone else is told.
     *
     * @param who Who, with where the rest starts.
     * @param world What whoever typed it knows.
     * @param mentioned What "it" could mean.
     * @param <T> What the game calls things.
     * @return The start, or empty if nobody is called that.
     */
    private <T> Optional<Attempt<T>> open(
            @NonNull Match<Phrase> who, @NonNull World<T> world, @NonNull List<List<T>> mentioned) {
        final List<T> called =
                world.known().stream()
                        .filter(thing -> !thing.equals(world.self()))
                        .filter(
                                thing ->
                                        who.what().nouns().stream()
                                                .anyMatch(noun -> world.isCalled(thing, noun)))
                        .sorted(Comparator.comparingLong(world::distance))
                        .toList();
        for (T thing : called) {
            final World<T> theirs = world.as(thing).orElse(null);
            if (theirs != null) {
                return Optional.of(
                        new Attempt<>(
                                who.end(),
                                theirs,
                                mentioned,
                                List.of(),
                                null,
                                List.of(),
                                who.cost()));
            }
        }
        final Answer.Unclear<T> unclear =
                new Answer.Unclear<>(
                        called.isEmpty() ? Answer.Reason.NOTHING_CALLED : Answer.Reason.NOT_THEIRS,
                        null,
                        null,
                        who.what().words(),
                        called);
        return Optional.of(
                new Attempt<>(
                        who.end(),
                        world,
                        mentioned,
                        List.of(),
                        unclear,
                        List.of(),
                        who.cost() + NOT_THEIRS));
    }

    /**
     * The best of some attempts, each meaning once.
     *
     * @param attempts The attempts.
     * @param <T> What the game calls things.
     * @return The best, sorted. Of those that are as good as each other, those found first.
     */
    private static <T> List<Attempt<T>> best(@NonNull Collection<Attempt<T>> attempts) {
        final Map<Object, Attempt<T>> out = new LinkedHashMap<>();
        for (Attempt<T> attempt : attempts) {
            out.merge(
                    attempt.meaning(),
                    attempt,
                    (one, other) -> one.cost() <= other.cost() ? one : other);
        }
        return out.values().stream()
                .sorted(Comparator.comparingInt(Attempt::cost))
                .limit(MOST_ATTEMPTS)
                .toList();
    }
}
