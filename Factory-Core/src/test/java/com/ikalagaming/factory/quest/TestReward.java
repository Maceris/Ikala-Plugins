package com.ikalagaming.factory.quest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.factory.crafting.IngredientPower;
import com.ikalagaming.factory.crafting.InputItem;
import com.ikalagaming.factory.crafting.Recipe;
import com.ikalagaming.factory.item.Item;
import com.ikalagaming.factory.item.ItemStack;
import com.ikalagaming.factory.kvt.KVT;
import com.ikalagaming.factory.kvt.Node;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Tests for rewards.
 *
 * @author Ches Burks
 */
class TestReward {

    /**
     * Each kind of reward, with what it was made from and what it gives back.
     *
     * @return The type expected, the reward, what it was given and what it holds.
     */
    static Stream<Arguments> rewards() {
        var choices =
                List.of(
                        new ItemStack(new Item("lotomation:foo"), 10),
                        new ItemStack(new Item("lotomation:bar")));
        var choice = new RewardChoice(choices);

        var script = "Game.shutDown();";
        var command = new RewardCommand(script);

        KVT kvt = new Node();
        kvt.addLong("charge", 1000);
        var battery =
                new ItemStack(
                        Item.builder()
                                .name("lotomation:battery")
                                .material("iron")
                                .tags(Set.of("chargeable", "electronic"))
                                .kvt(kvt)
                                .build(),
                        5);
        var item = new RewardItem(battery);

        var recipe =
                Recipe.builder()
                        .withInput(new InputItem(new ItemStack(new Item("lotomation:coal"))))
                        .withOutput(new IngredientPower(50))
                        .withTime(10)
                        .build();
        var unlock = new RewardRecipe(recipe);

        return Stream.of(
                Arguments.of(RewardType.CHOICE, choice, choices, choice.getChoices()),
                Arguments.of(RewardType.COMMAND, command, script, command.getScript()),
                Arguments.of(RewardType.ITEM, item, battery, item.getItem()),
                Arguments.of(RewardType.RECIPE, unlock, recipe, unlock.getRecipe()));
    }

    /**
     * A reward has its type and keeps what it was made from.
     *
     * @param type The type expected.
     * @param reward The reward.
     * @param given What it was made from.
     * @param kept What it holds.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("rewards")
    void testRewardKeepsWhatItIsGiven(RewardType type, Reward reward, Object given, Object kept) {
        assertEquals(type, reward.type);
        assertEquals(given, kept);
    }
}
