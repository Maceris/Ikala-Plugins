package com.ikalagaming.rpg.client;

import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A conversation in earshot, in the player's language. It never changes.
 *
 * @param who The character who talks.
 * @param with Whom they talk to.
 * @param number How much has been said, as the server counts it.
 * @param said What was said, the oldest first.
 * @param offered What can be answered, whatever menu it is in.
 * @param menus What opens the menus, and what closes them, by their names.
 * @param open The name of the menu that is open, or {@link #NO_MENU}.
 * @param answers What the player chooses from now, some of which only opens or closes a menu.
 * @param rolling Which of the answers was picked and waits for dice, as the server calls it, or
 *     null.
 * @param isOver Whether there is nothing more to it than reading what was said last.
 */
public record Conversation(
        @NonNull ThingId who,
        @NonNull ThingId with,
        int number,
        @NonNull List<String> said,
        @NonNull List<Answer> offered,
        @NonNull Map<String, Answer> menus,
        @NonNull String open,
        @NonNull List<Answer> answers,
        String rolling,
        boolean isOver) {

    /** The name for no menu, and so of what closes one. */
    public static final String NO_MENU = "";

    /** The most that is kept of what was said. */
    private static final int MOST = 60;

    private static final Pattern SPACES = Pattern.compile("\\s+");

    /** Makes the lists unchangeable. */
    public Conversation {
        said = List.copyOf(said);
        offered = List.copyOf(offered);
        menus = Map.copyOf(menus);
        answers = List.copyOf(answers);
    }

    /**
     * One where nothing was said yet.
     *
     * @param who The character who talks.
     * @param with Whom they talk to.
     * @return It.
     */
    static Conversation begin(@NonNull ThingId who, @NonNull ThingId with) {
        return new Conversation(
                who, with, 0, List.of(), List.of(), Map.of(), NO_MENU, List.of(), null, false);
    }

    /**
     * This with other answers. A menu stays open as long as nothing more was said.
     *
     * @param now How much has been said.
     * @param offers What can be answered.
     * @param all What opens the menus those are in, and what closes them.
     * @param waiting Which of the answers was picked and waits for dice, or null.
     * @return The conversation.
     */
    Conversation answered(
            int now,
            @NonNull List<Answer> offers,
            @NonNull Map<String, Answer> all,
            String waiting) {
        return new Conversation(
                        who, with, now, said, offers, all, NO_MENU, List.of(), waiting, false)
                .open(now == number ? open : NO_MENU);
    }

    /**
     * This with a menu open.
     *
     * @param menu Its name, or {@link #NO_MENU} for the answers that are in none.
     * @return The conversation.
     */
    Conversation open(@NonNull String menu) {
        final List<Answer> out = new ArrayList<>();
        final Set<String> there = new HashSet<>();
        for (Answer one : offered) {
            if (one.menu().equals(menu)) {
                out.add(one);
            } else if (NO_MENU.equals(menu) && there.add(one.menu())) {
                out.add(menus.get(one.menu()));
            }
        }
        if (out.isEmpty() && !NO_MENU.equals(menu)) {
            return open(NO_MENU);
        }
        if (!NO_MENU.equals(menu)) {
            out.add(menus.get(NO_MENU));
        }
        return new Conversation(
                who, with, number, said, offered, menus, menu, out, rolling, isOver);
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
     * @param menu The name of the menu it is in, or {@link #NO_MENU}.
     * @param isMenu Whether it only opens the menu it names as its reply, which the server doesn't
     *     have to know.
     */
    public record Answer(
            @NonNull String reply,
            @NonNull String text,
            @NonNull String shown,
            @NonNull List<String> also,
            String reason,
            Check check,
            @NonNull String menu,
            boolean isMenu) {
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
        for (Answer answer : offered) {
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
                offered,
                menus,
                open,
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
        return new Conversation(
                who, with, number, said, List.of(), Map.of(), NO_MENU, List.of(), null, true);
    }

    /** Everything that can be typed: what is shown first, and then what is in other menus. */
    private Stream<Answer> all() {
        return Stream.concat(answers.stream(), offered.stream()).distinct();
    }

    /**
     * Find the answer that someone typed: what a menu calls it, or something else that means the
     * same. Those in menus can be typed without opening them.
     *
     * @param typed What they typed.
     * @return The answer, or null if it is none.
     */
    Answer called(@NonNull String typed) {
        final String wanted = plain(typed);
        return all().filter(
                        answer ->
                                plain(answer.text()).equals(wanted)
                                        || answer.also().stream()
                                                .anyMatch(other -> plain(other).equals(wanted)))
                .findFirst()
                .orElse(null);
    }

    /**
     * Find the answer that someone typed a part of, such as "show hat" for "Show her the hat".
     *
     * @param typed What they typed.
     * @return The answer, or null if it fits none or several.
     */
    Answer partly(@NonNull String typed) {
        final String part = plain(typed);
        final List<Answer> fitting =
                part.isEmpty()
                        ? List.of()
                        : all().filter(one -> hasAll(plain(one.text()), part)).toList();
        return fitting.size() == 1 ? fitting.getFirst() : null;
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
