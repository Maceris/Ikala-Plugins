package com.ikalagaming.characters;

import com.ikalagaming.characters.bake.CharacterBake;
import com.ikalagaming.characters.bake.CharacterSections;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.demo.CharacterPreview;
import com.ikalagaming.characters.demo.SkinnedDemo;
import com.ikalagaming.characters.editor.CharacterEditor;
import com.ikalagaming.characters.editor.EditorScripts;
import com.ikalagaming.characters.registry.BuiltInContent;
import com.ikalagaming.characters.registry.CharacterLoader;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.characters.registry.Schemas;
import com.ikalagaming.characters.view.CharacterFiles;
import com.ikalagaming.event.Listener;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.asset.KnownSections;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginManager;
import com.ikalagaming.plugins.PluginThreads;
import com.ikalagaming.plugins.config.ConfigManager;
import com.ikalagaming.plugins.config.PluginConfig;
import com.ikalagaming.scripting.HostClass;
import com.ikalagaming.scripting.ScriptManager;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Character and animal design: body plans, parts, appearance and animation.
 *
 * @author Ches Burks
 */
@Slf4j
public class CharacterPlugin extends Plugin {
    /**
     * The name of the plugin in Java for convenience, for other classes to refer to it. Must match
     * the name in plugin.yml, which {@link #getName()} returns by default.
     */
    public static final String PLUGIN_NAME = "Ikala-Characters";

    /** The console command for loading and checking character content. */
    public static final String CHARACTER_COMMAND = "character";

    /** The config entry listing content folders, as {@code namespace=folder}. */
    static final String CONTENT_FOLDERS = "content-folders";

    /** The config entry naming where the character editor saves designs, as namespace=folder. */
    static final String EDITOR_SAVE_TO = "editor.save-to";

    /** The bake tool's ID in editors' tool menus. */
    static final String BAKE_TOOL_ID = "characters/bake";

    /** What tool menus show for the bake. */
    static final String BAKE_LABEL = "Bake Characters";

    /** The bake thread's name. */
    private static final String BAKE_THREAD = "Character bake";

    /** The word after the bake command that bakes current files too. */
    private static final String FORCE = "force";

    /** Guards starting a bake, so only one runs at a time. */
    private final ReentrantLock bakeLock = new ReentrantLock();

    /** Whether a bake is running. */
    private boolean baking;

    /** The most problems logged by a load, so a broken folder doesn't flood the console. */
    private static final int MAX_LOGGED_PROBLEMS = 50;

    /** How long disabling waits for the editor to close on the render thread. */
    private static final long CLOSE_WAIT_SECONDS = 5;

    /** What is logged when the editor throws as it closes. */
    private static final String CLOSE_FAILED = "Closing the character editor failed";

    /** The skinned tube demo, which {@code character demo} turns on and off. */
    private final SkinnedDemo demo = new SkinnedDemo(PLUGIN_NAME);

    /** Shows imported characters, for {@code character show} and {@code character hide}. */
    private final CharacterPreview preview = new CharacterPreview(PLUGIN_NAME, this::getRegistry);

    /** The character editor, while enabled. */
    private volatile CharacterEditor editor;

    /** The definitions currently loaded, replaced whole on each reload. */
    private volatile CharacterRegistry registry = CharacterRegistry.EMPTY;

    /** The problems the last reload found. */
    private volatile List<Problem> problems = List.of();

    /** Content folders a running game supplies, loaded before the config's. */
    private volatile List<ContentSource> gameFolders = List.of();

    /**
     * Set the content folders a game supplies, like its content plugins' character folders, and
     * load everything again. They load before the config's folders and are never written to the
     * config.
     *
     * @param folders The folders, in order, or none when the game ends.
     */
    public void setGameFolders(@NonNull List<ContentSource> folders) {
        gameFolders = List.copyOf(folders);
        reload();
    }

