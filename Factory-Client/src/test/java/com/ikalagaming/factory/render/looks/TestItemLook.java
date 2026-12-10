package com.ikalagaming.factory.render.looks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** Tests for {@link ItemLook}. */
class TestItemLook {

    @Test
    void readsPictureAndMaterial() {
        final ItemLook look =
                ItemLook.parse("{texture:\"test:item/key\", material:\"test:item/iron\"}")
                        .orElseThrow();
        assertEquals("test:item/key", look.texture());
        assertEquals("test:item/iron", look.material());
    }

    @Test
    void materialIsOptional() {
        assertNull(ItemLook.parse("{texture:\"test:item/key\"}").orElseThrow().material());
    }

    @Test
    void textureMustBeAName() {
        assertThrows(IllegalArgumentException.class, () -> ItemLook.parse("{texture:3}"));
    }
}
