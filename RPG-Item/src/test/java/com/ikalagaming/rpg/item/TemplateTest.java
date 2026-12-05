package com.ikalagaming.rpg.item;

import com.ikalagaming.rpg.item.template.AccessoryTemplate;
import com.ikalagaming.rpg.item.template.ArmorTemplate;
import com.ikalagaming.rpg.item.template.WeaponTemplate;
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
 * Tests for the item template classes.
 *
 * @author Ches Burks
 */
class TemplateTest {

    /** The seed for the generated templates, which failure messages include. */
    private static final long SEED = 0x7E3D_5EEDL;

    /** Converts templates to and from JSON. */
    private static final Gson GSON = new Gson();

    /**
     * Every template kind: how to generate one, and the class to parse it back as.
     *
     * @return The generator, named after the kind, and the class.
     */
    static Stream<Arguments> templates() {
        return Stream.of(
                template("accessory", ItemGenerator::getAccessoryTemplate, AccessoryTemplate.class),
                template("armor", ItemGenerator::getArmorTemplate, ArmorTemplate.class),
                template("weapon", ItemGenerator::getWeaponTemplate, WeaponTemplate.class));
    }

    /**
     * One case for {@link #testTemplatePersistence(Supplier, Class)}.
     *
     * @param name The kind of template, for the test name.
     * @param generator Generates the template.
     * @param type The class to parse it back as.
     * @return The arguments.
     */
    private static Arguments template(
            String name, Supplier<? extends Item> generator, Class<?> type) {
        return Arguments.of(Named.of(name, generator), type);
    }

    /**
     * Generate a random template, then convert to and from JSON to make sure it can be stored in
     * the database properly.
     *
     * @param generator Generates the template.
     * @param type The class to parse it back as.
     */
    @ParameterizedTest
    @MethodSource("templates")
    void testTemplatePersistence(Supplier<? extends Item> generator, Class<?> type) {
        ItemGenerator.setSeed(TemplateTest.SEED);
        Item template = generator.get();
        Object parsed = TemplateTest.GSON.fromJson(TemplateTest.GSON.toJson(template), type);
        Assertions.assertEquals(template, parsed, () -> "Seed " + TemplateTest.SEED);
    }
}
