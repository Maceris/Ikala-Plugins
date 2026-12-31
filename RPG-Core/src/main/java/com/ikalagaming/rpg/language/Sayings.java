package com.ikalagaming.rpg.language;

import static com.ikalagaming.util.schema.Nested.fields;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.TalkWords;
import com.ikalagaming.textcommand.LanguageReader;
import com.ikalagaming.textcommand.Line;
import com.ikalagaming.textcommand.Value;
import com.ikalagaming.textcommand.Wording;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the packs say in one language: what things are called, messages, texts about things and
 * remarks. It never changes. The pack check finds what is wrong with the files, so whatever isn't
 * good is just left out here.
 */
public final class Sayings {

    /** The file with what rules and actions say. */
    public static final String MESSAGES_FILE = "messages.yml";

    /** The file with what the game itself says. */
    public static final String GAME_FILE = "game.yml";

    /** The file with texts about things and maps. */
    public static final String DESCRIPTIONS_FILE = "descriptions.yml";

    /** The file with what to say about a fact no text told. */
    public static final String REMARKS_FILE = "remarks.yml";

    /** The file with how to say what the rules know about things. */
    public static final String INFO_FILE = "info.yml";

    /** The file with what actions, commands and the ways checks can go are called. */
    public static final String ACTIONS_FILE = "actions.yml";

    /** In {@link #ACTIONS_FILE}, the actions. */
    public static final String KEY_ACTIONS = "actions";

    /** In {@link #ACTIONS_FILE}, the commands. */
    public static final String KEY_COMMANDS = "commands";

    /** In {@link #ACTIONS_FILE}, words for the ways checks can go. */
    public static final String KEY_DEGREES = "degrees";

    /** What is added to checks. */
    public static final String KEY_ADDS = "adds";

    /** What skills are called. */
    public static final String KEY_SKILLS = "skills";

    /** What it is called that people think of each other. */
    public static final String KEY_ATTITUDES = "attitudes";

    /** In the info, how to say each fact. */
    public static final String KEY_FACTS = "facts";

    /** In the info, what tags are called there. */
    public static final String KEY_TAGS = "tags";

    /** In the info, what units are called. */
    public static final String KEY_UNITS = "units";

    /** In the info, how dice are written. */
    private static final String KEY_DICE = "dice";

    /** In the info, how a number is written that is between two others. */
    private static final String KEY_RANGE = "range";

    private static final String KEY_NAME = "name";
    private static final String KEY_TEXT = "text";
    private static final String KEY_RANK = "rank";

    private static final Field LABELS =
            Field.object(
                    "label",
                    Schema.of(
                            "what something to do is called",
                            Field.text(KEY_NAME, null, "Its name").asRequired(),
                            Field.text(KEY_TEXT, null, "What it does").asRequired()),
                    "What it is called");

    /** What an {@link #ACTIONS_FILE} can hold. */
    public static final Schema ACTIONS =
            Schema.of(
                    "what can be done",
                    Field.map(KEY_ACTIONS, LABELS, "The actions"),
                    Field.map(KEY_COMMANDS, LABELS, "The commands"),
                    Field.map(
                            KEY_DEGREES,
                            Field.text("word", null, "The word"),
                            "Words for the ways checks can go"),
                    Field.map(
                            KEY_ADDS,
                            Field.text("bonus", null, "Its name"),
                            "What is added to checks"),
                    Field.map(KEY_SKILLS, Field.text("skill", null, "Its name"), "The skills"),
                    Field.map(
                            KEY_ATTITUDES,
                            Field.text("attitude", null, "Its name"),
                            "What people think of each other"));

    /** What to say about a fact. */
    public static final Schema REMARK =
            Schema.of(
                    "a remark",
                    Field.integer(KEY_RANK, 0, 0, 1000, "How striking it is. Higher goes first"),
                    Field.textList(Lines.KEY_LINES, null, "Ways to say it").asRequired());

    /** The values that texts about things can use. */
    public static final Set<String> TEXT_VALUES =
            Set.of(MessageIds.THING, Narration.WORN, Narration.HELD);

    /** What goes before the ID of a map. */
    static final String MAP = PackLanguage.MAP;

    /**
     * Something to say about a fact that no text told.
     *
     * @param rank How striking it is.
     * @param lines Ways to say it.
     */
    record Remark(int rank, @NonNull List<Line> lines) {}

