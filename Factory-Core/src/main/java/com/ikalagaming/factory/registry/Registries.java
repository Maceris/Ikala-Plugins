package com.ikalagaming.factory.registry;

import com.ikalagaming.content.MaterialRegistry;
import com.ikalagaming.content.TagRegistry;

import lombok.Getter;

/** All the definitions used for the game, like items, blocks, tags. */
@Getter
public class Registries {
    /** Stores all the tags. */
    private final TagRegistry tagRegistry;

    /** Stores all the materials. */
    private final MaterialRegistry materialRegistry;

    /** Stores all the item definitions. */
    private final ItemRegistry itemRegistry;

    /** Stores all the block definitions. */
    private final BlockRegistry blockRegistry;

    /** Stores all the machine definitions. */
    private final MachineRegistry machineRegistry;

    /** Stores all the crafting recipes. */
    private final RecipeRegistry recipeRegistry;

    /** Stores how creatures move, for navigation. */
    private final MovementRegistry movementRegistry;

    /** The kinds of creatures. */
    private final CreatureRegistry creatureRegistry;

    public Registries() {
        tagRegistry = new TagRegistry();
        materialRegistry = new MaterialRegistry(tagRegistry);
        itemRegistry = new ItemRegistry(tagRegistry, materialRegistry);
        blockRegistry = new BlockRegistry(tagRegistry, materialRegistry);
        machineRegistry = new MachineRegistry();
        recipeRegistry = new RecipeRegistry();
        movementRegistry = new MovementRegistry();
        creatureRegistry = new CreatureRegistry();
    }
}
