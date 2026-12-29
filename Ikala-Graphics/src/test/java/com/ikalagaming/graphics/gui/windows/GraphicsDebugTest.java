package com.ikalagaming.graphics.gui.windows;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mockStatic;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkBoolean;

import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.HashMap;
import java.util.Map;

/** Tests for the {@link GraphicsDebug} window. */
class GraphicsDebugTest {

    /** The benchmark's tooltip about keeping its world is on the checkbox that does it. */
    @Test
    void theKeepWorldTooltipIsOnItsCheckbox() {
        final Map<String, String> tooltips = new HashMap<>();
        final String[] last = {null};
        try (MockedStatic<GraphicsManager> graphics =
                        mockStatic(GraphicsManager.class, RETURNS_DEEP_STUBS);
                MockedStatic<IkGui> gui = mockStatic(IkGui.class)) {
            gui.when(() -> IkGui.checkbox(anyString(), any(IkBoolean.class)))
                    .thenAnswer(
                            call -> {
                                last[0] = call.getArgument(0);
                                return false;
                            });
            gui.when(() -> IkGui.checkbox(anyString(), anyBoolean()))
                    .thenAnswer(
                            call -> {
                                last[0] = call.getArgument(0);
                                return false;
                            });
            gui.when(() -> IkGui.setItemTooltip(anyString()))
                    .thenAnswer(call -> tooltips.put(last[0], call.getArgument(0)) == null);

            new GraphicsDebug().drawBenchmark();
        }

        final String tooltip = tooltips.get("Keep world");
        assertNotNull(tooltip, () -> "No tooltip on it, only on " + tooltips.keySet());
        assertTrue(tooltip.contains("Leave the world in place"), tooltip);
    }
}