    /**
     * The definitions currently loaded. Registries are immutable, so hold on to the one returned
     * for the length of a task rather than calling this repeatedly.
     *
     * @return The registry.
     */
    public CharacterRegistry getRegistry() {
        return registry;
    }

    @Override
    public Set<Listener> getListeners() {
        return Set.of();
    }

    @Override
    public boolean onLoad() {
        /*
         * Scripts reach the editor through the characters global, for captures and checks. It is
         * there from loading, since a startup script is checked when the plugin that starts it is
         * enabled, which can be before this one; calls fail until the editor is attached.
         */
        ScriptManager.unregisterGlobal(EditorScripts.GLOBAL);
        ScriptManager.registerGlobal(
                EditorScripts.GLOBAL, getName(), owner -> HostClass.of(EditorScripts.class));
        // Baked characters ship in content, which tools like the asset workbench check
        KnownSections.register(getName(), CharacterSections.known());
        return true;
    }

    @Override
    public boolean onUnload() {
        ScriptManager.unregisterGlobal(EditorScripts.GLOBAL);
        KnownSections.unregister(getName());
        return true;
    }

    @Override
    public boolean onEnable() {
        // Games and editors alike read baked character files, unless told to try raw ones
        CharacterFiles.readBakedUnlessRaw();
        if (!CharacterFiles.readsBaked()) {
            log.info(
                    "Reading character glTF files, not baked ones ({})",
                    CharacterFiles.RAW_PROPERTY);
        }
        reload();
        var graphics = GraphicsManager.forPlugin(getName());
        editor = new CharacterEditor(graphics, getName(), this::getRegistry, this::editorSettings);
        editor.install();
        // Listed in editors' tool menus, like the asset editor's main menu
        graphics.ui().registerTool(CharacterEditor.TOOL_ID, CharacterEditor.LABEL, editor::open);
        graphics.ui().registerTool(BAKE_TOOL_ID, BAKE_LABEL, () -> bake(false));
        EditorScripts.attach(editor, graphics);
        EditorScripts.startPolling(getName());
        PluginManager.getInstance()
                .registerCommand(CHARACTER_COMMAND, this::onCharacterCommand, getName());
        return true;
    }

    @Override
    public boolean onDisable() {
        // Unloading also removes the plugin's commands, but they shouldn't run while disabled
        PluginManager.getInstance().unregisterCommand(CHARACTER_COMMAND);
        EditorScripts.attach(null, null);
        EditorScripts.stopPolling();
        demo.stop();
        preview.hide();
        if (editor != null) {
            final CharacterEditor closing = editor;
            editor = null;
            var graphics = GraphicsManager.forPlugin(getName());
            if (graphics.isClosed()) {
                // The UI and GPU went with the graphics; still stop the shown character's timer
                closing.abandon();
            } else {
                graphics.ui().removeTool(CharacterEditor.TOOL_ID);
                graphics.ui().removeTool(BAKE_TOOL_ID);
                closeOnRenderThread(graphics, closing);
            }
            // Builds don't need graphics, so they stop either way
            closing.stopWork();
        }
        registry = CharacterRegistry.EMPTY;
        return true;
    }