    /**
     * How to say a fact.
     *
     * @param name What it is called, or null.
     * @param text What it says.
     */
    record Info(String name, @NonNull String text) {}

    /**
     * What something to do is called.
     *
     * @param name Its name on what it is offered for.
     * @param text What it does.
     */
    record Label(@NonNull String name, @NonNull String text) {}

    /** How things are put together. */
    final Wording wording;

    /** Messages by ID, those of the game without a pack. */
    final Map<String, List<Line>> messages = new HashMap<>();

    /** Remarks by fact. */
    final Map<String, Remark> remarks = new HashMap<>();

    /** How to say facts about things, by the fact or the fact, a dot and a tag. */
    final Map<String, Info> info = new HashMap<>();

    /** What actions and commands are called, by their IDs. */
    final Map<String, Label> labels = new HashMap<>();

    /** Words for the ways checks can go. */
    final Map<String, String> degrees = new HashMap<>();

    /** What is added to checks. */
    final Map<String, String> adds = new HashMap<>();

    /** What skills are called. */
    final Map<String, String> skills = new HashMap<>();

    /** What it is called that people think of each other. */
    final Map<String, String> attitudes = new HashMap<>();

    /** What tags are called there. */
    final Map<String, Map<String, Object>> tags = new HashMap<>();

    /** What units are called. */
    final Map<String, Map<String, Object>> units = new HashMap<>();

    /** Texts, by what they are about and then by their kind. */
    private final Map<String, Map<String, List<Line>>> texts = new HashMap<>();

    /** Names, by what has them. */
    private final Map<String, Map<String, Object>> names;

    /** How dice are written. */
    private String dice = "{count}d{sides}";

    /** How a number is written that is between two others. */
    private String range = "{least}-{most}";

    /** What people say in conversations. */
    final TalkWords talk;

    /** What there is to read about quests, by their IDs and then their states. */
    final Map<String, Map<String, String>> quests;

    /** The packs. */
    private final LoadedPacks packs;

    /**
     * What an info file can hold.
     *
     * @param nameFields What the language's names say about themselves.
     * @return The schema.
     */
    public static Schema infoSchema(@NonNull List<Field> nameFields) {
        final Field name =
                Field.object(KEY_NAME, LanguageReader.nameSchema(nameFields), "What it is called");
        return Schema.of(
                "how facts are said",
                Field.text(KEY_DICE, null, "How dice are written"),
                Field.text(KEY_RANGE, null, "How a number between two others is written"),
                Field.map(
                        KEY_FACTS,
                        Field.union(
                                "fact",
                                "How it is said",
                                Field.text(KEY_TEXT, null, "What is said"),
                                Field.object(
                                        "named",
                                        Schema.of(
                                                "a fact with a name",
                                                Field.text(KEY_NAME, null, "Its name").asRequired(),
                                                Field.text(KEY_TEXT, null, "What is said")
                                                        .asRequired()),
                                        "With a name before it")),
                        "How each fact is said"),
                Field.map(KEY_TAGS, name, "What tags are called"),
                Field.map(KEY_UNITS, name, "What units are called"));
    }

    /**
     * Read everything the packs say.
     *
     * @param packs The packs.
     * @param code The language.
     * @param nameFields What its names say about themselves.
     * @param names What things are called: what each name says about itself, by what has it.
     * @param wording How it puts things together.
     */
    Sayings(
            @NonNull LoadedPacks packs,
            @NonNull String code,
            @NonNull List<Field> nameFields,
            @NonNull Map<String, Map<String, Object>> names,
            @NonNull Wording wording) {
        this.packs = packs;
        this.names = names;
        this.wording = wording;
        talk = TalkWords.read(packs, code, new Problems());
        quests = TalkWords.quests(packs.packs(), code, new Problems());
        final Schema infoSchema = infoSchema(nameFields);
        for (PackManifest pack : packs.packs().packs()) {
            pack.find(PackLanguage.path(code, GAME_FILE)).ifPresent(this::readGame);
            pack.find(PackLanguage.path(code, MESSAGES_FILE)).ifPresent(this::readMessages);
            pack.find(PackLanguage.path(code, DESCRIPTIONS_FILE)).ifPresent(this::readTexts);
            pack.find(PackLanguage.path(code, REMARKS_FILE)).ifPresent(this::readRemarks);
            pack.find(PackLanguage.path(code, INFO_FILE))
                    .ifPresent(file -> readInfo(file, infoSchema));
            pack.find(PackLanguage.path(code, ACTIONS_FILE)).ifPresent(this::readActions);
        }
    }

