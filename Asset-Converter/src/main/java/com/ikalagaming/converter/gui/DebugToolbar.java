package com.ikalagaming.converter.gui;

import com.ikalagaming.converter.ConverterPlugin;
import com.ikalagaming.converter.music.MusicTool;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.WindowManager;
import com.ikalagaming.graphics.gui.component.Checkbox;
import com.ikalagaming.graphics.gui.component.MainToolbar;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.gui.windows.GraphicsDebug;
import com.ikalagaming.graphics.gui.windows.IkGuiDemo;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.launcher.events.Shutdown;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;

/** A menu bar at the top of the screen for debugging. */
public class DebugToolbar extends MainToolbar {
    private final WindowManager windowManager;
    private final Checkbox ikDemoWindow;
    private final Checkbox graphicsWindow;

    public DebugToolbar(@NonNull WindowManager windowManager) {
        this.windowManager = windowManager;

        var textIkDemo =
                SafeResourceLoader.getString(
                        "TOOLBAR_DEBUG_DEMO", ConverterPlugin.getResourceBundle());
        ikDemoWindow = new Checkbox(textIkDemo, windowManager.isVisible(IkGuiDemo.WINDOW_NAME));

        var textGraphics =
                SafeResourceLoader.getString(
                        "TOOLBAR_DEBUG_GRAPHICS_DEBUG", ConverterPlugin.getResourceBundle());
        graphicsWindow =
                new Checkbox(textGraphics, windowManager.isVisible(GraphicsDebug.WINDOW_NAME));
    }

    @Override
    public void draw(final int width, final int height) {
        if (IkGui.beginMainMenuBar()) {
            if (IkGui.beginMenu("Windows")) {
                ikDemoWindow.draw(width, height);
                graphicsWindow.draw(width, height);
                if (MusicTool.available() && IkGui.menuItem(MusicTool.LABEL)) {
                    MusicTool.open(windowManager);
                }
                IkGui.endMenu();
            }
            IkGui.pushStyleColor(ColorType.TEXT, Color.rgba(1f, 0.1f, 0.1f, 1.0f));
            if (IkGui.menuItem("Quit Editor")) {
                new Shutdown().fire();
            }
            IkGui.popStyleColor();

            IkGui.endMainMenuBar();
        }
    }

    @Override
    public boolean handleGuiInput(@NonNull Scene scene) {
        if (ikDemoWindow.checkResult()) {
            windowManager.setVisible(IkGuiDemo.WINDOW_NAME, ikDemoWindow.getState());
            return true;
        }
        if (graphicsWindow.checkResult()) {
            windowManager.setVisible(GraphicsDebug.WINDOW_NAME, graphicsWindow.getState());
            return true;
        }
        return false;
    }

    @Override
    public void updateValues(@NonNull Scene scene) {
        // Not required
    }
}