    /**
     * Close the editor on the render thread, and wait for it when disabling from another thread:
     * the plugin's classes go when it finishes unloading, and a close left queued until then failed
     * to load the classes it needed, which stopped the main loop. A close that fails is logged, so
     * the rest of the disabling still happens.
     *
     * @param graphics The plugin's graphics.
     * @param closing The editor.
     */
    private static void closeOnRenderThread(
            @NonNull GraphicsContext graphics, @NonNull CharacterEditor closing) {
        if (GraphicsManager.isRenderThread()) {
            try {
                closing.close();
            } catch (RuntimeException e) {
                log.warn(CLOSE_FAILED, e);
            }
            return;
        }
        final CompletableFuture<Void> closed = new CompletableFuture<>();
        graphics.ui()
                .post(
                        () -> {
                            try {
                                closing.close();
                                closed.complete(null);
                            } catch (RuntimeException e) {
                                closed.completeExceptionally(e);
                            }
                        });
        try {
            closed.get(CLOSE_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            log.warn(CLOSE_FAILED, e.getCause());
        } catch (TimeoutException e) {
            log.warn("The character editor didn't close within {} s", CLOSE_WAIT_SECONDS);
        }
    }

    /** Load the content folders listed in the config, replacing the current registry. */
    public void reload() {
        List<ContentSource> sources = new ArrayList<>(gameFolders);
        sources.addAll(contentFolders());
        CharacterLoader.Result result = loadWithBuiltIn(sources);
        logProblems(result.problems());
        problems = List.copyOf(result.problems());
        registry = result.registry();
        log.info(
                "Loaded {} character definitions from the plugin and {} folders, content hash {}",
                registry.size(),
                sources.size(),
                registry.getContentHash().substring(0, 12));
    }

    /**
     * The content folders the config lists, skipping malformed entries.
     *
     * @return The folders, in order.
     */
    private List<ContentSource> contentFolders() {
        PluginConfig config = ConfigManager.loadConfig(getName());
        List<ContentSource> sources = new ArrayList<>();
        if (config.isList(CONTENT_FOLDERS)) {
            for (String entry : config.getStringList(CONTENT_FOLDERS)) {
                ContentSource source = parseSource(entry);
                if (source == null) {
                    log.warn(
                            "Skipping the content folder '{}', which should be namespace=folder with"
                                    + " a valid path",
                            entry);
                } else {
                    sources.add(source);
                }
            }
        }
        return sources;
    }

    /**
     * Change the content folders and where the editor saves designs, write them to the config so
     * they stay, and load the folders again. Comments in the config file are lost when it is
     * written.
     *
     * @param folders The folders, in order.
     * @param saveNamespace The namespace of the folder designs save to, or null to turn saving off.
     */
    private void setContentFolders(List<ContentSource> folders, String saveNamespace) {
        PluginConfig config = ConfigManager.loadConfig(getName());
        config.set(CONTENT_FOLDERS, folders.stream().map(CharacterPlugin::entry).toList());
        String saveTo = "";
        for (ContentSource folder : folders) {
            if (folder.namespace().equals(saveNamespace)) {
                saveTo = entry(folder);
            }
        }
        config.set(EDITOR_SAVE_TO, saveTo);
        ConfigManager.saveConfigToDisk(getName());
        log.info("Content folders are now {}, saving designs to '{}'", folders, saveTo);
        reload();
    }

    /**
     * Write a content folder as a config entry.
     *
     * @param source The folder.
     * @return The entry, as {@code namespace=folder}.
     */
    static String entry(ContentSource source) {
        return source.namespace() + "=" + source.name();
    }

    /**
     * What the character editor offers, from the config.
     *
     * @return The settings.
     */
    private CharacterEditor.EditorSettings editorSettings() {
        PluginConfig config = ConfigManager.loadConfig(getName());
        ContentSource saveTo = parseSource(config.getOrDefault(EDITOR_SAVE_TO, ""));
        return new CharacterEditor.EditorSettings(
                saveTo == null ? null : saveTo.namespace(),
                saveTo == null ? null : saveTo.root(),
                this::reload,
                contentFolders(),
                this::setContentFolders,
                () -> problems,
                () -> bake(false));
    }

    /** Open the character editor, or close it if it is open, on the render thread. */
    private void toggleEditor() {
        final CharacterEditor shownEditor = editor;
        if (shownEditor == null) {
            return;
        }
        GraphicsManager.forPlugin(getName())
                .ui()
                .post(
                        () -> {
                            if (shownEditor.isOpen()) {
                                shownEditor.close();
                            } else {
                                // Opened from the console, there is no menu to go back to
                                shownEditor.open(() -> {});
                            }
                        });
    }

    /**
     * Load the built-in definitions and other sources, or just the others if the built-in ones
     * can't be read.
     *
     * @param sources The other sources.
     * @return The registry and problems.
     */
    private static CharacterLoader.Result loadWithBuiltIn(List<ContentSource> sources) {
        try {
            return BuiltInContent.loadWith(sources);
        } catch (IOException e) {
            log.error("Couldn't read the built-in character definitions", e);
            return CharacterLoader.load(sources);
        }
    }

    /**
     * Parse a content folder entry.
     *
     * @param entry The entry, as {@code namespace=folder}.
     * @return The source, or null if the entry is malformed, or its folder isn't a valid path.
     */
    static ContentSource parseSource(String entry) {
        int equals = entry.indexOf('=');
        if (equals <= 0 || equals == entry.length() - 1) {
            return null;
        }
        String namespace = entry.substring(0, equals).trim();
        String folder = entry.substring(equals + 1).trim();
        try {
            return new ContentSource(namespace, Path.of(folder), folder);
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * Log problems found while loading, up to a limit.
     *
     * @param problems The problems.
     */
    private static void logProblems(List<Problem> problems) {
        int logged = 0;
        for (Problem problem : problems) {
            if (logged++ == MAX_LOGGED_PROBLEMS) {
                log.warn("... and {} more problems", problems.size() - MAX_LOGGED_PROBLEMS);
                break;
            }
            if (problem.severity() == Problem.Severity.ERROR) {
                log.error("{}", problem);
            } else {
                log.warn("{}", problem);
            }
        }
    }

    /**
     * Show a character from a glTF file, as it is or moved onto a rig. The console splits on
     * spaces, so the words are put back together into the file's path, except a last word that
     * isn't a glTF file, which names the clip to play.
     *
     * @param words The words after the action.
     * @param retargeted Whether to move the character onto a rig through a rig map.
     */
    private void show(List<String> words, boolean retargeted) {
        if (words.isEmpty()) {
            log.info("Usage: character {} <file.glb> [clip]", retargeted ? "retarget" : "show");
            return;
        }
        String last = words.getLast().toLowerCase(Locale.ROOT);
        boolean clipGiven = words.size() > 1 && !last.endsWith(".glb") && !last.endsWith(".gltf");
        String clip = clipGiven ? words.getLast() : null;
        String file = String.join(" ", clipGiven ? words.subList(0, words.size() - 1) : words);
        try {
            if (retargeted) {
                preview.showRetargeted(Path.of(file), clip);
            } else {
                preview.show(Path.of(file), clip);
            }
        } catch (IOException | IllegalArgumentException e) {
            log.error("Couldn't show {}: {}", file, e.getMessage());
        }
    }

    /**
     * Bake the glTF files in the loaded content folders, on a thread of its own, logging what it
     * did. Only one bake runs at a time.
     *
     * @param force Whether to bake files whose baked file is current.
     * @return True if a bake started, false if one is already running.
     */
    boolean bake(boolean force) {
        // Gathered before the bake counts as running, since reading the config can fail
        final CharacterRegistry definitions = registry;
        final List<ContentSource> sources = new ArrayList<>(gameFolders);
        sources.addAll(contentFolders());
        bakeLock.lock();
        try {
            if (baking) {
                log.info("Characters are already being baked");
                return false;
            }
            baking = true;
        } finally {
            bakeLock.unlock();
        }
        boolean started = false;
        try {
            log.info("Baking the characters in {} content folders", sources.size());
            PluginThreads.thread(getName(), BAKE_THREAD, () -> runBake(sources, definitions, force))
                    .start();
            started = true;
        } finally {
            if (!started) {
                // No thread will say it finished, and later bakes would wait for one forever
                bakeEnded();
            }
        }
        return true;
    }

    /**
     * Bake the glTF files in content folders, logging what it did, on the bake thread.
     *
     * @param sources The folders.
     * @param definitions The loaded definitions.
     * @param force Whether to bake files whose baked file is current.
     */
    private void runBake(
            List<ContentSource> sources, CharacterRegistry definitions, boolean force) {
        try {
            CharacterBake.Result result = CharacterBake.bake(sources, definitions, force);
            for (String failure : result.failures()) {
                log.warn("Couldn't bake {}", failure);
            }
            log.info("Character bake: {}", result.summary());
            showBaked();
        } finally {
            bakeEnded();
        }
    }

    /** Let the next bake start. */
    private void bakeEnded() {
        bakeLock.lock();
        try {
            baking = false;
        } finally {
            bakeLock.unlock();
        }
    }

    /**
     * Open the character editor as a game's character creator, without its authoring tools. Render
     * thread only.
     *
     * @param start The design to start from.
     * @param save Takes the design saved, on the render thread.
     * @param goBack What to run when it closes, like showing the main menu again.
     * @return False if the editor isn't there, as while the plugin is disabled, or is already open.
     */
    public boolean openCreator(
            @NonNull Design start, @NonNull Consumer<Design> save, @NonNull Runnable goBack) {
        final CharacterEditor shownEditor = editor;
        if (shownEditor == null || shownEditor.isOpen()) {
            return false;
        }
        shownEditor.openCreator(start, save, goBack);
        return true;
    }

    /**
     * Close the character creator, if a game opened it, and run what it goes back to. A game calls
     * this as it is disabled, since the creator holds what it gave to {@link #openCreator}, which
     * can't run once the game is unloaded. Can be called from any thread, and waits for the close.
     */
    public void closeCreator() {
        final CharacterEditor shownEditor = editor;
        if (shownEditor == null || !shownEditor.isCreator()) {
            return;
        }
        var graphics = GraphicsManager.forPlugin(getName());
        if (!graphics.isClosed()) {
            closeOnRenderThread(graphics, shownEditor);
        }
    }

    /** Have the editor, if it is open, show the files just baked. */
    private void showBaked() {
        final CharacterEditor shownEditor = editor;
        if (shownEditor == null) {
            return;
        }
        var graphics = GraphicsManager.forPlugin(getName());
        if (!graphics.isClosed()) {
            graphics.ui().post(shownEditor::filesBaked);
        }
    }

    /**
     * Handle the character command.
     *
     * @param args The arguments that were typed after the command.
     */
    private void onCharacterCommand(List<String> args) {
        String action = args.isEmpty() ? "" : args.getFirst();
        // The console splits on spaces, so put back the ones in folder names
        String rest = args.size() < 2 ? "" : String.join(" ", args.subList(1, args.size()));
        switch (action) {
            case "reload" -> reload();
            case "show" -> show(args.subList(1, args.size()), false);
            case "retarget" -> show(args.subList(1, args.size()), true);
            case "hide" -> preview.hide();
            case "bake" -> bake(FORCE.equals(rest));
            case "editor" -> toggleEditor();
            case "demo" -> {
                if (demo.isRunning()) {
                    demo.stop();
                } else {
                    demo.start();
                }
            }
            case "validate" -> {
                if (parseSource(rest) == null) {
                    log.info("Usage: character validate namespace=folder");
                    return;
                }
                // Content builds on the built-in plans, so check it along with them
                CharacterLoader.Result result = loadWithBuiltIn(List.of(parseSource(rest)));
                logProblems(result.problems());
                log.info(
                        "{} usable definitions, {} problems",
                        result.registry().size(),
                        result.problems().size());
            }
            case "schemas" -> {
                if (rest.isEmpty()) {
                    log.info("Usage: character schemas <output folder>");
                    return;
                }
                try {
                    Schemas.write(Path.of(rest));
                    log.info("Wrote the JSON Schemas to {}", rest);
                } catch (IOException e) {
                    log.error("Couldn't write the schemas to {}", rest, e);
                }
            }
            default ->
                    log.info(
                            "Usage: character reload | demo | editor | show <file> [clip] |"
                                    + " retarget <file> [clip] | hide | bake [force] | validate"
                                    + " namespace=folder | schemas <output folder>");
        }
    }
}
