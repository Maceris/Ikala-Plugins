package com.ikalagaming.rpg.rules;

import com.ikalagaming.rpg.RpgStrings;
import com.ikalagaming.rpg.content.Units;
import com.ikalagaming.rpg.pack.PackIds;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A formula from a pack, such as {@code instrument.damage + 1d4} or {@code patient.hp <= 0}. It is
 * read once, and working it out can't fail or change anything.
 *
 * <p>Numbers are whole thousandths, so results are the same on every computer. They stay within a
 * million, and dividing by zero gives zero. Something is true if it isn't zero.
 */
public final class Formula {

    /** What 1 is in thousandths. */
    public static final int ONE = Units.THOUSAND;

    /** The furthest from zero a number can be. The product of two still fits in a long. */
    private static final long FURTHEST = 1_000_000L * ONE;

    /** The longest a formula can be, which also limits how deep it nests. */
    private static final int LONGEST = 500;

    /** The most dice in one roll. */
    private static final int MOST_DICE = 100;

    /** The most sides of a die. */
    private static final int MOST_SIDES = 1000;

    /** Dice, a number, a name or a sign, with any spaces before it. */
    private static final Pattern TOKEN =
            Pattern.compile(
                    "\\s*(?:(?<dice>\\d{1,4}d\\d{1,4})|(?<number>\\d{1,7}(?:\\.\\d{1,3})?)"
                            + "|(?<state>(?:[a-z_][a-z0-9_]*:)?[a-z_][a-z0-9_]*![a-z_][a-z0-9_]*)"
                            + "|(?<id>[a-z_][a-z0-9_]*:[a-z_][a-z0-9_]*(?:/[a-z_][a-z0-9_]*)*)"
                            + "|(?<name>[a-z_][a-z0-9_]*(?:\\.[a-z_][a-z0-9_]*)*)"
                            + "|(?<sign><=|>=|==|!=|[-+*/()<>,]))");

    /**
     * A name that stands for a number.
     *
     * @param role Whose number it is, such as {@code patient}, or null if it is nobody's.
     * @param name What it is called, such as {@code hp} or {@code size.hp}.
     */
    public record Name(String role, @NonNull String name) {
        @Override
        public String toString() {
            return role == null ? name : role + "." + name;
        }
    }

    /**
     * A question about a tag.
     *
     * @param role Whose tag.
     * @param tag The tag.
     */
    public record TagUse(@NonNull String role, @NonNull String tag) {}

    /**
     * A question about a state.
     *
     * @param role Whose state.
     * @param state The state as written, such as {@code fire!burning}.
     */
    public record StateUse(@NonNull String role, @NonNull String state) {}

    /**
     * A question about whether one thing is on another, in it, or held or worn by it, or whether it
     * has it in its hands.
     *
     * @param holder The other.
     * @param role The one.
     */
    public record CarryUse(@NonNull String holder, @NonNull String role) {}

    /** What only some formulas can ask about, mostly those of conversations and quests. */
    public enum Asked {
        /** Whether a quest is in a state. */
        QUEST,
        /** Whether someone remembers something. */
        REMEMBERS,
        /** Whether someone has anything of a kind on them. */
        CARRIES_KIND,
        /** Whether someone has enough money. */
        CAN_PAY,
        /** What someone thinks of someone else. Prices and manners can ask that too. */
        ATTITUDE
    }

    /**
     * A question that only some formulas can ask.
     *
     * @param asked What it asks.
     * @param who Whom it is about, or null for a quest.
     * @param what The ID of the quest, the memory or the kind of thing, or of whom someone thinks.
     * @param state The state the quest has to be in, or null.
     */
    public record Question(@NonNull Asked asked, String who, @NonNull String what, String state) {}

    /** A part of a formula. */
    private interface Part {
        long value(@NonNull Scope scope, @NonNull Dice dice);
    }

    /** What the pack says. */
    private final String text;

    /** What it means. */
    private final Part root;

    /** The names in it. */
    private final List<Name> names;

    /** The tags it asks about. */
    private final List<TagUse> tags;

    /** The states it asks about. */
    private final List<StateUse> states;

    /** What it asks about being on other things. */
    private final List<CarryUse> carries;

    /** What it asks that only conversations and quests can. */
    private final List<Question> questions;

    private Formula(
            String text,
            Part root,
            List<Name> names,
            List<TagUse> tags,
            List<StateUse> states,
            List<CarryUse> carries,
            List<Question> questions) {
        this.text = text;
        this.root = root;
        this.names = List.copyOf(names);
        this.tags = List.copyOf(tags);
        this.states = List.copyOf(states);
        this.carries = List.copyOf(carries);
        this.questions = List.copyOf(questions);
    }

