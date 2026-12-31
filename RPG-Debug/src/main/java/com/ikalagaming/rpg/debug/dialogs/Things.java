package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.editor.Choice;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.dialog.editor.Question;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.language.Sayings;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.Owner;
import com.ikalagaming.rpg.talk.Quest;
import com.ikalagaming.rpg.talk.TalkFacts;
import com.ikalagaming.rpg.talk.TalkWords;
import com.ikalagaming.util.schema.Nested;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Lists what conversations can name. */
final class Things {

    /** What to pick from: quests, each with the states it can be put into. */
    static final String QUEST_STATES = "quest states";

    /** What to pick from: what can be remembered. */
    static final String MEMORIES = "memories";

    /** What to pick from: whose something remembered is. */
    static final String OWNERS = "owners";

    /** What to pick from: kinds of things people can have. */
    static final String ITEMS = "items";

    /** What to pick from: states people can be in. */
    static final String STATES = "states";

    /** What to pick from: how people can have things. */
    static final String WAYS = "ways to have";

    /** What to pick from: scripts, each with where it can start. */
    static final String SCRIPTS = "scripts";

    private final LoadedPacks packs;
    private final Wordings wordings;

    /** The words in the language that has all of them. */
    private final TalkWords words;

    /**
     * Get ready to list things.
     *
     * @param packs The packs.
     * @param wordings Says things.
     * @param words The words in the language that has all of them.
     */
    Things(@NonNull LoadedPacks packs, @NonNull Wordings wordings, @NonNull TalkWords words) {
        this.packs = packs;
        this.wordings = wordings;
        this.words = words;
    }

    /**
     * How the files of a pack write an ID.
     *
     * @param dialog A conversation of that pack.
     * @param id The ID.
     * @return It, without the pack if that is the same.
     */
    static String within(@NonNull String dialog, @NonNull String id) {
        return PackIds.hasPack(id) && PackIds.packOf(id).equals(PackIds.packOf(dialog))
                ? PackIds.nameOf(id)
                : id;
    }

    /**
     * What there is to pick from.
     *
     * @param what What for.
     * @param dialog The conversation it is for, which there may not be yet.
     * @return The choices.
     */
    List<Choice> choices(@NonNull String what, @NonNull String dialog) {
        final List<Choice> out = new ArrayList<>();
        switch (what) {
            case Project.ROLES -> {
                roles(dialog).forEach(role -> out.add(new Choice(role, Wordings.who(role))));
                out.add(new Choice(Rules.ACTOR, Wordings.PLAYER));
            }
            case Project.OTHERS ->
                    roles(dialog).forEach(role -> out.add(new Choice(role, Wordings.who(role))));
            case Project.PEOPLE ->
                    people().forEach(id -> out.add(named(within(dialog, id), Wordings.plain(id))));
            case Project.CHECKS -> {
                if (packs.rules().skills() != null) {
                    packs.rules()
                            .skills()
                            .uses()
                            .keySet()
                            .forEach(skill -> out.add(new Choice(skill, wordings.skill(skill))));
                }
            }
            case Project.POOLS ->
                    new TreeSet<>(words.pools().names())
                            .forEach(id -> out.add(Choice.of(within(dialog, id))));
            case Project.FACTS -> facts(dialog, out);
            case Project.MESSAGES -> messages(dialog, out);
            case QUEST_STATES ->
                    packs.talks()
                            .quests()
                            .values()
                            .forEach(
                                    quest ->
                                            quest.states().stream()
                                                    .filter(one -> !Quest.UNKNOWN.equals(one))
                                                    .forEach(
                                                            state ->
                                                                    out.add(
                                                                            state(
                                                                                    dialog, quest,
                                                                                    state))));
            case MEMORIES ->
                    packs.talks()
                            .memories()
                            .keySet()
                            .forEach(id -> out.add(named(within(dialog, id), Wordings.plain(id))));
            case OWNERS -> {
                for (Owner owner : Owner.values()) {
                    out.add(Choice.of(owner.key()));
                }
            }
            case ITEMS ->
                    items().forEach(id -> out.add(named(within(dialog, id), Wordings.plain(id))));
            case STATES -> states().forEach(state -> out.add(Choice.of(state.toString())));
            case WAYS -> {
                for (Relation relation : Relation.values()) {
                    if (Relation.HELD_BY.getHolderTag().equals(relation.getHolderTag())) {
                        out.add(new Choice(relation.getKey(), relation.getKey().replace('_', ' ')));
                    }
                }
            }
            case SCRIPTS ->
                    packs.talks()
                            .scripts()
                            .forEach(
                                    (id, script) ->
                                            new TreeSet<>(
                                                            script.program()
                                                                    .getEntryPoints()
                                                                    .keySet())
                                                    .forEach(
                                                            label ->
                                                                    out.add(
                                                                            Choice.of(
                                                                                    Consequence.Run
                                                                                            .written(
                                                                                                    within(
                                                                                                            dialog,
                                                                                                            id),
                                                                                                    label)))));
            default -> {
                // Nothing that this game knows
            }
        }
        return out;
    }

