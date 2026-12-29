package com.ikalagaming.factory.quest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.ikalagaming.factory.crafting.Recipe;
import com.ikalagaming.factory.item.Item;
import com.ikalagaming.factory.item.ItemStack;

import org.junit.jupiter.api.Test;

import java.util.List;

/**
 * Tests for rewards.
 *
 * @author Ches Burks
 */
class TestReward {

    /** Each kind of reward has its own type and keeps what it was made from. */
    @Test
    void testRewards() {
        var stack = new ItemStack(new Item("lotomation:battery"), 5);
        var choices = List.of(stack, new ItemStack(new Item("lotomation:bar")));
        var script = "Game.shutDown();";
        var recipe = Recipe.builder().withTime(10).build();

        var choice = new RewardChoice(choices);
        assertEquals(RewardType.CHOICE, choice.type);
        assertEquals(choices, choice.getChoices());

        var command = new RewardCommand(script);
        assertEquals(RewardType.COMMAND, command.type);
        assertEquals(script, command.getScript());

        var item = new RewardItem(stack);
        assertEquals(RewardType.ITEM, item.type);
        assertEquals(stack, item.getItem());

        var unlock = new RewardRecipe(recipe);
        assertEquals(RewardType.RECIPE, unlock.type);
        assertEquals(recipe, unlock.getRecipe());
    }
}
