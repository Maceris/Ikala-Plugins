package com.ikalagaming.content.yaml;

import lombok.NonNull;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.CollectionNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;
import org.yaml.snakeyaml.nodes.Tag;
import org.yaml.snakeyaml.representer.Representer;

import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The text of a YAML file that people write, which can be changed one entry at a time. What stays
 * the same isn't written again, so comments, the order and the layout of the rest are kept.
 *
 * <p>What a file says is made of maps with texts for keys, lists, texts, numbers and booleans.
 */
public final class YamlText {

    /** How long lines can get before what is in them goes below each other. */
    private static final int WIDTH = 120;

    /** How much further in goes what belongs to something. */
    private static final int STEP = 2;

    /** Texts that nobody can take for anything else, in any place. */
    private static final Pattern PLAIN =
            Pattern.compile("[a-zA-Z_][\\w:!/-]*(?<!:)|\\p{L}[\\p{L}\\p{N}_' -]*(?<![ -])");

    /** Words that some take for something other than text. */
    private static final Set<String> TAKEN =
            Set.of("true", "false", "yes", "no", "on", "off", "y", "n", "null");

    /** The file. */
    private final String text;

    /** What it is made of, or null if it is empty. */
    private final Node root;

    /** What it says. */
    private final Map<String, Object> value;

    /** What ends its lines. */
    private final String newline;

    /** How deep in the file maps and lists always have a line for each entry. */
    private final int spread;

    /**
     * Something to replace in the text.
     *
     * @param start Where it starts.
     * @param end Where it ends.
     * @param with What comes there.
     */
    private record Edit(int start, int end, String with) {}

    /**
     * An entry of a map or a list.
     *
     * @param key The key, or null in a list.
     * @param start Where the key starts, or the value in a list.
     * @param slot Where the value can start, which is after the colon or the dash.
     * @param node The value.
     */
    private record Entry(String key, int start, int slot, Node node) {}