    private static Choice state(String dialog, Quest quest, String state) {
        return named(
                within(dialog, quest.id()) + State.SEPARATOR + state,
                Wordings.plain(quest.id()) + ": " + Wordings.plain(state));
    }

    private static Choice named(String value, String label) {
        return value.equals(label.replace(' ', '_')) ? Choice.of(value) : new Choice(value, label);
    }

    /** Those in a conversation. A parent can call the one it is with something else, too. */
    private List<String> roles(String dialog) {
        final Dialog<Formula, Consequence> now = packs.talks().dialogs().get(dialog);
        return now == null
                ? List.of()
                : now.cast().entrySet().stream()
                        .filter(
                                one ->
                                        !one.getValue().isPartner()
                                                || one.getKey().equals(now.partner()))
                        .map(Map.Entry::getKey)
                        .toList();
    }

    /** Whom conversations can be with. Those of a setting go before the kinds rules have. */
    private List<String> people() {
        final List<String> out = new ArrayList<>();
        final Collection<Blueprint> all = packs.definitions().blueprints().values();
        for (Blueprint one : all) {
            if (one.has(Relation.HELD_BY.getHolderTag())) {
                out.add(one.id());
            }
        }
        final String campaign = campaign();
        out.sort((one, other) -> Boolean.compare(isOf(campaign, other), isOf(campaign, one)));
        return out;
    }

    /** What people can have and conversations can hand over. */
    private List<String> items() {
        final List<String> out = new ArrayList<>();
        for (Blueprint one : packs.definitions().blueprints().values()) {
            if (one.canBeMade() && packs.rules().isItem(one)) {
                out.add(one.id());
            }
        }
        final String campaign = campaign();
        out.sort((one, other) -> Boolean.compare(isOf(campaign, other), isOf(campaign, one)));
        return out;
    }

    private String campaign() {
        return packs.packs().campaign().map(one -> one.id()).orElse("");
    }

    private static boolean isOf(String pack, String id) {
        return PackIds.packOf(id).equals(pack);
    }

    /** The states people can be in. */
    private List<State> states() {
        final Set<State> out = new LinkedHashSet<>();
        for (Blueprint one : packs.definitions().blueprints().values()) {
            if (one.has(Relation.HELD_BY.getHolderTag())) {
                packs.definitions()
                        .statesOf(one)
                        .forEach(
                                group ->
                                        group.states()
                                                .forEach(
                                                        value ->
                                                                out.add(
                                                                        new State(
                                                                                group.name(),
                                                                                value))));
            }
        }
        return List.copyOf(out);
    }

    private void facts(String dialog, List<Choice> out) {
        out.add(new Choice(TalkFacts.AGAIN, "they said this before, or met before"));
        out.add(new Choice(TalkFacts.FIRST, "the first thing that is said"));
        out.add(new Choice(TalkFacts.LATER, "anything after that"));
        packs.rules()
                .manners()
                .attitudes()
                .keySet()
                .forEach(
                        name ->
                                out.add(
                                        new Choice(
                                                TalkFacts.ATTITUDE + name,
                                                "whoever speaks is " + name)));
        packs.rules()
                .manners()
                .manners()
                .forEach(
                        one ->
                                out.add(
                                        new Choice(
                                                TalkFacts.MANNER + one.name(),
                                                "whoever speaks is " + one.name())));
        final Dialog<Formula, Consequence> now = packs.talks().dialogs().get(dialog);
        if (now != null) {
            final Set<String> own = new LinkedHashSet<>();
            now.lines().values().forEach(line -> own.addAll(line.facts()));
            own.forEach(fact -> out.add(new Choice(fact, "a line has this fact")));
        }
        states().forEach(
                        state ->
                                out.add(
                                        new Choice(
                                                state.toString(),
                                                "whoever speaks is "
                                                        + Wordings.plain(state.value()))));
        for (String tag : packs.definitions().tags().getNames()) {
            final String name = "\"" + tag + "\"";
            out.add(new Choice(TalkFacts.BY + tag, "whoever speaks is " + name));
            out.add(new Choice(TalkFacts.TO + tag, "whoever listens is " + name));
            out.add(new Choice(TalkFacts.HOLDS + tag, "whoever speaks holds something " + name));
            out.add(new Choice(TalkFacts.WEARS + tag, "whoever speaks wears something " + name));
        }
    }

