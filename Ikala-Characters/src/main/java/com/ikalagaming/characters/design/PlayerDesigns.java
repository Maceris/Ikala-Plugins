package com.ikalagaming.characters.design;

import com.ikalagaming.characters.data.DataFormat;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.data.Report;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.Slider;
import com.ikalagaming.characters.registry.CharacterRegistry;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * A player's own design, the one the game's character creator saves, as the JSON text a game keeps
 * and sends: a design definition written out whole, naming parts, sliders and colors by ID. Text by
 * name rather than {@link DesignCodec}'s numbers, so a server can keep it in a player's file and it
 * still reads after content is added. One naming a part that is gone no longer reads, and the game
 * shows its own design in its place.
 *
 * @author Ches Burks
 */
public final class PlayerDesigns {
    /** The ID every player design has, since it isn't one of the loaded definitions. */
    public static final Id ID = Id.parse("player:design/look");

    /** The longest design text accepted, in characters: far more than a design needs. */
    public static final int MAX_CHARS = 16 * 1024;

    /** Writes designs without spaces, since they are sent. */
    private static final Gson GSON = new Gson();

    /**
     * A design as text, with the player design ID.
     *
     * @param design The design.
     * @return The text.
     */
    public static String write(@NonNull Design design) {
        return GSON.toJson(DataFormat.write(withId(design, ID)));
    }

    /**
     * Read a design written by {@link #write} and check it as a player's, against the loaded
     * definitions.
     *
     * @param text The text.
     * @param registry The loaded definitions.
     * @return The design, with the player design ID.
     * @throws IllegalArgumentException If it is too long, isn't a design, or isn't a valid one for
     *     a player with what is loaded.
     */
    public static Design read(@NonNull String text, @NonNull CharacterRegistry registry) {
        if (text.length() > MAX_CHARS) {
            throw new IllegalArgumentException(
                    "A design of " + text.length() + " characters, over " + MAX_CHARS);
        }
        JsonElement json;
        try {
            json = JsonParser.parseString(text);
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("A design that isn't JSON: " + e.getMessage(), e);
        }
        List<String> errors = new ArrayList<>();
        Design design =
                DataFormat.readDefinition(
                        json,
                        Design.class,
                        new Report() {
                            @Override
                            public void error(@NonNull String path, @NonNull String message) {
                                errors.add(path + ": " + message);
                            }

                            @Override
                            public void warning(@NonNull String path, @NonNull String message) {
                                // Warnings don't stop it being worn
                            }
                        });
        if (design == null || !errors.isEmpty()) {
            throw new IllegalArgumentException(
                    "A broken design: " + (errors.isEmpty() ? "unreadable" : errors.getFirst()));
        }
        design = withId(design, ID);
        for (Problem problem : design.validate(registry, Slider.CONTEXT_PLAYER)) {
            if (problem.severity() == Problem.Severity.ERROR) {
                throw new IllegalArgumentException(
                        "A design a player can't wear: "
                                + problem.path()
                                + ": "
                                + problem.message());
            }
        }
        return design;
    }

    /**
     * A design with another ID.
     *
     * @param design The design.
     * @param id The ID.
     * @return The design with that ID.
     */
    private static Design withId(Design design, Id id) {
        if (id.equals(design.id())) {
            return design;
        }
        return new Design(
                id,
                design.plan(),
                design.variant(),
                design.style(),
                design.sliders(),
                design.parts(),
                design.layers(),
                design.palette(),
                design.colors(),
                design.fx(),
                design.decal(),
                design.extensions());
    }

    /** Static methods only. */
    private PlayerDesigns() {}
}
