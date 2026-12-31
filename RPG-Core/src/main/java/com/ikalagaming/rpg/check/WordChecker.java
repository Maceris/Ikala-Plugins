package com.ikalagaming.rpg.check;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.Blueprint;
import com.ikalagaming.rpg.content.References;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.content.StateGroup;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.language.KnownWorld;
import com.ikalagaming.rpg.language.Lines;
import com.ikalagaming.rpg.language.Narration;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.language.Sayings;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapThing;
import com.ikalagaming.rpg.message.MessageIds;
import com.ikalagaming.rpg.pack.PackFile;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackYaml;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.ActionKind;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Info;
import com.ikalagaming.rpg.rules.Rule;
import com.ikalagaming.rpg.rules.Skills;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.Script;
import com.ikalagaming.rpg.talk.Talks;
import com.ikalagaming.textcommand.Line;
import com.ikalagaming.textcommand.Wording;
import com.ikalagaming.util.schema.Nested;
import com.ikalagaming.util.schema.Schema;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Checks the names, descriptions and remarks in packs' {@code lang} folders. English has to be
 * complete, since other languages fall back to it.
 */
@RequiredArgsConstructor
final class WordChecker {

    /** Facts that are neither states nor about what is worn or held. */
    private static final Set<String> OTHER_FACTS = Set.of(Narration.AGAIN, "light!dark");

    /** Facts about what a creature has on it, alone or with a tag after a colon. */
    private static final Set<String> HAVING_FACTS = Set.of(Narration.WEARS, Narration.HOLDS);

    /** The values of what rules and actions say. */
    private static final Set<String> MESSAGE_VALUES =
            Set.of(
                    MessageIds.WHO,
                    MessageIds.THING,
                    MessageIds.INSTRUMENT,
                    MessageIds.TOTAL,
                    MessageIds.AGAINST,
                    MessageIds.AMOUNT);

    /** In the descriptions, between what they are about. */
    private static final String DOT = ".";

    /** The packs. */
    private final LoadedPacks packs;

    /** Told about whatever is wrong. */
    private final Problems problems;

    /** Every language packs have words in, or null for one without a grammar. */
    @Getter(AccessLevel.PACKAGE)
    private final Map<String, PackLanguage> read = new TreeMap<>();

    /** Check every pack. */
    void check() {
        readLanguage(PackLanguage.SOURCE);
        final Set<String> remarked = new TreeSet<>();
        final Set<String> written = new TreeSet<>();
        final Set<String> game = new TreeSet<>();
        final Set<String> texts = new TreeSet<>();
        final Set<String> info = new TreeSet<>();
        final Set<String> labels = new TreeSet<>();
        for (PackManifest pack : packs.packs().packs()) {
            boolean hasSource = false;
            for (String code : languages(pack)) {
                readLanguage(code);
                final boolean isSource = PackLanguage.SOURCE.equals(code);
                hasSource |= isSource;
                checkNames(pack, code, isSource);
                final Set<String> described = checkDescriptions(pack, code);
                final Set<String> messages = checkMessages(pack, code);
                final Set<String> own = checkGame(pack, code);
                final Set<String> facts = checkInfo(pack, code);
                final Set<String> found = checkRemarks(pack, code);
                final Set<String> called = checkLabels(pack, code);
                if (isSource) {
                    remarked.addAll(found);
                    written.addAll(messages);
                    game.addAll(own);
                    texts.addAll(described);
                    info.addAll(facts);
                    labels.addAll(called);
                }
            }
            if (!hasSource) {
                checkNames(pack, PackLanguage.SOURCE, true);
            }
        }
        checkStatesRemarked(remarked);
        checkGameComplete(game);
        checkItemsDescribed(texts);
        checkInfoComplete(info);
        checkLabelsComplete(labels);
        for (ActionKind action : packs.rules().actions().values()) {
            action.messages().forEach(said -> checkSaid(action.file(), said, written));
        }
        for (Rule rule : packs.rules().rules()) {
            if (rule.outcome().say() != null) {
                checkSaid(rule.file(), rule.outcome().say(), written);
            }
        }
        for (Script script : packs.talks().scripts().values()) {
            script.says().forEach(message -> checkSaid(script.file(), message, written));
        }
        for (Dialog<Formula, Consequence> dialog : packs.talks().dialogs().values()) {
            for (Dialog.Reply<Formula, Consequence> reply : dialog.replies().values()) {
                final PackFile file = packs.talks().files().get(reply.from());
                Talks.messages(reply).forEach(said -> checkSaid(file, said, written));
            }
        }
        final Info.Health health = packs.rules().info().health();
        if (health != null) {
            checkSaid(source(Sayings.MESSAGES_FILE), health.say(), written);
        }
    }

