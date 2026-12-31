package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogGame;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.play.Rehearsal;
import com.ikalagaming.dialog.editor.play.Setting;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.language.Known;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Manners;
import com.ikalagaming.rpg.rules.Odds;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.rules.Skills;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.TalkFacts;
import com.ikalagaming.rpg.talk.TalkReader;
import com.ikalagaming.rpg.talk.Topic;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.SequencedMap;
import java.util.Set;

/**
 * Plays conversations without a world. Everything they ask about is in the {@link Situation}, and
 * the words go through what the game says them with.
 */
final class PackRehearsal implements Rehearsal<Formula, Consequence> {

    /** Where everybody is as far as names care. */
    private static final String NOWHERE = "editor:nowhere";

    private final PackProject project;
    private final LoadedPacks packs;
    private final String language;
    private final Wordings wordings;
    private final Narration narration;
    private final Situation situation;
    private final Obstacles obstacles;

    /** What was said, by whom, in which conversation. */
    private final Set<String> heard = new HashSet<>();

    /** What was tried and won't be again. */
    private final Set<String> settled = new HashSet<>();

    /** The settings each conversation asks about, by who talks and which conversation it is. */
    private final Map<String, Set<String>> looked = new HashMap<>();

    /** Decides between ways to say something. */
    private final Random random = new Random();

    /**
     * Begin with nothing said yet.
     *
     * @param project The conversations.
     * @param language The language to play them in.
     */
    PackRehearsal(@NonNull PackProject project, @NonNull String language) {
        this.project = project;
        this.language = language;
        packs = project.getPacks();
        wordings = project.wordings();
        narration = project.narration(language);
        situation = new Situation(packs, wordings);
        obstacles = new Obstacles(this, situation, new DialogRunner<>(packs.talks().dialogs()));
    }

    @Override
    public List<Setting> settings() {
        // Someone else may talk now, whom other settings are about
        for (String one : List.copyOf(looked.keySet())) {
            final String dialog = one.substring(one.indexOf(' ') + 1);
            if (packs.talks().dialogs().containsKey(dialog)) {
                look(dialog);
            }
        }
        situation.look();
        return situation.settings();
    }

    @Override
    public List<Setting> settings(@NonNull String dialog) {
        look(dialog);
        final Set<String> asked = looked.get(situation.talker() + " " + dialog);
        return settings().stream().filter(one -> asked.contains(one.getId())).toList();
    }

    private Dialog<Formula, Consequence> dialog(String id) {
        return packs.talks().dialogs().get(id);
    }

    /** The blueprints of those in a conversation, by role. */
    Map<String, String> cast(@NonNull String dialog) {
        final Map<String, String> out = new LinkedHashMap<>();
        dialog(dialog).cast().forEach((role, member) -> out.put(role, member.who()));
        if (situation.talker() != null) {
            out.put(Rules.ACTOR, situation.talker());
        }
        return out;
    }

    private Scope scope(String dialog) {
        return situation.scope(cast(dialog));
    }

    /** Someone's blueprint, or null if nobody has that role. */
    private String who(String dialog, String role) {
        return cast(dialog).get(role);
    }

    /** The blueprint of whoever a conversation is with. */
    String partner(@NonNull String dialog) {
        return who(dialog, dialog(dialog).partner());
    }

    /** Have everything a conversation asks about be a setting. */
    private void look(String id) {
        final Set<String> asked = new HashSet<>();
        if (looked.putIfAbsent(situation.talker() + " " + id, asked) != null) {
            return;
        }
        situation.setAsked(asked);
        try {
            touch(id);
        } finally {
            situation.setAsked(null);
        }
    }

