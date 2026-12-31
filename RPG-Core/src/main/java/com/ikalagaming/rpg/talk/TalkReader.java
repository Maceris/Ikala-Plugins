package com.ikalagaming.rpg.talk;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogGame;
import com.ikalagaming.dialog.DialogReader;
import com.ikalagaming.dialog.Told;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.content.Definitions;
import com.ikalagaming.rpg.content.PackFiles;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Check;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.RuleReader;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Skills;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * Reads what people talk about, after everything there is and how it works has been read. Whatever
 * is wrong is noted and left out.
 */
@RequiredArgsConstructor
public final class TalkReader {

    /** The folder with conversations. */
    public static final String DIALOGS_FOLDER = "dialogs";

    /** The folder with quests. */
    public static final String QUESTS_FOLDER = "quests";

    /** The file with what can be remembered. */
    public static final String MEMORY_FILE = "memory.yml";

    /** The file with what anyone can be asked about. */
    public static final String TOPICS_FILE = "topics.yml";

    /** The folder with what people say without being spoken to. */
    public static final String BARKS_FOLDER = "barks";

    /** The folder with where people mind the party being. */
    public static final String WATCHES_FOLDER = "watches";

    private static final String KEY_BY = "by";
    private static final String KEY_MAP = "map";
    private static final String KEY_AREA = "area";

    /** The key of the line a watch leads to. */
    public static final String KEY_GO = "go";

    /** The key of whose a quest or memory is. */
    public static final String KEY_OF = "of";

    /** The key of who gives a quest. */
    public static final String KEY_GIVER = "giver";

    private static final String KEY_STEPS = "steps";
    private static final String KEY_INTRODUCES = "introduces";
    private static final String KEY_CAST = "cast";
    private static final String KEY_IF = "if";

    /** What memories and steps can be called. */
    private static final String NAME_FORMAT = "[a-z][a-z0-9_]*";

    private static final Schema QUEST =
            Schema.of(
                    "a quest",
                    Field.choice(KEY_OF, Owner.PARTY.key(), "Whose it is", Owner.keys()),
                    Field.text(KEY_GIVER, null, "Whose wish it is"),
                    Field.textList(KEY_STEPS, null, "How far it can have come"),
                    Field.textList(KEY_INTRODUCES, null, "Whom its texts name"),
                    Field.text(Quest.ACHIEVED, null, "What has to be true for it to be done"),
                    Field.text(Quest.BOTCHED, null, "What makes it impossible"));

    private static final Schema MEMORY =
            Schema.of(
                    "something to remember",
                    Field.choice(KEY_OF, Owner.CHARACTER.key(), "Whose it is", Owner.keys()));

    private static final Schema TOPIC =
            Schema.of(
                    "something to ask about",
                    Field.text(KEY_IF, null, "What has to be true to ask about it"));

    private static final Schema WATCH =
            Schema.of(
                    "something people mind",
                    Field.text(KEY_BY, null, "Who minds").asRequired(),
                    Field.text(KEY_MAP, null, "The map it is about").asRequired(),
                    Field.text(KEY_AREA, null, "Where nobody should be").asRequired(),
                    Field.text(KEY_IF, null, "What has to be true for them to mind"),
                    Field.text(KEY_GO, null, "The line they say").asRequired());

    private static final Schema DIALOG = DialogReader.schema(ConsequenceReader.SCHEMA);

    /** The packs. */
    private final PackSet packs;

    /** What there is. */
    private final Definitions definitions;

    /** What read the definitions. */
    @Getter(AccessLevel.PACKAGE)
    private final DefinitionReader reader;

    /** What read the rules. */
    @Getter(AccessLevel.PACKAGE)
    private final RuleReader rules;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** The scripts, where one that is no good is null. */
    @Getter(AccessLevel.PACKAGE)
    private final SortedMap<String, Script> scripts = new TreeMap<>();

    /** The files of conversations. */
    private final Map<String, PackFile> files = new HashMap<>();

    /** Whose each thing is that can be remembered. */
    private final SortedMap<String, Owner> memories = new TreeMap<>();

