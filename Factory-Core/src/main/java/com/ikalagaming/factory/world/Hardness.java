package com.ikalagaming.factory.world;

import com.ikalagaming.factory.registry.Registries;
import com.ikalagaming.factory.sim.GameMode;

import lombok.NonNull;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * How long each block takes a player to break, the same on the server and on clients, which predict
 * it. Players break with bare hands until there are tools. Immutable.
 */
public final class Hardness {

    /** The tag of blocks no survival player can break. */
    public static final String INDESTRUCTIBLE_TAG = "indestructible";

    /** Each block's rule, by full name. */
    private final Map<String, BreakRule> rules;

    /** Blocks survival players can't break. */
    private final Set<String> indestructible;

    /**
     * Times from block rules.
     *
     * @param rules Each breakable block's rule, by full name; others can't be broken.
     * @param indestructible Blocks only creative players can break.
     */
    public Hardness(@NonNull Map<String, BreakRule> rules, @NonNull Set<String> indestructible) {
        this.rules = Map.copyOf(rules);
        this.indestructible = Set.copyOf(indestructible);
    }

    /**
     * The times for loaded definitions: every block by its break rule, and those tagged {@value
     * #INDESTRUCTIBLE_TAG} only in creative.
     *
     * @param registries The definitions.
     * @return The times.
     */
    public static Hardness of(@NonNull Registries registries) {
        final Map<String, BreakRule> rules = new HashMap<>();
        final Set<String> unbreakable = new HashSet<>();
        final var blocks = registries.getBlockRegistry();
        for (String name : blocks.getNames()) {
            final BlockDefinition definition = blocks.find(name).orElseThrow();
            rules.put(name, definition.breaking());
            if (blocks.blockHasTag(definition, INDESTRUCTIBLE_TAG)) {
                unbreakable.add(name);
            }
        }
        return new Hardness(rules, unbreakable);
    }

    /**
     * How long a player takes to break a block with bare hands.
     *
     * @param block The block's full name.
     * @param gameMode The player's game mode.
     * @return The time in milliseconds, 0 for at once (anything breakable in creative), or {@link
     *     BreakRule#CANNOT}.
     */
    public long millis(@NonNull String block, @NonNull GameMode gameMode) {
        final BreakRule rule = rules.get(block);
        if (rule == null || gameMode == GameMode.SPECTATOR) {
            return BreakRule.CANNOT;
        }
        if (gameMode == GameMode.CREATIVE) {
            return 0;
        }
        return indestructible.contains(block) ? BreakRule.CANNOT : rule.handMillis();
    }
}
