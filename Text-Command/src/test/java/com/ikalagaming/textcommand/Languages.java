package com.ikalagaming.textcommand;

import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;
import org.yaml.snakeyaml.resolver.Resolver;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** The languages tests are in, with a few words each. */
final class Languages {

    /** What there is to do, and which part of a sentence everything in it is. */
    static final List<Action> ACTIONS =
            List.of(
                    action("break", "object", "tool", false),
                    action("light", "object", "tool", true),
                    action("douse", "object", "tool", false),
                    action("take", "object", null, false),
                    action("open", "object", null, false),
                    action("put_in", "in", "object", true),
                    action("put_on", "on", "object", true),
                    action("give", "receiver", "object", true),
                    action("fill", "from", "object", true),
                    new Action("lie_down", List.of()));

    /** Reads only numbers and yes or no as something other than text. */
    private static final class PlainResolver extends Resolver {
        @Override
        protected void addImplicitResolvers() {
            addImplicitResolver(Tag.BOOL, Pattern.compile("true|false"), "tf");
            addImplicitResolver(Tag.INT, Pattern.compile("\\d+"), "0123456789");
        }
    }

    private static Action action(String id, String patient, String instrument, boolean isNeeded) {
        final List<Action.Role> roles = new ArrayList<>();
        roles.add(new Action.Role("patient", patient, true));
        if (instrument != null) {
            roles.add(new Action.Role("instrument", instrument, isNeeded));
        }
        return new Action(id, roles);
    }

    /**
     * Read YAML.
     *
     * @param text The text.
     * @return What it holds.
     */
    static Map<String, Object> yaml(String text) {
        final LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        final DumperOptions dumper = new DumperOptions();
        return new Yaml(
                        new SafeConstructor(options),
                        new Representer(dumper),
                        dumper,
                        options,
                        new PlainResolver())
                .load(text);
    }

    /**
     * Read a file of the tests.
     *
     * @param name What it is called.
     * @return What is in it.
     */
    static String file(String name) {
        try (InputStream in = Languages.class.getResourceAsStream("/languages/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Read a language.
     *
     * @param text Its file.
     * @param problems Told about whatever is wrong, by field.
     * @return The language.
     */
    static Language read(String text, Map<String, String> problems) {
        return reader(text, problems).build();
    }

    /**
     * Read a language, without putting it together.
     *
     * @param text Its file.
     * @param problems Told about whatever is wrong, by field.
     * @return What read it.
     */
    @SuppressWarnings("unchecked")
    static LanguageReader reader(String text, Map<String, String> problems) {
        final Map<String, Object> all = yaml(text);
        final LanguageReader reader =
                new LanguageReader(
                        values(
                                LanguageReader.GRAMMAR,
                                (Map<String, Object>) all.get("grammar"),
                                problems),
                        problems::put);
        final Map<String, Object> verbs = (Map<String, Object>) all.get("verbs");
        for (Action action : ACTIONS) {
            if (verbs.containsKey(action.id())) {
                reader.verbs(
                        action,
                        action.id(),
                        value(
                                LanguageReader.verbsField(action.id()),
                                verbs.get(action.id()),
                                problems));
            }
        }
        ((Map<String, Object>) all.get("adjectives"))
                .forEach((key, words) -> reader.adjective(key, key, words));
        ((Map<String, Object>) all.get("nouns"))
                .forEach(
                        (key, name) ->
                                reader.noun(
                                        key,
                                        key,
                                        values(
                                                        reader.nameSchema(),
                                                        (Map<String, Object>) name,
                                                        problems)
                                                .given()));
        return reader;
    }

    private static Schema.Values values(
            Schema schema, Map<String, Object> raw, Map<String, String> problems) {
        final Schema.Values out = schema.read(raw);
        out.problems().forEach(problem -> problems.put(problem.field(), problem.message()));
        return out;
    }

    private static Object value(Field field, Object raw, Map<String, String> problems) {
        return values(Schema.of("one", field), Map.of(field.name(), raw), problems)
                .get(field.name());
    }

    /**
     * Read a language that has nothing wrong with it.
     *
     * @param name What its file is called.
     * @return The language.
     */
    static Language good(String name) {
        final Map<String, String> problems = new HashMap<>();
        final Language out = read(file(name + ".yml"), problems);
        if (!problems.isEmpty()) {
            throw new AssertionError(name + ": " + problems);
        }
        return out;
    }

    private Languages() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