    /** The files of quests, even bad ones. */
    private final SortedMap<String, PackFile> questFiles = new TreeMap<>();

    /** The quests without their conditions. */
    private final SortedMap<String, Quest> quests = new TreeMap<>();

    /** What each quest's file says. */
    private final Map<String, Schema.Values> givenQuests = new HashMap<>();

    /**
     * Read all of it.
     *
     * @return What is good.
     */
    public Talks read() {
        scripts.putAll(ScriptReader.read(packs, problems));
        packs.files(MEMORY_FILE).forEach(this::readMemories);
        questFiles.putAll(PackFiles.list(packs, QUESTS_FOLDER, problems));
        questFiles.forEach(this::readQuest);
        // They can ask about each other, so all have to be known first
        quests.replaceAll((id, quest) -> withConditions(quest, givenQuests.get(id)));
        final SequencedMap<String, Topic> topics = new LinkedHashMap<>();
        packs.files(TOPICS_FILE).forEach(file -> readTopics(file, topics));
        final SortedMap<String, Bark> barks = new TreeMap<>();
        final BarkReader barkReader = new BarkReader(this, problems);
        PackFiles.list(packs, BARKS_FOLDER, problems)
                .forEach((id, file) -> barkReader.read(id, file, barks));
        files.putAll(PackFiles.list(packs, DIALOGS_FOLDER, problems));
        final Map<String, Dialog<Formula, Consequence>> own = new TreeMap<>();
        final Told told = told(files, problems);
        files.forEach(
                (id, file) ->
                        PackYaml.read(file, DIALOG, problems)
                                .filter(values -> values.errors().isEmpty())
                                .ifPresent(
                                        values -> {
                                            final Dialog<Formula, Consequence> dialog =
                                                    new DialogReader<>(
                                                                    id,
                                                                    new Game(file),
                                                                    name ->
                                                                            PackIds.within(
                                                                                    file.pack(),
                                                                                    name),
                                                                    told)
                                                            .read(fields(values.given()));
                                            own.put(id, dialog);
                                            checkCast(file, dialog);
                                        }));
        for (Dialog<Formula, Consequence> dialog : own.values()) {
            if (dialog.parent() != null && files.containsKey(dialog.parent())) {
                reader.getReferences()
                        .check(
                                files.get(dialog.id()),
                                "parent",
                                dialog.parent(),
                                files.keySet(),
                                DIALOGS_FOLDER);
            }
        }
        final boolean isWhole = own.size() == files.size();
        // With one missing, others would seem to lead nowhere
        final SortedMap<String, Watch> watches = new TreeMap<>();
        PackFiles.list(packs, WATCHES_FOLDER, problems)
                .forEach((id, file) -> readWatches(id, file, watches));
        final Talks out =
                new Talks(
                        isWhole ? DialogReader.join(own, told) : new TreeMap<>(),
                        files,
                        quests,
                        memories,
                        scripts,
                        topics,
                        barks,
                        watches);
        if (isWhole) {
            watches.values().forEach(watch -> checkLine(watch, out));
        }
        return out;
    }

    private void readWatches(
            @NonNull String id, @NonNull PackFile file, @NonNull Map<String, Watch> out) {
        PackYaml.read(file, problems)
                .orElse(Map.of())
                .forEach(
                        (name, given) -> {
                            if (!name.matches(NAME_FORMAT)) {
                                problems.add(file, name, ProblemKind.TALK_NAME, name);
                                return;
                            }
                            final Schema.Values values =
                                    PackYaml.values(
                                            file, name + ".", fields(given), WATCH, problems);
                            if (values.errors().isEmpty()) {
                                final Watch watch = watch(id + "/" + name, file, name, values);
                                if (watch != null) {
                                    out.put(watch.id(), watch);
                                }
                            }
                        });
    }