    private static Map<String, Object> raw(@NonNull PackFile file) {
        return PackYaml.read(file, new Problems()).orElse(Map.of());
    }

    private static List<Line> lines(@NonNull PackFile file, @NonNull String pool, Object raw) {
        return Lines.read(file, pool, raw, false, new Problems()).stream()
                .map(Lines.Found::line)
                .toList();
    }

    private void readGame(@NonNull PackFile file) {
        raw(file).forEach((id, raw) -> messages.put(id, lines(file, id, raw)));
    }

    private void readMessages(@NonNull PackFile file) {
        final Set<String> there = packs.messages();
        raw(file)
                .forEach(
                        (id, raw) -> {
                            final List<Line> lines = lines(file, id, raw);
                            meant(packs, file.pack(), id, there)
                                    .forEach(message -> messages.put(message, lines));
                        });
    }

    /**
     * What an ID in a pack's words is about. That is the pack's own, or else whatever is called
     * that in the packs it needs, which it says in its own way.
     *
     * @param packs The packs.
     * @param pack The pack.
     * @param id The ID without a pack.
     * @param there The IDs there are, each with its pack.
     * @return Those it means.
     */
    public static List<String> meant(
            @NonNull LoadedPacks packs,
            @NonNull String pack,
            @NonNull String id,
            @NonNull Collection<String> there) {
        final String own = pack + PackIds.SEPARATOR + id;
        if (there.contains(own)) {
            return List.of(own);
        }
        return there.stream()
                .filter(one -> PackIds.nameOf(one).equals(id))
                .filter(one -> packs.packs().mayUse(pack, PackIds.packOf(one)))
                .toList();
    }

    /**
     * What an ID in a pack's names and texts about things is about, see {@link #meant}.
     *
     * @param packs The packs.
     * @param pack The pack.
     * @param id The ID without a pack.
     * @return The kinds of things.
     */
    public static List<Blueprint> described(
            @NonNull LoadedPacks packs, @NonNull String pack, @NonNull String id) {
        final Map<String, Blueprint> kinds = packs.definitions().blueprints();
        return meant(packs, pack, id, kinds.keySet()).stream().map(kinds::get).toList();
    }

    private void readTexts(@NonNull PackFile file) {
        final Map<String, Object> all = raw(file);
        final String own = file.pack() + PackIds.SEPARATOR;
        fields(all.get(PackLanguage.KEY_THINGS))
                .forEach(
                        (id, kinds) ->
                                described(packs, file.pack(), id)
                                        .forEach(
                                                kind ->
                                                        readKinds(
                                                                file,
                                                                PackLanguage.KIND + kind.id(),
                                                                kinds)));
        fields(all.get(PackLanguage.KEY_MAPS))
                .forEach((id, kinds) -> readKinds(file, MAP + own + id, kinds));
        fields(all.get(PackLanguage.KEY_ON_MAPS))
                .forEach(
                        (map, things) ->
                                fields(things)
                                        .forEach(
                                                (id, kinds) ->
                                                        readKinds(
                                                                file,
                                                                PackLanguage.THING
                                                                        + new ThingId(
                                                                                own + map, id),
                                                                kinds)));
    }

    private void readKinds(@NonNull PackFile file, @NonNull String about, Object kinds) {
        fields(kinds)
                .forEach(
                        (kind, raw) ->
                                texts.computeIfAbsent(about, key -> new HashMap<>())
                                        .put(kind, lines(file, kind, raw)));
    }

    private void readRemarks(@NonNull PackFile file) {
        raw(file)
                .forEach(
                        (fact, raw) -> {
                            final Schema.Values remark = REMARK.read(fields(raw));
                            if (remark.errors().isEmpty()) {
                                remarks.put(
                                        fact,
                                        new Remark(
                                                (int) remark.number(KEY_RANK),
                                                remark.texts(Lines.KEY_LINES).stream()
                                                        .map(text -> new Line(List.of(), text))
                                                        .toList()));
                            }
                        });
    }

