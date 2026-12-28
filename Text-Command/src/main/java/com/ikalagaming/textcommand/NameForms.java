package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** How the names of a language are written in each of their forms. */
final class NameForms {

    /** A field of the name in the label of a form, such as {@code {gender}.acc}. */
    private static final Pattern HOLE = Pattern.compile("\\{([a-z0-9_]+)}");

    /**
     * How a form is made.
     *
     * @param field The field that has it, or null.
     * @param endings What it ends in without that field, by what the name ends in.
     * @param added What is added to either.
     */
    private record Made(
            String field,
            @NonNull Map<String, String> endings,
            @NonNull Map<String, String> added) {}

    /**
     * One form of a name.
     *
     * @param form The form.
     * @param text The name in it.
     */
    record Written(@NonNull Form form, @NonNull String text) {}

    /** How each form is made, by its label. */
    private final Map<String, Made> made = new LinkedHashMap<>();

    /** The name fields that say it has only one form, with that form. */
    private final Map<String, Form> onlyForms = new LinkedHashMap<>();

    /**
     * Add a form.
     *
     * @param label The form, which can have holes for fields of the name.
     * @param field The field that has it, or null.
     * @param endings What it ends in without that field, by what the name ends in.
     * @param added What is added to either.
     */
    void add(
            @NonNull String label,
            String field,
            @NonNull Map<String, String> endings,
            @NonNull Map<String, String> added) {
        made.put(label, new Made(field, endings, added));
    }

    /**
     * Add a field that says a name has only one form.
     *
     * @param field The field.
     * @param form The form.
     */
    void addOnly(@NonNull String field, @NonNull Form form) {
        onlyForms.put(field, form);
    }

    /**
     * Whether names always look the same.
     *
     * @return True if there are no forms.
     */
    boolean isEmpty() {
        return made.isEmpty();
    }

    /**
     * The fields that hold a form, which another word for the same thing doesn't share.
     *
     * @return Their names.
     */
    Set<String> fields() {
        final Set<String> out = new HashSet<>();
        made.values().stream()
                .filter(how -> how.field() != null)
                .forEach(how -> out.add(how.field()));
        return out;
    }

    /**
     * The same about another name for the same thing, which has forms of its own.
     *
     * @param about What the usual name says about itself.
     * @param name The other name.
     * @return What the other says about itself, which can be changed.
     */
    Map<String, Object> renamed(@NonNull Map<String, ?> about, @NonNull String name) {
        final Map<String, Object> out = new HashMap<>(about);
        fields().forEach(out::remove);
        out.put(LanguageReader.KEY_NAME, name);
        return out;
    }

    /**
     * Find the fields that forms are called after.
     *
     * @return Their names, by the form.
     */
    Map<String, Set<String>> holes() {
        final Map<String, Set<String>> out = new LinkedHashMap<>();
        for (String label : made.keySet()) {
            final Set<String> used = new TreeSet<>();
            HOLE.matcher(label).results().forEach(hole -> used.add(hole.group(1)));
            out.put(label, used);
        }
        return out;
    }

    /**
     * Find the fields that forms are called after or made with.
     *
     * @return Their names, by the form.
     */
    Map<String, Set<String>> fieldsUsed() {
        final Map<String, Set<String>> out = holes();
        made.forEach(
                (label, how) -> {
                    if (how.field() != null) {
                        out.get(label).add(how.field());
                    }
                });
        return out;
    }

    /**
     * Everything that can be true of a form without knowing the name.
     *
     * @return The features.
     */
    Set<String> features() {
        final Set<String> out = new HashSet<>();
        made.keySet().forEach(label -> out.addAll(Form.of(label).features()));
        out.removeIf(feature -> feature.indexOf('{') >= 0);
        return out;
    }

    /**
     * Whether some forms are called after a field of the name, so that anything can be true of
     * them.
     *
     * @return True if there are any.
     */
    boolean hasHoles() {
        return made.keySet().stream().anyMatch(label -> label.indexOf('{') >= 0);
    }

    /**
     * The one form a name has.
     *
     * @param about What the name says about itself.
     * @return The form, or null if it has all of them.
     */
    Form only(@NonNull Map<String, ?> about) {
        Form out = null;
        for (Map.Entry<String, Form> flag : onlyForms.entrySet()) {
            if (about.get(flag.getKey()) == Boolean.TRUE) {
                out = flag.getValue();
            }
        }
        return out;
    }

    /**
     * A name in all of its forms.
     *
     * @param word The name.
     * @param about What it says about itself.
     * @param missing Told which field it needs, if one is missing.
     * @return The forms, or empty if a field is missing.
     */
    List<Written> of(
            @NonNull String word,
            @NonNull Map<String, ?> about,
            @NonNull Consumer<String> missing) {
        final List<Written> out = new ArrayList<>();
        final Form only = only(about);
        for (Map.Entry<String, Made> entry : made.entrySet()) {
            if (only != null && !Form.of(entry.getKey()).has(only)) {
                continue;
            }
            final Made how = entry.getValue();
            final String label = label(entry.getKey(), about, missing);
            if (label == null) {
                return List.of();
            }
            final String base = only == null ? base(word, how, about) : word;
            if (base != null) {
                out.add(
                        new Written(
                                Form.of(label),
                                how.added().isEmpty()
                                        ? base
                                        : ended(base, how.added()).orElse(base)));
            }
        }
        return out;
    }

    private static String base(
            @NonNull String word, @NonNull Made how, @NonNull Map<String, ?> about) {
        if (how.field() == null) {
            return ended(word, how.endings()).orElse(null);
        }
        if (about.get(how.field()) instanceof String written) {
            return written;
        }
        // A form only a field can have isn't made from the name
        return how.endings().isEmpty() ? null : ended(word, how.endings()).orElse(null);
    }

    /**
     * Fill in the label of a form.
     *
     * @param label The label, which can have holes for other fields.
     * @param about What the name says about itself.
     * @param missing Told which field is missing.
     * @return The label, or null if a field is missing.
     */
    private static String label(
            @NonNull String label,
            @NonNull Map<String, ?> about,
            @NonNull Consumer<String> missing) {
        final Matcher holes = HOLE.matcher(label);
        final StringBuilder out = new StringBuilder();
        while (holes.find()) {
            if (!(about.get(holes.group(1)) instanceof String value)) {
                missing.accept(holes.group(1));
                return null;
            }
            holes.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        return holes.appendTail(out).toString();
    }

    /**
     * Change how a word ends.
     *
     * @param word The word.
     * @param endings What to put in place of each ending. The longest that fits counts. Without
     *     any, the word stays as it is.
     * @return The word, or empty if none fits.
     */
    static Optional<String> ended(@NonNull String word, @NonNull Map<String, String> endings) {
        if (endings.isEmpty()) {
            return Optional.of(word);
        }
        for (int at = 0; at <= word.length(); ++at) {
            final String other = endings.get(word.substring(at));
            if (other != null) {
                return Optional.of(word.substring(0, at) + other);
            }
        }
        return Optional.empty();
    }

    /**
     * What is true of all of some forms.
     *
     * @param written The forms.
     * @return The features.
     */
    static Set<String> shared(@NonNull Collection<Written> written) {
        Set<String> out = null;
        for (Written one : written) {
            if (out == null) {
                out = new HashSet<>(one.form().features());
            } else {
                out.retainAll(one.form().features());
            }
        }
        return out == null ? new HashSet<>() : out;
    }
}
