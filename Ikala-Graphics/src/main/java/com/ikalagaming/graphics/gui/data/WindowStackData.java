package com.ikalagaming.graphics.gui.data;

import com.ikalagaming.graphics.gui.util.RectFloat;

/** Information stored for each window in the begin stack, so it can be restored when it ends. */
public class WindowStackData {
    public Window window;
    public final LastItemData parentLastItemDataBackup;

    /** For a combo's popup, where the preview of the combo goes. */
    public final RectFloat parentLastComboPreviewRect;

    public final ErrorRecoveryState stackSizesInBegin;
    public boolean disabledOverrideReenable;
    public float disabledOverrideReenableBackup;

    public WindowStackData(Window window) {
        this.window = window;
        parentLastItemDataBackup = new LastItemData();
        parentLastComboPreviewRect = new RectFloat(0, 0, 0, 0);
        stackSizesInBegin = new ErrorRecoveryState();
        disabledOverrideReenable = false;
        disabledOverrideReenableBackup = 0.0f;
    }
}