    private void touch(String id) {
        situation.talker();
        final Dialog<Formula, Consequence> dialog = dialog(id);
        final Map<String, String> cast = cast(id);
        final Scope scope = situation.scope(cast);
        final String partner = partner(id);
        situation.with(partner);
        situation.met(partner);
        dialog.cast()
                .forEach(
                        (role, member) -> {
                            if (member.isOptional()) {
                                situation.there(member.who());
                            }
                            if (narration.hasProperName(member.who())) {
                                situation.introduced(member.who());
                            }
                        });
        if (situation.talker() != null && !packs.rules().manners().attitudes().isEmpty()) {
            situation.attitude(partner, situation.talker());
        }
        touchWays(dialog.start(), scope);
        dialog.lines()
                .forEach(
                        (name, line) -> {
                            touchWays(line.next(), scope);
                            line.effects().forEach(one -> touch(one, id, scope));
                            facts(id, name, false, false);
                        });
        dialog.replies()
                .forEach(
                        (name, reply) -> {
                            touch(reply, scope);
                            reply.effects().forEach(one -> touch(one, id, scope));
                            facts(id, name, false, false);
                        });
        if (dialog.replies().values().stream().anyMatch(reply -> reply.use() != null)) {
            packs.talks()
                    .topics()
                    .values()
                    .forEach(topic -> situation.touch(topic.test(), asked(id)));
        }
    }

    private void touchWays(List<Dialog.Branch<Formula>> ways, Scope scope) {
        ways.forEach(way -> situation.touch(way.test(), scope));
    }

    private void touchNeeds(List<Dialog.Need<Formula>> needs, Scope scope) {
        needs.forEach(need -> situation.touch(need.test(), scope));
    }

    private void touch(Dialog.Reply<Formula, Consequence> reply, Scope scope) {
        situation.touch(reply.test(), scope);
        touchNeeds(reply.needs(), scope);
        touchWays(reply.ways(), scope);
        if (reply.price() != null) {
            situation.touch(reply.price(), scope);
            scope.canPay(Rules.ACTOR, 0);
        }
        final Dialog.Trial<Formula> trial = reply.trial();
        if (trial != null) {
            situation.touch(trial.difficulty(), scope);
            touchNeeds(trial.helps(), scope);
            touchNeeds(trial.hurts(), scope);
            scope.number(new Formula.Name(Rules.ACTOR, trial.check()), Dice.MOST);
        }
    }

    /** Have what an effect changes be a setting, so that there is something to see. */
    private void touch(Consequence effect, String dialog, Scope scope) {
        switch (effect) {
            case Consequence.SetQuest quest -> scope.quest(quest.quest(), quest.state());
            case Consequence.Remember memory -> scope.remembers(Rules.ACTOR, memory.memory());
            case Consequence.Pay pay -> {
                situation.touch(pay.amount(), scope);
                scope.canPay(pay.to(), 0);
                if (pay.from() != null) {
                    scope.canPay(pay.from(), 0);
                }
            }
            case Consequence.Move move ->
                    move.things()
                            .forEach(
                                    one -> {
                                        // Whoever is to hand it over has it, or there is
                                        // nothing to try
                                        if (Rules.ACTOR.equals(one.to())) {
                                            situation.thing(partner(dialog), one.kind(), true);
                                        } else {
                                            scope.carriesKind(Rules.ACTOR, one.kind());
                                        }
                                    });
            case Consequence.Give give ->
                    give.gifts().forEach(one -> scope.carriesKind(one.to(), one.kind()));
            case Consequence.SetState state -> scope.is(state.who(), state.state().toString());
            default -> {
                // Nothing that can be seen before it happens
            }
        }
    }

    /** What topics ask about. */
    private Scope asked(String dialog) {
        final Map<String, String> cast = new HashMap<>(Map.of(Topic.OTHER, partner(dialog)));
        if (situation.talker() != null) {
            cast.put(Rules.ACTOR, situation.talker());
        }
        return situation.scope(cast);
    }

    private static String key(String dialog, String name) {
        return dialog + Dialog.INTO + name;
    }