    private void readInfo(@NonNull PackFile file, @NonNull Schema schema) {
        final Map<String, Object> all =
                PackYaml.read(file, schema, new Problems())
                        .map(Schema.Values::given)
                        .orElse(Map.of());
        dice = all.get(KEY_DICE) instanceof String text ? text : dice;
        range = all.get(KEY_RANGE) instanceof String text ? text : range;
        infoLines(all).forEach(info::put);
        fields(all.get(KEY_TAGS)).forEach((id, name) -> tags.put(id, fields(name)));
        fields(all.get(KEY_UNITS)).forEach((id, name) -> units.put(id, fields(name)));
    }

    private void readActions(@NonNull PackFile file) {
        final Map<String, Object> all =
                PackYaml.read(file, ACTIONS, new Problems())
                        .map(Schema.Values::given)
                        .orElse(Map.of());
        final Set<String> there = packs.rules().actions().keySet();
        fields(all.get(KEY_ACTIONS))
                .forEach(
                        (id, given) ->
                                meant(packs, file.pack(), id, there)
                                        .forEach(action -> labels.put(action, label(given))));
        fields(all.get(KEY_COMMANDS)).forEach((id, given) -> labels.put(id, label(given)));
        fields(all.get(KEY_DEGREES))
                .forEach((degree, word) -> degrees.put(degree, String.valueOf(word)));
        fields(all.get(KEY_ADDS)).forEach((add, name) -> adds.put(add, String.valueOf(name)));
        fields(all.get(KEY_SKILLS))
                .forEach((skill, name) -> skills.put(skill, String.valueOf(name)));
        fields(all.get(KEY_ATTITUDES))
                .forEach((one, name) -> attitudes.put(one, String.valueOf(name)));
    }

    private static Label label(Object given) {
        final Map<String, Object> all = fields(given);
        return new Label(String.valueOf(all.get(KEY_NAME)), String.valueOf(all.get(KEY_TEXT)));
    }

    /**
     * How a file says facts.
     *
     * @param given What {@link #infoSchema} read.
     * @return How to say each.
     */
    static Map<String, Info> infoLines(@NonNull Map<String, ?> given) {
        final Map<String, Info> out = new HashMap<>();
        fields(given.get(KEY_FACTS))
                .forEach(
                        (id, raw) -> {
                            final Map<String, Object> more = fields(raw);
                            out.put(
                                    id,
                                    more.isEmpty()
                                            ? new Info(null, String.valueOf(raw))
                                            : new Info(
                                                    (String) more.get(KEY_NAME),
                                                    String.valueOf(more.get(KEY_TEXT))));
                        });
        return out;
    }

    /**
     * What to look for names and texts under, the most specific first.
     *
     * @param thing The thing, or null for just its kind.
     * @param blueprint The ID of its kind.
     * @return The keys.
     */
    List<String> chain(ThingId thing, @NonNull String blueprint) {
        final List<String> out = new ArrayList<>();
        if (thing != null) {
            out.add(PackLanguage.THING + thing);
        }
        Blueprint kind = packs.definitions().blueprints().get(blueprint);
        while (kind != null) {
            out.add(PackLanguage.KIND + kind.id());
            kind =
                    kind.parent() == null
                            ? null
                            : packs.definitions().blueprints().get(kind.parent());
        }
        return out;
    }

    /**
     * What something is called.
     *
     * @param chain What to look under.
     * @return What its name says about itself, or null if it has none.
     */
    Map<String, Object> name(@NonNull List<String> chain) {
        return chain.stream().filter(names::containsKey).findFirst().map(names::get).orElse(null);
    }

    /**
     * A text about something.
     *
     * @param chain What to look under.
     * @param kind The kind of text.
     * @return Ways to say it, or null if there is no such text.
     */
    List<Line> text(@NonNull List<String> chain, @NonNull String kind) {
        for (String about : chain) {
            final List<Line> out = texts.getOrDefault(about, Map.of()).get(kind);
            if (out != null) {
                return out;
            }
        }
        return null;
    }

    /**
     * Write dice.
     *
     * @param given The dice as rules write them.
     * @return As the language does.
     */
    String dice(@NonNull String given) {
        final String pattern = dice.replace("{count}", "$1").replace("{sides}", "$2");
        return given.replaceAll("(\\d+)d(\\d+)", pattern);
    }

    /**
     * Write a number that can be anything between two others.
     *
     * @param least The one.
     * @param most The other.
     * @return The text.
     */
    String range(@NonNull Value least, @NonNull Value most) {
        return range.replace("{least}", wording.say(least)).replace("{most}", wording.say(most));
    }
}