    /**
     * Read a language the first time it comes up, and check that English can say every action.
     *
     * @param code The language.
     */
    private void readLanguage(@NonNull String code) {
        if (read.containsKey(code)) {
            return;
        }
        final int before = problems.errors().size();
        final PackLanguage language = PackLanguage.read(packs, code, problems).orElse(null);
        read.put(code, language);
        if (problems.errors().size() > before) {
            // What is missing may well be in what couldn't be read
            return;
        }
        final PackManifest first = packs.packs().packs().iterator().next();
        if (language == null) {
            problems.add(
                    file(first, code, PackLanguage.LANGUAGE_FILE),
                    "",
                    ProblemKind.LANGUAGE_MISSING,
                    PackLanguage.LANGUAGE_FILE);
        } else if (PackLanguage.SOURCE.equals(code)) {
            for (ActionKind action : packs.rules().actions().values()) {
                if (!language.canSay(action.id())) {
                    problems.add(
                            action.file(),
                            "",
                            ProblemKind.VERB_MISSING,
                            action.id(),
                            PackLanguage.VERBS_FILE);
                }
            }
            for (GameCommand command : GameCommand.values()) {
                if (!language.canSay(command.getId())) {
                    problems.add(
                            source(PackLanguage.COMMANDS_FILE),
                            "",
                            ProblemKind.VERB_MISSING,
                            command.getId(),
                            PackLanguage.COMMANDS_FILE);
                }
            }
        }
    }

    /**
     * Check that a message is written somewhere.
     *
     * @param file The file that says it.
     * @param message Its ID.
     * @param written The IDs of all messages.
     */
    private void checkSaid(
            @NonNull PackFile file, @NonNull String message, @NonNull Set<String> written) {
        if (!written.contains(message)) {
            problems.add(file, "say", ProblemKind.MESSAGE_MISSING, message);
        }
    }

    /**
     * Check what rules say in a language.
     *
     * @param pack The pack.
     * @param code The language.
     * @return The IDs of the messages.
     */
    private Set<String> checkMessages(@NonNull PackManifest pack, @NonNull String code) {
        final PackFile file =
                pack.find(PackLanguage.path(code, Sayings.MESSAGES_FILE)).orElse(null);
        if (file == null) {
            return Set.of();
        }
        final Set<String> said = packs.messages();
        final Set<String> out = new TreeSet<>();
        PackYaml.read(file, problems)
                .orElse(Map.of())
                .forEach(
                        (message, raw) -> {
                            final List<String> meant =
                                    Sayings.meant(packs, pack.id(), message, said);
                            out.addAll(meant);
                            if (meant.isEmpty()) {
                                problems.add(
                                        file,
                                        message,
                                        ProblemKind.MESSAGE_UNUSED,
                                        References.suggestion(message, usable(pack, said)));
                            }
                            checkPool(file, code, message, raw, true, MESSAGE_VALUES, List.of());
                        });
        return out;
    }

    /**
     * Check what the game itself says in a language.
     *
     * @param pack The pack.
     * @param code The language.
     * @return The IDs of the messages.
     */
    private Set<String> checkGame(@NonNull PackManifest pack, @NonNull String code) {
        final PackFile file = pack.find(PackLanguage.path(code, Sayings.GAME_FILE)).orElse(null);
        if (file == null) {
            return Set.of();
        }
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        root.forEach(
                (message, raw) -> {
                    final Set<String> values = MessageIds.GAME.get(message);
                    if (values == null) {
                        problems.add(
                                file,
                                message,
                                ProblemKind.MESSAGE_UNUSED,
                                References.suggestion(message, MessageIds.GAME.keySet()));
                    }
                    checkPool(
                            file,
                            code,
                            message,
                            raw,
                            true,
                            values == null ? MESSAGE_VALUES : values,
                            List.of());
                });
        return root.keySet();
    }

    /**
     * Check that English has everything the game itself says.
     *
     * @param written The IDs of what is written.
     */
    private void checkGameComplete(@NonNull Set<String> written) {
        final Set<String> missing = new TreeSet<>(MessageIds.GAME.keySet());
        missing.removeAll(written);
        if (!missing.isEmpty()) {
            problems.add(
                    source(Sayings.GAME_FILE),
                    "",
                    ProblemKind.GAME_MESSAGE_MISSING,
                    String.join(", ", missing));
        }
    }

    /**
     * The English file that something missing belongs in, if no pack has it.
     *
     * @param name What it is called.
     * @return The file of the first pack.
     */
    private PackFile source(@NonNull String name) {
        final PackManifest first = packs.packs().packs().iterator().next();
        return file(first, PackLanguage.SOURCE, name);
    }

    /**
     * A file of a language, whether there is one or not.
     *
     * @param pack The pack.
     * @param code The language.
     * @param name What the file is called.
     * @return The file.
     */
    private static PackFile file(
            @NonNull PackManifest pack, @NonNull String code, @NonNull String name) {
        return pack.file(pack.folder().resolve(PackLanguage.path(code, name)));
    }

