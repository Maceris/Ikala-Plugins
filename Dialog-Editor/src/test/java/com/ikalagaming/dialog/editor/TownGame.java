package com.ikalagaming.dialog.editor;

import com.ikalagaming.dialog.Dialog;
import com.ikalagaming.dialog.DialogChecker;
import com.ikalagaming.dialog.DialogGame;
import com.ikalagaming.dialog.DialogReader;
import com.ikalagaming.dialog.DialogRunner;
import com.ikalagaming.dialog.Told;
import com.ikalagaming.dialog.Words;
import com.ikalagaming.dialog.editor.play.Rehearsal;
import com.ikalagaming.dialog.editor.play.Setting;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Nested;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * A tiny game for tests. Its conditions are facts that are true or not, and its effects make them
 * true. A fact called "nonsense" is a mistake.
 */
public final class TownGame implements EditorGame<String, String> {

    /** What goes before the names of its conversations. */
    public static final String PLACE = "town:";

    /** A mistake in a condition. */
    public static final String NONSENSE = "nonsense";

    /** The language everything is translated from. */
    public static final String ENGLISH = "en";

    /** A language with fewer words. */
    public static final String GERMAN = "de";

    private static final String FACT = "fact";

    private static final Schema SCHEMA =
            DialogReader.schema(Schema.of("an effect", Field.text(FACT, null, "What is true")));

    private final Path folder;

    /**
     * Make a game.
     *
     * @param folder Where its files are.
     */
    public TownGame(@NonNull Path folder) {
        this.folder = folder;
    }

    /**
     * Write a file of a conversation.
     *
     * @param name What the conversation is called.
     * @param text What it says.
     * @return This.
     */
    public TownGame logic(@NonNull String name, @NonNull String text) {
        return write(folder.resolve("logic/" + name + ".yml"), text);
    }

    /**
     * Write a file with words.
     *
     * @param name What the conversation is called.
     * @param language The language.
     * @param text What it says.
     * @return This.
     */
    public TownGame words(@NonNull String name, @NonNull String language, @NonNull String text) {
        return write(folder.resolve(language + "/" + name + ".yml"), text);
    }

