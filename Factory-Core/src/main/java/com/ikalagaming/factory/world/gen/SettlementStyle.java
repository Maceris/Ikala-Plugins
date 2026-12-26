package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.gen.BuildingPlan.MaterialSet;
import com.ikalagaming.factory.world.gen.BuildingPlan.RoomKind;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How what people build looks in some biomes: what each material set and block is changed to, and
 * how roofs and floors are shaped. The plans stay the same, and so do their sizes across, so a
 * style never moves anything. See the Settlements design doc.
 *
 * @param id The data ID.
 * @param biomes The biomes it is for, by where the middle of a settlement or lone structure stands.
 * @param materials The material sets used in place of others, by the others' IDs.
 * @param blocks The names of the blocks used in place of others in templates, foundations and
 *     squares, by the others' names; each keeps the other's states.
 * @param roof The shape of its buildings' roofs, or null for each building's own.
 * @param raise How high its buildings stand on posts, in blocks, or -1 for each building's own.
 * @param kinds More kinds the buildings' rooms are chosen from.
 * @param weights How likely each of {@code kinds} is, on any storey.
 */
public record SettlementStyle(
        @NonNull String id,
        @NonNull Set<String> biomes,
        @NonNull Map<String, MaterialSet> materials,
        @NonNull Map<String, String> blocks,
        BuildingPlan.Roof roof,
        int raise,
        @NonNull List<RoomKind> kinds,
        double @NonNull [] weights) {

    /**
     * Check the style.
     *
     * @param id The data ID.
     * @param biomes The biomes it is for.
     * @param materials The material sets it changes.
     * @param blocks The blocks it changes.
     * @param roof The roofs' shape.
     * @param raise How high buildings are raised.
     * @param kinds More room kinds.
     * @param weights Their weights.
     */
    public SettlementStyle {
        biomes = Set.copyOf(biomes);
        materials = Map.copyOf(materials);
        blocks = Map.copyOf(blocks);
        kinds = List.copyOf(kinds);
        if (kinds.size() != weights.length) {
            throw new IllegalArgumentException("Each room kind needs a weight");
        }
        if (raise > BuildingPlan.MAX_RAISE) {
            throw new IllegalArgumentException(
                    "raise must be from 0 to " + BuildingPlan.MAX_RAISE);
        }
        for (MaterialSet set : materials.values()) {
            if (raise > 0 && set.get(MaterialSet.STEPS) == null) {
                throw new IllegalArgumentException(
                        "Raised buildings need steps, which " + set.id() + " has none of");
            }
        }
    }

    /**
     * Structures in this style. Structures that appear in several places come out the same one.
     *
     * @param structures The structures.
     * @return Each one's copy in this style, by the structure itself.
     */
    public Map<Structure, Structure> apply(@NonNull List<Structure> structures) {
        final Map<Structure, Structure> out = new IdentityHashMap<>();
        structures.forEach(structure -> styled(structure, out));
        return out;
    }

    /**
     * A structure in this style.
     *
     * @param structure The structure.
     * @param done The ones done so far, which it is added to.
     * @return Its copy.
     */
    private Structure styled(Structure structure, Map<Structure, Structure> done) {
        final Structure before = done.get(structure);
        if (before != null) {
            return before;
        }
        Structure out = structure.withFoundation(styled(structure.foundation()));
        if (structure.template() != null) {
            out = out.withTemplate(styled(structure.template()));
        } else if (structure.building() != null) {
            out = out.withBuilding(styled(structure.building()));
        } else if (structure.group() != null) {
            final StructureGroup group = structure.group();
            out =
                    out.withGroup(
                            group.withCenter(
                                            group.center() == null
                                                    ? null
                                                    : styled(group.center(), done))
                                    .withAlways(styled(group.always(), done))
                                    .withPieces(styled(group.pieces(), done))
                                    .withSteps(styled(group.steps())));
        } else {
            final StructureVillage village = structure.village();
            out =
                    out.withVillage(
                            village.withCenter(styled(village.center(), done))
                                    .withAround(styled(village.around(), done))
                                    .withHouses(styled(village.houses(), done))
                                    .withCore(styled(village.core(), done))
                                    .withOutskirts(styled(village.outskirts(), done))
                                    .withSquare(styled(village.square()))
                                    .withSquareSteps(styled(village.squareSteps()))
                                    .withWorks(styled(village.works())));
        }
        done.put(structure, out);
        return out;
    }

    /**
     * Structures in this style, in the same order.
     *
     * @param structures The structures.
     * @param done The ones done so far, which they are added to.
     * @return Their copies.
     */
    private List<Structure> styled(List<Structure> structures, Map<Structure, Structure> done) {
        return structures.stream().map(structure -> styled(structure, done)).toList();
    }

    /**
     * A block in this style, with the same states.
     *
     * @param block The block, or null.
     * @return What it is changed to, or the block itself.
     */
    private Block styled(Block block) {
        final String name = block == null ? null : blocks.get(block.getName());
        return name == null ? block : new Block(name, block.getData());
    }

    /**
     * Lanes' works in this style.
     *
     * @param works The works, or null.
     * @return Their copy.
     */
    private LaneWorks styled(LaneWorks works) {
        return works == null
                ? null
                : new LaneWorks(
                        styled(works.steps()),
                        styled(works.fill()),
                        styled(works.deck()),
                        styled(works.railing()),
                        works.maxBridge(),
                        works.maxCut());
    }

    /**
     * A template in this style.
     *
     * @param template The template.
     * @return Its copy.
     */
    private Template styled(Template template) {
        final Block[] cells = template.cells().clone();
        for (int i = 0; i < cells.length; ++i) {
            cells[i] = styled(cells[i]);
        }
        return new Template(
                template.id(),
                template.sizeX(),
                template.sizeY(),
                template.sizeZ(),
                template.ground(),
                cells,
                template.anchors());
    }

    /**
     * A building in this style.
     *
     * @param plan The building.
     * @return Its copy.
     */
    private BuildingPlan styled(BuildingPlan plan) {
        final MaterialSet set = materials.getOrDefault(plan.materials().id(), plan.materials());
        // One whose materials the style leaves alone may have no steps to be raised with
        final boolean raised = raise >= 0 && (raise == 0 || set.get(MaterialSet.STEPS) != null);
        BuildingPlan out =
                raised
                        ? plan.withRaise(0).withMaterials(set).withRaise(raise)
                        : plan.withMaterials(set);
        if (roof != null) {
            out = out.withRoof(roof);
        }
        if (kinds.isEmpty() || plan.kinds().isEmpty()) {
            return out;
        }
        final List<RoomKind> all = new ArrayList<>(plan.kinds());
        all.addAll(kinds);
        return out.withRooms(all, joined(plan.weights()), joined(plan.upperWeights()));
    }

    /**
     * A building's room weights with this style's own after them.
     *
     * @param before The building's.
     * @return All of them.
     */
    private double[] joined(double[] before) {
        final double[] out = Arrays.copyOf(before, before.length + weights.length);
        System.arraycopy(weights, 0, out, before.length, weights.length);
        return out;
    }
}
