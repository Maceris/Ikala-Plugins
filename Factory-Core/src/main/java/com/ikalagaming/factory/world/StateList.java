package com.ikalagaming.factory.world;

import com.ikalagaming.factory.kvt.KVT;
import com.ikalagaming.factory.kvt.Node;
import com.ikalagaming.factory.kvt.NodeType;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A block's state keys and the values each can take, the first value being the default, as a block
 * file's {@code states} lists them. Every combination of values is one state, numbered from 0 with
 * the first key changing slowest; the default state is 0. See the Block States design doc,
 * "States".
 *
 * @param keys The keys, in the file's order.
 * @param values Each key's values, in the same order as the keys.
 */
public record StateList(@NonNull List<String> keys, @NonNull List<List<String>> values) {
    /** No states: a block with one state. */
    public static final StateList NONE = new StateList(List.of(), List.of());

    /** The most states one block may have. */
    public static final int MAX_STATES = 4096;

    /**
     * Copy the lists, and check them.
     *
     * @throws IllegalArgumentException If a key has no values or repeats one, the lists differ in
     *     length, or there are more than {@link #MAX_STATES} states.
     */
    public StateList {
        keys = List.copyOf(keys);
        values = values.stream().map(List::copyOf).toList();
        if (keys.size() != values.size()) {
            throw new IllegalArgumentException("Every state key needs its values");
        }
        long count = 1;
        for (int key = 0; key < keys.size(); ++key) {
            final List<String> each = values.get(key);
            if (each.isEmpty() || each.stream().distinct().count() != each.size()) {
                throw new IllegalArgumentException(
                        "State " + keys.get(key) + " needs values, each once");
            }
            count *= each.size();
            if (count > MAX_STATES) {
                throw new IllegalArgumentException("More than " + MAX_STATES + " states");
            }
        }
    }

    /**
     * States from keys and their values, in order.
     *
     * @param states Each key's values, the default first, in the order the keys should have.
     * @return The list.
     */
    public static StateList of(@NonNull Map<String, List<String>> states) {
        return new StateList(new ArrayList<>(states.keySet()), new ArrayList<>(states.values()));
    }

    /**
     * How many states there are.
     *
     * @return At least 1.
     */
    public int count() {
        int count = 1;
        for (List<String> each : values) {
            count *= each.size();
        }
        return count;
    }

    /**
     * The values of a key.
     *
     * @param key The key.
     * @return Its values, or an empty list if there is no such key.
     */
    public List<String> valuesOf(@NonNull String key) {
        final int at = keys.indexOf(key);
        return at < 0 ? List.of() : values.get(at);
    }

    /**
     * The value of a key in a state.
     *
     * @param state The state's number.
     * @param key The key.
     * @return The value, or null if there is no such key.
     */
    public String value(int state, @NonNull String key) {
        final int at = keys.indexOf(key);
        if (at < 0) {
            return null;
        }
        int rest = state;
        for (int later = keys.size() - 1; later > at; --later) {
            rest /= values.get(later).size();
        }
        return values.get(at).get(rest % values.get(at).size());
    }

    /**
     * Every value of a state, by key, in the keys' order.
     *
     * @param state The state's number.
     * @return The values.
     */
    public Map<String, String> values(int state) {
        final Map<String, String> out = new LinkedHashMap<>();
        for (String key : keys) {
            out.put(key, value(state, key));
        }
        return out;
    }

    /**
     * A state's number from its values. A key left out, or given a value it doesn't have, takes its
     * default.
     *
     * @param chosen The values by key; extra keys are ignored.
     * @return The state's number.
     */
    public int state(@NonNull Map<String, String> chosen) {
        int state = 0;
        for (int key = 0; key < keys.size(); ++key) {
            final List<String> each = values.get(key);
            final String wanted = chosen.get(keys.get(key));
            final int value = wanted == null ? -1 : each.indexOf(wanted);
            state = state * each.size() + Math.max(value, 0);
        }
        return state;
    }

    /**
     * Whether some values are all keys and values this list has.
     *
     * @param chosen The values by key.
     * @return True if every key is known and every value one of its key's.
     */
    public boolean accepts(@NonNull Map<String, String> chosen) {
        for (Map.Entry<String, String> entry : chosen.entrySet()) {
            if (!valuesOf(entry.getKey()).contains(entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    /**
     * The same state with one value changed.
     *
     * @param state The state's number.
     * @param key The key.
     * @param value The new value; the state is kept when the key doesn't have it.
     * @return The new state's number.
     */
    public int with(int state, @NonNull String key, @NonNull String value) {
        if (!valuesOf(key).contains(value)) {
            return state;
        }
        final Map<String, String> chosen = values(state);
        chosen.put(key, value);
        return state(chosen);
    }

    /**
     * A state's values as a block's state data, as chunks save it.
     *
     * @param state The state's number.
     * @return The node, or null for a block without states.
     */
    public Node node(int state) {
        if (keys.isEmpty()) {
            return null;
        }
        final Node node = new Node();
        values(state).forEach((key, value) -> node.add(key, NodeType.STRING, value));
        return node;
    }

    /**
     * Values as a block's state data.
     *
     * @param values The values by key.
     * @return The node, or null when there are none.
     */
    public static Node node(@NonNull Map<String, String> values) {
        if (values.isEmpty()) {
            return null;
        }
        final Node node = new Node();
        values.forEach((key, value) -> node.add(key, NodeType.STRING, value));
        return node;
    }

    /**
     * The values in a block's state data.
     *
     * @param data The data, or null.
     * @return The values by key, as text; empty when there is no data.
     */
    public static Map<String, String> valuesIn(KVT data) {
        final Map<String, String> out = new LinkedHashMap<>();
        if (data instanceof Node node) {
            for (String key : node.getKeys()) {
                out.put(key, String.valueOf((Object) node.get(key)));
            }
        }
        return out;
    }

    /**
     * A state's values as text, {@code facing=east,half=top}, as commands and the network write
     * them.
     *
     * @param state The state's number.
     * @return The text; empty for a block without states.
     */
    public String text(int state) {
        final StringBuilder text = new StringBuilder();
        values(state)
                .forEach(
                        (key, value) -> {
                            if (!text.isEmpty()) {
                                text.append(',');
                            }
                            text.append(key).append('=').append(value);
                        });
        return text.toString();
    }

    /**
     * Read values written as {@link #text(int)} does.
     *
     * @param text The text, maybe empty.
     * @return The values by key, in the order written.
     * @throws IllegalArgumentException If a part isn't {@code key=value}.
     */
    public static Map<String, String> parse(@NonNull String text) {
        final Map<String, String> out = new LinkedHashMap<>();
        if (text.isBlank()) {
            return out;
        }
        for (String part : text.split(",")) {
            final int equals = part.indexOf('=');
            if (equals <= 0 || equals == part.length() - 1) {
                throw new IllegalArgumentException("Not key=value: " + part.strip());
            }
            out.put(part.substring(0, equals).strip(), part.substring(equals + 1).strip());
        }
        return out;
    }
}
