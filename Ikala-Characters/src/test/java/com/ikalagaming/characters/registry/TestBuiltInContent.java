package com.ikalagaming.characters.registry;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.definition.Slider;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Checks the definitions that ship in the plugin.
 *
 * @author Ches Burks
 */
class TestBuiltInContent {

    /**
     * Every bone a body plan names: its slots', sockets', extension chains' and their colliders',
     * decals', bone groups', IK chains', look-at bones and its collision capsule's.
     *
     * @param plan The plan.
     * @return The bones' names.
     */
    private static Set<String> bonesNamed(BodyPlan plan) {
        Set<String> bones = new TreeSet<>();
        plan.slots().forEach(slot -> bones.addAll(slot.bones()));
        plan.sockets().forEach(socket -> bones.add(socket.bone()));
        for (BodyPlan.Extension chain : plan.extensions()) {
            bones.add(chain.root());
            bones.addAll(chain.bones());
            if (chain.spring() != null && chain.spring().colliders() != null) {
                chain.spring()
                        .colliders()
                        .forEach(
                                collider -> {
                                    bones.add(collider.from());
                                    bones.add(collider.to());
                                });
            }
        }
        plan.decals().forEach(decal -> bones.add(decal.bone()));
        plan.boneGroups().values().forEach(bones::addAll);
        if (plan.ik() != null) {
            plan.ik().feet().forEach(leg -> bones.addAll(leg.chain()));
            plan.ik().lookAt().forEach(look -> bones.add(look.bone()));
        }
        if (plan.collision() != null) {
            bones.addAll(plan.collision().capsuleFromBones());
        }
        return bones;
    }

    /**
     * The built-in definitions load with no problems at all, every bone the biped names is on its
     * rig, and the biped uses every slider.
     *
     * @throws Exception If they can't be read.
     */
    @Test
    void testLoadsCleanly() throws Exception {
        CharacterLoader.Result result = BuiltInContent.loadWith(List.of());
        Assertions.assertTrue(
                result.problems().isEmpty(),
                result.problems().stream()
                        .map(Problem::toString)
                        .collect(Collectors.joining("\n")));
        CharacterRegistry registry = result.registry();
        BodyPlan biped = registry.get(BodyPlan.class, Id.parse("ikala:biped"));
        Assertions.assertNotNull(biped);
        Rig rig = registry.get(Rig.class, biped.rig());
        Set<String> named = bonesNamed(biped);
        Assertions.assertFalse(named.isEmpty());
        Collection<String> missing = new TreeSet<>(named);
        rig.bones().forEach(bone -> missing.remove(bone.name()));
        Assertions.assertEquals(Set.of(), missing, "Bones the biped names that its rig lacks");
        Assertions.assertEquals(
                registry.all(Slider.class).size(),
                biped.matchingSliders(registry.all(Slider.class)).size());
    }
}