    /**
     * Read a formula.
     *
     * @param text What the pack says.
     * @return The formula.
     * @throws IllegalArgumentException If it isn't one, with a message for the pack's author.
     */
    public static Formula parse(@NonNull String text) {
        return new Parser(text, null, false).parse();
    }

    /**
     * Read a formula about people, which can also ask what they think of each other.
     *
     * @param text What the pack says.
     * @return The formula.
     * @throws IllegalArgumentException If it isn't one, with a message for the pack's author.
     */
    public static Formula parseAboutPeople(@NonNull String text) {
        return new Parser(text, null, true).parse();
    }

    /**
     * Read a formula of a conversation or a quest, which can also ask about quests, what is
     * remembered, and what someone has on them.
     *
     * @param text What the pack says.
     * @param pack The pack, which IDs without one belong to.
     * @return The formula.
     * @throws IllegalArgumentException If it isn't one, with a message for the pack's author.
     */
    public static Formula parse(@NonNull String text, @NonNull String pack) {
        return new Parser(text, pack, true).parse();
    }

    /**
     * The names that stand for numbers.
     *
     * @return The names, in order.
     */
    public List<Name> names() {
        return names;
    }

    /**
     * The tags it asks about.
     *
     * @return The questions, in order.
     */
    public List<TagUse> tags() {
        return tags;
    }

    /**
     * The states it asks about.
     *
     * @return The questions, in order.
     */
    public List<StateUse> states() {
        return states;
    }

    /**
     * What it asks about being on other things.
     *
     * @return The questions, in order.
     */
    public List<CarryUse> carries() {
        return carries;
    }

    /**
     * What it asks that only conversations and quests can.
     *
     * @return The questions, in order.
     */
    public List<Question> questions() {
        return questions;
    }

    /**
     * Work it out.
     *
     * @param scope What its names stand for.
     * @param dice Rolls its dice, from left to right.
     * @return The number, in thousandths.
     */
    public long value(@NonNull Scope scope, @NonNull Dice dice) {
        return root.value(scope, dice);
    }

    /**
     * Whether it is true, with all dice at their highest.
     *
     * @param scope What its names stand for.
     * @return True if it isn't zero.
     */
    public boolean isTrue(@NonNull Scope scope) {
        return value(scope, Dice.MOST) != 0;
    }

    @Override
    public boolean equals(Object other) {
        // The same words can ask about something else in another pack
        return other instanceof Formula formula
                && text.equals(formula.text)
                && questions.equals(formula.questions);
    }

    @Override
    public int hashCode() {
        return text.hashCode();
    }

    @Override
    public String toString() {
        return text;
    }

    /**
     * Keep a number from getting too big.
     *
     * @param value The number.
     * @return It, or the nearest there can be.
     */
    static long clamp(long value) {
        return Math.clamp(value, -FURTHEST, FURTHEST);
    }

    /** Reads one formula. */
    private static final class Parser {

        private final String text;
        private final List<String> tokens = new ArrayList<>();
        private final List<Name> names = new ArrayList<>();
        private final List<TagUse> tags = new ArrayList<>();
        private final List<StateUse> states = new ArrayList<>();
        private final List<CarryUse> carries = new ArrayList<>();
        private final List<Question> questions = new ArrayList<>();

        /** The pack of a conversation or a quest, or null for anything else. */
        private final String pack;

        /** Whether it can ask what people think of each other. */
        private final boolean isAboutPeople;

        private int next;

        private Parser(String text, String pack, boolean isAboutPeople) {
            this.text = text.strip();
            this.pack = pack;
            this.isAboutPeople = isAboutPeople;
        }

        private Formula parse() {
            if (text.isEmpty() || text.length() > LONGEST) {
                throw new IllegalArgumentException(RpgStrings.format("FORMULA_LENGTH", LONGEST));
            }
            final Matcher matcher = TOKEN.matcher(text);
            int at = 0;
            while (at < text.length()) {
                if (!matcher.find(at) || matcher.start() != at) {
                    throw unexpected(text.substring(at).strip());
                }
                tokens.add(matcher.group().strip());
                at = matcher.end();
            }
            final Part root = either();
            if (next < tokens.size()) {
                throw unexpected(tokens.get(next));
            }
            return new Formula(text, root, names, tags, states, carries, questions);
        }

        private static IllegalArgumentException unexpected(String token) {
            return new IllegalArgumentException(RpgStrings.format("FORMULA_UNEXPECTED", token));
        }