    @Override
    public DialogRunner.Stage<Formula> on(@NonNull String dialog) {
        look(dialog);
        return new DialogRunner.Stage<>() {
            @Override
            public boolean isTrue(@NonNull Formula test) {
                return test.isTrue(scope(dialog));
            }

            @Override
            public boolean isThere(@NonNull String role) {
                final Dialog.Member member = dialog(dialog).cast().get(role);
                return member == null
                        ? Rules.ACTOR.equals(role)
                        : !member.isOptional() || situation.there(member.who()).isOn();
            }

            @Override
            public boolean wasPicked(@NonNull String reply) {
                return heard.contains(situation.talker() + " " + key(dialog, reply));
            }

            @Override
            public boolean isSettled(@NonNull String reply) {
                return settled.contains(key(dialog, reply));
            }

            @Override
            public String obstacle(@NonNull DialogRunner.Place place, @NonNull String reply) {
                return obstacles.of(
                        place, dialog(place.dialog()).replies().get(DialogRunner.named(reply)));
            }

            @Override
            public List<String> found(@NonNull String use) {
                final Scope asked = asked(dialog);
                return packs.talks().topics().values().stream()
                        .filter(topic -> topic.test() == null || topic.test().isTrue(asked))
                        .map(Topic::id)
                        .toList();
            }
        };
    }

    /** Who has what is to be handed over, or null if nobody else does. */
    private String holder(String dialog, Consequence.Handover one) {
        final String to = who(dialog, one.to());
        return cast(dialog).values().stream()
                .filter(who -> !who.equals(to))
                .filter(who -> situation.thing(who, one.kind(), false).isOn())
                .findFirst()
                .orElse(null);
    }

    // Saying things

    private static ThingId thing(String who) {
        return new ThingId(NOWHERE, who);
    }

    /** What players would know about those in a conversation. */
    private Known known(String dialog) {
        final List<ThingView> views = new ArrayList<>();
        final List<ThingId> names = new ArrayList<>();
        for (String who : new HashSet<>(cast(dialog).values())) {
            views.add(
                    new ThingView(
                            thing(who),
                            who,
                            new Position(NOWHERE, Point.ZERO, 0, 0),
                            null,
                            null,
                            List.of(),
                            ThingView.IN_SIGHT,
                            false));
            if (narration.hasProperName(who) && situation.introduced(who).isOn()) {
                names.add(thing(who));
            }
        }
        final String talker = situation.talker();
        return Known.of(views, talker == null ? List.of() : List.of(thing(talker)))
                .introducedTo(names);
    }

    /**
     * What is true for the words of a line or a reply. Of what depends on people, that is only what
     * the words ask for.
     */
    private List<String> facts(String id, String name, boolean isFirst, boolean isAgain) {
        final Dialog<Formula, Consequence> dialog = dialog(id);
        final Dialog.Line<Formula, Consequence> line = dialog.lines().get(name);
        final boolean isTopic = DialogRunner.found(name) != null;
        final List<String> out = new ArrayList<>();
        if (isAgain) {
            out.add(TalkFacts.AGAIN);
        }
        if (line != null) {
            out.add(isFirst ? TalkFacts.FIRST : TalkFacts.LATER);
            out.addAll(line.facts());
        }
        final String partner = partner(id);
        final String talker = situation.talker();
        final String speaker =
                line != null ? who(id, dialog.speaker(line)) : isTopic ? partner : talker;
        final String by = speaker == null ? partner : speaker;
        final String to = by.equals(talker) ? partner : talker;
        final List<Words.Way> ways = project.said(id, name, language);
        // What the player thinks of others is up to them, unless some words ask
        final boolean isAsked =
                !by.equals(talker)
                        || ways.stream()
                                .flatMap(way -> way.when().stream())
                                .anyMatch(
                                        fact ->
                                                fact.startsWith(TalkFacts.ATTITUDE)
                                                        || fact.startsWith(TalkFacts.MANNER));
        if (isAsked && to != null && !packs.rules().manners().attitudes().isEmpty()) {
            out.add(
                    TalkFacts.ATTITUDE
                            + packs.rules()
                                    .manners()
                                    .attitude(situation.attitude(by, to).number()));
            final String manner =
                    packs.rules()
                            .manners()
                            .manner(
                                    situation.scope(
                                            Map.of(Manners.SPEAKER, by, Manners.LISTENER, to)));
            if (manner != null) {
                out.add(TalkFacts.MANNER + manner);
            }
        }
        for (Words.Way way : ways) {
            for (String fact : way.when()) {
                if (isTrue(fact, by, to)) {
                    out.add(fact);
                }
            }
        }
        return out;
    }

