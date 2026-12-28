package com.ikalagaming.content.kvt;

import lombok.NonNull;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.BufferedTokenStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.annotation.Nullable;

/**
 * A KVT file's text with where each value is in it, for editing a file in place: a value replaced
 * where it is, a key added to an object or taken out of it, so the rest of the text (its layout,
 * comments and the way numbers are written) stays as it was. Values are found by path: an object's
 * key after a period, a list's index in brackets, like {@code args[1].arg}; the file's own object
 * is the empty path.
 */
public final class KvtText {

    /**
     * Where something is in the text.
     *
     * @param start Its first character's index.
     * @param end The index after its last character.
     */
    public record Span(int start, int end) {}

    /**
     * Where an object's entry is.
     *
     * @param entry From its key to the end of its value.
     * @param value Its value.
     */
    private record Entry(Span entry, Span value) {}

    /**
     * Where an object is, and its entries in order.
     *
     * @param span From its opening brace to after its closing one.
     * @param entries Its entries' keys, in order.
     */
    private record ObjectSpan(Span span, List<String> entries) {}

    /**
     * The changes to an object's entries.
     *
     * @param added The new entries' text, in order.
     * @param removed The keys of the entries taken out.
     */
    private record EntryChanges(List<String> added, Set<String> removed) {}

    /** A change to the text. */
    private record Edit(int start, int end, String text) {}

    /** The text. */
    private final String text;

    /** Each value's span, by path. */
    private final Map<String, Span> values = new HashMap<>();

    /** Each object's entries, by the object's path. */
    private final Map<String, ObjectSpan> objects = new HashMap<>();

    /** Each entry's span, by the entry's value's path. */
    private final Map<String, Entry> entries = new HashMap<>();

    /** Each code point's char index, or null when they are the same, as in most files. */
    private int[] charIndex;

    /** The keys added and taken out so far, by their object's path. */
    private final Map<String, EntryChanges> entryChanges = new HashMap<>();

    /** The values replaced so far, applied by {@link #result()}. */
    private final List<Edit> edits = new ArrayList<>();

    /**
     * Index a file's text.
     *
     * @param text The text.
     */
    private KvtText(String text) {
        this.text = text;
    }

    /**
     * Parse a file's text, finding where each value is.
     *
     * @param text The text.
     * @return The indexed text, or empty if it isn't valid KVT.
     */
    public static Optional<KvtText> parse(@NonNull String text) {
        final boolean[] failed = {false};
        final BaseErrorListener listener =
                new BaseErrorListener() {
                    @Override
                    public void syntaxError(
                            Recognizer<?, ?> recognizer,
                            Object offendingSymbol,
                            int line,
                            int position,
                            String message,
                            RecognitionException e) {
                        failed[0] = true;
                    }
                };
        final KVTLexer lexer = new KVTLexer(CharStreams.fromString(text));
        lexer.removeErrorListeners();
        lexer.addErrorListener(listener);
        final KVTParser parser = new KVTParser(new BufferedTokenStream(lexer));
        parser.removeErrorListeners();
        parser.addErrorListener(listener);
        final KVTParser.CompilationUnitContext unit = parser.compilationUnit();
        if (failed[0] || unit.node() == null) {
            return Optional.empty();
        }
        final KvtText indexed = new KvtText(text);
        if (text.length() != text.codePointCount(0, text.length())) {
            // The lexer counts code points, the text chars: a character past the basic plane is
            // one of the first and two of the second
            final int[] chars = new int[text.codePointCount(0, text.length()) + 1];
            int at = 0;
            for (int i = 0; i < chars.length - 1; ++i) {
                chars[i] = at;
                at += Character.charCount(text.codePointAt(at));
            }
            chars[chars.length - 1] = at;
            indexed.charIndex = chars;
        }
        indexed.indexValue("", unit.node());
        return Optional.of(indexed);
    }

    /**
     * Index a value and everything in it.
     *
     * @param path Its path.
     * @param context Its parse tree: a node, an array or a literal.
     */
    private void indexValue(String path, ParserRuleContext context) {
        values.put(path, span(context));
        if (context instanceof KVTParser.ValueContext value) {
            if (value.node() != null) {
                indexValue(path, value.node());
            } else if (value.array() != null) {
                indexValue(path, value.array());
            }
            return;
        }
        if (context instanceof KVTParser.NodeContext node) {
            final List<String> keys = new ArrayList<>();
            if (node.entryList() != null) {
                for (KVTParser.EntryContext entry : node.entryList().entry()) {
                    final String key = unquote(entry.key().getText());
                    keys.add(key);
                    final String child = path.isEmpty() ? key : path + "." + key;
                    entries.put(child, new Entry(span(entry), span(entry.value())));
                    indexValue(child, entry.value());
                }
            }
            objects.put(path, new ObjectSpan(span(node), keys));
        } else if (context instanceof KVTParser.ArrayContext array
                && array.arrayElements() != null) {
            final List<KVTParser.ValueContext> elements = array.arrayElements().value();
            for (int i = 0; i < elements.size(); ++i) {
                indexValue(path + "[" + i + "]", elements.get(i));
            }
        }
    }

    /**
     * Where a parse tree is in the text.
     *
     * @param context The tree.
     * @return Its span.
     */
    private Span span(ParserRuleContext context) {
        return new Span(
                charAt(context.getStart().getStartIndex()),
                charAt(context.getStop().getStopIndex() + 1));
    }

