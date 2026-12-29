package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** Tests what plugins run every frame and after every reading of the keys. */
class ContextTasksTest {

    /** Input tasks and frame tasks run apart, and one that fails doesn't stop the others. */
    @Test
    void tasksRunUntilRemoved() {
        final GraphicsContext context = new GraphicsContext("test", null);
        final List<String> ran = new ArrayList<>();
        final Runnable input = () -> ran.add("input");
        context.addInputTask(
                () -> {
                    throw new IllegalStateException("on purpose");
                });
        context.addInputTask(input);
        context.addFrameTask(() -> ran.add("frame"));
        context.runInputTasks();
        assertEquals(List.of("input"), ran);
        context.runFrameTasks();
        assertEquals(List.of("input", "frame"), ran);
        context.removeInputTask(input);
        context.runInputTasks();
        assertEquals(2, ran.size());
    }
}
