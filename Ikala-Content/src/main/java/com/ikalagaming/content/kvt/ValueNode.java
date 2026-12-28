package com.ikalagaming.content.kvt;

import com.ikalagaming.content.ContentStrings;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NonNull;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

/**
 * A node that is just a value and the type.
 *
 * @author Ches Burks
 * @param <T> The type that this node stores.
 */
@Getter
@Setter
@Slf4j
@EqualsAndHashCode
public class ValueNode<T> implements KVT {

    /** The type of the node. */
    private final NodeType type;

    /** The value stored by the node. */
    private T value;

    /**
     * Create a new value node.
     *
     * @param type The type of the node.
     * @param value The value to store.
     */
    public ValueNode(final @NonNull NodeType type, final @NonNull T value) {
        switch (type) {
            case BOOLEAN, BYTE, DOUBLE, FLOAT, INTEGER, LONG, SHORT, STRING -> {
                // A single value type, so it can be stored
            }
            default -> {
                // NODE and the *_ARRAY types are not single values
                log.warn(
                        SafeResourceLoader.getStringFormatted(
                                "NODE_UNEXPECTED_TYPE",
                                ContentStrings.bundle(),
                                this.getClass().getSimpleName(),
                                type.name()));
                throw new UnsupportedOperationException();
            }
        }
        this.type = type;
        this.value = value;
    }

    @Override
    public String toString() {
        return switch (type) {
            case BOOLEAN_ARRAY,
                            BYTE_ARRAY,
                            DOUBLE_ARRAY,
                            FLOAT_ARRAY,
                            INTEGER_ARRAY,
                            LONG_ARRAY,
                            NODE,
                            NODE_ARRAY,
                            SHORT_ARRAY,
                            STRING_ARRAY ->
                    "";
            case BOOLEAN, DOUBLE, INTEGER -> value.toString();
            case BYTE -> value.toString() + "B";
            case FLOAT -> value.toString() + "F";
            case LONG -> value.toString() + "L";
            case SHORT -> value.toString() + "S";
            case STRING -> TreeStringSerialization.quote(value.toString());
        };
    }
}
