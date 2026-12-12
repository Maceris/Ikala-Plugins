package com.ikalagaming.factory.registry;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.factory.crafting.InputItem;
import com.ikalagaming.factory.crafting.OutputItem;
import com.ikalagaming.factory.crafting.Recipe;
import com.ikalagaming.factory.item.Item;
import com.ikalagaming.factory.item.ItemStack;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class TestRecipeRegistry {
    private RecipeRegistry registry;

    private Recipe expectedRecipe;

    private Recipe secondRecipe;

    @BeforeEach
    void setup() {
        var input = new InputItem(new ItemStack(new Item("lotomation:steel")));
        var output = new OutputItem(new ItemStack(new Item("lotomation:sword")));
        var secondInput = new InputItem(new ItemStack(new Item("lotomation:titanium")));

        registry = new RecipeRegistry();

        expectedRecipe = Recipe.builder().withInput(input).withOutput(output).withTime(60).build();
        secondRecipe =
                Recipe.builder()
                        .withInput(input)
                        .and(secondInput)
                        .withOutput(output)
                        .withTime(60)
                        .build();
    }

    @Test
    void testAdd() {
        var machine = "lotomation:forge";

        registry.add(machine, expectedRecipe);

        var maybeList = registry.find(machine);
        assertTrue(maybeList.isPresent());
        assertTrue(maybeList.get().contains(expectedRecipe));
    }

    @Test
    void testAddDuplicate() {
        var machine = "lotomation:forge";

        registry.add(machine, expectedRecipe);
        registry.add(machine, expectedRecipe);

        var maybeList = registry.find(machine);
        assertTrue(maybeList.isPresent());
        assertTrue(maybeList.get().contains(expectedRecipe));
        assertEquals(1, maybeList.get().size());
    }

    @Test
    void testAddList() {
        var machine1 = "lotomation:forge";
        var machine2 = "lotomation:furnace";
        var machine3 = "lotomation:tool_forge";
        var machines = List.of(machine1, machine2, machine3);

        registry.add(machines, expectedRecipe);

        assertTrue(registry.containsKey(machine1));
        assertTrue(registry.containsKey(machine2));
        assertTrue(registry.containsKey(machine3));
        assertTrue(registry.find(machine1).isPresent());
        assertTrue(registry.find(machine2).isPresent());
        assertTrue(registry.find(machine3).isPresent());
        assertEquals(expectedRecipe, registry.find(machine1).get().getFirst());
        assertEquals(expectedRecipe, registry.find(machine2).get().getFirst());
        assertEquals(expectedRecipe, registry.find(machine3).get().getFirst());
    }

    @Test
    void testAddListDuplicate() {
        var machine = "lotomation:forge";
        var machines = List.of(machine, machine);

        registry.add(machines, expectedRecipe);

        var maybeList = registry.find(machine);
        assertTrue(maybeList.isPresent());
        assertTrue(maybeList.get().contains(expectedRecipe));
        assertEquals(1, maybeList.get().size());
    }

    @Test
    void testAddListNull() {
        var machine = "lotomation:forge";
        List<String> machines = new ArrayList<>();
        machines.add(null);
        machines.add(machine);

        registry.add(machines, expectedRecipe);

        assertTrue(registry.containsKey(machine));
        assertTrue(registry.find(machine).isPresent());
        assertEquals(expectedRecipe, registry.find(machine).get().getFirst());
    }

    @Test
    void testContainsKey() {
        var machine = "lotomation:forge";

        registry.add(machine, expectedRecipe);

        assertTrue(registry.containsKey(machine));
        assertFalse(registry.containsKey("lotomation:furnace"));
    }

    @Test
    void testFind() {
        var machine = "lotomation:forge";

        registry.add(machine, expectedRecipe);

        assertTrue(registry.find(machine).isPresent());
        assertFalse(registry.find(machine).get().contains(secondRecipe));
        assertEquals(expectedRecipe, registry.find(machine).get().getFirst());

        var missing = registry.find("lotomation:crusher");
        assertNotNull(missing);
        assertFalse(missing.isPresent());
    }

    @Test
    void testGetNames() {
        var machine1 = "lotomation:forge";
        var machine2 = "lotomation:furnace";
        var machine3 = "lotomation:tool_forge";
        var machines = List.of(machine1, machine2, machine3);

        registry.add(machines, expectedRecipe);
        registry.add(machines, secondRecipe);

        var result = registry.getNames();

        assertNotNull(result);
        assertEquals(3, result.size());
        assertTrue(result.contains(machine1));
        assertTrue(result.contains(machine2));
        assertTrue(result.contains(machine3));
    }

    @Test
    void testGetValues() {
        var machine1 = "lotomation:forge";
        var machine2 = "lotomation:furnace";
        var machine3 = "lotomation:tool_forge";
        var machines = List.of(machine1, machine2, machine3);

        registry.add(machines, expectedRecipe);
        registry.add(machine3, secondRecipe);

        var result = registry.getValues();

        assertNotNull(result);
        assertEquals(2, result.size());
        assertTrue(result.contains(expectedRecipe));
        assertTrue(result.contains(secondRecipe));
    }
}
