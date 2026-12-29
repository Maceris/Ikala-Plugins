package com.ikalagaming.graphics.vulkan;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import com.ikalagaming.graphics.bake.BakeSource;
import com.ikalagaming.graphics.bake.SectionBaker;
import com.ikalagaming.graphics.graph.Material;
import com.ikalagaming.graphics.graph.Model;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tests for what {@link SectionManager} does when baking a section goes wrong. */
class SectionManagerTest {

    /** The section's ID. */
    private static final long ID = 1;

    /** The bake the section shows. */
    private static final long GENERATION = 7;

    /**
     * A section whose meshes can't be baked again when it comes near is free to be tried again,
     * rather than waiting forever for the bake that failed, but not every frame without end.
     */
    @Test
    void aFailedRestoreIsTriedAgainAFewTimes() {
        // Its one placement has no mesh to put down, which fails the bake
        final SectionManager.Request request =
                new SectionManager.Request(
                        new Vector3d(),
                        new BakeSource[1],
                        new int[SectionBaker.FACE_KINDS],
                        new int[1],
                        new byte[1],
                        new byte[1],
                        new short[1]);
        final SectionManager.Section section = new SectionManager.Section(ID, "test");
        section.request = request;
        section.requested = GENERATION;
        section.current =
                new SectionManager.Version(
                        GENERATION,
                        new Vector3d(),
                        mock(Model.class),
                        null,
                        null,
                        List.of(),
                        Map.of(),
                        Set.of(),
                        0,
                        0,
                        false,
                        0,
                        null);
        final SectionManager manager = new SectionManager();
        manager.sections.put(ID, section);

        for (int tried = 1; tried <= SectionManager.MAX_RESTORE_TRIES; ++tried) {
            final int count = tried;
            manager.restoreLater(ID, section, Set.of(Material.Transparency.OPAQUE));
            await().until(() -> failures(manager, section) == count);
            assertEquals(count == SectionManager.MAX_RESTORE_TRIES, section.restoring);
        }
        assertTrue(section.restoring, "It would be baked again every frame");
    }

    /**
     * How often a section couldn't be restored.
     *
     * @param manager The manager, whose lock guards the section.
     * @param section The section.
     * @return The count.
     */
    private static int failures(SectionManager manager, SectionManager.Section section) {
        manager.lock.lock();
        try {
            return section.restoreFailures;
        } finally {
            manager.lock.unlock();
        }
    }
}
