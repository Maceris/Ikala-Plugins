package com.ikalagaming.factory.item;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.factory.crafting.InputItem;
import com.ikalagaming.factory.crafting.ItemMatchCondition;

import org.junit.jupiter.api.Test;

import java.util.Set;

class TestItemMatchCondition {
    private static final String DAMAGE = "damage";

    /** What the recipe asks for. */
    private final Item wanted =
            new Item("lotomation:sword", "steel", Set.of("weapon", "tool"), damage(100));

    /** An item that has nothing in common with the one wanted. */
    private final Item other =
            new Item("lotomation:gold_bar", "gold", Set.of("shiny", "metal"), damage(99));

    private static Node damage(int damage) {
        final Node kvt = new Node();
        kvt.addInteger(DAMAGE, damage);
        return kvt;
    }

    /**
     * Whether an item matches an ingredient.
     *
     * @param condition The condition to check with.
     * @param ingredient The item the recipe asks for.
     * @param actual The item there is.
     * @return Whether they match.
     */
    private static boolean matches(ItemMatchCondition condition, Item ingredient, Item actual) {
        return condition.matches(new InputItem(new ItemStack(ingredient)), new ItemStack(actual));
    }

    /**
     * Whether an item matches {@link #wanted}.
     *
     * @param condition The condition to check with.
     * @param actual The item there is.
     * @return Whether they match.
     */
    private boolean matches(ItemMatchCondition condition, Item actual) {
        return matches(condition, wanted, actual);
    }

    @Test
    void testExactMatch() {
        var exact = ItemMatchCondition.EXACT;

        assertTrue(matches(exact, wanted.toBuilder().build()));
        assertFalse(matches(exact, wanted.toBuilder().name(other.getName()).build()));
        assertFalse(matches(exact, wanted.toBuilder().material(other.getMaterial()).build()));
        assertFalse(matches(exact, wanted.toBuilder().tags(other.getTags()).build()));
        assertFalse(matches(exact, wanted.toBuilder().kvt(other.getKvt()).build()));
    }

    /** What the ingredient has must match, and may have more tags and data. */
    @Test
    void testMatchDefault() {
        var byDefault = ItemMatchCondition.DEFAULT;
        var moreData = damage(100);
        moreData.addInteger("age", 3);

        assertTrue(matches(byDefault, wanted.toBuilder().build()));
        assertTrue(
                matches(
                        byDefault,
                        wanted.toBuilder()
                                .tags(Set.of("weapon", "tool", "burning"))
                                .kvt(moreData)
                                .build()));
        assertFalse(matches(byDefault, wanted.toBuilder().name(other.getName()).build()));
        assertFalse(matches(byDefault, wanted.toBuilder().material(other.getMaterial()).build()));
        assertFalse(matches(byDefault, wanted.toBuilder().tags(Set.of("weapon")).build()));
        assertFalse(matches(byDefault, wanted.toBuilder().kvt(other.getKvt()).build()));
        assertFalse(matches(byDefault, wanted.toBuilder().kvt(new Node()).build()));
        assertFalse(matches(byDefault, wanted.toBuilder().kvt(null).build()));
    }

    /** More data is fine inside a node too, but what the ingredient has there must match. */
    @Test
    void testMatchDefaultNestedData() {
        var byDefault = ItemMatchCondition.DEFAULT;
        var nested = wanted.toBuilder().kvt(nodeOf(damage(5))).build();
        var moreData = damage(5);
        moreData.addInteger("age", 3);

        assertTrue(matches(byDefault, nested, nested.toBuilder().kvt(nodeOf(moreData)).build()));
        assertFalse(matches(byDefault, nested, nested.toBuilder().kvt(nodeOf(damage(6))).build()));
    }

    private static Node nodeOf(Node child) {
        var parent = new Node();
        parent.addNode("stats", child);
        return parent;
    }

    /** What the ingredient leaves out can be anything. */
    @Test
    void testMatchDefaultOnlyName() {
        var onlyName = new Item(wanted.getName());

        assertTrue(matches(ItemMatchCondition.DEFAULT, onlyName, wanted));
        assertFalse(matches(ItemMatchCondition.DEFAULT, onlyName, other));
    }

    @Test
    void testMatchAllTags() {
        var allTags = ItemMatchCondition.MATCH_ALL_TAGS;

        assertTrue(matches(allTags, wanted));
        assertTrue(matches(allTags, other.toBuilder().tags(wanted.getTags()).build()));
        assertFalse(matches(allTags, wanted.toBuilder().tags(Set.of("burning", "weapon")).build()));
    }

    @Test
    void testMatchAnyTags() {
        var anyTags = ItemMatchCondition.MATCH_ANY_TAGS;

        assertTrue(matches(anyTags, wanted));
        assertTrue(matches(anyTags, other.toBuilder().tags(Set.of("burning", "weapon")).build()));
        assertFalse(
                matches(anyTags, wanted.toBuilder().tags(Set.of("burning", "weapon2")).build()));
    }

    @Test
    void testMatchMaterial() {
        var material = ItemMatchCondition.MATCH_MATERIAL;

        assertTrue(matches(material, wanted));
        assertTrue(matches(material, other.toBuilder().material(wanted.getMaterial()).build()));
        assertFalse(matches(material, wanted.toBuilder().material(other.getMaterial()).build()));
    }

    @Test
    void testMatchName() {
        var name = ItemMatchCondition.MATCH_NAME;

        assertTrue(matches(name, wanted));
        assertTrue(matches(name, other.toBuilder().name(wanted.getName()).build()));
        assertFalse(matches(name, wanted.toBuilder().name(other.getName()).build()));
    }
}
