package com.ikalagaming.factory.world;

import com.ikalagaming.factory.sim.BlockShape;

import lombok.NonNull;

import java.util.List;

/**
 * Defines a block.
 *
 * @param modName The name of the mod the item belongs to, used for the fully qualified name.
 * @param blockName The name of the block, at least unique within the mod.
 * @param material The material that the block is primarily composed of. May be null if we don't
 *     care or can't reasonably define that.
 * @param tags The tags that are applied to the block by default.
 * @param shape What of it stops movement, as it is facing north; see {@link BlockShapes} for other
 *     facings.
 * @param medium What fills the rest of its cell.
 * @param breaking How it is broken.
 */
public record BlockDefinition(
        @NonNull String modName,
        @NonNull String blockName,
        String material,
        @NonNull List<String> tags,
        @NonNull BlockShape shape,
        @NonNull Medium medium,
        @NonNull BreakRule breaking) {

    /**
     * Defines a block broken the default way.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     * @param shape What of it stops movement, as it is facing north.
     * @param medium What fills the rest of its cell.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags,
            @NonNull BlockShape shape,
            @NonNull Medium medium) {
        this(modName, blockName, material, tags, shape, medium, BreakRule.DEFAULT);
    }

    /**
     * Defines a solid block.
     *
     * @param modName The name of the mod the item belongs to.
     * @param blockName The name of the block.
     * @param material The material the block is mostly made of, or null.
     * @param tags The tags that are applied to the block by default.
     */
    public BlockDefinition(
            @NonNull String modName,
            @NonNull String blockName,
            String material,
            @NonNull List<String> tags) {
        this(modName, blockName, material, tags, BlockShape.FULL, Medium.AIR);
    }
}