    /**
     * Check that every item has the texts the ruleset asks for, its own or those of what it builds
     * on.
     *
     * @param written The texts there are, as {@link #described} has them.
     */
    private void checkItemsDescribed(@NonNull Set<String> written) {
        for (Blueprint kind : packs.definitions().blueprints().values()) {
            if (!packs.rules().isItem(kind)) {
                continue;
            }
            for (Info.TextKind text : packs.rules().info().texts().values()) {
                Blueprint now = kind;
                while (now != null && !written.contains(now.id() + DOT + text.id())) {
                    now = now.parent() == null ? null : packs.blueprint(now.parent());
                }
                if (text.isNeeded() && now == null) {
                    final String id = PackIds.packOf(kind.id());
                    final PackManifest pack = packs.packs().pack(id).orElseThrow();
                    problems.add(
                            file(pack, PackLanguage.SOURCE, Sayings.DESCRIPTIONS_FILE),
                            PackLanguage.KEY_THINGS
                                    + DOT
                                    + PackIds.nameOf(kind.id())
                                    + DOT
                                    + text.id(),
                            ProblemKind.TEXT_MISSING,
                            kind.id(),
                            text.id());
                }
            }
        }
    }

    /**
     * What the facts the rules know can be looked up as.
     *
     * @param fact The fact.
     * @return It with each of its tags, or none if it isn't about tags.
     */
    private Set<String> tagged(@NonNull Info.FactKind fact) {
        final Set<String> out = new TreeSet<>();
        for (String tag : packs.definitions().tags().getNames()) {
            if (fact.tag() != null
                    && !fact.tag().equals(tag)
                    && packs.rules().isUnder(tag, fact.tag())) {
                out.add(fact.id() + DOT + tag);
            }
        }
        return out;
    }

    /**
     * Check how a language says what the rules know about things.
     *
     * @param pack The pack.
     * @param code The language.
     * @return What it says: facts, tags after a {@code #} and units after a {@code $}.
     */
    private Set<String> checkInfo(@NonNull PackManifest pack, @NonNull String code) {
        final PackFile file = pack.find(PackLanguage.path(code, Sayings.INFO_FILE)).orElse(null);
        final PackLanguage words = read.get(code);
        if (file == null || words == null) {
            return Set.of();
        }
        final Schema.Values values =
                PackYaml.read(file, Sayings.infoSchema(words.getNameFields()), problems)
                        .orElse(null);
        if (values == null) {
            return Set.of();
        }
        final Set<String> out = new TreeSet<>();
        final Map<String, Info.FactKind> known = new TreeMap<>();
        for (Info.FactKind fact : packs.rules().info().facts().values()) {
            known.put(fact.id(), fact);
            tagged(fact).forEach(id -> known.put(id, fact));
        }
        part(values.given(), Sayings.KEY_FACTS)
                .forEach(
                        (key, raw) -> {
                            final String id = String.valueOf(key);
                            final String field = Sayings.KEY_FACTS + DOT + id;
                            out.add(id);
                            final Info.FactKind fact = known.get(id);
                            if (fact == null) {
                                problems.add(
                                        file,
                                        field,
                                        ProblemKind.INFO_UNUSED,
                                        References.suggestion(id, known.keySet()));
                                return;
                            }
                            final Set<String> holes = new TreeSet<>();
                            if (fact.tag() != null) {
                                holes.add(Narration.TAG);
                            }
                            for (String name : fact.numbers().keySet()) {
                                holes.add(name);
                                holes.add(name + Narration.LEAST);
                                holes.add(name + Narration.MOST);
                            }
                            final String text =
                                    String.valueOf(
                                            raw instanceof Map<?, ?> m ? m.get("text") : raw);
                            words.getWording()
                                    .check(new Line(List.of(), text), holes, Narration.TAG)
                                    .forEach(
                                            wrong ->
                                                    problems.add(
                                                            file,
                                                            field,
                                                            ProblemKind.LINE_HOLE,
                                                            wrong));
                        });
        part(values.given(), Sayings.KEY_TAGS).keySet().forEach(tag -> out.add("#" + tag));
        part(values.given(), Sayings.KEY_UNITS).keySet().forEach(unit -> out.add("$" + unit));
        return out;
    }

