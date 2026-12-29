package com.ikalagaming.graphics.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ikalagaming.graphics.lod.LodDag;

import org.joml.Quaterniond;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;

/** Tests for which worlds and instances {@link LodRenderer} goes through, without a GPU. */
class LodRendererTest {

    /** The plugin whose things are removed. */
    private static final String LEAVING = "leaving";

    /** Another plugin. */
    private static final String STAYING = "staying";

    /** The most error in pixels, which doesn't matter here. */
    private static final double THRESHOLD = 4;

    /** The renderer's state, with no device. */
    private final VulkanState state = new VulkanState();

    /** What is tested. */
    private LodRenderer renderer;

    /** Make a renderer whose buffers are on no GPU. */
    @BeforeEach
    void setUp() {
        try (MockedStatic<SharedBuffer> buffers = mockStatic(SharedBuffer.class)) {
            buffers.when(() -> SharedBuffer.allocateDeviceLocal(anyLong(), any(), anyInt()))
                    .thenAnswer(call -> new SharedBuffer());
            renderer = new LodRenderer(state);
        }
    }

    /**
     * Add an empty world.
     *
     * @param owner The plugin that owns it.
     * @return Its ID.
     */
    private long world(String owner) {
        return renderer.add(state, owner, dag(), List.of(), THRESHOLD, null);
    }

    /**
     * An empty DAG.
     *
     * @return The DAG.
     */
    private static LodDag dag() {
        final LodDag dag = mock(LodDag.class);
        when(dag.getOrigin()).thenReturn(new double[3]);
        when(dag.clusters()).thenReturn(List.of());
        return dag;
    }

    /**
     * Place a model.
     *
     * @param owner The plugin placing it.
     * @param model The model.
     */
    private void place(String owner, long model) {
        renderer.place(owner, model, new double[3], new Quaterniond(), 1);
    }

    /** A plugin's worlds and instances aren't gone through any more once it is unloaded. */
    @Test
    void aPluginsWorldsAndInstancesAreForgotten() {
        final long kept = world(STAYING);
        world(LEAVING);
        final long model = renderer.addModel(state, STAYING, dag(), List.of(), THRESHOLD, null);
        place(LEAVING, model);
        place(STAYING, model);
        assertEquals(3, renderer.snapshotWorlds().size());
        assertEquals(2, renderer.snapshotInstances().size());

        assertEquals(1, renderer.removeAllOwnedBy(LEAVING));

        assertEquals(
                List.of(kept, model),
                renderer.snapshotWorlds().stream().map(world -> world.id).sorted().toList());
        assertEquals(
                List.of(STAYING),
                renderer.snapshotInstances().stream().map(instance -> instance.owner).toList());
    }

    /** Removing a model takes its instances with it. */
    @Test
    void aRemovedModelsInstancesAreForgotten() {
        final long model = renderer.addModel(state, STAYING, dag(), List.of(), THRESHOLD, null);
        place(STAYING, model);
        assertEquals(1, renderer.snapshotInstances().size());

        assertTrue(renderer.remove(model, STAYING));

        assertEquals(List.of(), renderer.snapshotInstances());
        assertEquals(List.of(), renderer.snapshotWorlds());
    }
}