    /** What conversations say already, and what else the pack has to say. */
    private void messages(String dialog, List<Choice> out) {
        final Set<String> wanted = new TreeSet<>(packs.talks().messages());
        final Map<String, String> texts = new TreeMap<>();
        final String own = PackIds.hasPack(dialog) ? PackIds.packOf(dialog) : "";
        packs.packs()
                .files(PackLanguage.path(PackLanguage.SOURCE, Sayings.MESSAGES_FILE))
                .forEach(
                        file ->
                                PackYaml.read(file, new Problems())
                                        .orElse(Map.of())
                                        .forEach(
                                                (id, said) -> {
                                                    final String whole =
                                                            PackIds.within(file.pack(), id);
                                                    texts.put(whole, first(said));
                                                    if (file.pack().equals(own)) {
                                                        wanted.add(whole);
                                                    }
                                                }));
        wanted.forEach(
                id -> {
                    final String written = within(dialog, id);
                    out.add(new Choice(written, Wordings.filled(written, texts.get(id))));
                });
    }

    /** The first text of a message. */
    private static String first(Object said) {
        final Object lines = said instanceof Map<?, ?> map ? map.get(Makers.LINES) : said;
        final List<?> all = Nested.oneOrMore(lines);
        return all.isEmpty() || !(all.getFirst() instanceof String text) ? null : text;
    }

    /**
     * What conditions can ask.
     *
     * @param dialog The conversation they are for.
     * @return The questions, those about what people did first.
     */
    List<Question> questions(@NonNull String dialog) {
        final List<String> out = new ArrayList<>();
        packs.talks()
                .quests()
                .values()
                .forEach(
                        quest -> {
                            final List<String> all = new ArrayList<>(quest.states());
                            all.add(1, Quest.ACTIVE);
                            all.forEach(
                                    state ->
                                            out.add(
                                                    "quest("
                                                            + within(dialog, quest.id())
                                                            + State.SEPARATOR
                                                            + state
                                                            + ")"));
                        });
        packs.talks()
                .memories()
                .forEach(
                        (id, owner) -> {
                            final String who = owner == Owner.CHARACTER ? Rules.ACTOR : owner.key();
                            final String asked =
                                    "remembers(" + who + ", " + within(dialog, id) + ")";
                            out.add(asked);
                            out.add("not " + asked);
                        });
        final List<String> roles = roles(dialog);
        for (String role : roles) {
            packs.rules()
                    .manners()
                    .attitudes()
                    .forEach(
                            (name, from) ->
                                    out.add(
                                            "attitude("
                                                    + role
                                                    + ", "
                                                    + Rules.ACTOR
                                                    + ") >= "
                                                    + from));
        }
        if (packs.rules().info().money() != null) {
            out.add("can_pay(" + Rules.ACTOR + ", 100)");
        }
        items().forEach(
                        id ->
                                out.add(
                                        "carries("
                                                + Rules.ACTOR
                                                + ", "
                                                + (PackIds.hasPack(id) ? id : "")
                                                + ")"));
        final List<String> all = new ArrayList<>(roles);
        all.add(Rules.ACTOR);
        for (String role : all) {
            states().forEach(state -> out.add("is(" + role + ", " + state + ")"));
        }
        return out.stream()
                .map(
                        text ->
                                new Question(
                                        text,
                                        wordings.describe(
                                                Formula.parse(text, PackIds.packOf(dialog)))))
                .toList();
    }
}