    /**
     * Check that English can say everything the rules know about things.
     *
     * @param written What it says, as {@link #checkInfo} has it.
     */
    private void checkInfoComplete(@NonNull Set<String> written) {
        final Set<String> missing = new TreeSet<>();
        for (Info.FactKind fact : packs.rules().info().facts().values()) {
            final Set<String> tagged = tagged(fact);
            if (!written.contains(fact.id())
                    && (tagged.isEmpty() || !written.containsAll(tagged))) {
                missing.add(Sayings.KEY_FACTS + DOT + fact.id());
            }
            for (String id : tagged) {
                final String tag = id.substring(fact.id().length() + 1);
                if (!written.contains("#" + tag) && !written.contains(id)) {
                    missing.add(Sayings.KEY_TAGS + DOT + tag);
                }
            }
            fact.numbers().values().forEach(number -> addUnits(number, written, missing));
        }
        if (packs.rules().info().money() != null) {
            addUnits(packs.rules().info().money(), written, missing);
        }
        if (!missing.isEmpty()) {
            problems.add(
                    source(Sayings.INFO_FILE),
                    "",
                    ProblemKind.INFO_MISSING,
                    String.join(", ", missing));
        }
    }

    private static void addUnits(
            @NonNull Info.Number number,
            @NonNull Set<String> written,
            @NonNull Set<String> missing) {
        for (String unit : number.units().keySet()) {
            if (!written.contains("$" + unit)) {
                missing.add(Sayings.KEY_UNITS + DOT + unit);
            }
        }
    }

    /**
     * Check what a language calls the things there are to do.
     *
     * @param pack The pack.
     * @param code The language.
     * @return The IDs of those it has a name for, and once more with {@link Sayings#KEY_WITH} at
     *     the end if it has one for what they are done with.
     */
    private Set<String> checkLabels(@NonNull PackManifest pack, @NonNull String code) {
        final PackFile file = pack.find(PackLanguage.path(code, Sayings.ACTIONS_FILE)).orElse(null);
        final Schema.Values values =
                file == null ? null : PackYaml.read(file, Sayings.ACTIONS, problems).orElse(null);
        final Set<String> out = new TreeSet<>();
        if (values == null) {
            return out;
        }
        final Set<String> actions = packs.rules().actions().keySet();
        Nested.fields(values.given().get(Sayings.KEY_ACTIONS))
                .forEach(
                        (id, given) -> {
                            final List<String> meant = Sayings.meant(packs, pack.id(), id, actions);
                            if (meant.isEmpty()) {
                                unusedLabel(file, Sayings.KEY_ACTIONS, id, usable(pack, actions));
                            }
                            out.addAll(meant);
                        });
        Nested.fields(values.given().get(Sayings.KEY_COMMANDS))
                .keySet()
                .forEach(
                        id -> {
                            if (GameCommand.of(id).isEmpty()) {
                                unusedLabel(file, Sayings.KEY_COMMANDS, id, List.of());
                            }
                            out.add(id);
                        });
        final Set<String> degrees = new TreeSet<>();
        packs.rules()
                .checks()
                .values()
                .forEach(check -> check.degrees().forEach(one -> degrees.add(one.name())));
        Nested.fields(values.given().get(Sayings.KEY_DEGREES)).keySet().stream()
                .filter(degree -> !degrees.contains(degree))
                .forEach(degree -> unusedLabel(file, Sayings.KEY_DEGREES, degree, degrees));
        final Set<String> adds = adds();
        for (String add : Nested.fields(values.given().get(Sayings.KEY_ADDS)).keySet()) {
            if (!adds.contains(add)) {
                unusedLabel(file, Sayings.KEY_ADDS, add, adds);
            }
            out.add(Sayings.KEY_ADDS + DOT + add);
        }
        final Set<String> skills = skills();
        for (String skill : Nested.fields(values.given().get(Sayings.KEY_SKILLS)).keySet()) {
            if (!skills.contains(skill)) {
                unusedLabel(file, Sayings.KEY_SKILLS, skill, skills);
            }
            out.add(Sayings.KEY_SKILLS + DOT + skill);
        }
        final Set<String> attitudes = packs.rules().manners().attitudes().keySet();
        for (String one : Nested.fields(values.given().get(Sayings.KEY_ATTITUDES)).keySet()) {
            if (!attitudes.contains(one)) {
                unusedLabel(file, Sayings.KEY_ATTITUDES, one, attitudes);
            }
            out.add(Sayings.KEY_ATTITUDES + DOT + one);
        }
        return out;
    }

    /** Everything that is added to checks. */
    private Set<String> adds() {
        final Set<String> out = new TreeSet<>();
        packs.rules().checks().values().forEach(check -> out.addAll(check.adds().keySet()));
        return out;
    }

    private Set<String> skills() {
        final Skills all = packs.rules().skills();
        return all == null ? Set.of() : all.uses().keySet();
    }

    private void unusedLabel(
            @NonNull PackFile file,
            @NonNull String section,
            @NonNull String id,
            @NonNull Collection<String> there) {
        problems.add(
                file,
                section + DOT + id,
                ProblemKind.LABEL_UNUSED,
                References.suggestion(id, there));
    }

