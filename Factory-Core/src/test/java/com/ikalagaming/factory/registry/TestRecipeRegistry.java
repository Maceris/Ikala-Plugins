package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.factory.crafting.Recipe;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

class TestRecipeRegistry {
    private static final String FORGE = "lotomation:forge";
    private static final String FURNACE = "lotomation:furnace";
    private static final String TOOL_FORGE = "lotomation:tool_forge";
    private static final List<String> MACHINES = List.of(FORGE, FURNACE, TOOL_FORGE);

    private final RecipeRegistry registry = new RecipeRegistry();

    private final Recipe recipe = Recipe.builder().withTime(60).build();

    private final Recipe secondRecipe = Recipe.builder().withTime(30).build();

    @Test
    void testAddDuplicate() {
        registry.add(FORGE, recipe);
        registry.add(FORGE, recipe);

        assertEquals(Optional.of(List.of(recipe)), registry.find(FORGE));
    }

    @Test
    void testAddList() {
        registry.add(MACHINES, recipe);

        for (String machine : MACHINES) {
            assertTrue(registry.containsKey(machine), machine);
            assertEquals(Optional.of(List.of(recipe)), registry.find(machine), machine);
        }
    }

    /** Null and repeated names in a list are skipped. */
    @Test
    void testAddListNullAndDuplicate() {
        registry.add(Arrays.asList(null, FORGE, FORGE), recipe);

        assertEquals(List.of(FORGE), registry.getNames());
        assertEquals(Optional.of(List.of(recipe)), registry.find(FORGE));
    }

    @Test
    void testContainsKey() {
        registry.add(FORGE, recipe);

        assertTrue(registry.containsKey(FORGE));
        assertFalse(registry.containsKey(FURNACE));
    }

    /** A machine's recipes come back in the order they were added, and no other machine's. */
    @Test
    void testFind() {
        registry.add(FORGE, recipe);
        registry.add(FURNACE, secondRecipe);
        registry.add(FURNACE, recipe);

        assertEquals(Optional.of(List.of(recipe)), registry.find(FORGE));
        assertEquals(Optional.of(List.of(secondRecipe, recipe)), registry.find(FURNACE));
        assertEquals(Optional.empty(), registry.find("lotomation:crusher"));
    }

    @Test
    void testGetNames() {
        registry.add(MACHINES, recipe);
        registry.add(MACHINES, secondRecipe);

        var result = registry.getNames();

        assertEquals(3, result.size());
        assertEquals(Set.copyOf(MACHINES), Set.copyOf(result));
    }

    @Test
    void testGetValues() {
        registry.add(MACHINES, recipe);
        registry.add(TOOL_FORGE, secondRecipe);

        var result = registry.getValues();

        assertEquals(2, result.size());
        assertEquals(Set.of(recipe, secondRecipe), Set.copyOf(result));
    }
}
