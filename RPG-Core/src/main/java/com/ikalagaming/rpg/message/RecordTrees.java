package com.ikalagaming.rpg.message;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.content.kvt.NodeType;
import com.ikalagaming.content.kvt.TreeBinarySerialization;

import lombok.NonNull;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns records into key value trees and bytes, and back, for messages and saves.
 *
 * <p>A record's parts may be whole numbers, booleans, text, enums, other records, sealed interfaces
 * of records, and lists of text or records. One that is null or an empty list is left out. Where a
 * type is a sealed interface, the tree says which of its records it is, and only those are ever
 * made, whatever the bytes say.
 */
public final class RecordTrees {

    /** The key for which record of a sealed interface it is. No record part can be called this. */
    private static final String KEY_TYPE = "#type";

    /**
     * Turn a record into bytes.
     *
     * @param type What will be read back: its class, or a sealed interface it belongs to.
     * @param value The record.
     * @return The bytes.
     * @param <T> The type.
     */
    public static <T> byte[] toBytes(@NonNull Class<T> type, @NonNull T value) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!TreeBinarySerialization.write(toNode(type, value), out)) {
            throw new IllegalArgumentException("Couldn't encode a " + type.getSimpleName());
        }
        return out.toByteArray();
    }

    /**
     * Read a record from bytes, which may come from anyone.
     *
     * @param type What it should be.
     * @param bytes The bytes.
     * @return The record.
     * @param <T> The type.
     * @throws IllegalArgumentException If the bytes aren't one.
     */
    public static <T> T fromBytes(@NonNull Class<T> type, byte @NonNull [] bytes) {
        final Node node;
        try {
            node = TreeBinarySerialization.read(new ByteArrayInputStream(bytes)).orElse(null);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Not a " + type.getSimpleName(), e);
        }
        if (node == null) {
            throw new IllegalArgumentException("Not a " + type.getSimpleName());
        }
        return fromNode(type, node);
    }

    /**
     * Turn a record into a tree.
     *
     * @param type What will be read back: its class, or a sealed interface it belongs to.
     * @param value The record.
     * @return The tree.
     */
    public static Node toNode(@NonNull Class<?> type, @NonNull Object value) {
        final Node out = new Node();
        if (type.isSealed()) {
            out.add(KEY_TYPE, value.getClass().getSimpleName());
        }
        try {
            for (RecordComponent part : value.getClass().getRecordComponents()) {
                final Method accessor = part.getAccessor();
                // The records of saves are only for their own package
                accessor.setAccessible(true); // NOSONAR
                final Object given = accessor.invoke(value);
                if (given != null) {
                    add(out, part, given);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(value.getClass() + " can't be read", e);
        }
        return out;
    }

    /**
     * Add a part of a record to its tree.
     *
     * @param out The tree.
     * @param part The part.
     * @param value Its value.
     */
    private static void add(
            @NonNull Node out, @NonNull RecordComponent part, @NonNull Object value) {
        final String name = part.getName();
        if (value instanceof List<?> list) {
            final Class<?> of = elementOf(part);
            if (list.isEmpty()) {
                return;
            }
            if (of == String.class) {
                out.add(name, NodeType.STRING_ARRAY, list);
            } else {
                out.add(
                        name,
                        NodeType.NODE_ARRAY,
                        list.stream().map(item -> toNode(of, item)).toList());
            }
        } else if (value instanceof Enum<?> constant) {
            out.add(name, constant.name());
        } else if (value instanceof Record) {
            out.add(name, toNode(part.getType(), value));
        } else if (value instanceof Integer
                || value instanceof Long
                || value instanceof Boolean
                || value instanceof String) {
            out.add(name, value);
        } else {
            throw new IllegalStateException(part + " can't be written");
        }
    }

    /**
     * What a list in a record holds.
     *
     * @param part The list.
     * @return The class of its items.
     */
    private static Class<?> elementOf(@NonNull RecordComponent part) {
        return (Class<?>) ((ParameterizedType) part.getGenericType()).getActualTypeArguments()[0];
    }

    /**
     * Read a record from a tree.
     *
     * @param type What it should be.
     * @param node The tree.
     * @return The record.
     * @param <T> The type.
     * @throws IllegalArgumentException If the tree isn't one.
     */
    public static <T> T fromNode(@NonNull Class<T> type, @NonNull Node node) {
        try {
            final Class<?> made = type.isSealed() ? memberOf(type, node.get(KEY_TYPE)) : type;
            final RecordComponent[] parts = made.getRecordComponents();
            final Object[] values = new Object[parts.length];
            for (int i = 0; i < parts.length; ++i) {
                values[i] = read(node, parts[i]);
            }
            final Constructor<?> constructor =
                    made.getDeclaredConstructor(
                            Arrays.stream(parts)
                                    .map(RecordComponent::getType)
                                    .toArray(Class<?>[]::new));
            constructor.setAccessible(true); // NOSONAR
            return type.cast(constructor.newInstance(values));
        } catch (InvocationTargetException | ClassCastException | NullPointerException e) {
            // A part is missing or something else than it should be
            throw new IllegalArgumentException("Not a " + type.getSimpleName(), e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(type + " can't be made", e);
        }
    }

    /**
     * One of the records of a sealed interface.
     *
     * @param type The interface.
     * @param name What the record is called.
     * @return Its class.
     */
    private static Class<?> memberOf(@NonNull Class<?> type, String name) {
        for (Class<?> member : type.getPermittedSubclasses()) {
            if (member.getSimpleName().equals(name)) {
                return member;
            }
        }
        throw new IllegalArgumentException("Not a " + type.getSimpleName() + ": " + name);
    }

    /**
     * Read a part of a record.
     *
     * @param node The record's tree.
     * @param part The part.
     * @return Its value, or null if there is none.
     */
    private static Object read(@NonNull Node node, @NonNull RecordComponent part) {
        final String name = part.getName();
        final Class<?> type = part.getType();
        if (type == List.class) {
            final List<Object> out = new ArrayList<>();
            if (node.hasChild(name)) {
                final Class<?> of = elementOf(part);
                for (Object item : node.<List<?>>get(name)) {
                    out.add(of == String.class ? (String) item : fromNode(of, (Node) item));
                }
            }
            return out;
        }
        if (!node.hasChild(name)) {
            return null;
        }
        if (type.isEnum()) {
            final String given = node.get(name);
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(given)) {
                    return constant;
                }
            }
            throw new IllegalArgumentException(name + " can't be " + given);
        }
        if (type.isRecord() || type.isSealed()) {
            return fromNode(type, node.get(name));
        }
        final Object value = node.get(name);
        final boolean fits =
                type == int.class && value instanceof Integer
                        || type == long.class && value instanceof Long
                        || type == boolean.class && value instanceof Boolean
                        || type == String.class && value instanceof String;
        if (!fits) {
            throw new IllegalArgumentException(name + " isn't a " + type.getSimpleName());
        }
        return value;
    }

    private RecordTrees() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