    /**
     * The char index of a code point index from the lexer.
     *
     * @param codePoint The code point index.
     * @return The char index.
     */
    private int charAt(int codePoint) {
        final int[] chars = charIndex;
        return chars == null ? codePoint : chars[codePoint];
    }

    /**
     * A key without its quotes, if it is quoted.
     *
     * @param key The key as written.
     * @return The key.
     */
    private static String unquote(String key) {
        return TreeStringSerialization.trimQuotes(key);
    }

    /**
     * The text of a value as written.
     *
     * @param path The value's path.
     * @return The text, or empty if there is no such value.
     */
    public Optional<String> valueText(@NonNull String path) {
        final Span span = values.get(path);
        return span == null
                ? Optional.empty()
                : Optional.of(text.substring(span.start(), span.end()));
    }

    /**
     * Whether a value is in the text.
     *
     * @param path The value's path.
     * @return True if it is.
     */
    public boolean has(@NonNull String path) {
        return values.containsKey(path);
    }

    /**
     * Replace a value with other text.
     *
     * @param path The value's path.
     * @param replacement The new value's KVT text.
     * @throws IllegalArgumentException If there is no such value.
     */
    public void replace(@NonNull String path, @NonNull String replacement) {
        final Span span = values.get(path);
        if (span == null) {
            throw new IllegalArgumentException("No value at " + path);
        }
        edits.add(new Edit(span.start(), span.end(), replacement));
    }

    /**
     * Add a key to an object, after its last entry.
     *
     * @param objectPath The object's path.
     * @param key The key.
     * @param valueText Its value's KVT text.
     * @throws IllegalArgumentException If there is no such object.
     */
    public void add(@NonNull String objectPath, @NonNull String key, @NonNull String valueText) {
        final ObjectSpan object = objects.get(objectPath);
        if (object == null) {
            throw new IllegalArgumentException("No object at " + objectPath);
        }
        changesTo(objectPath).added().add(Node.formatKey(key) + ":" + valueText);
    }

    /**
     * Take a key out of its object, with the comma that separates it from the others.
     *
     * @param path The key's value's path.
     * @throws IllegalArgumentException If there is no such key.
     */
    public void remove(@NonNull String path) {
        final Entry entry = entries.get(path);
        if (entry == null) {
            throw new IllegalArgumentException("No key at " + path);
        }
        final int dot = path.lastIndexOf('.');
        final String parent = dot < 0 ? "" : path.substring(0, dot);
        final String key = dot < 0 ? path : path.substring(dot + 1);
        changesTo(parent).removed().add(key);
    }

    /**
     * The changes to an object's entries, made when first asked for.
     *
     * @param objectPath The object's path.
     * @return Its changes.
     */
    private EntryChanges changesTo(String objectPath) {
        return entryChanges.computeIfAbsent(
                objectPath, ignored -> new EntryChanges(new ArrayList<>(), new HashSet<>()));
    }

    /**
     * Turn the keys added to and taken out of an object into edits. They are worked out together,
     * since which commas stay depends on all of them.
     *
     * @param objectPath The object's path.
     * @param changes Its changes.
     * @param out Where the edits go.
     */
    private void editEntries(String objectPath, EntryChanges changes, List<Edit> out) {
        final ObjectSpan object = objects.get(objectPath);
        final List<Span> spans = new ArrayList<>();
        for (String key : object.entries()) {
            spans.add(entries.get(objectPath.isEmpty() ? key : objectPath + "." + key).entry());
        }
        final String added = String.join(", ", changes.added());
        final int count = spans.size();
        int kept = 0;
        for (int i = 0; i < count; ++i) {
            if (!changes.removed().contains(object.entries().get(i))) {
                ++kept;
            }
        }
        if (count == 0) {
            out.add(new Edit(object.span().start() + 1, object.span().start() + 1, added));
            return;
        }
        if (kept == 0) {
            out.add(new Edit(spans.getFirst().start(), spans.getLast().end(), added));
            return;
        }
        for (int i = 0; i < count; ++i) {
            if (!changes.removed().contains(object.entries().get(i))) {
                continue;
            }
            final int first = i;
            while (i + 1 < count && changes.removed().contains(object.entries().get(i + 1))) {
                ++i;
            }
            if (first > 0) {
                // From the end of the entry before, so its comma goes with these
                out.add(new Edit(spans.get(first - 1).end(), spans.get(i).end(), ""));
            } else {
                // The first ones: up to the start of the next
                out.add(new Edit(spans.getFirst().start(), spans.get(i + 1).start(), ""));
            }
        }
        if (!changes.added().isEmpty()) {
            out.add(new Edit(spans.getLast().end(), spans.getLast().end(), ", " + added));
        }
    }

    /**
     * The text with the edits made, later ones in the text first so earlier offsets hold. Edits
     * mustn't overlap.
     *
     * @return The new text.
     */
    public String result() {
        final List<Edit> ordered = new ArrayList<>(edits);
        entryChanges.forEach((path, changes) -> editEntries(path, changes, ordered));
        ordered.sort(Comparator.comparingInt(Edit::start).thenComparingInt(Edit::end).reversed());
        final StringBuilder out = new StringBuilder(text);
        @Nullable Edit previous = null;
        for (Edit edit : ordered) {
            if (previous != null && edit.end() > previous.start()) {
                throw new IllegalStateException("Overlapping edits at " + edit.start());
            }
            out.replace(edit.start(), edit.end(), edit.text());
            previous = edit;
        }
        return out.toString();
    }
}
