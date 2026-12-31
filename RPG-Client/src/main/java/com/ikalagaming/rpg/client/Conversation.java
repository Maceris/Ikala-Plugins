package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * A conversation in earshot, in the player's language. It never changes.
 *
 * @param who The character who talks.
 * @param with Whom they talk to.
 * @param number How much has been said, as the server counts it.
 * @param said What was said, the oldest first.
 * @param answers What can be answered.
 * @param rolling Which of the answers was picked and waits for dice, as the server calls it, or
 *     null.
 * @param isOver Whether there is nothing more to it than reading what was said last.
 */
public record Conversation(
        @NonNull ThingId who,
        @NonNull ThingId with,
        int number,
        @NonNull List<String> said,
        @NonNull List<Answer> answers,
        String rolling,
        boolean isOver) {

    /** The most that is kept of what was said. */
    private static final int MOST = 60;

    private static final Pattern SPACES = Pattern.compile("\\s+");

    /** Makes the lists unchangeable. */
    public Conversation {
        said = List.copyOf(said);
        answers = List.copyOf(answers);
    }

    /**
     * Something that can be answered.
     *
     * @param reply What the server calls it.
     * @param text What it says.
     * @param shown What the player reads, with what it costs, how likely it goes well and why it
     *     can't be picked.
     * @param also What else can be typed for it.
     * @param reason Why it can't be picked, or null if it can.
     * @param check What is rolled for, or null if nothing can go wrong.
     */
    public record Answer(
            @NonNull String reply,
            @NonNull String text,
            @NonNull String shown,
            @NonNull List<String> also,
            String reason,
            Check check) {
        /** Makes the list unchangeable. */
        public Answer {
            also = List.copyOf(also);
        }
    }

    /**
     * What is rolled for when something is picked.
     *
     * @param skill What the skill for it is called.
     * @param notes What makes it easier or harder.
     * @param trial What is known about the roll, or null if that is nothing.
     */
    public record Check(
            @NonNull String skill, @NonNull List<String> notes, KnownWorld.Trial trial) {
        /** Makes the list unchangeable. */
        public Check {
            notes = List.copyOf(notes);
        }
    }

    /**
     * The answer that waits for dice.
     *
     * @return It, or null if none does.
     */
    public Answer tried() {
        for (Answer answer : answers) {
            if (answer.reply().equals(rolling)) {
                return answer;
            }
        }
        return null;
    }

    /**
     * This with more that was said.
     *
     * @param more What.
     * @return The conversation.
     */
    Conversation with(@NonNull List<String> more) {
        final List<String> all = new ArrayList<>(said);
        all.addAll(more);
        return new Conversation(
                who,
                with,
                number,
                all.subList(Math.max(0, all.size() - MOST), all.size()),
                answers,
                rolling,
                isOver);
    }

    /**
     * This at its end.
     *
     * @return The conversation.
     */
    Conversation over() {
        return new Conversation(who, with, number, said, List.of(), null, true);
    }

    /**
     * Find the answer that someone typed: what a menu calls it, or something else that means the
     * same.
     *
     * @param typed What they typed.
     * @return Which answer, or -1 if it is none.
     */
    int called(@NonNull String typed) {
        final String wanted = plain(typed);
        for (int i = 0; i < answers.size(); ++i) {
            final Answer answer = answers.get(i);
            if (plain(answer.text()).equals(wanted)
                    || answer.also().stream().anyMatch(other -> plain(other).equals(wanted))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Find the answer that someone typed a part of, such as "show hat" for "Show her the hat".
     *
     * @param typed What they typed.
     * @return Which answer, or -1 if it fits none or several.
     */
    int partly(@NonNull String typed) {
        final String part = plain(typed);
        final int[] fitting =
                part.isEmpty()
                        ? new int[0]
                        : IntStream.range(0, answers.size())
                                .filter(i -> hasAll(plain(answers.get(i).text()), part))
                                .toArray();
        return fitting.length == 1 ? fitting[0] : -1;
    }

    private static boolean hasAll(@NonNull String text, @NonNull String part) {
        return SPACES.splitAsStream(part).allMatch(piece -> has(text, piece));
    }

    /** Whether something is in a text, from where a word begins. */
    private static boolean has(@NonNull String text, @NonNull String piece) {
        for (int at = text.indexOf(piece); at >= 0; at = text.indexOf(piece, at + 1)) {
            // Languages without spaces have words that begin anywhere
            if (at == 0
                    || !Character.isLetterOrDigit(text.codePointBefore(at))
                    || Character.isIdeographic(text.codePointAt(at))) {
                return true;
            }
        }
        return false;
    }

    private static String plain(@NonNull String text) {
        int end = text.length();
        while (end > 0 && !Character.isLetterOrDigit(text.codePointBefore(end))) {
            end -= Character.charCount(text.codePointBefore(end));
        }
        return text.substring(0, end).strip().toLowerCase(Locale.ROOT);
    }
}
