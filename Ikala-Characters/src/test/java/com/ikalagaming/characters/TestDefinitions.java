package com.ikalagaming.characters;

import com.ikalagaming.characters.data.DataFormat;
import com.ikalagaming.characters.data.JsonText;
import com.ikalagaming.characters.data.Report;

import com.google.gson.JsonElement;
import lombok.NonNull;
import org.junit.jupiter.api.Assertions;

/** Reads definitions tests write as JSON, which must have no problems at all. */
public final class TestDefinitions {
    /** Fails on any problem. */
    private static final Report FAIL =
            new Report() {
                @Override
                public void error(@NonNull String path, @NonNull String message) {
                    Assertions.fail(path + ": " + message);
                }

                @Override
                public void warning(@NonNull String path, @NonNull String message) {
                    Assertions.fail(path + ": " + message);
                }
            };

    /** Static methods only. */
    private TestDefinitions() {}

    /**
     * Read a definition that must be valid.
     *
     * @param <T> Its type.
     * @param text Its JSON.
     * @param type Its record class.
     * @return The definition.
     */
    public static <T extends Record> T read(String text, Class<T> type) {
        return read(JsonText.parse(text, error -> Assertions.fail(error.toString())), type);
    }

    /**
     * Read a definition that must be valid.
     *
     * @param <T> Its type.
     * @param json Its JSON.
     * @param type Its record class.
     * @return The definition.
     */
    public static <T extends Record> T read(JsonElement json, Class<T> type) {
        return DataFormat.readDefinition(json, type, FAIL);
    }
}
