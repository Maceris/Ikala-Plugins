package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.editor.EffectKind;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.talk.ConsequenceReader;
import com.ikalagaming.util.schema.Nested;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** The effects of conversations, with fields to fill in. */
final class Effects {

    private static final String WHO = "Who";

    /** All of them, in the order to list them. */
    static final List<EffectKind> ALL =
            List.of(
                    one(
                            "Quest goes on",
                            "The quest gets this far, unless it was further already",
                            ConsequenceReader.KEY_SET_QUEST,
                            Things.QUEST_STATES),
                    one(
                            "Remember",
                            "Other conditions can ask for it",
                            ConsequenceReader.KEY_REMEMBER,
                            Things.MEMORIES),
                    one(
                            "Learn a name",
                            "The party knows what somebody is called from then on",
                            ConsequenceReader.KEY_INTRODUCE,
                            Project.OTHERS),
                    new EffectKind(
                            "Think better or worse",
                            "What somebody thinks of the player goes up or down",
                            List.of(part(WHO, Project.OTHERS), typed("By how much", "10")),
                            all ->
                                    entry(
                                            ConsequenceReader.KEY_ATTITUDE,
                                            entry(all.get(0), number(all.get(1)))),
                            given -> {
                                final Map<String, Object> to =
                                        only(given, ConsequenceReader.KEY_ATTITUDE);
                                return to == null ? null : pair(to);
                            }),
                    new EffectKind(
                            "Give new things",
                            "Somebody gets things that weren't there before",
                            List.of(
                                    new EffectKind.Part(WHO, Project.ROLES, Rules.ACTOR),
                                    part("What", Things.ITEMS),
                                    typed("How many", "1")),
                            Effects::writeGift,
                            Effects::readGift),
                    new EffectKind(
                            "Hand something over",
                            "Something that somebody here has goes to somebody else",
                            List.of(
                                    part("What", Things.ITEMS),
                                    new EffectKind.Part(
                                            "To be", Things.WAYS, Relation.CARRIED_BY.getKey()),
                                    part("By", Project.ROLES)),
                            all ->
                                    entry(
                                            ConsequenceReader.KEY_MOVE,
                                            entry(all.get(0), entry(all.get(1), all.get(2)))),
                            given -> {
                                final Map<String, Object> what =
                                        only(given, ConsequenceReader.KEY_MOVE);
                                final List<String> to =
                                        what == null
                                                ? null
                                                : pair(
                                                        Nested.fields(
                                                                what.values().iterator().next()));
                                return to == null
                                        ? null
                                        : List.of(
                                                what.keySet().iterator().next(),
                                                to.get(0),
                                                to.get(1));
                            }),
                    new EffectKind(
                            "Pay",
                            "Money goes from somebody to somebody else",
                            List.of(
                                    part("From", Project.ROLES),
                                    new EffectKind.Part("To", Project.ROLES, Rules.ACTOR),
                                    typed("How much, in the smallest coin", "100")),
                            all -> {
                                final Map<String, Object> pay = new LinkedHashMap<>();
                                pay.put(ConsequenceReader.KEY_FROM, all.get(0));
                                pay.put(ConsequenceReader.KEY_TO, all.get(1));
                                pay.put(ConsequenceReader.KEY_AMOUNT, number(all.get(2)));
                                return entry(ConsequenceReader.KEY_PAY, pay);
                            },
                            given -> payment(given, 3)),
                    new EffectKind(
                            "Get money",
                            "Somebody gets money that wasn't anybody's here",
                            List.of(
                                    new EffectKind.Part("To", Project.ROLES, Rules.ACTOR),
                                    typed("How much, in the smallest coin", "100")),
                            all -> {
                                final Map<String, Object> pay = new LinkedHashMap<>();
                                pay.put(ConsequenceReader.KEY_TO, all.get(0));
                                pay.put(ConsequenceReader.KEY_AMOUNT, number(all.get(1)));
                                return entry(ConsequenceReader.KEY_PAY, pay);
                            },
                            given -> payment(given, 2)),
                    new EffectKind(
                            "Change state",
                            "Somebody is in another state from then on, such as asleep",
                            List.of(part(WHO, Project.ROLES), part("Is", Things.STATES)),
                            all -> {
                                final Map<String, Object> out =
                                        entry(ConsequenceReader.KEY_SET_STATE, all.get(1));
                                if (!Rules.ACTOR.equals(all.getFirst())) {
                                    out.put(ConsequenceReader.KEY_TO, all.getFirst());
                                }
                                return out;
                            },
                            given ->
                                    given.get(ConsequenceReader.KEY_SET_STATE)
                                                    instanceof String state
                                            ? List.of(
                                                    String.valueOf(
                                                            given.getOrDefault(
                                                                    ConsequenceReader.KEY_TO,
                                                                    Rules.ACTOR)),
                                                    state)
                                            : null),
                    one(
                            "Trade",
                            "Opens the trade window, which ends the conversation",
                            ConsequenceReader.KEY_TRADE,
                            Project.OTHERS),
                    new EffectKind(
                            "Fight",
                            "Somebody attacks the player, which ends the conversation",
                            List.of(part(WHO, Project.OTHERS)),
                            all -> entry(ConsequenceReader.KEY_FIGHT, List.of(all.getFirst())),
                            given ->
                                    given.get(ConsequenceReader.KEY_FIGHT) instanceof List<?> all
                                                    && given.size() == 1
                                                    && all.size() == 1
                                            ? List.of(String.valueOf(all.getFirst()))
                                            : null),
                    one(
                            "Run a script",
                            "For everything else",
                            ConsequenceReader.KEY_RUN,
                            Things.SCRIPTS));