    private Watch watch(
            @NonNull String id,
            @NonNull PackFile file,
            @NonNull String name,
            @NonNull Schema.Values values) {
        final String by = PackIds.within(file.pack(), values.text(KEY_BY));
        final String map = PackIds.within(file.pack(), values.text(KEY_MAP));
        final String area = values.text(KEY_AREA);
        final Map<String, GameMap> maps = rules.maps();
        final Formula test =
                condition(
                        file,
                        name + "." + KEY_IF,
                        values.text(KEY_IF),
                        Set.of(Rules.ACTOR, Topic.OTHER));
        if (!isSomeone(file, name + "." + KEY_BY, by)
                || !reader.getReferences()
                        .check(file, name + "." + KEY_MAP, map, maps.keySet(), "maps")) {
            return null;
        }
        final Set<String> areas = maps.get(map).areas().keySet();
        if (!areas.contains(area)) {
            problems.add(
                    file,
                    name + "." + KEY_AREA,
                    ProblemKind.AREA_UNKNOWN,
                    area,
                    References.suggestion(area, areas));
            return null;
        }
        return new Watch(id, file, by, map, area, test, values.text(KEY_GO));
    }

    /** Check that whoever minds something has a line about it. */
    private void checkLine(@NonNull Watch watch, @NonNull Talks talks) {
        final Dialog<Formula, Consequence> dialog = talks.of(watch.by(), definitions);
        final Set<String> lines = dialog == null ? Set.of() : dialog.lines().keySet();
        if (!lines.contains(watch.go())) {
            problems.add(
                    watch.file(),
                    watch.id().substring(watch.id().lastIndexOf('/') + 1) + "." + KEY_GO,
                    ProblemKind.WATCH_LINE,
                    watch.by(),
                    watch.go(),
                    References.suggestion(watch.go(), lines));
        }
    }

    /**
     * Notes what is wrong with conversations as problems of their files.
     *
     * @param files The file of each conversation.
     * @param problems Told about them.
     * @return What to tell.
     */
    public static Told told(@NonNull Map<String, PackFile> files, @NonNull Problems problems) {
        return (dialog, field, isError, message) ->
                problems.add(
                        files.get(dialog),
                        field,
                        isError ? ProblemKind.DIALOG_BAD : ProblemKind.DIALOG_ODD,
                        message);
    }

    private void readTopics(@NonNull PackFile file, @NonNull Map<String, Topic> out) {
        PackYaml.read(file, problems)
                .orElse(Map.of())
                .forEach(
                        (name, given) -> {
                            if (!name.matches(NAME_FORMAT)) {
                                problems.add(file, name, ProblemKind.TALK_NAME, name);
                                return;
                            }
                            final Schema.Values values =
                                    PackYaml.values(
                                            file, name + ".", fields(given), TOPIC, problems);
                            if (values.errors().isEmpty()) {
                                final String id = PackIds.within(file.pack(), name);
                                final String field = name + "." + KEY_IF;
                                out.put(
                                        id,
                                        new Topic(
                                                id,
                                                file,
                                                condition(
                                                        file,
                                                        field,
                                                        values.text(KEY_IF),
                                                        Set.of(Rules.ACTOR, Topic.OTHER))));
                            }
                        });
    }

    private void readMemories(@NonNull PackFile file) {
        PackYaml.read(file, problems)
                .orElse(Map.of())
                .forEach(
                        (name, given) -> {
                            if (!name.matches(NAME_FORMAT)) {
                                problems.add(file, name, ProblemKind.TALK_NAME, name);
                                return;
                            }
                            if (!(given instanceof Map<?, ?>)) {
                                problems.add(file, name, ProblemKind.MEMORY_NOT_FIELDS);
                                return;
                            }
                            final Schema.Values values =
                                    PackYaml.values(
                                            file, name + ".", fields(given), MEMORY, problems);
                            if (values.errors().isEmpty()) {
                                memories.put(
                                        PackIds.within(file.pack(), name),
                                        Owner.of(values.text(KEY_OF)));
                            }
                        });
    }