    private TownGame write(Path path, String text) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, text);
            return this;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Read a file of a conversation.
     *
     * @param name What the conversation is called.
     * @return What it says.
     */
    public String logic(@NonNull String name) {
        return read(folder.resolve("logic/" + name + ".yml"));
    }

    /**
     * Read a file with words.
     *
     * @param name What the conversation is called.
     * @param language The language.
     * @return What it says.
     */
    public String wordsOf(@NonNull String name, @NonNull String language) {
        return read(folder.resolve(language + "/" + name + ".yml"));
    }

    private static String read(Path path) {
        try {
            return Files.exists(path) ? Files.readString(path) : "";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public Project<String, String> load() {
        return new Town();
    }

    private static String whole(String name) {
        return name.indexOf(':') < 0 ? PLACE + name : name;
    }

    private final class Town implements Project<String, String>, DialogGame<String, String> {

        private final List<Problem> problems = new ArrayList<>();
        private final Map<String, Map<String, Words>> words = new TreeMap<>();
        private final SortedMap<String, Dialog<String, String>> dialogs;

        private final Told told =
                (dialog, field, isError, message) ->
                        problems.add(new Problem(dialog, dialog, field, isError, message));

        private Town() {
            final Map<String, Dialog<String, String>> own = new TreeMap<>();
            for (Path path : files("logic")) {
                final String id = id(path);
                final Map<String, Object> raw = yaml(id, path);
                final Schema.Values values = SCHEMA.read(raw);
                values.errors().forEach(one -> told.tell(id, one.field(), true, one.message()));
                if (values.errors().isEmpty()) {
                    own.put(
                            id,
                            new DialogReader<>(id, this, TownGame::whole, told)
                                    .read(Nested.fields(values.given())));
                }
            }
            dialogs = DialogReader.join(own, told);
            new DialogChecker<>(dialogs, told).check();
            for (String language : languages()) {
                for (Path path : files(language)) {
                    final String id = id(path);
                    final Map<String, Words> out = new TreeMap<>();
                    yaml(id, path)
                            .forEach((name, one) -> out.put(name, Words.read(id, name, one, told)));
                    words.put(language + " " + id, out);
                }
            }
        }

        private List<Path> files(String kind) {
            final Path in = folder.resolve(kind);
            if (!Files.isDirectory(in)) {
                return List.of();
            }
            try (Stream<Path> all = Files.list(in)) {
                return all.sorted().toList();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private static String id(Path path) {
            return PLACE + path.getFileName().toString().replace(".yml", "");
        }

        private Map<String, Object> yaml(String id, Path path) {
            try {
                return Nested.fields(new Yaml().load(read(path)));
            } catch (YAMLException e) {
                told.tell(id, "", true, "broken");
                return Map.of();
            }
        }

        @Override
        public String test(
                @NonNull String field, @NonNull String text, @NonNull Set<String> roles) {
            if (NONSENSE.equals(text)) {
                problems.add(new Problem(null, "", field, true, "makes no sense"));
                return null;
            }
            return text;
        }

        @Override
        public List<String> check(@NonNull String field, @NonNull String name) {
            return results(name);
        }

        @Override
        public boolean canFind(@NonNull String field, @NonNull String name) {
            return true;
        }

        @Override
        public String effect(
                @NonNull String field,
                @NonNull Map<String, Object> given,
                @NonNull Set<String> roles) {
            return String.valueOf(given.get(FACT));
        }

        @Override
        public After after(@NonNull String effect) {
            return switch (effect) {
                case "fight" -> After.NOTHING;
                case "script" -> After.CONVERSATION;
                default -> After.ANYTHING;
            };
        }

        @Override
        public SortedMap<String, Dialog<String, String>> dialogs() {
            return dialogs;
        }

        @Override
        public List<String> places() {
            return List.of("town");
        }

        @Override
        public String usualParent(@NonNull String dialog) {
            return dialogs.containsKey(PLACE + "anyone") ? PLACE + "anyone" : null;
        }

        @Override
        public List<String> languages() {
            return List.of(ENGLISH, GERMAN);
        }

        @Override
        public Path logic(@NonNull String dialog) {
            return folder.resolve("logic/" + dialog.substring(PLACE.length()) + ".yml");
        }

        @Override
        public Path words(@NonNull String dialog, @NonNull String language) {
            return folder.resolve(language + "/" + dialog.substring(PLACE.length()) + ".yml");
        }

        @Override
        public Words find(@NonNull String dialog, @NonNull String name, @NonNull String language) {
            return words.getOrDefault(language + " " + dialog, Map.of()).get(name);
        }

        /** The words of an entry, which may be from a parent. */
        private Words all(String dialog, String name, String language) {
            for (String at = dialog; at != null; at = dialogs.get(at).parent()) {
                final Words own = find(at, name, language);
                if (own != null) {
                    return own;
                }
            }
            return null;
        }

        @Override
        public List<Words.Way> said(
                @NonNull String dialog, @NonNull String name, @NonNull String language) {
            final Words own = all(dialog, name, language);
            return own == null ? List.of() : own.ways();
        }

        @Override
        public String pick(@NonNull String dialog, @NonNull String name, @NonNull String language) {
            final Words own = all(dialog, name, language);
            return own == null ? null : own.pick();
        }

        @Override
        public List<Problem> problems() {
            return problems;
        }

        @Override
        public String describe(@NonNull String test) {
            return test + " is true";
        }

        @Override
        public String describeEffect(@NonNull String effect) {
            return "makes " + effect + " true";
        }

        @Override
        public List<String> results(@NonNull String check) {
            return List.of("good", "bad");
        }

        @Override
        public List<Choice> choices(@NonNull String what, @NonNull String dialog) {
            return switch (what) {
                case PEOPLE -> List.of(Choice.of("smith"), Choice.of("baker"));
                case CHECKS -> List.of(Choice.of("talking"));
                case MESSAGES -> List.of(new Choice("too_dear", "You can't pay that."));
                default -> List.of();
            };
        }

        @Override
        public String within(@NonNull String dialog, @NonNull String id) {
            return id.startsWith(PLACE) ? id.substring(PLACE.length()) : id;
        }

        @Override
        public List<Use> uses(@NonNull String dialog, @NonNull String line) {
            final Path watches = folder.resolve("watches.yml");
            final Map<String, Object> steal =
                    Nested.fields(Nested.fields(new Yaml().load(read(watches))).get("steal"));
            return (dialog.substring(PLACE.length()) + "/" + line).equals(steal.get("with"))
                    ? List.of(new Use(watches, List.of("steal", "with")))
                    : List.of();
        }

        @Override
        public List<EffectKind> effects() {
            return List.of(
                    new EffectKind(
                            "Make true",
                            "From then on, it is",
                            List.of(new EffectKind.Part("fact", null, "raining")),
                            values -> Map.of(FACT, values.getFirst()),
                            given ->
                                    given.keySet().equals(Set.of(FACT))
                                            ? List.of(String.valueOf(given.get(FACT)))
                                            : null));
        }

        @Override
        public List<Question> questions(@NonNull String dialog) {
            return List.of(new Question("raining", "It rains"));
        }

        @Override
        public Rehearsal<String, String> rehearse(@NonNull String language) {
            return new Trying(this, language);
        }
    }

    private static final class Trying implements Rehearsal<String, String> {

        private final Town town;
        private final String language;
        private final Map<String, Setting> settings = new LinkedHashMap<>();
        private final Set<String> settled = new HashSet<>();
        private final Set<String> picked = new HashSet<>();

        private Trying(Town town, String language) {
            this.town = town;
            this.language = language;
        }

        private Setting setting(String fact) {
            return settings.computeIfAbsent(fact, id -> Setting.flag(id, "Facts", id, false));
        }

        @Override
        public List<Setting> settings() {
            return List.copyOf(settings.values());
        }

        @Override
        public DialogRunner.Stage<String> on(@NonNull String dialog) {
            town.dialogs().get(dialog).replies().values().stream()
                    .map(Dialog.Reply::test)
                    .filter(one -> one != null)
                    .forEach(this::setting);
            return new DialogRunner.Stage<>() {
                @Override
                public boolean isTrue(@NonNull String test) {
                    return setting(test).isOn();
                }

                @Override
                public boolean isThere(@NonNull String role) {
                    return setting(role + " is there").isOn();
                }

                @Override
                public boolean wasPicked(@NonNull String reply) {
                    return picked.contains(dialog + reply);
                }

                @Override
                public boolean isSettled(@NonNull String reply) {
                    return settled.contains(dialog + reply);
                }
            };
        }

        @Override
        public List<Spoken> say(@NonNull String dialog, @NonNull String name, int number) {
            picked.add(dialog + name);
            final List<Words.Way> ways = town.said(dialog, name, language);
            return ways.isEmpty()
                    ? List.of()
                    : ways.get(number % ways.size()).said().stream()
                            .map(one -> new Spoken("Smith", one.text()))
                            .toList();
        }

        @Override
        public String pick(@NonNull String dialog, @NonNull String reply) {
            final String out = town.pick(dialog, reply, language);
            return out == null ? reply : out;
        }

        @Override
        public String message(@NonNull String message) {
            return message;
        }

        @Override
        public String price(@NonNull String dialog, @NonNull String price) {
            return price + " coins";
        }

        @Override
        public void pay(@NonNull String dialog, @NonNull String price) {
            setting("paid").set(true);
        }

        @Override
        public String carryOut(@NonNull String dialog, @NonNull String effect) {
            setting(effect).set(true);
            return town.describeEffect(effect);
        }

        @Override
        public DialogGame.After after(@NonNull String effect) {
            return town.after(effect);
        }

        @Override
        public Attempt attempt(@NonNull String dialog, @NonNull Dialog.Trial<String> trial) {
            final SequencedMap<String, Double> chances = new LinkedHashMap<>();
            trial.then().keySet().forEach(way -> chances.put(way, 1.0 / trial.then().size()));
            return new Attempt(trial.check() + " " + trial.difficulty(), chances);
        }

        @Override
        public void settle(@NonNull String dialog, @NonNull String reply) {
            settled.add(dialog + reply);
        }

        @Override
        public void resume(@NonNull Rehearsal<String, String> before) {
            final Trying other = (Trying) before;
            settled.addAll(other.settled);
            picked.addAll(other.picked);
        }
    }
}
