package com.ikalagaming.converter.workbench;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ikalagaming.converter.scene.ScenePlacement;
import com.ikalagaming.graphics.TextureHandle;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/** Tests for what {@link WorkbenchScenes} does after a scene that couldn't be shown. */
class WorkbenchScenesTest {

    /** A folder without the model. */
    @TempDir Path folder;

    /**
     * Set a field a mock leaves empty.
     *
     * @param workbench The mock.
     * @param name The field.
     * @param value The value.
     * @throws ReflectiveOperationException If there is no such field.
     */
    private static void set(Workbench workbench, String name, Object value)
            throws ReflectiveOperationException {
        final Field field = Workbench.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(workbench, value);
    }

    /**
     * A texture graph's maps go on the model asked for or on nothing: if that model can't be read,
     * the scene shown next doesn't get them.
     *
     * @throws ReflectiveOperationException If the workbench's fields changed.
     */
    @Test
    void aFailedModelsMapsDontGoOnTheNextScene() throws ReflectiveOperationException {
        final Workbench workbench = mock(Workbench.class, RETURNS_DEEP_STUBS);
        // Everything runs at once, on this thread
        final ExecutorService loader = mock(ExecutorService.class);
        doAnswer(
                        call -> {
                            call.<Runnable>getArgument(0).run();
                            return null;
                        })
                .when(loader)
                .execute(any());
        doAnswer(
                        call -> {
                            call.<Runnable>getArgument(0).run();
                            return null;
                        })
                .when(workbench)
                .post(any());
        set(workbench, "loader", loader);
        set(workbench, "requests", new AtomicInteger());
        set(workbench, "showing", true);
        final SceneView view = workbench.getSceneView();
        when(view.getPlacement()).thenReturn(null);
        final WorkbenchScenes scenes = new WorkbenchScenes(workbench);
        final TextureHandle color = mock(TextureHandle.class);

        final AtomicInteger shown = new AtomicInteger();
        try (MockedStatic<ScenePlacement> placements = mockStatic(ScenePlacement.class)) {
            final ScenePlacement next = mock(ScenePlacement.class);
            placements.when(() -> ScenePlacement.prepare(any(), any())).thenReturn(next);

            scenes.wearGraphModel(folder.resolve("missing.obj"), color, null, null);
            verify(workbench).failed(anyInt(), contains("missing.obj"));
            verify(view, never()).show(any());

            // What it would show isn't looked at
            scenes.showModelScene(() -> null, false, shown::incrementAndGet);
            verify(view).show(next);
        }

        assertEquals(1, shown.get(), "The next scene's own follow-up didn't run");
        verify(view, never()).wearTextures(any(), any(), any());
    }
}