    private void readQuest(@NonNull String id, @NonNull PackFile file) {
        final Schema.Values values = PackYaml.read(file, QUEST, problems).orElse(null);
        if (values == null || !values.errors().isEmpty()) {
            return;
        }
        final List<String> steps = new ArrayList<>();
        for (String step : values.texts(KEY_STEPS)) {
            if (!step.matches(NAME_FORMAT) || Quest.TAKEN.contains(step) || steps.contains(step)) {
                problems.add(file, KEY_STEPS, ProblemKind.QUEST_STEP, step);
            } else {
                steps.add(step);
            }
        }
        String giver = values.text(KEY_GIVER);
        if (giver != null) {
            giver = PackIds.within(file.pack(), giver);
            if (!isSomeone(file, KEY_GIVER, giver)) {
                giver = null;
            }
        }
        final List<String> introduces = new ArrayList<>();
        for (String who : values.texts(KEY_INTRODUCES)) {
            final String kind = PackIds.within(file.pack(), who);
            if (isSomeone(file, KEY_INTRODUCES, kind)) {
                introduces.add(kind);
            }
        }
        givenQuests.put(id, values);
        quests.put(
                id,
                new Quest(
                        id,
                        file,
                        Owner.of(values.text(KEY_OF)),
                        giver,
                        steps,
                        introduces,
                        null,
                        null));
    }

    private Quest withConditions(@NonNull Quest quest, @NonNull Schema.Values given) {
        // Even about one who is no good, which has been noted
        final Set<String> roles = given.text(KEY_GIVER) == null ? Set.of() : Set.of(Quest.GIVER);
        return new Quest(
                quest.id(),
                quest.file(),
                quest.of(),
                quest.giver(),
                quest.steps(),
                quest.introduces(),
                condition(quest.file(), Quest.ACHIEVED, given.text(Quest.ACHIEVED), roles),
                condition(quest.file(), Quest.BOTCHED, given.text(Quest.BOTCHED), roles));
    }

    /**
     * Whether something is somebody who can talk.
     *
     * @param file The file that names them.
     * @param field The field that does.
     * @param who The ID of their blueprint.
     * @return True if so. Otherwise, that is noted.
     */
    boolean isSomeone(@NonNull PackFile file, @NonNull String field, @NonNull String who) {
        if (!reader.getReferences()
                .check(file, field, who, reader.blueprintIds(), DefinitionReader.PEOPLE_FOLDER)) {
            return false;
        }
        final Blueprint kind = definitions.blueprints().get(who);
        final String creature = Relation.HELD_BY.getHolderTag();
        if (kind != null && !kind.has(creature)) {
            problems.add(file, field, ProblemKind.TALK_NOBODY, who, creature);
            return false;
        }
        return true;
    }

    private void checkCast(@NonNull PackFile file, @NonNull Dialog<Formula, Consequence> dialog) {
        dialog.cast()
                .forEach((role, member) -> isSomeone(file, KEY_CAST + "." + role, member.who()));
    }

    /**
     * Read a condition.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param text What it says, or null.
     * @param roles Whom it can be about.
     * @return The condition, or null if there is none or it is no good, which is noted.
     */
    Formula condition(
            @NonNull PackFile file,
            @NonNull String field,
            String text,
            @NonNull Set<String> roles) {
        if (text == null) {
            return null;
        }
        final Formula out = rules.talkFormula(file, field, text, roles);
        if (out == null) {
            return null;
        }
        boolean good = true;
        for (Formula.Question question : out.questions()) {
            good &=
                    switch (question.asked()) {
                        case QUEST -> isState(file, field, question.what(), question.state(), true);
                        case REMEMBERS -> remembers(file, field, question);
                        case CAN_PAY ->
                                hasMoney(file, field)
                                        && !isEveryone(file, field, question, Owner.PARTY)
                                        && !isEveryone(file, field, question, Owner.WORLD);
                        case ATTITUDE -> true;
                        case CARRIES_KIND -> {
                            if (isEveryone(file, field, question, Owner.WORLD)) {
                                yield false;
                            }
                            yield reader.getReferences()
                                    .check(
                                            file,
                                            field,
                                            question.what(),
                                            reader.blueprintIds(),
                                            DefinitionReader.BLUEPRINTS_FOLDER);
                        }
                    };
        }
        return good ? out : null;
    }

