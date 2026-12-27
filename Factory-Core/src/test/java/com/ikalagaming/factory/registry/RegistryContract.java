package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.Registry;
import com.ikalagaming.content.RegistryConstants;
import com.ikalagaming.content.TagRegistry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Optional;

/**
 * What every registry of named definitions does: it checks the names, refuses duplicates, and
 * accepts only materials and tags that are registered. The registries check against real tag and
 * material registries, seeded with {@link #TAG} and {@link #MATERIAL}.
 *
 * @param <D> The kind of definition registered.
 */
abstract class RegistryContract<D> {
    /** A valid mod name, using every kind of character allowed. */
    static final String MOD_NAME = "mod_name-complicated1";

    /** A valid resource name, using every kind of character allowed. */
    static final String RESOURCE_NAME = "resource_name-complicated.1";

    /** A name no format allows. */
    static final String INVALID_NAME = "%@#$Kevin?";

    /** The registered material. */
    static final String MATERIAL = "wood";

    /** The registered tag. */
    static final String TAG = "organic";

    /** The full name of the definition the tests register. */
    static final String FULL_NAME = RegistryConstants.combineName(MOD_NAME, RESOURCE_NAME);

    /** The real tag registry, holding {@link #TAG}. */
    protected TagRegistry tagRegistry;

    /** The real material registry, holding {@link #MATERIAL}. */
    protected MaterialRegistry materialRegistry;

    /**
     * Make the registry under test.
     *
     * @param tags The tags it checks against.
     * @param materials The materials it checks against.
     */
    protected abstract void createRegistry(TagRegistry tags, MaterialRegistry materials);

    /**
     * Make a definition.
     *
     * @param modName The mod it is from.
     * @param name Its resource name.
     * @param material Its material, or null for none.
     * @param tags Its tags.
     * @return The definition.
     */
    protected abstract D definition(
            String modName, String name, String material, List<String> tags);

    /**
     * Register a definition with the registry under test.
     *
     * @param fullName The full name to register it under.
     * @param definition The definition.
     * @return Whether it was registered.
     */
    protected abstract boolean register(String fullName, D definition);

    /**
     * The registry under test.
     *
     * @return The registry.
     */
    protected abstract Registry<D> registry();

    private D validDefinition() {
        return definition(MOD_NAME, RESOURCE_NAME, MATERIAL, List.of(TAG));
    }

    @BeforeEach
    void setUpRegistries() {
        tagRegistry = new TagRegistry();
        assertTrue(tagRegistry.addTag(TAG));
        materialRegistry = new MaterialRegistry(tagRegistry);
        assertTrue(materialRegistry.addMaterial(MATERIAL, List.of(TAG)));
        createRegistry(tagRegistry, materialRegistry);
    }

    @Test
    void testFind() {
        var definition = validDefinition();

        assertTrue(register(FULL_NAME, definition));

        assertEquals(Optional.of(definition), registry().find(FULL_NAME));
        assertEquals(Optional.empty(), registry().find(FULL_NAME + "_missing"));
    }

    @Test
    void testGetNames() {
        assertTrue(register(FULL_NAME, validDefinition()));

        assertEquals(List.of(FULL_NAME), registry().getNames());
    }

    @Test
    void testRegisterDuplicate() {
        var definition = validDefinition();

        assertTrue(register(FULL_NAME, definition));
        assertFalse(register(FULL_NAME, definition));
    }

    /**
     * A definition is refused when one of its names doesn't fit its format.
     *
     * @param invalid Which name is invalid: the full name it is registered under, its mod name or
     *     its resource name.
     */
    @ParameterizedTest(name = "invalid {0}")
    @CsvSource({"full name", "mod name", "resource name"})
    void testRegisterInvalidName(String invalid) {
        final String fullName = "full name".equals(invalid) ? INVALID_NAME : FULL_NAME;
        final String modName = "mod name".equals(invalid) ? INVALID_NAME : MOD_NAME;
        final String name = "resource name".equals(invalid) ? INVALID_NAME : RESOURCE_NAME;

        assertFalse(register(fullName, definition(modName, name, MATERIAL, List.of(TAG))));
        assertEquals(List.of(), registry().getNames());
    }

    @Test
    void testRegisterUnknownMaterial() {
        assertFalse(register(FULL_NAME, definition(MOD_NAME, RESOURCE_NAME, "stone", List.of())));
    }

    @Test
    void testRegisterUnknownTag() {
        assertFalse(
                register(
                        FULL_NAME,
                        definition(MOD_NAME, RESOURCE_NAME, MATERIAL, List.of(TAG, "flammable"))));
        assertEquals(List.of(), registry().getNames());
    }

    @Test
    void testRegisterMismatchedNames() {
        var combinedName = RegistryConstants.combineName(MOD_NAME, "different-name");

        assertFalse(register(combinedName, validDefinition()));
    }

    @Test
    void testRegisterNullMaterial() {
        assertTrue(register(FULL_NAME, definition(MOD_NAME, RESOURCE_NAME, null, List.of(TAG))));
    }
}