    /** Whether a fact is true that depends on someone, and that words ask for. */
    private boolean isTrue(String fact, String by, String to) {
        if (fact.startsWith(TalkFacts.BY)) {
            return situation.tag(by, fact.substring(TalkFacts.BY.length())).isOn();
        }
        if (fact.startsWith(TalkFacts.TO)) {
            return to != null && situation.tag(to, fact.substring(TalkFacts.TO.length())).isOn();
        }
        for (String how : List.of(TalkFacts.HOLDS, TalkFacts.WEARS)) {
            if (fact.startsWith(how)) {
                final String verb = how.substring(0, how.length() - 1);
                return situation
                        .seen(by, fact, verb + " \"" + fact.substring(how.length()) + "\"")
                        .isOn();
            }
        }
        final State state = State.parse(fact).filter(packs.definitions()::has).orElse(null);
        return state != null && situation.state(by, state.group()).getValue().equals(state.value());
    }

    @Override
    public List<Spoken> say(@NonNull String dialog, @NonNull String name, int number) {
        look(dialog);
        final Setting met = situation.met(partner(dialog));
        final boolean isFirst = number == 0;
        final boolean isNew = heard.add(situation.talker() + " " + key(dialog, name));
        final List<String> facts = facts(dialog, name, isFirst, !isNew || isFirst && met.isOn());
        if (dialog(dialog).lines().containsKey(name)) {
            met.set(true);
        }
        final List<ToClient.Said.Part> cast = new ArrayList<>();
        cast(dialog).forEach((role, who) -> cast.add(new ToClient.Said.Part(role, thing(who))));
        final String talker = situation.talker();
        final ThingId with = thing(partner(dialog));
        return narration
                .speak(
                        new ToClient.Said(
                                talker == null ? with : thing(talker),
                                with,
                                dialog,
                                name,
                                number,
                                cast,
                                facts,
                                random.nextInt(Integer.MAX_VALUE)),
                        known(dialog))
                .stream()
                .map(
                        one ->
                                new Spoken(
                                        Situation.name(one.who() == null ? null : one.who().id()),
                                        one.text()))
                .toList();
    }

    @Override
    public String pick(@NonNull String dialog, @NonNull String reply) {
        return narration.pick(dialog, reply);
    }

    @Override
    public String message(@NonNull String message) {
        final String talker = situation.talker();
        final String who = talker == null ? null : talker;
        if (who == null) {
            return message;
        }
        final ThingView view =
                new ThingView(
                        thing(who),
                        who,
                        new Position(NOWHERE, Point.ZERO, 0, 0),
                        null,
                        null,
                        List.of(),
                        ThingView.IN_SIGHT,
                        false);
        return narration.say(
                message,
                Known.of(List.of(view), List.of(thing(who))),
                Map.of(MessageIds.WHO, thing(who), MessageIds.THING, thing(who)));
    }

    // What comes of it

    @Override
    public String price(@NonNull String dialog, @NonNull Formula price) {
        return wordings.money(String.valueOf(Obstacles.amount(scope(dialog), price)));
    }

    @Override
    public void pay(@NonNull String dialog, @NonNull Formula price) {
        pay(situation.talker(), partner(dialog), Obstacles.amount(scope(dialog), price));
    }

    private void pay(String from, String to, int amount) {
        if (from != null) {
            final Setting purse = situation.money(from);
            purse.set(purse.number() - amount);
        }
        if (to != null) {
            final Setting purse = situation.money(to);
            purse.set(purse.number() + amount);
        }
    }