    /** Whether a question is about everyone of some kind, which is noted. */
    private boolean isEveryone(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull Formula.Question question,
            @NonNull Owner owner) {
        if (!owner.key().equals(question.who())) {
            return false;
        }
        problems.add(file, field, ProblemKind.FORMULA_NAME, question.who(), "");
        return true;
    }

    /**
     * Whether the rules have any money.
     *
     * @param file The file that needs it.
     * @param field The field that does.
     * @return True if so. Otherwise, that is noted.
     */
    boolean hasMoney(@NonNull PackFile file, @NonNull String field) {
        if (rules.rules().info().money() == null) {
            problems.add(file, field, ProblemKind.MONEY_NONE, RuleReader.INFO_FILE);
            return false;
        }
        return true;
    }

    private boolean remembers(
            @NonNull PackFile file, @NonNull String field, @NonNull Formula.Question question) {
        if (!isMemory(file, field, question.what())) {
            return false;
        }
        final Owner owner = memories.get(question.what());
        final boolean isShared =
                Owner.PARTY.key().equals(question.who())
                        || Owner.WORLD.key().equals(question.who());
        if (owner == Owner.CHARACTER ? isShared : !owner.key().equals(question.who())) {
            problems.add(file, field, ProblemKind.MEMORY_WHOSE, question.what(), owner.key());
            return false;
        }
        return true;
    }

    boolean isMemory(@NonNull PackFile file, @NonNull String field, @NonNull String id) {
        return reader.getReferences().check(file, field, id, memories.keySet(), MEMORY_FILE);
    }

    boolean isState(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull String quest,
            @NonNull String state,
            boolean isAsked) {
        if (!reader.getReferences().check(file, field, quest, questFiles.keySet(), QUESTS_FOLDER)
                || !quests.containsKey(quest)) {
            return false;
        }
        final List<String> states = new ArrayList<>(quests.get(quest).states());
        if (isAsked) {
            states.add(Quest.ACTIVE);
        }
        if (!states.contains(state)) {
            problems.add(
                    file, field, ProblemKind.QUEST_STATE, quest, state, String.join(", ", states));
            return false;
        }
        return true;
    }

    /** What the conversations in one file can ask and do. */
    @RequiredArgsConstructor
    private final class Game implements DialogGame<Formula, Consequence> {
        private final PackFile file;

        @Override
        public Formula test(
                @NonNull String field, @NonNull String text, @NonNull Set<String> roles) {
            return condition(file, field, text, roles);
        }

        @Override
        public List<String> check(@NonNull String field, @NonNull String name) {
            final Skills skills = rules.skills();
            final Set<String> there = skills == null ? Set.of() : skills.uses().keySet();
            if (there.contains(name)) {
                return skills.check().degrees().stream().map(Check.Degree::name).toList();
            }
            problems.add(
                    file,
                    field,
                    ProblemKind.SKILL_UNKNOWN,
                    name,
                    References.suggestion(name, there));
            return List.of();
        }

        @Override
        public boolean canFind(@NonNull String field, @NonNull String name) {
            if (Topic.TOPICS.equals(name)) {
                return true;
            }
            problems.add(file, field, ProblemKind.USE_UNKNOWN, name, Topic.TOPICS);
            return false;
        }

        @Override
        public Consequence effect(
                @NonNull String field,
                @NonNull Map<String, Object> given,
                @NonNull Set<String> roles) {
            return new ConsequenceReader(TalkReader.this, file, problems).read(field, given, roles);
        }

        @Override
        public After after(@NonNull Consequence effect) {
            return TalkReader.after(effect);
        }
    }

    /**
     * What can come after an effect.
     *
     * @param effect The effect.
     * @return What. A fight and the trade window end a conversation, and scripts take time.
     */
    public static DialogGame.After after(@NonNull Consequence effect) {
        return switch (effect) {
            case Consequence.Fight fight -> DialogGame.After.NOTHING;
            case Consequence.Trade trade -> DialogGame.After.NOTHING;
            case Consequence.Run run -> DialogGame.After.CONVERSATION;
            default -> DialogGame.After.ANYTHING;
        };
    }
}