        private boolean take(String token) {
            if (next < tokens.size() && tokens.get(next).equals(token)) {
                ++next;
                return true;
            }
            return false;
        }

        private void need(String token) {
            if (!take(token)) {
                throw missing(token);
            }
        }

        private IllegalArgumentException missing(String token) {
            return next < tokens.size()
                    ? unexpected(tokens.get(next))
                    : new IllegalArgumentException(RpgStrings.format("FORMULA_ENDS", token));
        }

        private static long truth(boolean is) {
            return is ? ONE : 0;
        }

        private Part either() {
            Part out = both();
            while (take("or")) {
                final Part left = out;
                final Part right = both();
                out =
                        (scope, dice) ->
                                truth(
                                        left.value(scope, dice) != 0
                                                || right.value(scope, dice) != 0);
            }
            return out;
        }

        private Part both() {
            Part out = not();
            while (take("and")) {
                final Part left = out;
                final Part right = not();
                out =
                        (scope, dice) ->
                                truth(
                                        left.value(scope, dice) != 0
                                                && right.value(scope, dice) != 0);
            }
            return out;
        }

        private Part not() {
            if (take("not")) {
                final Part of = not();
                return (scope, dice) -> truth(of.value(scope, dice) == 0);
            }
            return comparison();
        }

        private Part comparison() {
            final Part left = sum();
            final String sign = next < tokens.size() ? tokens.get(next) : "";
            if (!List.of("<", "<=", ">", ">=", "==", "!=").contains(sign)) {
                return left;
            }
            ++next;
            final Part right = sum();
            return (scope, dice) -> {
                final int order = Long.compare(left.value(scope, dice), right.value(scope, dice));
                return truth(
                        switch (sign) {
                            case "<" -> order < 0;
                            case "<=" -> order <= 0;
                            case ">" -> order > 0;
                            case ">=" -> order >= 0;
                            case "==" -> order == 0;
                            default -> order != 0;
                        });
            };
        }

        private Part sum() {
            Part out = product();
            while (true) {
                final int sign;
                if (take("+")) {
                    sign = 1;
                } else if (take("-")) {
                    sign = -1;
                } else {
                    return out;
                }
                final Part left = out;
                final Part right = product();
                out =
                        (scope, dice) ->
                                clamp(left.value(scope, dice) + sign * right.value(scope, dice));
            }
        }

        private Part product() {
            Part out = single();
            while (true) {
                final Part left = out;
                if (take("*")) {
                    final Part right = single();
                    out =
                            (scope, dice) ->
                                    clamp(
                                            Math.floorDiv(
                                                    left.value(scope, dice)
                                                            * right.value(scope, dice),
                                                    ONE));
                } else if (take("/")) {
                    final Part right = single();
                    out =
                            (scope, dice) -> {
                                final long above = left.value(scope, dice) * ONE;
                                final long below = right.value(scope, dice);
                                return below == 0 ? 0 : clamp(Math.floorDiv(above, below));
                            };
                } else {
                    return out;
                }
            }
        }

        private Part single() {
            if (take("-")) {
                final Part of = single();
                return (scope, dice) -> -of.value(scope, dice);
            }
            if (take("(")) {
                final Part out = either();
                need(")");
                return out;
            }
            if (next >= tokens.size()) {
                throw missing("1");
            }
            final String token = tokens.get(next);
            if (Character.isDigit(token.charAt(0))) {
                ++next;
                return token.indexOf('d') > 0 ? dice(token) : number(token);
            }
            if (!Character.isLetter(token.charAt(0)) || List.of("and", "or").contains(token)) {
                throw unexpected(token);
            }
            ++next;
            if (take("(")) {
                return function(token);
            }
            final int dot = token.indexOf('.');
            final Name name =
                    new Name(dot < 0 ? null : token.substring(0, dot), token.substring(dot + 1));
            names.add(name);
            return (scope, dice) -> clamp(scope.number(name, dice));
        }

        private static Part number(String token) {
            final long value = clamp(Math.round(Double.parseDouble(token) * ONE));
            return (scope, dice) -> value;
        }

        private static Part dice(String token) {
            final int middle = token.indexOf('d');
            final int count = Integer.parseInt(token.substring(0, middle));
            final int sides = Integer.parseInt(token.substring(middle + 1));
            if (count < 1 || count > MOST_DICE || sides < 1 || sides > MOST_SIDES) {
                throw unexpected(token);
            }
            return (scope, dice) -> {
                long total = 0;
                for (int i = 0; i < count; ++i) {
                    total += dice.roll(sides);
                }
                return total * ONE;
            };
        }