    private static EffectKind.Part part(String label, String choices) {
        return new EffectKind.Part(label, choices, "");
    }

    private static EffectKind.Part typed(String label, String usual) {
        return new EffectKind.Part(label, null, usual);
    }

    /** An effect that only names something. */
    private static EffectKind one(String label, String help, String key, String choices) {
        final Function<Map<String, Object>, List<String>> read =
                given ->
                        given.size() == 1 && given.get(key) instanceof String value
                                ? List.of(value)
                                : null;
        return new EffectKind(
                label,
                help,
                List.of(part("What", choices)),
                all -> entry(key, all.getFirst()),
                read);
    }

    /** What is in an effect that says one thing, which has fields of its own. */
    private static Map<String, Object> only(Map<String, Object> given, String key) {
        return given.size() == 1 && given.get(key) instanceof Map<?, ?> in && in.size() == 1
                ? Nested.fields(in)
                : null;
    }

    private static List<String> pair(Map<String, Object> only) {
        return only.size() == 1
                ? List.of(
                        only.keySet().iterator().next(),
                        String.valueOf(only.values().iterator().next()))
                : null;
    }

    private static Map<String, Object> writeGift(List<String> all) {
        final Object what =
                "1".equals(all.get(2)) ? all.get(1) : entry(all.get(1), number(all.get(2)));
        return entry(ConsequenceReader.KEY_GIVE, entry(all.get(0), what));
    }

    private static List<String> readGift(Map<String, Object> given) {
        final Map<String, Object> to = only(given, ConsequenceReader.KEY_GIVE);
        if (to == null) {
            return null;
        }
        final String who = to.keySet().iterator().next();
        if (!(to.get(who) instanceof Map<?, ?>)) {
            return List.of(who, String.valueOf(to.get(who)), "1");
        }
        final List<String> what = pair(Nested.fields(to.get(who)));
        return what == null ? null : List.of(who, what.get(0), what.get(1));
    }

    private static List<String> payment(Map<String, Object> given, int fields) {
        if (given.size() != 1
                || !(given.get(ConsequenceReader.KEY_PAY) instanceof Map<?, ?> pay)
                || pay.size() != fields) {
            return null;
        }
        final String to = String.valueOf(pay.get(ConsequenceReader.KEY_TO));
        final String amount = String.valueOf(pay.get(ConsequenceReader.KEY_AMOUNT));
        return fields == 2
                ? List.of(to, amount)
                : List.of(String.valueOf(pay.get(ConsequenceReader.KEY_FROM)), to, amount);
    }

    private static Map<String, Object> entry(String key, Object value) {
        final Map<String, Object> out = new LinkedHashMap<>();
        out.put(key, value);
        return out;
    }

    /** A number if it is one, and otherwise a formula or a mistake that the files are told of. */
    private static Object number(String text) {
        try {
            return Integer.valueOf(text.strip());
        } catch (NumberFormatException e) {
            return text;
        }
    }

    private Effects() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
