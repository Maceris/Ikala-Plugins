package com.ikalagaming.characters.editor;

import com.ikalagaming.characters.TestContent;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.view.PartAssembler;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The editor shows a seam cap only where the worn part across its seam is open, as a game's build
 * does, though it builds every part it offers. Built from the test content.
 *
 * @author Ches Burks
 */
class TestEditorCaps {
    /** A body part whose shoulder seam is open. */
    private static final Id GOLEM_ARM = Id.parse("test:part/body/golem_arm_l");

    /** Where the test content is written. */
    @TempDir Path folder;

    /**
     * The names of the cap meshes a look shows.
     *
     * @param look The look.
     * @param built What it shows.
     * @return The names.
     */
    private static List<String> caps(CharacterLook look, PreparedDesign built) {
        return look.worn(CharacterLook.NO_PREVIEW, 0).stream()
                .map(index -> built.character().parts().get(index).name())
                .filter(name -> name.contains(PartAssembler.CAP_INFIX))
                .toList();
    }

    /**
     * The whole mannequin shows no caps; a golem arm opens the torso's shoulder, which is capped.
     */
    @Test
    void testCapsFollowWornParts() throws IOException {
        CharacterRegistry registry = TestContent.load(folder);
        Design design = registry.get(Design.class, Id.parse("test:design/mannequin_male"));
        Map<Path, ImportedCharacter> files = new HashMap<>();
        PreparedDesign built = PreparedDesign.build(design, registry, files);
        CharacterLook look =
                new CharacterLook(
                        built.slots(),
                        List.of(),
                        built.plan().variants(),
                        built.channelNames(),
                        built.fills(),
                        built.optionParts(),
                        built.plan(),
                        built.formMeshes());
        look.setCapSeams(CharacterLook.capSeams(built.character(), built.plan()));
        Assertions.assertTrue(
                CharacterLook.capSeams(built.character(), built.plan()).stream()
                        .anyMatch(Objects::nonNull),
                "Some offered part has caps");
        Assertions.assertEquals(List.of(), caps(look, built));

        int slot = -1;
        int choice = -1;
        for (int s = 0; s < built.optionIds().size(); ++s) {
            int found = built.optionIds().get(s).indexOf(GOLEM_ARM);
            if (found >= 0) {
                slot = s;
                choice = found;
            }
        }
        Assertions.assertTrue(slot >= 0, "The golem arm is offered");
        look.choose(slot, choice);
        List<String> shown = caps(look, built);
        Assertions.assertTrue(
                shown.stream().anyMatch(name -> name.endsWith("_cap_shoulder.L")), shown::toString);
    }
}