    @Override
    public String carryOut(@NonNull String dialog, @NonNull Consequence effect) {
        final String talker = situation.talker();
        switch (effect) {
            case Consequence.SetQuest(String quest, String state) ->
                    situation.advance(quest, state);
            case Consequence.Remember(String memory) -> situation.memory(talker, memory).set(true);
            case Consequence.Introduce(String who) ->
                    situation.introduced(who(dialog, who)).set(true);
            case Consequence.Attitude attitude -> {
                if (talker != null) {
                    attitude.changes()
                            .forEach(
                                    (who, by) -> {
                                        final Setting now =
                                                situation.attitude(who(dialog, who), talker);
                                        now.set(now.number() + by);
                                    });
                }
            }
            case Consequence.SetState(String who, State state) -> {
                if (who(dialog, who) != null) {
                    situation.state(who(dialog, who), state.group()).set(state.value());
                }
            }
            case Consequence.Give give ->
                    give.gifts()
                            .forEach(
                                    one -> {
                                        if (who(dialog, one.to()) != null) {
                                            situation.hand(who(dialog, one.to()), one.kind(), true);
                                        }
                                    });
            case Consequence.Move move ->
                    move.things()
                            .forEach(
                                    one -> {
                                        final String from = holder(dialog, one);
                                        if (from != null) {
                                            situation.hand(from, one.kind(), false);
                                        }
                                        if (who(dialog, one.to()) != null) {
                                            situation.hand(who(dialog, one.to()), one.kind(), true);
                                        }
                                    });
            case Consequence.Pay pay ->
                    pay(
                            pay.from() == null ? null : who(dialog, pay.from()),
                            who(dialog, pay.to()),
                            Obstacles.amount(scope(dialog), pay.amount()));
            case Consequence.Fight fight -> {
                // There is no world to do it in
            }
            case Consequence.Trade trade -> {
                // As above
            }
            case Consequence.Run run -> {
                // As above
            }
        }
        return wordings.describe(effect);
    }

    @Override
    public DialogGame.After after(@NonNull Consequence effect) {
        return TalkReader.after(effect);
    }

    // Trying things

    @Override
    public Attempt attempt(@NonNull String dialog, @NonNull Dialog.Trial<Formula> trial) {
        final Scope scope = scope(dialog);
        final Skills.Try attempt =
                new Skills.Try(
                        whole(
                                scope.number(
                                        new Formula.Name(Rules.ACTOR, trial.check()), Dice.MOST)),
                        whole(trial.difficulty().value(scope, Dice.MOST)),
                        trial.helps().stream().anyMatch(one -> one.test().isTrue(scope)),
                        trial.hurts().stream().anyMatch(one -> one.test().isTrue(scope)));
        final StringBuilder text =
                new StringBuilder(
                        "%s %+d against %d"
                                .formatted(
                                        wordings.skill(trial.check()),
                                        attempt.bonus(),
                                        attempt.difficulty()));
        reasons(text, "Easier", trial.helps(), scope);
        reasons(text, "Harder", trial.hurts(), scope);
        final SequencedMap<String, Double> chances = new LinkedHashMap<>();
        final Map<String, Double> all = Odds.of(packs.rules().skills().check(), attempt);
        trial.then().keySet().forEach(way -> chances.put(way, all.getOrDefault(way, 0.0)));
        return new Attempt(text.toString(), chances);
    }

    private static int whole(long thousandths) {
        return (int) Math.floorDiv(thousandths, (long) Formula.ONE);
    }

    private void reasons(
            StringBuilder out, String how, List<Dialog.Need<Formula>> reasons, Scope scope) {
        reasons.stream()
                .filter(one -> one.test().isTrue(scope))
                .forEach(
                        one ->
                                out.append('\n')
                                        .append(how)
                                        .append(": ")
                                        .append(message(one.say())));
    }

    @Override
    public void settle(@NonNull String dialog, @NonNull String reply) {
        settled.add(key(dialog, reply));
    }

    @Override
    public void resume(@NonNull Rehearsal<Formula, Consequence> before) {
        final PackRehearsal other = (PackRehearsal) before;
        heard.addAll(other.heard);
        settled.addAll(other.settled);
    }
}
