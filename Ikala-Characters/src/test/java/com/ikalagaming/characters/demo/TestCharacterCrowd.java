package com.ikalagaming.characters.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.ikalagaming.characters.TestContent;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.registry.CharacterRegistry;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

/**
 * A crowd's looks are designs with parts put on over them, in the layers and slots they fill.
 *
 * @author Ches Burks
 */
class TestCharacterCrowd {
    /** The design the looks start from. */
    private static final String MANNEQUIN = "test:design/mannequin_male";

    /** A layer part. */
    private static final String SHIRT = "test:part/shirt/shirt";

    /** A body part in the left hand slot. */
    private static final String GAUNTLET = "test:part/hand/gauntlet_l";

    /** Where the test content is written. */
    @TempDir static Path folder;

    /** The built-in definitions and the test content's. */
    private static CharacterRegistry registry;

    /**
     * Write and load the test content.
     *
     * @throws IOException If it can't be written or read.
     */
    @BeforeAll
    static void load() throws IOException {
        registry = TestContent.load(folder);
    }

    /** A design alone is the design itself. */
    @Test
    void designAlone() {
        assertSame(
                registry.get(Design.class, Id.parse(MANNEQUIN)),
                CharacterCrowd.dressed(MANNEQUIN, registry));
    }

    /** A layer part goes in its layer and a body part in its slot, the rest kept. */
    @Test
    void partsPutOn() {
        Design plain = registry.get(Design.class, Id.parse(MANNEQUIN));
        Design dressed =
                CharacterCrowd.dressed(
                        MANNEQUIN + CharacterCrowd.WITH + SHIRT + CharacterCrowd.WITH + GAUNTLET,
                        registry);
        assertEquals(Id.parse(SHIRT), dressed.layers().get("shirt"));
        assertEquals(Id.parse(GAUNTLET), dressed.parts().get("hand.L"));
        assertEquals(plain.parts().get("hand.R"), dressed.parts().get("hand.R"));
        assertEquals(plain.parts().size(), dressed.parts().size());
        assertEquals(plain.id(), dressed.id());
    }

    /** A design or part that isn't loaded is refused. */
    @Test
    void unknownRefused() {
        assertThrows(
                IllegalArgumentException.class,
                () -> CharacterCrowd.dressed("test:design/nobody", registry));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        CharacterCrowd.dressed(
                                MANNEQUIN + CharacterCrowd.WITH + "test:part/shirt/none",
                                registry));
    }
}
