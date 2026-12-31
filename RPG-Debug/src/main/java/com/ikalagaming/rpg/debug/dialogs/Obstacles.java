package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.talk.Consequence;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Finds what is in the way of a reply, the way the server does: everything that surely comes of it
 * has to be possible, up to the next answer or something that nobody can know yet.
 */
final class Obstacles {

    /** The most lines to follow, since some go around in circles. */
    private static final int LONGEST = 50;

    private final PackRehearsal rehearsal;
    private final Situation situation;
    private final DialogRunner<Formula, Consequence> runner;

    /**
     * Get ready to look.
     *
     * @param rehearsal The conversations.
     * @param situation How things are.
     * @param runner Goes through the conversations.
     */
    Obstacles(
            @NonNull PackRehearsal rehearsal,
            @NonNull Situation situation,
            @NonNull DialogRunner<Formula, Consequence> runner) {
        this.rehearsal = rehearsal;
        this.situation = situation;
        this.runner = runner;
    }

    /** What was paid and handed over so far, if all of it happened. */
    private final class Plan {
        private final Map<String, Long> money = new HashMap<>();

        /** Who has or no longer has what, by them and the kind of thing. */
        private final Map<List<String>, Boolean> things = new HashMap<>();

        private Plan copy() {
            final Plan out = new Plan();
            out.money.putAll(money);
            out.things.putAll(things);
            return out;
        }

        private String pay(boolean isActor, String from, String to, int amount) {
            if (from != null) {
                final long left = has(from) - amount;
                if (left < 0) {
                    return isActor ? MessageIds.TRADE_TOO_POOR : MessageIds.TRADE_CANNOT;
                }
                money.put(from, left);
            }
            if (to != null) {
                money.put(to, has(to) + amount);
            }
            return null;
        }

        private long has(String who) {
            return money.getOrDefault(who, (long) situation.money(who).number());
        }

        private boolean has(String who, String kind) {
            final Boolean changed = things.get(List.of(who, kind));
            return changed == null ? situation.thing(who, kind, false).isOn() : changed;
        }

        private String add(String dialog, Consequence effect) {
            final Map<String, String> cast = rehearsal.cast(dialog);
            switch (effect) {
                case Consequence.Pay pay -> {
                    return pay(
                            Rules.ACTOR.equals(pay.from()),
                            pay.from() == null ? null : cast.get(pay.from()),
                            cast.get(pay.to()),
                            amount(situation.scope(cast), pay.amount()));
                }
                case Consequence.Move move -> {
                    for (Consequence.Handover one : move.things()) {
                        final String to = cast.get(one.to());
                        final String from =
                                cast.values().stream()
                                        .filter(who -> !who.equals(to))
                                        .filter(who -> has(who, one.kind()))
                                        .findFirst()
                                        .orElse(null);
                        if (from == null || to == null) {
                            return MessageIds.TRADE_CANNOT;
                        }
                        things.put(List.of(from, one.kind()), false);
                        things.put(List.of(to, one.kind()), true);
                    }
                }
                case Consequence.Give give ->
                        give.gifts().stream()
                                .filter(one -> cast.get(one.to()) != null)
                                .forEach(
                                        one ->
                                                things.put(
                                                        List.of(cast.get(one.to()), one.kind()),
                                                        true));
                default -> {
                    // Always possible
                }
            }
            return null;
        }
    }

    /**
     * An amount of money.
     *
     * @param scope What it depends on.
     * @param amount The formula for it.
     * @return It, in the smallest coin.
     */
    static int amount(@NonNull Scope scope, @NonNull Formula amount) {
        return (int)
                Math.clamp(
                        Math.floorDiv(amount.value(scope, Dice.MOST), (long) Formula.ONE),
                        0L,
                        Integer.MAX_VALUE);
    }

    /**
     * What is in the way of a reply that has all it needs.
     *
     * @param place Where the conversation is.
     * @param reply The reply.
     * @return The ID of the message about it, or null if nothing is.
     */
    String of(
            @NonNull DialogRunner.Place place, @NonNull Dialog.Reply<Formula, Consequence> reply) {
        final Map<String, String> cast = rehearsal.cast(place.dialog());
        final Plan plan = new Plan();
        String out =
                reply.price() == null
                        ? null
                        : plan.pay(
                                true,
                                situation.talker(),
                                rehearsal.partner(place.dialog()),
                                amount(situation.scope(cast), reply.price()));
        for (Consequence effect : reply.effects()) {
            out = out == null ? plan.add(place.dialog(), effect) : out;
        }
        if (out != null) {
            return out;
        }
        final DialogRunner.Stage<Formula> stage = rehearsal.on(place.dialog());
        if (reply.trial() == null) {
            return isUnclear(reply.effects(), reply.next())
                    ? null
                    : ahead(plan, runner.after(place, reply, stage), reply.effects());
        }
        // Everything the dice could lead to has to be possible before they are thrown
        return reply.trial().then().entrySet().stream()
                .filter(way -> !isUnclear(reply.effects(), way.getValue()))
                .map(
                        way ->
                                ahead(
                                        plan.copy(),
                                        runner.after(place, reply.trial(), way.getKey(), stage),
                                        reply.effects()))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    /** Whether what was done before can change where a conversation goes next. */
    private static boolean isUnclear(List<Consequence> before, List<Dialog.Branch<Formula>> ways) {
        return !before.isEmpty()
                && (before.getLast() instanceof Consequence.Run
                        || ways.stream().anyMatch(way -> way.test() != null));
    }

    private String ahead(Plan plan, DialogRunner.Place first, List<Consequence> before) {
        final List<Consequence> all = new ArrayList<>(before);
        DialogRunner.Place place = first;
        for (int left = LONGEST; place != null && left > 0; --left) {
            final Dialog.Line<Formula, Consequence> line = runner.line(place);
            for (Consequence effect : line.effects()) {
                final String reason = plan.add(place.dialog(), effect);
                if (reason != null) {
                    return reason;
                }
                all.add(effect);
            }
            if (!line.replies().isEmpty() || isUnclear(all, line.next())) {
                break;
            }
            place = runner.next(place, rehearsal.on(place.dialog()));
        }
        return null;
    }
}