    /**
     * Check that English has names for everything there is to do.
     *
     * @param written What has one, as {@link #checkLabels} has it.
     */
    private void checkLabelsComplete(@NonNull Set<String> written) {
        if (read.get(PackLanguage.SOURCE) == null) {
            // Nothing can be said at all, which was told already
            return;
        }
        final Set<String> missing = new TreeSet<>();
        for (ActionKind action : packs.rules().actions().values()) {
            if (action.menu() != ActionKind.Menu.NEVER
                    || action.drag() != null
                    || action.bar() > 0) {
                missing.add(action.id());
            }
        }
        for (GameCommand command : KnownWorld.offered()) {
            missing.add(command.getId());
        }
        adds().forEach(add -> missing.add(Sayings.KEY_ADDS + DOT + add));
        skills().forEach(skill -> missing.add(Sayings.KEY_SKILLS + DOT + skill));
        packs.rules()
                .manners()
                .attitudes()
                .keySet()
                .forEach(one -> missing.add(Sayings.KEY_ATTITUDES + DOT + one));
        missing.removeAll(written);
        if (!missing.isEmpty()) {
            problems.add(
                    source(Sayings.ACTIONS_FILE),
                    "",
                    ProblemKind.LABEL_MISSING,
                    String.join(", ", missing));
        }
    }