        private Part function(String called) {
            if ("has".equals(called)) {
                return tag();
            }
            if ("is".equals(called)) {
                return state();
            }
            if ("carries".equals(called)) {
                return carries(false);
            }
            if ("holds".equals(called)) {
                return carries(true);
            }
            if (pack != null && "quest".equals(called)) {
                return quest();
            }
            if (pack != null && "remembers".equals(called)) {
                return remembers();
            }
            if (pack != null && "can_pay".equals(called)) {
                return canPay();
            }
            if (isAboutPeople && "attitude".equals(called)) {
                return attitude();
            }
            final List<Part> of = new ArrayList<>();
            do {
                of.add(either());
            } while (take(","));
            need(")");
            final Part first = of.getFirst();
            final int count = of.size();
            if ("if".equals(called) && count == 3) {
                return (scope, dice) ->
                        (first.value(scope, dice) != 0 ? of.get(1) : of.get(2)).value(scope, dice);
            }
            if ("floor".equals(called) && count == 1) {
                return (scope, dice) -> Math.floorDiv(first.value(scope, dice), ONE) * ONE;
            }
            if ("ceil".equals(called) && count == 1) {
                return (scope, dice) -> Math.ceilDiv(first.value(scope, dice), ONE) * ONE;
            }
            if ("min".equals(called)) {
                return (scope, dice) ->
                        of.stream().mapToLong(part -> part.value(scope, dice)).min().orElse(0);
            }
            if ("max".equals(called)) {
                return (scope, dice) ->
                        of.stream().mapToLong(part -> part.value(scope, dice)).max().orElse(0);
            }
            throw unexpected(called);
        }

        private Part tag() {
            final String role = word();
            need(",");
            final String tag = word();
            need(")");
            tags.add(new TagUse(role, tag));
            return (scope, dice) -> truth(scope.has(role, tag));
        }

        private Part state() {
            final String role = word();
            need(",");
            if (next >= tokens.size() || tokens.get(next).indexOf('!') < 1) {
                throw missing("fire!burning");
            }
            final String state = tokens.get(next++);
            need(")");
            states.add(new StateUse(role, state));
            return (scope, dice) -> truth(scope.is(role, state));
        }

        private Part carries(boolean isInHand) {
            final String holder = word();
            need(",");
            if (pack != null
                    && !isInHand
                    && next < tokens.size()
                    && PackIds.hasPack(tokens.get(next))
                    && tokens.get(next).indexOf('!') < 0) {
                final String kind = tokens.get(next++);
                need(")");
                questions.add(new Question(Asked.CARRIES_KIND, holder, kind, null));
                return (scope, dice) -> truth(scope.carriesKind(holder, kind));
            }
            final String role = word();
            need(")");
            carries.add(new CarryUse(holder, role));
            return isInHand
                    ? (scope, dice) -> truth(scope.holds(holder, role))
                    : (scope, dice) -> truth(scope.carries(holder, role));
        }

        private Part quest() {
            final String[] asked =
                    next < tokens.size() ? tokens.get(next).split("!", -1) : new String[0];
            if (asked.length != 2) {
                throw missing("lost_ring!accepted");
            }
            ++next;
            need(")");
            final String quest = PackIds.within(pack, asked[0]);
            questions.add(new Question(Asked.QUEST, null, quest, asked[1]));
            return (scope, dice) -> truth(scope.quest(quest, asked[1]));
        }

        private Part remembers() {
            final String who = word();
            need(",");
            final boolean isId =
                    next < tokens.size() && tokens.get(next).matches("[a-z_][a-z0-9_:]*");
            if (!isId) {
                throw missing("ring_matters");
            }
            final String what = PackIds.within(pack, tokens.get(next++));
            need(")");
            questions.add(new Question(Asked.REMEMBERS, who, what, null));
            return (scope, dice) -> truth(scope.remembers(who, what));
        }

        private Part canPay() {
            final String who = word();
            need(",");
            final Part amount = either();
            need(")");
            questions.add(new Question(Asked.CAN_PAY, who, "", null));
            return (scope, dice) -> truth(scope.canPay(who, amount.value(scope, dice)));
        }

        private Part attitude() {
            final String who = word();
            need(",");
            final String whom = word();
            need(")");
            questions.add(new Question(Asked.ATTITUDE, who, whom, null));
            return (scope, dice) -> clamp(scope.attitude(who, whom));
        }

        private String word() {
            if (next >= tokens.size() || !tokens.get(next).matches("[a-z_][a-z0-9_]*")) {
                throw missing("patient");
            }
            return tokens.get(next++);
        }
    }
}
