package com.ikalagaming.characters.editor;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.characters.view.PartAssembler;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The editor shows a seam cap only where the worn part across its seam is open, as a game's build
 * does, though it builds every part it offers. Skipped when the asset editor's test content isn't
 * there.
 *
 * @author Ches Burks
 */
class TestEditorCaps {
    /** The test art's folder, relative to the plugin's folder. */
    private static final Path TEST_CONTENT =
            Path.of("../../Ikala-Asset-Editor/test_content/characters");

    /** The generated parts' folder, relative to the plugin's folder. */
    private static final Path GEN_CONTENT =
            Path.of("../../Ikala-Asset-Editor/test_content/characters_gen");

    /** The rig's reference body. */
    private static final Path REFERENCE = TEST_CONTENT.resolve("mannequin/male.glb");

    /** A body part whose shoulder seam is open. */
    private static final Id GOLEM_ARM = Id.parse("gen:part/body/golem_arm_l");

    /**
     * Load the built-in definitions, the test art's and the generated parts.
     *
     * @return The registry.
     * @throws IOException If the built-in definitions can't be read.
     */
    private static CharacterRegistry load() throws IOException {
        Assumptions.assumeTrue(Files.exists(REFERENCE), "No mannequin");
        Assumptions.assumeTrue(
                Files.exists(GEN_CONTENT.resolve("part/golem_arm_l.json")), "No generated parts");
        CharacterLoader.Result result =
                BuiltInContent.loadWith(
                        List.of(
                                new ContentSource("test", TEST_CONTENT, "test"),
                                new ContentSource("gen", GEN_CONTENT, "gen")));
        String errors =
                result.problems().stream()
                        .filter(p -> p.severity() == Problem.Severity.ERROR)
                        .map(Problem::toString)
                        .collect(Collectors.joining("\n"));
        Assertions.assertEquals("", errors);
        return result.registry();
    }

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
        CharacterRegistry registry = load();
        Design design = registry.get(Design.class, Id.parse("test:design/mannequin_male"));
        Map<Path, ImportedCharacter> files = new HashMap<>();
        PreparedDesign built = PreparedDesign.build(design, registry, REFERENCE, files);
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
                        .anyMatch(seam -> seam != null),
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