    /**
     * The languages a pack has.
     *
     * @param pack The pack.
     * @return What their folders are called, sorted.
     */
    private List<String> languages(@NonNull PackManifest pack) {
        final Path folder = pack.folder().resolve(PackLanguage.FOLDER);
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> list = Files.list(folder)) {
            return list.filter(Files::isDirectory)
                    .sorted()
                    .map(language -> language.getFileName().toString())
                    .toList();
        } catch (IOException e) {
            problems.add(pack.file(folder), "", ProblemKind.FILE_UNREADABLE, e.getMessage());
            return List.of();
        }
    }

    /**
     * What is in a pack, without the pack in front.
     *
     * @param pack The pack.
     * @param ids IDs from every pack.
     * @return The pack's own.
     */
    private static Set<String> own(@NonNull PackManifest pack, @NonNull Collection<String> ids) {
        final Set<String> out = new TreeSet<>();
        final String prefix = pack.id() + ":";
        for (String id : ids) {
            if (id.startsWith(prefix)) {
                out.add(id.substring(prefix.length()));
            }
        }
        return out;
    }

    /**
     * What a pack may have words for, without the packs in front: its own and what is in the packs
     * it needs.
     *
     * @param pack The pack.
     * @param ids IDs from every pack.
     * @return Those it may use.
     */
    private Set<String> usable(@NonNull PackManifest pack, @NonNull Collection<String> ids) {
        final Set<String> out = new TreeSet<>();
        for (String id : ids) {
            if (packs.packs().mayUse(pack.id(), PackIds.packOf(id))) {
                out.add(PackIds.nameOf(id));
            }
        }
        return out;
    }

    /**
     * Check a pack's names in a language.
     *
     * @param pack The pack.
     * @param code The language.
     * @param complete Whether everything has to have a name.
     */
    private void checkNames(@NonNull PackManifest pack, @NonNull String code, boolean complete) {
        final PackLanguage words = read.get(code);
        if (words == null) {
            // Nobody knows what a name can say
            return;
        }
        final PackFile file = file(pack, code, PackLanguage.NAMES_FILE);
        // What is wrong with the file itself was noted when the language was read
        final Map<String, Object> given =
                Files.isRegularFile(file.path()) ? words.getGivenNames().get(pack.id()) : Map.of();
        if (given == null) {
            return;
        }
        if (complete && !given.containsKey(PackLanguage.KEY_PACK)) {
            missing(pack, file, PackLanguage.KEY_PACK, "", pack.id());
        }
        compare(
                pack,
                file,
                PackLanguage.KEY_MAPS,
                given,
                own(pack, packs.maps().keySet()),
                complete);
        final List<String> kinds =
                packs.definitions().blueprints().values().stream()
                        .filter(blueprint -> !blueprint.isAbstract())
                        .map(Blueprint::id)
                        .toList();
        final Map<?, ?> called = part(given, PackLanguage.KEY_THINGS);
        unused(file, PackLanguage.KEY_THINGS, called, usable(pack, kinds));
        if (complete) {
            complete(pack, file, PackLanguage.KEY_THINGS, called, own(pack, kinds));
        }
        final Map<?, ?> areas = part(given, PackLanguage.KEY_AREAS);
        for (String map : own(pack, packs.maps().keySet())) {
            compare(
                    pack,
                    file,
                    map,
                    PackLanguage.KEY_AREAS + ".",
                    areas,
                    packs.maps().get(pack.id() + ":" + map).areas().keySet(),
                    complete);
        }
        unused(file, PackLanguage.KEY_AREAS, areas, own(pack, packs.maps().keySet()));
        final Map<?, ?> onMaps = part(given, PackLanguage.KEY_ON_MAPS);
        unused(file, PackLanguage.KEY_ON_MAPS, onMaps, own(pack, packs.maps().keySet()));
        onMaps.forEach(
                (map, names) -> {
                    final GameMap found = packs.maps().get(pack.id() + ":" + map);
                    if (found != null && names instanceof Map<?, ?> things) {
                        unused(
                                file,
                                PackLanguage.KEY_ON_MAPS + "." + map,
                                things,
                                found.things().keySet());
                    }
                });
    }

    /**
     * An object in another that may be missing.
     *
     * @param given The other object.
     * @param key What it is called.
     * @return The object, empty if it is missing.
     */
    private static Map<?, ?> part(@NonNull Map<?, ?> given, @NonNull String key) {
        return given.get(key) instanceof Map<?, ?> part ? part : Map.of();
    }

    private void compare(
            @NonNull PackManifest pack,
            @NonNull PackFile file,
            @NonNull String key,
            @NonNull Map<?, ?> given,
            @NonNull Collection<String> there,
            boolean complete) {
        compare(pack, file, key, "", given, there, complete);
    }

    /**
     * Compare names with what there is to name.
     *
     * @param pack The pack.
     * @param file The names' file.
     * @param key The field the names are in.
     * @param prefix What the field itself is in, for messages.
     * @param given The object the field is in.
     * @param there What there is.
     * @param complete Whether all of it has to have a name.
     */
    private void compare(
            @NonNull PackManifest pack,
            @NonNull PackFile file,
            @NonNull String key,
            @NonNull String prefix,
            @NonNull Map<?, ?> given,
            @NonNull Collection<String> there,
            boolean complete) {
        final Map<?, ?> names = part(given, key);
        unused(file, prefix + key, names, there);
        if (complete) {
            complete(pack, file, prefix + key, names, there);
        }
    }

    private void complete(
            @NonNull PackManifest pack,
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull Map<?, ?> names,
            @NonNull Collection<String> there) {
        for (String id : there) {
            if (!names.containsKey(id)) {
                missing(pack, file, field, "." + id, id);
            }
        }
    }

    private void missing(
            @NonNull PackManifest pack,
            @NonNull PackFile file,
            @NonNull String key,
            @NonNull String rest,
            @NonNull String id) {
        problems.add(
                file,
                key + rest,
                ProblemKind.NAME_MISSING,
                id,
                key,
                pack.folder().relativize(file.path()).toString().replace('\\', '/'));
    }

    /**
     * Note names of things that aren't there.
     *
     * @param file The names' file.
     * @param field The field they are in.
     * @param names The names.
     * @param there What there is.
     */
    private void unused(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull Map<?, ?> names,
            @NonNull Collection<String> there) {
        for (Object name : names.keySet()) {
            final String id = String.valueOf(name);
            if (!there.contains(id)) {
                problems.add(
                        file,
                        field + "." + id,
                        ProblemKind.NAME_UNUSED,
                        id,
                        References.suggestion(id, there));
            }
        }
    }

    /**
     * Check a pack's remarks in a language.
     *
     * @param pack The pack.
     * @param code The language.
     * @return The facts it has remarks for.
     */
    private Set<String> checkRemarks(@NonNull PackManifest pack, @NonNull String code) {
        final PackFile file = pack.find(PackLanguage.path(code, Sayings.REMARKS_FILE)).orElse(null);
        if (file == null) {
            return Set.of();
        }
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        root.forEach(
                (fact, raw) -> {
                    checkFact(file, fact, fact);
                    if (fields(file, fact, raw) instanceof Map<String, Object> remark
                            && remark.containsKey(Lines.KEY_LINES)) {
                        final List<String> lines =
                                PackYaml.values(file, fact + ".", remark, Sayings.REMARK, problems)
                                        .texts(Lines.KEY_LINES);
                        if (lines.isEmpty()) {
                            problems.add(file, fact, ProblemKind.POOL_NO_DEFAULT);
                        }
                        lines.forEach(
                                text ->
                                        checkHoles(
                                                file,
                                                code,
                                                fact,
                                                new Line(List.of(), text),
                                                Sayings.TEXT_VALUES));
                    }
                });
        return root.keySet();
    }

    /**
     * What an entry of a file holds.
     *
     * @param file The file.
     * @param field The entry.
     * @param raw What it is.
     * @return Its fields, or null if it has none, which is noted.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> fields(@NonNull PackFile file, @NonNull String field, Object raw) {
        if (raw instanceof Map<?, ?>) {
            return (Map<String, Object>) raw;
        }
        problems.add(file, field, ProblemKind.FILE_NOT_FIELDS);
        return null;
    }

    /**
     * Check that there is something to say about every state, other than the usual ones.
     *
     * @param remarked The facts there are remarks for.
     */
    private void checkStatesRemarked(@NonNull Set<String> remarked) {
        final PackFile file = source(Sayings.REMARKS_FILE);
        for (StateGroup group : packs.definitions().states().values()) {
            for (String value : group.states()) {
                final String state = new State(group.name(), value).toString();
                if (!state.equals(group.first().toString()) && !remarked.contains(state)) {
                    problems.add(file, state, ProblemKind.REMARK_MISSING, state);
                }
            }
        }
    }

    /**
     * Check a pack's texts about things and maps in a language.
     *
     * @param pack The pack.
     * @param code The language.
     * @return The IDs of the kinds of things it has texts about, each with a dot and the kind of
     *     text.
     */
    private Set<String> checkDescriptions(@NonNull PackManifest pack, @NonNull String code) {
        final PackFile file =
                pack.find(PackLanguage.path(code, Sayings.DESCRIPTIONS_FILE)).orElse(null);
        if (file == null) {
            return Set.of();
        }
        final Set<String> out = new TreeSet<>();
        final Map<String, Object> root = PackYaml.read(file, problems).orElse(Map.of());
        final Set<String> sections =
                Set.of(PackLanguage.KEY_THINGS, PackLanguage.KEY_MAPS, PackLanguage.KEY_ON_MAPS);
        for (String key : root.keySet()) {
            if (!sections.contains(key)) {
                problems.add(
                        file,
                        key,
                        ProblemKind.FIELD_UNKNOWN,
                        String.join(", ", new TreeSet<>(sections)));
            }
        }
        final Set<String> usable = usable(pack, packs.definitions().blueprints().keySet());
        part(root, PackLanguage.KEY_THINGS)
                .forEach(
                        (key, kinds) -> {
                            final String id = String.valueOf(key);
                            final List<Blueprint> about = Sayings.described(packs, pack.id(), id);
                            checkTexts(
                                            file,
                                            code,
                                            PackLanguage.KEY_THINGS,
                                            id,
                                            usable,
                                            kinds,
                                            about)
                                    .forEach(
                                            text ->
                                                    about.forEach(
                                                            kind ->
                                                                    out.add(
                                                                            kind.id() + DOT
                                                                                    + text)));
                        });
        final Set<String> maps = own(pack, packs.maps().keySet());
        part(root, PackLanguage.KEY_MAPS)
                .forEach(
                        (id, kinds) ->
                                checkTexts(
                                        file,
                                        code,
                                        PackLanguage.KEY_MAPS,
                                        String.valueOf(id),
                                        maps,
                                        kinds,
                                        List.of()));
        final Map<?, ?> onMaps = part(root, PackLanguage.KEY_ON_MAPS);
        unusedTexts(file, PackLanguage.KEY_ON_MAPS, onMaps.keySet(), maps);
        onMaps.forEach(
                (map, things) -> {
                    final GameMap found = packs.maps().get(pack.id() + ":" + map);
                    if (found != null) {
                        part(onMaps, String.valueOf(map))
                                .forEach(
                                        (id, kinds) -> {
                                            final MapThing thing = found.things().get(id);
                                            checkTexts(
                                                    file,
                                                    code,
                                                    PackLanguage.KEY_ON_MAPS + DOT + map,
                                                    String.valueOf(id),
                                                    found.things().keySet(),
                                                    kinds,
                                                    thing == null
                                                            ? List.of()
                                                            : List.of(
                                                                    packs.blueprint(
                                                                            thing.blueprint())));
                                        });
                    }
                });
        return out;
    }

    private void unusedTexts(
            @NonNull PackFile file,
            @NonNull String section,
            @NonNull Collection<?> ids,
            @NonNull Set<String> there) {
        for (Object id : ids) {
            if (!there.contains(String.valueOf(id))) {
                problems.add(
                        file,
                        section + DOT + id,
                        ProblemKind.POOL_UNUSED,
                        References.suggestion(String.valueOf(id), there));
            }
        }
    }

    /**
     * Check the texts about one thing or map.
     *
     * @param file The file they are in.
     * @param code The language.
     * @param section What part of the file it is in.
     * @param id What they are about.
     * @param there What there is to write about in that part.
     * @param kinds The texts.
     * @param about The kinds of things it could be, or none if it is a map.
     * @return The kinds of texts there are.
     */
    private Set<String> checkTexts(
            @NonNull PackFile file,
            @NonNull String code,
            @NonNull String section,
            @NonNull String id,
            @NonNull Set<String> there,
            Object kinds,
            @NonNull List<Blueprint> about) {
        unusedTexts(file, section, Set.of(id), there);
        final Map<String, Object> texts = fields(file, section + DOT + id, kinds);
        if (texts == null) {
            return Set.of();
        }
        final Set<String> known = new TreeSet<>(packs.rules().info().texts().keySet());
        known.add(Narration.DESCRIPTION);
        if (section.startsWith(PackLanguage.KEY_ON_MAPS)) {
            known.add(Narration.INITIAL);
        }
        texts.forEach(
                (kind, raw) -> {
                    final String pool = section + DOT + id + DOT + kind;
                    if (!known.contains(kind)) {
                        problems.add(
                                file,
                                pool,
                                ProblemKind.TEXT_UNKNOWN,
                                kind,
                                String.join(", ", known));
                    }
                    // Without a line that fits, a thing is only listed
                    final boolean isWhole = !Narration.INITIAL.equals(kind);
                    checkPool(file, code, pool, raw, isWhole, Sayings.TEXT_VALUES, about);
                });
        return texts.keySet();
    }

    /**
     * Check a pool of lines.
     *
     * @param file The file it is in.
     * @param code The language.
     * @param pool What it is called.
     * @param raw What the file says.
     * @param isWhole Whether one of the lines has to fit whatever is true.
     * @param values The values its lines can have.
     * @param things The kinds of things it could be about, or none if that doesn't matter.
     */
    private void checkPool(
            @NonNull PackFile file,
            @NonNull String code,
            @NonNull String pool,
            Object raw,
            boolean isWhole,
            @NonNull Set<String> values,
            @NonNull List<Blueprint> things) {
        for (Lines.Found found : Lines.read(file, pool, raw, isWhole, problems)) {
            final List<String> facts = new ArrayList<>();
            boolean good = true;
            for (String need : found.line().when()) {
                final int end = need.indexOf(Wording.OF);
                if (end <= 0 || !values.contains(need.substring(0, end))) {
                    good &= checkFact(file, found.field() + DOT + Lines.KEY_WHEN, need);
                    facts.add(need);
                }
            }
            if (good) {
                checkPossible(file, found.field(), facts, things);
            }
            checkHoles(file, code, found.field(), found.line(), values);
        }
    }

    private void checkHoles(
            @NonNull PackFile file,
            @NonNull String code,
            @NonNull String field,
            @NonNull Line line,
            @NonNull Set<String> values) {
        final PackLanguage language = read.get(code);
        if (language != null) {
            language.getWording()
                    .check(
                            line,
                            values,
                            values.contains(MessageIds.THING) ? MessageIds.THING : null)
                    .forEach(wrong -> problems.add(file, field, ProblemKind.LINE_HOLE, wrong));
        }
    }

    /**
     * Check that a fact is one things can have.
     *
     * @param file The file it is in.
     * @param field The field it is in.
     * @param fact The fact.
     * @return True if it is.
     */
    private boolean checkFact(@NonNull PackFile file, @NonNull String field, @NonNull String fact) {
        final String plain = Narration.plain(fact);
        final int colon = plain.indexOf(':');
        final boolean known =
                OTHER_FACTS.contains(plain)
                        || HAVING_FACTS.contains(colon < 0 ? plain : plain.substring(0, colon))
                                && (colon < 0
                                        || packs.definitions()
                                                .tags()
                                                .containsKey(plain.substring(colon + 1)))
                        || State.parse(plain).filter(packs.definitions()::has).isPresent();
        if (!known) {
            problems.add(file, field, ProblemKind.FACT_UNKNOWN, fact);
        }
        return known;
    }

    /**
     * Check that everything a line needs can be true at once.
     *
     * @param file The file it is in.
     * @param field Which line it is.
     * @param facts What it needs, all of them known.
     * @param things The kinds of things it could be about.
     */
    private void checkPossible(
            @NonNull PackFile file,
            @NonNull String field,
            @NonNull List<String> facts,
            @NonNull List<Blueprint> things) {
        for (int i = 0; i < facts.size(); ++i) {
            final String fact = facts.get(i);
            final State state =
                    OTHER_FACTS.contains(Narration.plain(fact))
                            ? null
                            : State.parse(Narration.plain(fact)).orElse(null);
            for (String other : facts.subList(0, i)) {
                final boolean opposite =
                        Narration.plain(fact).equals(Narration.plain(other))
                                && fact.startsWith(Narration.GONE)
                                        != other.startsWith(Narration.GONE);
                final State otherState = State.parse(Narration.plain(other)).orElse(null);
                final boolean both =
                        state != null
                                && otherState != null
                                && !fact.startsWith(Narration.GONE)
                                && !other.startsWith(Narration.GONE)
                                && state.group().equals(otherState.group())
                                && !state.equals(otherState);
                if (opposite || both) {
                    problems.add(file, field, ProblemKind.LINE_NEVER, other, fact);
                }
            }
            if (state != null
                    && !things.isEmpty()
                    && things.stream()
                            .noneMatch(packs.definitions().states().get(state.group())::isFor)) {
                problems.add(file, field, ProblemKind.LINE_NOT_FOR, things.getFirst().id(), state);
            }
        }
    }
}
