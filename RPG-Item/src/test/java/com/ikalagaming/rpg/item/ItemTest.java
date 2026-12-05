package com.ikalagaming.rpg.item;

import com.ikalagaming.rpg.item.testing.ItemGenerator;

import com.google.gson.Gson;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Tests for the item classes.
 *
 * @author Ches Burks
 */
class ItemTest {

    /** The seed for the generated items, which failure messages include. */
    private static final long SEED = 0x17E4_5EEDL;

    /** Converts items to and from JSON. */
    private static final Gson GSON = new Gson();

    /**
     * Every item kind: how to generate one, and the class to parse it back as.
     *
     * @return The generator, named after the kind, and the class.
     */
    static Stream<Arguments> items() {
        return Stream.of(
                item("accessory", ItemGenerator::getAccessory, Accessory.class),
                item("armor", ItemGenerator::getArmor, Armor.class),
                item("consumable", ItemGenerator::getConsumable, Consumable.class),
                item("junk", ItemGenerator::getJunk, Junk.class),
                item("material", ItemGenerator::getMaterial, Material.class),
                item("quest", ItemGenerator::getQuest, Quest.class),
                item("weapon", ItemGenerator::getWeapon, Weapon.class));
    }

    /**
     * One case for {@link #testPersistence(Supplier, Class)}.
     *
     * @param name The kind of item, for the test name.
     * @param generator Generates the item.
     * @param type The class to parse it back as.
     * @return The arguments.
     */
    private static Arguments item(String name, Supplier<? extends Item> generator, Class<?> type) {
        return Arguments.of(Named.of(name, generator), type);
    }

    /**
     * Generate a random item, then convert to and from JSON to make sure it can be stored in the
     * database properly.
     *
     * @param generator Generates the item.
     * @param type The class to parse it back as.
     */
    @ParameterizedTest
    @MethodSource("items")
    void testPersistence(Supplier<? extends Item> generator, Class<?> type) {
        ItemGenerator.setSeed(ItemTest.SEED);
        Item item = generator.get();
        Object parsed = ItemTest.GSON.fromJson(ItemTest.GSON.toJson(item), type);
        Assertions.assertEquals(item, parsed, () -> "Seed " + ItemTest.SEED);
    }
}
