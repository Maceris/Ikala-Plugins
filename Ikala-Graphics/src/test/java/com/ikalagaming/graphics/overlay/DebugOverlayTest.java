package com.ikalagaming.graphics.overlay;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.HeadlessUi;
import com.ikalagaming.graphics.ui.Column;
import com.ikalagaming.graphics.ui.Surface;
import com.ikalagaming.graphics.ui.UiManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Tests for showing and hiding the debug overlay. */
class DebugOverlayTest {

    /** A headless IkGui context, and the plugin context that owns the panel. */
    @RegisterExtension final HeadlessUi ui = HeadlessUi.create();

    /** The UI manager the plugin context shows surfaces in. */
    private final UiManager manager = GraphicsManager.getUiManager();

    /** The overlay. */
    private final DebugOverlay overlay = new DebugOverlay();

    /** Take what the test showed out of the shared manager. */
    @AfterEach
    void tearDown() {
        manager.removeAllOwnedBy(ui.owner());
        manager.tickWithoutGui();
    }

    /**
     * Update the overlay and run what it posted.
     *
     * @return The panel, or null if there is none.
     */
    private Surface update() {
        overlay.update(ui.owner());
        manager.tickWithoutGui();
        return manager.get(DebugOverlay.SURFACE_ID);
    }

    /**
     * A hidden panel isn't kept, as its nodes hold what plugins gave their sections, and showing it
     * again builds it from the sections there are then.
     */
    @Test
    void testHiddenPanelIsLetGoOf() {
        overlay.section("Other-Plugin", "other", "Other", 0, true)
                .line("line", () -> "text")
                .button("button", "Press", () -> {});
        overlay.setVisible(true);
        final Surface shown = update();
        assertNotNull(shown);
        assertNotNull(((Column) shown.getContent()).find("s0-1"));

        overlay.setVisible(false);
        assertNull(update());

        overlay.removeAllOwnedBy("Other-Plugin");
        overlay.setVisible(true);
        final Surface again = update();
        assertNotNull(again);
        assertNull(((Column) again.getContent()).find("s0-1"));
    }
}
