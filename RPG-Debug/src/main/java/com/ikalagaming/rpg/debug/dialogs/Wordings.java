package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.Owner;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.ScriptReader;

import lombok.NonNull;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Says conditions and effects in words, for those who write conversations. */
final class Wordings {

    /** What the one who talks is called. */
    static final String PLAYER = "the player";

    /** A question in a formula, such as {@code is(trader, mood!angry)}. */
    private static final Pattern ASKED =
            Pattern.compile("(not\\s+)?(\\w+)\\(\\s*([^(),]*?)\\s*(?:,\\s*([^(),]*?)\\s*)?\\)");

    private final LoadedPacks packs;
    private final Narration narration;

    /**
     * Get ready to say things.
     *
     * @param packs The packs.
     * @param narration Knows names.
     */
    Wordings(@NonNull LoadedPacks packs, @NonNull Narration narration) {
        this.packs = packs;
        this.narration = narration;
    }

    /**
     * What something is called for short.
     *
     * @param id Its ID.
     * @return The end of it, as words.
     */
    static String plain(@NonNull String id) {
        final String name = PackIds.nameOf(id);
        return name.substring(name.lastIndexOf('/') + 1).replace('_', ' ');
    }

    /**
     * What someone who takes part is called.
     *
     * @param role Their role.
     * @return It.
     */
    static String who(@NonNull String role) {
        if (Dialog.ACTOR.equals(role)) {
            return PLAYER;
        }
        return Owner.PARTY.key().equals(role)
                        || Owner.WORLD.key().equals(role)
                        || Quest.GIVER.equals(role)
                ? "the " + role
                : plain(role);
    }

    /**
     * Say a condition.
     *
     * @param test The condition.
     * @return It in words, with what has no words as it is.
     */
    String describe(@NonNull Formula test) {
        final Matcher found = ASKED.matcher(test.toString());
        return found.replaceAll(
                one ->
                        Matcher.quoteReplacement(
                                asked(
                                        one.group(1) == null,
                                        one.group(2),
                                        one.group(3),
                                        one.group(4),
                                        one.group())));
    }

    private String asked(boolean is, String what, String first, String second, String all) {
        final String be = is ? " is " : " isn't ";
        return switch (what) {
            case "quest" -> {
                final int split = first.indexOf(State.SEPARATOR);
                yield split < 0
                        ? all
                        : "quest \""
                                + plain(first.substring(0, split))
                                + "\""
                                + be
                                + plain(first.substring(split + 1));
            }
            case "is" -> second == null ? all : who(first) + be + state(second);
            case "has" -> second == null ? all : who(first) + be + "\"" + plain(second) + "\"";
            case "remembers" ->
                    second == null
                            ? all
                            : who(first)
                                    + (is ? " remembers \"" : " doesn't remember \"")
                                    + plain(second)
                                    + "\"";
            case "carries" ->
                    second == null
                            ? all
                            : who(first) + (is ? " has " : " doesn't have ") + thing(second);
            case "can_pay" ->
                    second == null
                            ? all
                            : who(first) + (is ? " can pay " : " can't pay ") + money(second);
            case "attitude" ->
                    second == null
                            ? all
                            : (is ? "" : "not ")
                                    + "what "
                                    + who(first)
                                    + " thinks of "
                                    + who(second);
            default -> all;
        };
    }

    private static String state(String state) {
        return plain(state.substring(state.indexOf(State.SEPARATOR) + 1));
    }

    private static String thing(String kind) {
        return "\"" + plain(kind) + "\"";
    }

    /**
     * Say an amount of money.
     *
     * @param amount The amount in the smallest coin, or a formula for it.
     * @return It in the coins of the rules.
     */
    String money(@NonNull String amount) {
        final Info.Number money = packs.rules().info().money();
        if (money == null || !amount.matches("\\d{1,9}")) {
            return amount;
        }
        return packs.rules().info().coins(Integer.parseInt(amount)).stream()
                .map(coin -> coin.count() + " " + coin.unit())
                .collect(Collectors.joining(" "));
    }

    /**
     * Say what comes of something.
     *
     * @param effect The effect.
     * @return It in words.
     */
    String describe(@NonNull Consequence effect) {
        return switch (effect) {
            case Consequence.SetQuest(String quest, String state) ->
                    "quest \"" + plain(quest) + "\": " + plain(state);
            case Consequence.Remember(String memory) ->
                    who(Rules.ACTOR) + " remembers \"" + plain(memory) + "\"";
            case Consequence.Introduce(String who) -> "learns the name of " + who(who);
            case Consequence.Attitude attitude ->
                    attitude.changes().entrySet().stream()
                            .map(
                                    one ->
                                            who(one.getKey())
                                                    + " thinks "
                                                    + Math.abs(one.getValue())
                                                    + (one.getValue() < 0
                                                            ? " worse of "
                                                            : " better of ")
                                                    + PLAYER)
                            .collect(Collectors.joining(", "));
            case Consequence.SetState(String who, State state) ->
                    who(who) + " becomes " + plain(state.value());
            case Consequence.Give give ->
                    give.gifts().stream()
                            .map(
                                    one ->
                                            who(one.to())
                                                    + " gets a new "
                                                    + thing(one.kind())
                                                    + (one.count() == 1 ? "" : " x " + one.count()))
                            .collect(Collectors.joining(", "));
            case Consequence.Move move ->
                    move.things().stream()
                            .map(
                                    one ->
                                            "hands "
                                                    + thing(one.kind())
                                                    + " to "
                                                    + who(one.to())
                                                    + switch (one.relation()) {
                                                        case HELD_BY -> ", who holds it";
                                                        case WORN_BY -> ", who wears it";
                                                        default -> "";
                                                    })
                            .collect(Collectors.joining(", "));
            case Consequence.Pay(String from, String to, Formula amount) ->
                    (from == null ? "" : who(from) + " pays, and ")
                            + who(to)
                            + " gets "
                            + money(amount.toString());
            case Consequence.Fight fight ->
                    "starts a fight with "
                            + fight.who().stream()
                                    .map(Wordings::who)
                                    .collect(Collectors.joining(", "));
            case Consequence.Trade(String who) -> "opens the trade window with " + who(who);
            case Consequence.Run(String script, String label) ->
                    "runs the script "
                            + PackIds.nameOf(script)
                            + ScriptReader.EXTENSION
                            + " from "
                            + label;
        };
    }

    /**
     * What a skill is called.
     *
     * @param skill Its ID.
     * @return The name.
     */
    String skill(@NonNull String skill) {
        return narration.skill(skill);
    }

    /**
     * Say what helps or harms, or is in the way.
     *
     * @param message The ID of the message.
     * @param text What the language says, with holes for names.
     * @return The text without holes.
     */
    static String filled(@NonNull String message, String text) {
        if (text == null) {
            return message;
        }
        String out = text;
        for (Map.Entry<String, String> hole :
                Map.of("{Who}", "The player", "{who}", PLAYER).entrySet()) {
            out = out.replace(hole.getKey(), hole.getValue());
        }
        return out.replaceAll("[{}]", "");
    }
}
