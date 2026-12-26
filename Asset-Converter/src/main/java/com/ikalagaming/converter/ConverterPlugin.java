package com.ikalagaming.converter;

import com.ikalagaming.converter.gui.DebugToolbar;
import com.ikalagaming.converter.gui.window.LodPrototype;
import com.ikalagaming.converter.gui.window.MainMenu;
import com.ikalagaming.converter.music.MusicTool;
import com.ikalagaming.converter.workbench.ContainerViewer;
import com.ikalagaming.converter.workbench.Workbench;
import com.ikalagaming.event.Listener;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.UI;
import com.ikalagaming.graphics.gui.WindowManager;
import com.ikalagaming.graphics.gui.windows.GraphicsDebug;
import com.ikalagaming.graphics.gui.windows.IkGuiDemo;
import com.ikalagaming.graphics.ui.script.StartupScripts;
import com.ikalagaming.localization.Localization;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.scripting.HostClass;
import com.ikalagaming.scripting.ScriptLaunch;
import com.ikalagaming.scripting.ScriptManager;

import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.*;

/** Used for asset conversion for the graphics plugin. */
@Slf4j
public class ConverterPlugin extends Plugin {
    /** The name of this plugin. */
    public static final String PLUGIN_NAME = "Asset-Converter";

    /**
     * The resource bundle for the Graphics plugin.
     *
     * @return The bundle.
     * @param resourceBundle The new bundle to use.
     */
    @Getter @Setter private static ResourceBundle resourceBundle;

    @Getter private WindowManager guiManager;

    private Set<Listener> listeners;

    /** The level of detail prototype tool, while enabled. */
    private LodPrototype lodPrototype;

    /**
     * The startup property naming a script to run once the plugin is enabled, for checks and
     * captures that drive the editor as a user would (see {@link ConverterScripts}).
     */
    private static final String SCRIPT_PROPERTY = "ikala.test.script";

    /** The startup property whose text the startup script gets as its global {@code args}. */
    private static final String SCRIPT_ARGS_PROPERTY = "ikala.test.scriptArgs";

    /**
     * The asset workbench, while enabled. Render thread.
     *
     * @return The workbench, or null.
     */
    @Getter private Workbench workbench;

    @Override
    public Set<Listener> getListeners() {
        if (null == this.listeners) {
            this.listeners = Collections.synchronizedSet(new HashSet<>());
        }
        return this.listeners;
    }

    @Override
    public String getName() {
        return ConverterPlugin.PLUGIN_NAME;
    }

    @Override
    public boolean onLoad() {
        try {
            setResourceBundle(
                    ResourceBundle.getBundle(
                            "com.ikalagaming.converter.strings", Localization.getLocale()));
        } catch (MissingResourceException missingResource) {
            // don't localize this since it would fail anyway
            log.warn("Locale not found for Asset-Converter in onLoad()");
        }
        return true;
    }

    @Override
    public boolean onDisable() {
        if (lodPrototype != null) {
            lodPrototype.stop();
            lodPrototype = null;
        }
        if (workbench != null) {
            workbench.stop();
            workbench = null;
        }
        return true;
    }

    @Override
    public boolean onUnload() {
        setResourceBundle(null);
        return true;
    }

    @Override
    public boolean onEnable() {
        guiManager = GraphicsManager.getWindowManager();
        var graphics = GraphicsManager.forPlugin(getName());
        guiManager.addWindow(graphics, IkGuiDemo.WINDOW_NAME, new IkGuiDemo());
        guiManager.addWindow(graphics, GraphicsDebug.WINDOW_NAME, new GraphicsDebug());
        UI ui = graphics.ui();
        // Scripts get the converter's text, and its functions through the converter global
        ui.setScriptBundle(getResourceBundle());
        ScriptManager.unregisterGlobal(ConverterScripts.GLOBAL);
        ScriptManager.registerGlobal(
                ConverterScripts.GLOBAL, getName(), owner -> HostClass.of(ConverterScripts.class));
        // This is the editor, so UI spec files are reloaded when they change
        GraphicsManager.getUiManager().setHotReload(true);
        ui.addStyles(ContainerViewer.styles());
        lodPrototype = new LodPrototype(graphics);
        ui.registerTool(LodPrototype.TOOL_ID, LodPrototype.LABEL, lodPrototype::open);
        MusicTool.install(graphics, guiManager);
        workbench = new Workbench(graphics, ui, () -> ui.setVisible(MainMenu.SURFACE_ID, true));
        workbench.install();
        new MainMenu(ui, () -> workbench.setVisible(true)).open();

        guiManager.setToolbar(graphics, new DebugToolbar(guiManager));
        final String script = System.getProperty(SCRIPT_PROPERTY);
        if (script != null) {
            ScriptManager.start(
                            ScriptLaunch.file(Path.of(script))
                                    .owner(getName())
                                    .global("args", System.getProperty(SCRIPT_ARGS_PROPERTY, "")))
                    .ifPresentOrElse(
                            runtime -> StartupScripts.exitWhenDone(runtime, getName()),
                            () -> {
                                log.warn("Could not start the startup script {}", script);
                                StartupScripts.couldNotStart();
                            });
        }
        return true;
    }
}
