package com.ikalagaming.rpg.check;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Effect;
import com.ikalagaming.rpg.rules.Outcome;
import com.ikalagaming.rpg.rules.Rule;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Trigger;

import lombok.NonNull;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Looks for rules that load, but can't do what whoever wrote them meant. */
final class RuleChecker {

    /** The rules. */
    private final Rules rules;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** Everything that can set off a rule. */
    private final Set<Trigger> happening = new HashSet<>();

    RuleChecker(@NonNull LoadedPacks packs, @NonNull Problems problems) {
        rules = packs.rules();
        this.problems = problems;
    }

    /** Check every rule. */
    void check() {
        for (ActionKind action : rules.actions().values()) {
            action.outcomes().values().forEach(outcome -> gather(action.file(), "", outcome));
            if (action.aim() != null && action.aim().place() != null) {
                gather(action.file(), "aim", action.aim().place());
            }
        }
        for (Rule rule : rules.rules()) {
            gather(rule.file(), name(rule), rule.outcome());
        }
        final List<Rule> all = rules.rules();
        for (int i = 0; i < all.size(); ++i) {
            final Rule rule = all.get(i);
            if (!isByItself(rule.trigger()) && !happening.contains(rule.trigger())) {
                problems.add(
                        rule.file(), name(rule), ProblemKind.RULE_NEVER, rule.trigger().what());
            }
            for (Rule other : all.subList(0, i)) {
                if (rules.isUnclear(rule, other)) {
                    problems.add(rule.file(), name(rule), ProblemKind.RULES_CLASH, other.id());
                }
            }
        }
    }

    /**
     * Whether something happens without a rule or an action doing it.
     *
     * @param trigger What happens.
     * @return True if it can.
     */
    private static boolean isByItself(@NonNull Trigger trigger) {
        return trigger.kind() == Trigger.Kind.EACH_ROUND || trigger.kind() == Trigger.Kind.ENTERED;
    }

    /**
     * What a rule is called in its file.
     *
     * @param rule The rule.
     * @return Its name.
     */
    private static String name(@NonNull Rule rule) {
        return rule.id().substring(rule.id().lastIndexOf('/') + 1);
    }

    /**
     * Note what an outcome can set off.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param outcome The outcome.
     */
    private void gather(@NonNull PackFile file, @NonNull String field, @NonNull Outcome outcome) {
        outcome.effects().forEach(effect -> gather(file, field, effect));
    }

    private void gather(@NonNull PackFile file, @NonNull String field, @NonNull Effect effect) {
        switch (effect) {
            case Effect.SetState(var state) ->
                    happening.add(new Trigger(Trigger.Kind.BECOMES, state.toString()));
            case Effect.Lower(var stat, var by) ->
                    happening.add(new Trigger(Trigger.Kind.LOWERED, stat));
            case Effect.Apply(var what, var amount) -> {
                final Trigger trigger = new Trigger(Trigger.Kind.APPLIED, what);
                happening.add(trigger);
                if (rules.rules().stream().noneMatch(rule -> rule.trigger().equals(trigger))) {
                    problems.add(file, field, ProblemKind.APPLY_UNANSWERED, what);
                }
            }
            case Effect.To(var targets, var what) -> gather(file, field, what);
            default -> {
                // Sets nothing off
            }
        }
    }
}
