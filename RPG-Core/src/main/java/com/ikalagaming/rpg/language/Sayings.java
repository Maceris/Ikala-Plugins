package com.ikalagaming.rpg.language;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.textcommand.LanguageReader;
import com.ikalagaming.textcommand.Line;
import com.ikalagaming.textcommand.Value;
import com.ikalagaming.textcommand.Wording;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.nio.file.Files;
import java.nio.file.Path;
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

    /** How things are put together. */
    final Wording wording;

    /** Messages by ID, those of the game without a pack. */
    final Map<String, List<Line>> messages = new HashMap<>();

    /** Remarks by fact. */
    final Map<String, Remark> remarks = new HashMap<>();

    /** How to say facts about things, by the fact or the fact, a dot and a tag. */
    final Map<String, Info> info = new HashMap<>();

    /** What tags are called there. */
    final Map<String, Map<String, Object>> tags = new HashMap<>();

    /** What units are called. */
    final Map<String, Map<String, Object>> units = new HashMap<>();

    /** Texts, by what they are about and then by their kind. */
    private final Map<String, Map<String, List<Line>>> texts = new HashMap<>();

    /** Names, by what has them. */
    private final Map<String, Map<String, Object>> names = new HashMap<>();

    /** How dice are written. */
    private String dice = "{count}d{sides}";

    /** How a number is written that is between two others. */
    private String range = "{least}-{most}";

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
     * @param wording How it puts things together.
     */
    Sayings(
            @NonNull LoadedPacks packs,
            @NonNull String code,
            @NonNull List<Field> nameFields,
            @NonNull Wording wording) {
        this.packs = packs;
        this.wording = wording;
        final Schema infoSchema = infoSchema(nameFields);
        for (PackManifest pack : packs.packs().packs()) {
            final Path folder = PackLanguage.folder(pack, code);
            final Path game = folder.resolve(GAME_FILE);
            raw(pack, game).forEach((id, raw) -> messages.put(id, lines(pack.file(game), id, raw)));
            readMessages(pack, folder.resolve(MESSAGES_FILE));
            readNames(pack, folder.resolve(PackLanguage.NAMES_FILE), nameFields);
            readTexts(pack, folder.resolve(DESCRIPTIONS_FILE));
            readRemarks(pack, folder.resolve(REMARKS_FILE));
            readInfo(pack, folder.resolve(INFO_FILE), infoSchema);
        }
    }

    private static Map<String, Object> raw(@NonNull PackManifest pack, @NonNull Path path) {
        return Files.isRegularFile(path)
                ? PackYaml.read(pack.file(path), new Problems()).orElse(Map.of())
                : Map.of();
    }

    private static Map<String, Object> raw(
            @NonNull PackManifest pack, @NonNull Path path, @NonNull Schema schema) {
        return Files.isRegularFile(path)
                ? PackYaml.read(pack.file(path), schema, new Problems())
                        .map(Schema.Values::given)
                        .orElse(Map.of())
                : Map.of();
    }

    private static List<Line> lines(@NonNull PackFile file, @NonNull String pool, Object raw) {
        return Lines.read(file, pool, raw, false, new Problems()).stream()
                .map(Lines.Found::line)
                .toList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> fields(Object given) {
        return given instanceof Map<?, ?> ? (Map<String, Object>) given : Map.of();
    }

    private void readMessages(@NonNull PackManifest pack, @NonNull Path path) {
        final Set<String> there = packs.rules().messages();
        raw(pack, path)
                .forEach(
                        (id, raw) -> {
                            final List<Line> lines = lines(pack.file(path), id, raw);
                            meant(packs, pack.id(), id, there)
                                    .forEach(message -> messages.put(message, lines));
                        });
    }

    private void readNames(
            @NonNull PackManifest pack, @NonNull Path path, @NonNull List<Field> nameFields) {
        final Map<String, Object> all = raw(pack, path, PackLanguage.names(nameFields));
        final String own = pack.id() + ":";
        fields(all.get(PackLanguage.KEY_THINGS))
                .forEach(
                        (id, name) ->
                                described(packs, pack.id(), id)
                                        .forEach(
                                                kind ->
                                                        names.put(
                                                                PackLanguage.KIND + kind.id(),
                                                                fields(name))));
        fields(all.get(PackLanguage.KEY_MAPS))
                .forEach((id, name) -> names.put(MAP + own + id, fields(name)));
        fields(all.get(PackLanguage.KEY_AREAS))
                .forEach(
                        (map, areas) ->
                                fields(areas)
                                        .forEach(
                                                (id, name) ->
                                                        names.put(
                                                                PackLanguage.AREA
                                                                        + Places.area(
                                                                                own + map, id),
                                                                fields(name))));
        fields(all.get(PackLanguage.KEY_ON_MAPS))
                .forEach(
                        (map, things) ->
                                fields(things)
                                        .forEach(
                                                (id, name) ->
                                                        names.put(
                                                                PackLanguage.THING
                                                                        + new ThingId(
                                                                                own + map, id),
                                                                fields(name))));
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
        final String own = pack + ":" + id;
        if (there.contains(own)) {
            return List.of(own);
        }
        return there.stream()
                .filter(one -> one.substring(one.indexOf(':') + 1).equals(id))
                .filter(one -> packs.packs().mayUse(pack, one.substring(0, one.indexOf(':'))))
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

    private void readTexts(@NonNull PackManifest pack, @NonNull Path path) {
        final Map<String, Object> all = raw(pack, path);
        final PackFile file = pack.file(path);
        final String own = pack.id() + ":";
        fields(all.get(PackLanguage.KEY_THINGS))
                .forEach(
                        (id, kinds) ->
                                described(packs, pack.id(), id)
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

    private void readRemarks(@NonNull PackManifest pack, @NonNull Path path) {
        raw(pack, path)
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

    private void readInfo(@NonNull PackManifest pack, @NonNull Path path, @NonNull Schema schema) {
        final Map<String, Object> all = raw(pack, path, schema);
        dice = all.get(KEY_DICE) instanceof String text ? text : dice;
        range = all.get(KEY_RANGE) instanceof String text ? text : range;
        infoLines(all).forEach(info::put);
        fields(all.get(KEY_TAGS)).forEach((id, name) -> tags.put(id, fields(name)));
        fields(all.get(KEY_UNITS)).forEach((id, name) -> units.put(id, fields(name)));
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