    private YamlText(String text, int spread) {
        this.text = text;
        this.spread = spread;
        newline = text.contains("\r\n") ? "\r\n" : "\n";
        final LoaderOptions options = new LoaderOptions();
        final DumperOptions dumper = new DumperOptions();
        final Yaml yaml =
                new Yaml(
                        new SafeConstructor(options),
                        new Representer(dumper),
                        dumper,
                        options,
                        new PlainResolver());
        try {
            root = yaml.compose(new StringReader(text));
        } catch (MarkedYAMLException e) {
            throw new IllegalArgumentException(
                    (e.getProblemMark() == null
                                    ? ""
                                    : "line " + (e.getProblemMark().getLine() + 1) + ": ")
                            + e.getProblem(),
                    e);
        } catch (YAMLException e) {
            throw new IllegalArgumentException(e.getMessage(), e);
        }
        if (root != null && !(root instanceof MappingNode)) {
            throw new IllegalArgumentException("it isn't made of names and what belongs to them");
        }
        value =
                root == null
                        ? Map.of()
                        : map(
                                (MappingNode) root,
                                Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    /**
     * Read a file.
     *
     * @param text The text of the file. It can be empty.
     * @param spread How deep in it maps and lists always have a line for each of their entries,
     *     even if those would fit into one. With 1, that is only the file itself.
     * @return The file.
     * @throws IllegalArgumentException If it isn't YAML, or has the same key twice.
     */
    public static YamlText of(@NonNull String text, int spread) {
        return new YamlText(text, spread);
    }

    /**
     * The text of the file.
     *
     * @return The text.
     */
    public String text() {
        return text;
    }

    /**
     * What the file says.
     *
     * @return The entries, which can't be changed.
     */
    public Map<String, Object> value() {
        return value;
    }

    /**
     * Change what the file says. Only what differs is written.
     *
     * @param changed What it is to say. New keys go after the one before them.
     * @return The changed file.
     * @throws IllegalArgumentException If the file is written in some way this can't change.
     */
    public YamlText with(@NonNull Map<String, ?> changed) {
        if (same(value, changed)) {
            return this;
        }
        final List<Edit> edits = new ArrayList<>();
        if (value.isEmpty()) {
            final int from = root == null ? text.length() : start(root);
            final String gap =
                    root == null && !text.isEmpty() && !text.endsWith("\n") ? newline : "";
            edits.add(new Edit(from, text.length(), gap + block(changed, 0, 0) + newline));
        } else if (changed.isEmpty()) {
            edits.add(new Edit(start(root), end(root), "{}"));
        } else if (Collections.disjoint(value.keySet(), changed.keySet())) {
            edits.add(new Edit(start(root), end(root), block(changed, 0, 0)));
        } else {
            changeMap((MappingNode) root, changed, 0, edits);
        }
        return checked(edits, changed);
    }

    /**
     * Call an entry something else, and keep it where it is.
     *
     * @param path The keys that lead to it, ending with its own.
     * @param key What to call it.
     * @return The changed file.
     * @throws IllegalArgumentException If there is no such entry, or one of the new name.
     */
    public YamlText rename(@NonNull List<String> path, @NonNull String key) {
        Node node = root;
        for (String one : path.subList(0, path.size() - 1)) {
            node = find(node, one).getValueNode();
        }
        final Node old = find(node, path.getLast()).getKeyNode();
        return of(apply(List.of(new Edit(start(old), end(old), scalar(key, null)))), spread);
    }

    private NodeTuple find(Node node, String key) {
        if (node instanceof MappingNode map) {
            for (NodeTuple entry : map.getValue()) {
                if (key(entry).equals(key)) {
                    return entry;
                }
            }
        }
        throw new IllegalArgumentException("there is no " + key);
    }

    /**
     * Whether two values say the same.
     *
     * @param one The one.
     * @param other The other.
     * @return True if so. The order of keys doesn't matter, and neither does how a number is
     *     written.
     */
    public static boolean same(Object one, Object other) {
        if (one instanceof Number a && other instanceof Number b) {
            return a.doubleValue() == b.doubleValue();
        }
        if (one instanceof Map<?, ?> a && other instanceof Map<?, ?> b) {
            return a.keySet().equals(b.keySet())
                    && a.keySet().stream().allMatch(key -> same(a.get(key), b.get(key)));
        }
        if (one instanceof List<?> a && other instanceof List<?> b) {
            if (a.size() != b.size()) {
                return false;
            }
            for (int i = 0; i < a.size(); ++i) {
                if (!same(a.get(i), b.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return Objects.equals(one, other);
    }

    private YamlText checked(List<Edit> edits, Map<String, ?> wanted) {
        final YamlText out = of(apply(edits), spread);
        if (!same(out.value, wanted)) {
            throw new IllegalArgumentException("it is written in a way that can't be changed here");
        }
        return out;
    }

    /** Replace all of them, which never overlap. What starts at the same place keeps its order. */
    private String apply(List<Edit> edits) {
        final List<Edit> sorted = new ArrayList<>(edits);
        // What is added somewhere goes before what is taken away there
        sorted.sort(
                (one, other) ->
                        one.start != other.start
                                ? Integer.compare(one.start, other.start)
                                : Boolean.compare(one.end > one.start, other.end > other.start));
        final StringBuilder out = new StringBuilder();
        int at = 0;
        for (Edit edit : sorted) {
            if (edit.start < at) {
                throw new IllegalArgumentException(
                        "it is written in a way that can't be changed here");
            }
            out.append(text, at, edit.start).append(edit.with);
            at = edit.end;
        }
        return out.append(text, at, text.length()).toString();
    }

    // What there is

    private static Map<String, Object> map(MappingNode node, Set<Node> seen) {
        if (!seen.add(node)) {
            throw new IllegalArgumentException("it uses the same part twice");
        }
        final Map<String, Object> out = new LinkedHashMap<>();
        for (NodeTuple entry : node.getValue()) {
            final String key = key(entry);
            if (out.containsKey(key)) {
                throw new IllegalArgumentException(
                        "line "
                                + (entry.getKeyNode().getStartMark().getLine() + 1)
                                + ": found duplicate key "
                                + key);
            }
            out.put(key, value(entry.getValueNode(), seen));
        }
        return Collections.unmodifiableMap(out);
    }

    private static String key(NodeTuple entry) {
        if (entry.getKeyNode() instanceof ScalarNode key) {
            return key.getValue();
        }
        throw new IllegalArgumentException("it has a key that isn't a name");
    }

    private static Object value(Node node, Set<Node> seen) {
        if (node instanceof MappingNode map) {
            return map(map, seen);
        }
        if (node instanceof SequenceNode list) {
            if (!seen.add(node)) {
                throw new IllegalArgumentException("it uses the same part twice");
            }
            final List<Object> out = new ArrayList<>();
            list.getValue().forEach(one -> out.add(value(one, seen)));
            return Collections.unmodifiableList(out);
        }
        final String said = ((ScalarNode) node).getValue();
        if (Tag.BOOL.equals(node.getTag())) {
            return Boolean.valueOf(said);
        }
        if (Tag.INT.equals(node.getTag())) {
            try {
                return Integer.valueOf(said);
            } catch (NumberFormatException e) {
                return Double.valueOf(said);
            }
        }
        if (Tag.FLOAT.equals(node.getTag())) {
            return Double.valueOf(said);
        }
        return Tag.NULL.equals(node.getTag()) ? null : said;
    }

    // Where it is

    private int offset(int codePoints) {
        return text.offsetByCodePoints(0, codePoints);
    }

    private int start(Node node) {
        return offset(node.getStartMark().getIndex());
    }

    /** Where something ends, without whatever comes between it and the next. */
    private int end(Node node) {
        if (node instanceof MappingNode map && isBlock(map)) {
            return end(map.getValue().getLast().getValueNode());
        }
        if (node instanceof SequenceNode list && isBlock(list)) {
            return end(list.getValue().getLast());
        }
        int out = offset(node.getEndMark().getIndex());
        if (node instanceof ScalarNode scalar
                && (scalar.getScalarStyle() == DumperOptions.ScalarStyle.LITERAL
                        || scalar.getScalarStyle() == DumperOptions.ScalarStyle.FOLDED)) {
            while (out > start(node) && Character.isWhitespace(text.charAt(out - 1))) {
                --out;
            }
        }
        return out;
    }

    private static boolean isBlock(CollectionNode<?> node) {
        return node.getFlowStyle() == DumperOptions.FlowStyle.BLOCK;
    }

    private int lineStart(int at) {
        return text.lastIndexOf('\n', at - 1) + 1;
    }

    /** Where the line ends that something is in, before what ends it. */
    private int lineEnd(int at) {
        final int out = text.indexOf('\n', at);
        if (out < 0) {
            return text.length();
        }
        return out > at && text.charAt(out - 1) == '\r' ? out - 1 : out;
    }

    private int nextLine(int at) {
        final int out = text.indexOf('\n', at);
        return out < 0 ? text.length() : out + 1;
    }

    private int column(int at) {
        return at - lineStart(at);
    }

    private List<Entry> entries(CollectionNode<?> node) {
        final List<Entry> out = new ArrayList<>();
        if (node instanceof MappingNode map) {
            for (NodeTuple one : map.getValue()) {
                out.add(
                        new Entry(
                                key(one),
                                start(one.getKeyNode()),
                                text.indexOf(':', end(one.getKeyNode())) + 1,
                                one.getValueNode()));
            }
            return out;
        }
        for (Object one : node.getValue()) {
            final int start = start((Node) one);
            final int dash = isBlock(node) ? text.lastIndexOf('-', start - 1) : start;
            out.add(new Entry(null, dash, isBlock(node) ? dash + 1 : start, (Node) one));
        }
        return out;
    }

    // What changes

    private void changeMap(MappingNode node, Map<?, ?> wanted, int depth, List<Edit> edits) {
        final List<Entry> old = entries(node);
        final List<Entry> kept = old.stream().filter(one -> wanted.containsKey(one.key())).toList();
        final boolean isBlock = isBlock(node);
        for (Entry one : kept) {
            change(
                    one,
                    wanted.get(one.key()),
                    column(old.getFirst().start()),
                    depth + 1,
                    isBlock,
                    edits);
        }
        remove(old, kept, isBlock, edits);
        final Map<String, Entry> byKey = new LinkedHashMap<>();
        kept.forEach(one -> byKey.put(one.key(), one));
        Entry before = null;
        for (Map.Entry<?, ?> one : wanted.entrySet()) {
            final String key = String.valueOf(one.getKey());
            if (byKey.containsKey(key)) {
                before = byKey.get(key);
                continue;
            }
            final int indent = column(old.getFirst().start());
            final String added =
                    isBlock
                            ? entry(key, one.getValue(), indent, depth + 1)
                            : scalar(key, null) + ": " + flow(one.getValue());
            add(added, before, kept.getFirst(), isBlock, indent, edits);
            if (depth == 0
                    && spread > 1
                    && before != null
                    && text.contains(newline + newline)
                    && one.getValue() instanceof Map<?, ?>) {
                final Edit last = edits.removeLast();
                edits.add(new Edit(last.start, last.end, newline + last.with));
            }
        }
    }

    private void changeList(SequenceNode node, List<?> wanted, int depth, List<Edit> edits) {
        final List<Entry> old = entries(node);
        final List<Object> now =
                old.stream()
                        .map(
                                one ->
                                        value(
                                                one.node(),
                                                Collections.newSetFromMap(new IdentityHashMap<>())))
                        .toList();
        final int least = Math.min(now.size(), wanted.size());
        int first = 0;
        while (first < least && same(now.get(first), wanted.get(first))) {
            ++first;
        }
        int last = 0;
        while (last < least - first
                && same(now.get(now.size() - 1 - last), wanted.get(wanted.size() - 1 - last))) {
            ++last;
        }
        final int changed = least - first - last;
        final boolean isBlock = isBlock(node);
        final int indent = column(old.getFirst().start());
        for (int i = first; i < first + changed; ++i) {
            change(old.get(i), wanted.get(i), indent, depth + 1, isBlock, edits);
        }
        final int next = first + changed;
        final List<Entry> kept = new ArrayList<>(old.subList(0, next));
        kept.addAll(old.subList(old.size() - last, old.size()));
        remove(old, kept, isBlock, edits);
        for (int i = next; i < wanted.size() - last; ++i) {
            add(
                    isBlock ? item(wanted.get(i), indent, depth + 1) : flow(wanted.get(i)),
                    next == 0 ? null : old.get(next - 1),
                    kept.getFirst(),
                    isBlock,
                    indent,
                    edits);
        }
    }

    /** Take away what isn't kept. Something always is. */
    private void remove(List<Entry> old, List<Entry> kept, boolean isBlock, List<Edit> edits) {
        Entry before = null;
        for (int i = 0; i < old.size(); ++i) {
            final Entry one = old.get(i);
            if (kept.contains(one)) {
                before = one;
                continue;
            }
            int last = i;
            while (last + 1 < old.size() && !kept.contains(old.get(last + 1))) {
                ++last;
            }
            final int end = end(old.get(last).node());
            final Entry after = last + 1 < old.size() ? old.get(last + 1) : null;
            final boolean isWholeLine =
                    text.substring(lineStart(one.start()), one.start()).isBlank();
            if (isBlock && isWholeLine) {
                for (int j = i; j <= last; ++j) {
                    final Entry gone = old.get(j);
                    final int from = lineStart(gone.start());
                    final int to = Math.max(gone.slot(), end(gone.node()));
                    // Without the end of its own line, where something else may be added
                    edits.add(
                            from == 0
                                    ? new Edit(from, nextLine(to), "")
                                    : new Edit(lineEnd(from - newline.length()), lineEnd(to), ""));
                }
            } else if (after != null) {
                edits.add(new Edit(one.start(), after.start(), ""));
            } else {
                edits.add(new Edit(Math.max(before.slot(), end(before.node())), end, ""));
            }
            i = last;
        }
    }

    private void add(
            String added,
            Entry before,
            Entry first,
            boolean isBlock,
            int indent,
            List<Edit> edits) {
        final String gap = newline + " ".repeat(indent);
        if (before == null) {
            edits.add(new Edit(first.start(), first.start(), added + (isBlock ? gap : ", ")));
            return;
        }
        final int end = Math.max(before.slot(), end(before.node()));
        final int at = isBlock ? lineEnd(end) : end;
        edits.add(new Edit(at, at, (isBlock ? gap : ", ") + added));
    }

    private void change(
            Entry entry, Object wanted, int indent, int depth, boolean isBlock, List<Edit> edits) {
        final Node node = entry.node();
        final Object now = value(node, Collections.newSetFromMap(new IdentityHashMap<>()));
        if (same(now, wanted)) {
            return;
        }
        final int start = start(node);
        final int end = end(node);
        final boolean isWide =
                isBlock
                        && node instanceof CollectionNode<?> old
                        && !isBlock(old)
                        && text.indexOf('\n', start) >= end
                        && column(start) + flow(wanted).length() > WIDTH;
        if (!isWide) {
            if (now instanceof Map<?, ?> a
                    && wanted instanceof Map<?, ?> b
                    && !Collections.disjoint(a.keySet(), b.keySet())) {
                changeMap((MappingNode) node, b, depth, edits);
                return;
            }
            if (now instanceof List<?> a
                    && wanted instanceof List<?> b
                    && !a.isEmpty()
                    && !b.isEmpty()) {
                changeList((SequenceNode) node, b, depth, edits);
                return;
            }
        }
        final boolean isPlace = node instanceof ScalarNode && end > start;
        if (!isBlock || isPlace && !(wanted instanceof Map<?, ?> || wanted instanceof List<?>)) {
            final String written =
                    node instanceof ScalarNode old ? inPlace(old, wanted) : flow(wanted);
            edits.add(new Edit(start, end, (end > start ? "" : " ") + written));
            return;
        }
        replace(
                entry,
                slot(wanted, column(entry.slot()), indent, depth, entry.key() == null),
                edits);
    }

    /** Write something new in the place of an entry's value, and keep a comment beside it. */
    private void replace(Entry entry, String written, List<Edit> edits) {
        final int start = start(entry.node());
        final int end = Math.max(entry.slot(), end(entry.node()));
        final int line = lineEnd(entry.slot());
        final boolean isBelow = start > line;
        final String beside =
                isBelow
                        ? text.substring(entry.slot(), line)
                        : text.substring(end, Math.max(end, lineEnd(end)));
        if (beside.isBlank() || !beside.strip().startsWith("#")) {
            edits.add(new Edit(entry.slot(), end, written));
            return;
        }
        final int split = written.indexOf(newline);
        final String first = split < 0 ? written : written.substring(0, split);
        final String rest = split < 0 ? "" : written.substring(split);
        edits.add(
                new Edit(
                        entry.slot(),
                        isBelow ? end : lineEnd(end),
                        first + (isBelow ? beside : "  " + beside.strip()) + rest));
    }

    // How it is written

    private String block(Object value, int indent, int depth) {
        final List<String> out = new ArrayList<>();
        if (value instanceof Map<?, ?> map) {
            map.forEach((key, one) -> out.add(entry(String.valueOf(key), one, indent, depth + 1)));
        } else {
            ((List<?>) value).forEach(one -> out.add(item(one, indent, depth + 1)));
        }
        return String.join(newline + " ".repeat(indent), out);
    }

    private String entry(String key, Object value, int indent, int depth) {
        final String name = scalar(key, null) + ":";
        return name + slot(value, indent + name.length(), indent, depth, false);
    }

    private String item(Object value, int indent, int depth) {
        return "-" + slot(value, indent + 1, indent, depth, true);
    }

    /** What comes after a colon or a dash. */
    private String slot(Object value, int column, int indent, int depth, boolean isItem) {
        final boolean isEmpty =
                !(value instanceof Map<?, ?> map && !map.isEmpty()
                        || value instanceof List<?> list && !list.isEmpty());
        final String flow = flow(value);
        if (isEmpty || depth >= spread && column + 1 + flow.length() <= WIDTH) {
            return " " + flow;
        }
        final String below = block(value, indent + STEP, depth);
        return isItem && value instanceof Map<?, ?>
                ? " " + below
                : newline + " ".repeat(indent + STEP) + below;
    }

    private static String flow(Object value) {
        if (value instanceof Map<?, ?> map) {
            final List<String> out = new ArrayList<>();
            map.forEach(
                    (key, one) -> out.add(scalar(String.valueOf(key), null) + ": " + flow(one)));
            return out.isEmpty() ? "{}" : "{ " + String.join(", ", out) + " }";
        }
        if (value instanceof List<?> list) {
            return "[" + String.join(", ", list.stream().map(YamlText::flow).toList()) + "]";
        }
        return scalar(value, null);
    }

    private static String inPlace(ScalarNode old, Object wanted) {
        return wanted instanceof Map<?, ?> || wanted instanceof List<?>
                ? flow(wanted)
                : scalar(wanted, old.getScalarStyle());
    }

    private static String scalar(Object value, DumperOptions.ScalarStyle style) {
        if (value instanceof Number number) {
            return number.doubleValue() == Math.rint(number.doubleValue())
                            && Math.abs(number.doubleValue()) < 1e15
                    ? Long.toString(number.longValue())
                    : new BigDecimal(number.toString()).toPlainString();
        }
        if (!(value instanceof String said)) {
            return String.valueOf(value);
        }
        final boolean isPlain =
                PLAIN.matcher(said).matches() && !TAKEN.contains(said.toLowerCase(Locale.ROOT));
        if (isPlain
                && style != DumperOptions.ScalarStyle.DOUBLE_QUOTED
                && style != DumperOptions.ScalarStyle.SINGLE_QUOTED) {
            return said;
        }
        final StringBuilder out = new StringBuilder("\"");
        said.chars()
                .forEach(
                        one -> {
                            switch (one) {
                                case '"' -> out.append("\\\"");
                                case '\\' -> out.append("\\\\");
                                case '\n' -> out.append("\\n");
                                case '\t' -> out.append("\\t");
                                default -> {
                                    if (one < ' ' || one == 0x7f || one == 0x85 || one == 0xfeff) {
                                        out.append(String.format("\\u%04x", one));
                                    } else {
                                        out.append((char) one);
                                    }
                                }
                            }
                        });
        return out.append('"').toString();
    }
}
