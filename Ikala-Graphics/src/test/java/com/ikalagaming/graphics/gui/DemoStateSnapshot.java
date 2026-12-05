package com.ikalagaming.graphics.gui;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * A snapshot of the static state of the IkGui demo, which keeps its state in statics the way
 * upstream's demo keeps it in function statics. Tests that drive the demo take a snapshot before
 * and restore it after, so no test sees what another test left behind, in any order.
 *
 * <p>The snapshot walks every static field of the demo classes (and their nested classes) and
 * everything reachable from them, recording the shallow state of each object: field values, array
 * elements, collection contents. Restoring puts every field, element and collection back, in place,
 * so {@code static final} objects keep their identity and anything the demo created since is
 * dropped. Lazily created state (a field that was null) goes back to null, which is what a first
 * demo run sees.
 *
 * <ul>
 *   <li>Primitives, strings, boxed values, enums and lambdas are values and are set back.
 *   <li>Arrays have their elements copied back into the same array.
 *   <li>Lists, sets, maps, deques and string builders have their contents put back through their
 *       own API, since the JDK's internals can't be reflected on.
 *   <li>Any other object from the IkGui or JOML packages has its instance fields set back,
 *       including final ones.
 * </ul>
 *
 * <p>Anything else is unhandled: {@link #unhandled()} lists it, and a guard test checks that the
 * list is empty, so a future demo sync can't quietly bring back state that leaks between tests.
 */
final class DemoStateSnapshot {
    /** The classes whose static state is the demo state. */
    static final List<Class<?>> DEMO_CLASSES =
            List.of(IkGuiDemo.class, IkGuiDemoExamples.class, IkGuiDemoTables.class);

    /** The package prefixes whose objects are walked field by field. */
    private static final List<String> WALKED_PACKAGES =
            List.of("com.ikalagaming.graphics.gui.", "org.joml.");

    /** Classes that hold the live GUI context, which never belongs to the demo state. */
    private static final List<String> CONTEXT_CLASSES =
            List.of("com.ikalagaming.graphics.gui.data.Context");

    /** A static field and its value when the snapshot was taken. */
    private record StaticValue(Field field, Object value) {}

    /** The static fields that can be reassigned, with their values. */
    private final List<StaticValue> statics = new ArrayList<>();

    /** The shallow state of every object reachable from the statics, by identity. */
    private final Map<Object, Object> objects = new IdentityHashMap<>();

    /** Every object already walked, by identity, including ones with no state of their own. */
    private final Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());

    /** Descriptions of the fields or objects the snapshot can't restore. */
    private final Set<String> unhandled = new TreeSet<>();

    private DemoStateSnapshot() {}

    /**
     * Take a snapshot of the current demo state.
     *
     * @return The snapshot.
     */
    static DemoStateSnapshot take() {
        final DemoStateSnapshot snapshot = new DemoStateSnapshot();
        final Deque<Located> pending = new ArrayDeque<>();
        for (Class<?> demoClass : DEMO_CLASSES) {
            snapshot.recordStatics(demoClass, pending);
        }
        while (!pending.isEmpty()) {
            snapshot.recordObject(pending.removeFirst(), pending);
        }
        return snapshot;
    }

    /**
     * The state the snapshot can't restore, which should be empty.
     *
     * @return Descriptions of the unhandled fields and objects, sorted.
     */
    Set<String> unhandled() {
        return unhandled;
    }

    /** Put the demo state back to what it was when the snapshot was taken. */
    void restore() {
        try {
            for (StaticValue value : statics) {
                value.field().set(null, value.value());
            }
            // Objects first, so hashed collections see the restored keys
            for (Map.Entry<Object, Object> entry : objects.entrySet()) {
                if (entry.getValue() instanceof Object[] && !entry.getKey().getClass().isArray()) {
                    restoreObject(entry.getKey(), entry.getValue());
                }
            }
            for (Map.Entry<Object, Object> entry : objects.entrySet()) {
                if (!(entry.getValue() instanceof Object[])
                        || entry.getKey().getClass().isArray()) {
                    restoreObject(entry.getKey(), entry.getValue());
                }
            }
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Unable to restore the demo state", e);
        }
    }

    private void recordStatics(Class<?> type, Deque<Located> pending) {
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                continue;
            }
            field.setAccessible(true);
            final Object value;
            try {
                value = field.get(null);
            } catch (IllegalAccessException e) {
                unhandled.add(type.getName() + "." + field.getName() + ": " + e.getMessage());
                continue;
            }
            if (!Modifier.isFinal(field.getModifiers())) {
                statics.add(new StaticValue(field, value));
            }
            pending.add(new Located(type.getSimpleName() + "." + field.getName(), value));
        }
        for (Class<?> nested : type.getDeclaredClasses()) {
            recordStatics(nested, pending);
        }
    }

    /** A value waiting to be walked, with where it was found for messages. */
    private record Located(String where, Object value) {}

    private void recordObject(Located located, Deque<Located> pending) {
        final Object value = located.value();
        if (value == null || isValue(value.getClass()) || !visited.add(value)) {
            return;
        }
        final Class<?> type = value.getClass();
        final String where = located.where();
        if (type.isArray()) {
            final int length = Array.getLength(value);
            final Object copy = Array.newInstance(type.getComponentType(), length);
            System.arraycopy(value, 0, copy, 0, length);
            objects.put(value, copy);
            if (!type.getComponentType().isPrimitive()) {
                for (int i = 0; i < length; ++i) {
                    pending.add(new Located(where + "[" + i + "]", Array.get(value, i)));
                }
            }
        } else if (value instanceof Map<?, ?> map) {
            if (!isUnmodifiable(type)) {
                objects.put(value, new LinkedHashMap<>(map));
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                pending.add(new Located(where + "{key}", entry.getKey()));
                pending.add(new Located(where + "{" + entry.getKey() + "}", entry.getValue()));
            }
        } else if (value instanceof Collection<?> collection) {
            if (!isUnmodifiable(type)) {
                objects.put(value, new ArrayList<Object>(collection));
            }
            int index = 0;
            for (Object element : collection) {
                pending.add(new Located(where + "[" + index++ + "]", element));
            }
        } else if (value instanceof StringBuilder builder) {
            objects.put(value, builder.toString());
        } else if (type.isRecord() && isWalked(type)) {
            // Record fields can't be set, but what they hold can still change
            for (Field field : instanceFields(type)) {
                try {
                    pending.add(new Located(where + "." + field.getName(), field.get(value)));
                } catch (IllegalAccessException e) {
                    unhandled.add(where + "." + field.getName() + ": " + e.getMessage());
                }
            }
        } else if (isWalked(type)) {
            final List<Object> fieldValues = new ArrayList<>();
            for (Field field : instanceFields(type)) {
                try {
                    final Object fieldValue = field.get(value);
                    fieldValues.add(fieldValue);
                    pending.add(new Located(where + "." + field.getName(), fieldValue));
                } catch (IllegalAccessException e) {
                    unhandled.add(where + "." + field.getName() + ": " + e.getMessage());
                    return;
                }
            }
            objects.put(value, fieldValues.toArray());
        } else {
            unhandled.add(where + ": " + type.getName());
        }
    }

    private void restoreObject(Object live, Object state) throws IllegalAccessException {
        if (live.getClass().isArray()) {
            System.arraycopy(state, 0, live, 0, Array.getLength(live));
        } else if (live instanceof Map<?, ?>) {
            @SuppressWarnings("unchecked")
            final Map<Object, Object> map = (Map<Object, Object>) live;
            map.clear();
            map.putAll((Map<?, ?>) state);
        } else if (live instanceof List<?> && ((List<?>) live).size() == ((List<?>) state).size()) {
            // Set in place, which also works for fixed size lists
            @SuppressWarnings("unchecked")
            final List<Object> list = (List<Object>) live;
            final List<?> values = (List<?>) state;
            for (int i = 0; i < values.size(); ++i) {
                list.set(i, values.get(i));
            }
        } else if (live instanceof Collection<?>) {
            @SuppressWarnings("unchecked")
            final Collection<Object> collection = (Collection<Object>) live;
            collection.clear();
            collection.addAll((Collection<?>) state);
        } else if (live instanceof StringBuilder builder) {
            builder.setLength(0);
            builder.append((String) state);
        } else {
            final Object[] values = (Object[]) state;
            int index = 0;
            for (Field field : instanceFields(live.getClass())) {
                field.set(live, values[index++]);
            }
        }
    }

    /**
     * Whether objects of a type are values that are restored by setting the field that holds them,
     * with nothing inside them to restore.
     */
    private static boolean isValue(Class<?> type) {
        return type.isPrimitive()
                || type == String.class
                || Number.class.isAssignableFrom(type) && type.getName().startsWith("java.lang.")
                || type == Boolean.class
                || type == Character.class
                || type.isEnum()
                || type.getEnclosingClass() != null && type.getEnclosingClass().isEnum()
                || type == Class.class
                // Lambdas, which only hold final captures
                || type.isSynthetic()
                || type.isHidden();
    }

    /** Whether a JDK collection can't be changed, so only what it holds needs restoring. */
    private static boolean isUnmodifiable(Class<?> type) {
        final String name = type.getName();
        return name.startsWith("java.util.ImmutableCollections$")
                || name.startsWith("java.util.Collections$Unmodifiable")
                || name.startsWith("java.util.Collections$Empty")
                || name.startsWith("java.util.Collections$Singleton");
    }

    private static boolean isWalked(Class<?> type) {
        final String name = type.getName();
        if (CONTEXT_CLASSES.contains(name)) {
            return false;
        }
        for (String prefix : WALKED_PACKAGES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /** The instance fields of a type and its superclasses, made accessible, in a stable order. */
    private static List<Field> instanceFields(Class<?> type) {
        final List<Field> fields = new ArrayList<>();
        for (Class<?> current = type;
                current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    field.setAccessible(true);
                    fields.add(field);
                }
            }
        }
        return fields;
    }
}
