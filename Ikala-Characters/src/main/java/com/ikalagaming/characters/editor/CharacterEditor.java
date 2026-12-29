package com.ikalagaming.characters.editor;

import com.ikalagaming.characters.data.DataFormat;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Problem;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Slider;
import com.ikalagaming.characters.demo.CharacterCrowd;
import com.ikalagaming.characters.demo.CharacterPreview;
import com.ikalagaming.characters.design.DesignCodec;
import com.ikalagaming.characters.design.Equipment;
import com.ikalagaming.characters.design.PlayerDesigns;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.pose.WingMotion;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.characters.view.CharacterBuilds;
import com.ikalagaming.characters.view.CharacterFiles;
import com.ikalagaming.characters.view.DecodedImage;
import com.ikalagaming.characters.view.FxEffects;
import com.ikalagaming.characters.view.PartAssembler;
import com.ikalagaming.characters.view.PartCategories;
import com.ikalagaming.characters.view.PartSlots;
import com.ikalagaming.characters.view.ShownCharacter;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.component.GuiWindow;
import com.ikalagaming.graphics.gui.data.IkIO;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.MouseButton;
import com.ikalagaming.graphics.gui.flags.WindowFlags;
import com.ikalagaming.graphics.scene.Camera;
import com.ikalagaming.graphics.scene.OrbitCamera;
import com.ikalagaming.graphics.scene.Scene;
import com.ikalagaming.graphics.ui.Immediate;
import com.ikalagaming.graphics.ui.UiFrame;
import com.ikalagaming.graphics.ui.spec.Observable;
import com.ikalagaming.graphics.ui.spec.SpecBindings;
import com.ikalagaming.graphics.ui.spec.SpecInstance;
import com.ikalagaming.graphics.ui.spec.SpecLoader;
import com.ikalagaming.plugins.PluginThreads;
import com.ikalagaming.random.SeededRandom;
import com.ikalagaming.util.SafeFiles;

import com.google.gson.GsonBuilder;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The character editor: a character standing on a {@link CharacterStage}, an orbit camera, a part
 * panel choosing what fills each slot, a slider panel shaping the body, a clip bar playing its
 * animations, and undo, random and clear buttons. The panels are UI specs bundled with the plugin,
 * so any program with the plugin can open the editor, like the asset editor's tool menu or the
 * game's character creation.
 *
 * <p>The part panel groups the slots into the body's regions, one open at a time, and the camera
 * glides to frame the open one. Each slot's dropdown puts the hovered choice on the character while
 * it is open, as a preview; clicking keeps it.
 *
 * <p>The editor works from the loaded designs: each is built out of its parts' meshes by {@link
 * PartAssembler}, its plan's slots and layers become the panel's slots, and saving writes the
 * current look as a design into the content folder the plugin's config names. Slots are sorted into
 * regions by height with {@link PartCategories}. Render thread only, apart from loading characters.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterEditor {
    /** The tool's ID, in editors' tool menus. */
    public static final String TOOL_ID = "characters/editor";

    /** The tool's label, in editors' tool menus. */
    public static final String LABEL = "Character Editor";

    /** The start of the save status when a save fails. */
    public static final String NOT_SAVED = "Not saved: ";

    /** The part panel's spec, in the plugin's jar. */
    static final String PARTS_SPEC = "/ui/character-editor/parts.yml";

    /** The slider panel's spec, in the plugin's jar. */
    static final String SLIDERS_SPEC = "/ui/character-editor/sliders.yml";

    /** The clip bar's spec, in the plugin's jar. */
    static final String CLIPS_SPEC = "/ui/character-editor/clips.yml";

    /** The undo, random and clear buttons' spec, in the plugin's jar. */
    static final String ACTIONS_SPEC = "/ui/character-editor/actions.yml";

    /** The node type that draws the sliders, for the slider panel's spec. */
    public static final String SLIDERS_NODE = "characters.sliders";

    /** The node type that draws the slot categories and dropdowns, for the part panel's spec. */
    public static final String PARTS_NODE = "characters.parts";

    /** The handler that shows the character before in the list. */
    static final String PREVIOUS_CHARACTER = "previous-character";

    /** The handler that shows the character after in the list. */
    static final String NEXT_CHARACTER = "next-character";

    /** The handler that closes the editor. */
    static final String CLOSE = "close";

    /** The handler that undoes the last change to the look. */
    static final String UNDO = "undo";

    /** The handler that picks random parts and sliders. */
    static final String RANDOMIZE = "randomize";

    /** The handler that takes off everything that can be taken off. */
    static final String CLEAR = "clear";

    /** The handler that puts every slider back to 0. */
    static final String RESET_SLIDERS = "reset-sliders";

    /** The handler that plays the clip before. */
    static final String PREVIOUS_CLIP = "previous-clip";

    /** The handler that plays the clip after. */
    static final String NEXT_CLIP = "next-clip";

    /** The handler that pauses or plays the clip. */
    static final String TOGGLE_PLAY = "toggle-play";

    /** The value naming the character shown. */
    static final String CHARACTER_NAME = "character.name";

    /** The value saying what the sliders shape, or why there are none. */
    static final String SLIDERS_TITLE = "sliders.title";

    /** The value naming the clip playing. */
    static final String CLIP_NAME = "clip.name";

    /** The value saying which clip of how many is playing. */
    static final String CLIP_POSITION = "clip.position";

    /** The value for the play button's text. */
    static final String PLAY_TEXT = "clip.play";

    /** The window that reads the mouse for the camera; it draws nothing. */
    static final String INPUT_WINDOW = "Character editor input";

    /** The context sliders are limited to, as character creation for players. */
    static final String SLIDER_CONTEXT = Slider.CONTEXT_PLAYER;

    /** How far the mouse must move with a button down to drag, in pixels. */
    private static final float DRAG_SLOP = 2;

    /** How high on the character the camera looks, in meters. */
    private static final double LOOK_HEIGHT = 1.0;

    /** How far away the camera starts, in meters. */
    private static final double LOOK_DISTANCE = 4.2;

    /** How far down the camera starts looking, in radians. */
    private static final double LOOK_PITCH = 0.12;

    /** How far the camera starts turned to the character's side, in radians. */
    private static final double LOOK_YAW = -0.35;

    /** The smallest radius framed, so a small region like the head isn't filled edge to edge. */
    static final double MIN_FRAME_RADIUS = 0.35;

    /**
     * The smallest radius framed close up, so a small part like a hand fills the view, its own
     * shape seen rather than the body around it.
     */
    static final double CLOSE_FRAME_RADIUS = 0.08;

    /** How many characters the save name holds. */
    private static final int SAVE_NAME_CAPACITY = 64;

    /** Milliseconds per second, for IkGui's frame time. */
    private static final double MILLISECONDS = 1000;

    /** The plugin's graphics context. */
    private final GraphicsContext graphics;

    /** The plugin's name, which owns what is shown. */
    private final String plugin;

    /** What the build threads are named after the plugin's name. */
    private static final String BUILDS_NAME = "character-builds";

    /** How many designs and clip sets build at once. */
    private static final int BUILD_THREADS = 2;

    /** How long {@link #stopWork()} waits for builds in flight, in milliseconds. */
    private static final long STOP_WAIT_MS = 1000;

    /**
     * Builds designs and reads clip files off the render thread. Owned by the plugin, so unloading
     * stops it even if {@link #stopWork()} isn't called.
     */
    private final ExecutorService builds;

    /** The loaded definitions. */
    private final Supplier<CharacterRegistry> registry;

    /** Where designs save and which content folders load, from the config. */
    private final Supplier<EditorSettings> settings;

    /** The stage. */
    private final CharacterStage stage;

    /** A crowd shown for measuring, from scripts; see {@link EditorScripts#crowd}. */
    private final CharacterCrowd crowd;

    /** Turns the camera. */
    private final OrbitCamera orbit = new OrbitCamera(0.3, 40, 4);

    /** The character's name. */
    private final Observable<String> characterName = Observable.of("");

    /** The slider panel's title. */
    private final Observable<String> slidersTitle = Observable.of("");

    /** The open panels. */
    private final List<SpecInstance> panels = new ArrayList<>();

    /** The way back to whatever opened the editor, or null while closed. */
    private Runnable back;

    /**
     * Counts characters asked for, so a slow load that was replaced is dropped. Changed only on the
     * render thread; the threads that build read it.
     */
    private final AtomicInteger loads = new AtomicInteger();

    /** The last load that finished, shown or failed, so scripts know when to look. */
    private int finishedLoad;

    /** Whether a script stood the character at rest, as the Body tab does. */
    private boolean scriptStill;

    /** The settings while open. */
    private EditorSettings current;

    /** The Align tab, which lines accessories up on their sockets. */
    private final AccessoryAligner aligner;

    /** Which of the loaded designs is shown. */
    private int designIndex;

    /**
     * The design shown and what was last put on its character, or null until a design first loads
     * after the editor opens, and again once it closes.
     */
    private EditorSession session;

    /**
     * Files read while the editor is open, on their plan's rig, for switching designs fast. Holds
     * null for a file that couldn't be read, so it isn't tried again; a concurrent map can't hold
     * null, so this is a synchronized one. Builds run on other threads, each with the map it
     * started with: reading the files again starts a new one, so a build under way can't put old
     * files in it.
     */
    private Map<Path, ImportedCharacter> readFiles = Collections.synchronizedMap(new HashMap<>());

    /** The design last asked for, or null before one is. */
    private Design asked;

    /** Whether the design last asked for couldn't be built. */
    private boolean loadFailed;

    /** The look's version when accessories were last put where they are saved, or -1. */
    private int settledVersion = -1;

    /** The definitions accessories were last put in place by. */
    private CharacterRegistry settledFrom;

    /** The name to save the design as. */
    private final IkString saveName = new IkString(SAVE_NAME_CAPACITY);

    /**
     * Takes the design saved while the editor is a game's character creator, or null while it is
     * the authoring editor.
     */
    private volatile Consumer<Design> creatorSave;

    /** What the last save did, shown under the name. */
    private String saveStatus = "";

    /** The particle effects characters wear, loaded while the editor is open. */
    private FxEffects fxEffects;

    /** The shown character's animation and the Motion tab. */
    private final CharacterMotion motion = new CharacterMotion();

    /** Keeps the shown character in step with the look. */
    private final ShownSync sync;

    /** The clip bar, the Motion tab and the Equipment tab. */
    private final MotionControls controls;

    /** The Scales, Colors and Effects tabs. */
    private final LookTabs lookTabs;

    /** The parts panel: the Body, Costume and Content tabs. */
    private final PartsPanel parts;

    /** The Motion tab's wing choice that follows the motion, as scripts name it too. */
    static final String WINGS_AUTO = "auto";

    /** Draws the bones over the character. */
    private final BoneView boneView;

    /** The Align tab's wing mode. */
    private final WingPoser wingPoser;

    /** Whether the Align tab poses wings rather than lining up accessories. */
    private boolean posingWings;

    /** The channel whose swatch the Colors tab has hovered, or null, see {@link #tickFrame}. */
    private String previewChannel;

    /** The hovered swatch's color code, or {@link LookTabs#NO_SWATCH}. */
    private int previewCode = LookTabs.NO_SWATCH;

    /** Runs {@link #tickFrame} while the editor is open. */
    private final Runnable frameTick = this::tickFrame;

    /** Whether the left button went down over the stage rather than a panel. */
    private boolean pressedOnStage;

    /** Whether the middle button went down over the stage rather than a panel. */
    private boolean middlePressedOnStage;

    /**
     * What the editor reads from the config.
     *
     * @param saveNamespace The namespace saved designs go in, or null if saving is off.
     * @param saveFolder The content folder saved designs go in, as design/name.json, or null.
     * @param reload Loads the definitions again, so saved designs show up.
     * @param folders The content folders loaded, in order.
     * @param setFolders Changes the content folders and where designs save, then loads them again.
     * @param problems The problems the last load found.
     * @param bake Bakes the changed files in the loaded content folders, then calls {@link
     *     #filesBaked} if the editor is open.
     */
    public record EditorSettings(
            String saveNamespace,
            Path saveFolder,
            @NonNull Runnable reload,
            @NonNull List<ContentSource> folders,
            ContentPanel.@NonNull FolderSetter setFolders,
            @NonNull Supplier<List<Problem>> problems,
            @NonNull Runnable bake) {}

    /**
     * Set up the editor; nothing is shown until it opens.
     *
     * @param graphics The plugin's graphics context.
     * @param plugin The plugin's name.
     * @param registry The loaded definitions, read each time a character is shown.
     * @param settings What to show, read each time the editor opens.
     */
    public CharacterEditor(
            @NonNull GraphicsContext graphics,
            @NonNull String plugin,
            @NonNull Supplier<CharacterRegistry> registry,
            @NonNull Supplier<EditorSettings> settings) {
        this.graphics = graphics;
        this.plugin = plugin;
        builds = PluginThreads.fixedPool(plugin, BUILDS_NAME, BUILD_THREADS);
        this.registry = registry;
        this.settings = settings;
        orbit.setFrameMargin(1.15);
        stage = new CharacterStage(graphics);
        crowd = new CharacterCrowd(plugin, graphics, registry);
        sync = new ShownSync(registry, motion);
        controls =
                new MotionControls(
                        registry,
                        motion,
                        sync,
                        this::changeLook,
                        builds,
                        task -> graphics.ui().post(task),
                        this::standsStill,
                        this::onBodyTab);
        lookTabs = new LookTabs(registry, sync, this::changeLook, this::startEdit);
        parts =
                new PartsPanel(
                        sync,
                        controls,
                        orbit,
                        new ContentPanel(graphics.ui(), registry),
                        () -> current,
                        this::contentChanged,
                        this::designs,
                        this::switchVariant,
                        saveName,
                        this::save,
                        () -> saveStatus,
                        this::isCreator);
        boneView = new BoneView(graphics.debug());
        aligner =
                new AccessoryAligner(
                        graphics.debug(),
                        registry,
                        () -> current.reload().run(),
                        (point, pitch, yaw, distance) ->
                                orbit.look(
                                        GraphicsManager.getScene().getCamera(),
                                        point,
                                        pitch,
                                        yaw,
                                        distance));
        wingPoser = new WingPoser(registry, () -> current.reload().run(), this::setWingState);
    }

    /** Register the panels' node types, once, when the plugin is enabled. */
    public void install() {
        graphics.ui()
                .registerNodeType(
                        SLIDERS_NODE, (id, properties) -> new Immediate(id, this::drawSliders));
        graphics.ui()
                .registerNodeType(
                        PARTS_NODE,
                        (id, properties) -> new Immediate(id, frame -> parts.draw(frame, session)));
    }

    /**
     * Whether the editor is open.
     *
     * @return True if open.
     */
    public boolean isOpen() {
        return back != null;
    }

    /**
     * Open the editor on the first character in the config. Nothing happens if it is open.
     *
     * @param goBack What to run when it closes, like showing the menu that opened it again.
     */
    public void open(@NonNull Runnable goBack) {
        open(goBack, null);
    }

    /**
     * Open the editor as a game's character creator: the same editor without its authoring tools
     * (the Content, Equipment and Align tabs, the bone view and the name to save as), showing a
     * player's design, where Save hands the design to the game rather than writing it into a
     * content folder. Nothing happens if it is open.
     *
     * @param start The design to start from, like the player's own or the game's default.
     * @param save Takes the design saved, on the render thread, with the {@link PlayerDesigns#ID
     *     player design ID}.
     * @param goBack What to run when it closes, like showing the main menu again.
     */
    public void openCreator(
            @NonNull Design start, @NonNull Consumer<Design> save, @NonNull Runnable goBack) {
        if (back != null) {
            return;
        }
        creatorSave = save;
        open(goBack, start);
    }

    /**
     * Whether the editor is a game's character creator, without its authoring tools.
     *
     * @return True in the creator.
     */
    public boolean isCreator() {
        return creatorSave != null;
    }

    /**
     * Open the editor. Nothing happens if it is open.
     *
     * @param goBack What to run when it closes.
     * @param start The design to show first, or null for the first loaded one.
     */
    private void open(Runnable goBack, Design start) {
        if (back != null) {
            return;
        }
        back = goBack;
        controls.offerBoneView(!isCreator());
        current = settings.get();
        fxEffects = new FxEffects(plugin);
        // Effect files follow their edits while the editor is open
        graphics.particles().setHotReload(true);
        stage.enter();
        Scene scene = GraphicsManager.getScene();
        orbit.look(
                scene.getCamera(),
                new Vector3d(CharacterStage.origin()).add(0, LOOK_HEIGHT, 0),
                LOOK_PITCH,
                LOOK_YAW,
                LOOK_DISTANCE);
        graphics.addFrameTask(frameTick);
        GraphicsManager.getWindowManager().addWindow(graphics, INPUT_WINDOW, new InputWindow());
        GraphicsManager.getWindowManager().show(INPUT_WINDOW);
        SpecBindings bindings =
                new SpecBindings()
                        .handler(PREVIOUS_CHARACTER, () -> showDesign(designIndex - 1))
                        .handler(NEXT_CHARACTER, () -> showDesign(designIndex + 1))
                        .handler(CLOSE, this::close)
                        .handler(UNDO, () -> changeLook(CharacterLook::undo))
                        .handler(
                                RANDOMIZE,
                                () ->
                                        changeLook(
                                                changed ->
                                                        changed.randomize(
                                                                new SeededRandom(System.nanoTime()),
                                                                SLIDER_CONTEXT)))
                        .handler(CLEAR, () -> changeLook(CharacterLook::clear))
                        .handler(RESET_SLIDERS, () -> changeLook(CharacterLook::resetSliders))
                        .handler(PREVIOUS_CLIP, () -> controls.stepClip(session, -1))
                        .handler(NEXT_CLIP, () -> controls.stepClip(session, 1))
                        .handler(TOGGLE_PLAY, () -> controls.togglePlay(session))
                        .value(CHARACTER_NAME, characterName)
                        .value(SLIDERS_TITLE, slidersTitle)
                        .value(CLIP_NAME, controls.clipName())
                        .value(CLIP_POSITION, controls.clipPosition())
                        .value(PLAY_TEXT, controls.playText());
        for (String spec : List.of(PARTS_SPEC, SLIDERS_SPEC, CLIPS_SPEC, ACTIONS_SPEC)) {
            panels.add(
                    graphics.ui()
                            .open(SpecLoader.loadResource(CharacterEditor.class, spec), bindings));
        }
        if (start == null) {
            showDesign(0);
        } else {
            showDesign(start, false);
        }
    }

    /**
     * The designs to choose from: every loaded design.
     *
     * @return The designs, in ID order.
     */
    private List<Design> designs() {
        return registry.get().all(Design.class);
    }

    /**
     * Show one of the loaded designs, wrapping around the ends of the list.
     *
     * @param index The design's position in the list.
     */
    private void showDesign(int index) {
        List<Design> designs = designs();
        if (designs.isEmpty()) {
            characterName.set("No designs loaded; add a content folder on the Content tab");
            return;
        }
        designIndex = Math.floorMod(index, designs.size());
        showDesign(designs.get(designIndex), false);
    }

    /**
     * Build a design on another thread and show it; the character shown stays until it is ready.
     *
     * @param design The design.
     * @param again Whether it is the one shown, built again: its look carries on, with what there
     *     is to undo.
     */
    private void showDesign(Design design, boolean again) {
        asked = design;
        loadFailed = false;
        final CharacterRegistry definitions = registry.get();
        final Map<Path, ImportedCharacter> files = readFiles;
        final int load = loads.incrementAndGet();
        characterName.set("Loading " + design.id() + "...");
        try {
            CompletableFuture.supplyAsync(
                            () -> {
                                PreparedDesign built =
                                        PreparedDesign.build(design, definitions, files);
                                return new Loaded(
                                        built,
                                        load == loads.get()
                                                ? DecodedImage.all(built.character())
                                                : List.of());
                            },
                            builds)
                    .whenComplete(
                            (built, failure) ->
                                    graphics.ui()
                                            .post(
                                                    () ->
                                                            loaded(
                                                                    load, design, again, built,
                                                                    failure)));
        } catch (RejectedExecutionException e) {
            // The plugin is being disabled, and the editor is about to close
            characterName.set("Closing...");
        }
    }

    /**
     * A design built on another thread. The images are kept apart from the design, as they take a
     * lot of memory and are only needed until they are loaded.
     *
     * @param design The built design.
     * @param images Its character's images decoded, by index; empty if another design was asked for
     *     while it was built, as it won't be shown.
     */
    private record Loaded(PreparedDesign design, List<DecodedImage> images) {}

    /**
     * Put a design built on another thread on the stage, unless another was asked for since.
     *
     * @param load Which load this was.
     * @param design The design.
     * @param again Whether it is the one shown, built again.
     * @param result The built design, or null if it failed.
     * @param failure Why it failed, or null.
     */
    private void loaded(int load, Design design, boolean again, Loaded result, Throwable failure) {
        if (back == null || load != loads.get()) {
            return;
        }
        finishedLoad = load;
        if (result == null) {
            loadFailed = true;
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            log.error(
                    "Couldn't show {} in the character editor: {}",
                    design.id(),
                    cause.getMessage(),
                    cause);
            characterName.set("Couldn't build " + design.id());
            return;
        }
        // As it is now, since it can be changed while its files are read
        final CharacterLook before = again && session != null ? session.look : null;
        if (session == null) {
            session = new EditorSession();
        } else {
            session.shown.close();
        }
        aligner.release(again);
        wingPoser.release(again);
        settledVersion = -1;
        session.id = design.id();
        final PreparedDesign built = result.design();
        session.prepared = built;
        session.plan = built.plan();
        ImportedCharacter character = built.character();
        PartSlots slots = built.slots();
        session.regions = built.regions();
        Set<String> extras = new HashSet<>();
        // Tails and wings; a chain named like a layer, like the cape, stays with the layers
        session.plan.extensions().stream()
                .map(BodyPlan.Extension::id)
                .filter(chain -> session.plan.layer(chain) == null)
                .forEach(extras::add);
        session.categories = PartCategories.of(character, slots, extras);
        List<Slider> found = findSliders(session.plan);
        session.look =
                new CharacterLook(
                        slots,
                        found,
                        session.plan.variants(),
                        built.channelNames(),
                        built.fills(),
                        built.optionParts(),
                        session.plan,
                        built.formMeshes());
        session.look.setCapSeams(CharacterLook.capSeams(character, session.plan));
        session.look.start(
                session.plan.variants().indexOf(session.plan.variant(design.variant())),
                DesignSnapshot.sliderValues(design),
                CharacterBuilds.colorCodes(design, registry.get()),
                design.fx(),
                design.style(),
                design.decal());
        if (before != null && !session.look.continueFrom(before)) {
            log.debug("The parts to choose from changed, so there is nothing to undo");
        }
        session.decalSynced = false;
        session.beforeEditVersion = -1;
        session.editing = false;
        session.lastWorn = session.look.worn(CharacterLook.NO_PREVIEW, 0);
        // Facing the camera's side of the floor; characters face +Z
        session.shown =
                new ShownCharacter(
                        plugin,
                        character,
                        session.regions.regions(),
                        built.channels(),
                        built.fallbacks(),
                        result.images(),
                        new Vector3d(CharacterStage.origin()),
                        new Quaternionf(),
                        session.lastWorn);
        session.shown.setHiddenRegions(session.regions.hidden(session.lastWorn));
        session.pushed.clear();
        session.bared.clear();
        session.rested.clear();
        sync.pushForms(
                session, session.lastWorn, session.look.slotStandoffs(CharacterLook.NO_PREVIEW, 0));
        session.equipment = Equipment.NONE;
        session.itemFx = List.of();
        motion.setCombat(false);
        session.shownColorVersion = -1;
        session.shownFx = List.of();
        session.fxSources.clear();
        characterName.set(design.id().toString());
        String path = design.id().path();
        saveName.set(path.substring(path.lastIndexOf('/') + 1));
        if (!sync.applySliders(session)) {
            session.look =
                    new CharacterLook(
                            slots,
                            List.of(),
                            List.of(),
                            built.channelNames(),
                            built.fills(),
                            built.optionParts(),
                            session.plan,
                            built.formMeshes());
            session.look.setCapSeams(CharacterLook.capSeams(character, session.plan));
            slidersTitle.set("No sliders: the skeleton lacks their bones");
        }
        session.openCategory =
                Math.min(session.openCategory, session.categories.categories().size() - 1);
        parts.frameOpenCategory(session);
        ImportedCharacter.ClipData initial = CharacterPreview.pickClip(character, null);
        controls.playClip(session, initial == null ? -1 : character.clips().indexOf(initial));
        controls.buildMotion(session, design.variant());
    }

    /**
     * Make the character another variant: the same parts and colors on the variant's meshes, with
     * the sliders where the variant starts them. The parts are loaded again, so there is nothing to
     * undo afterward.
     *
     * @param index The variant's position in the plan.
     */
    private void switchVariant(int index) {
        if (session == null || index == session.look.variant()) {
            return;
        }
        showDesign(
                DesignSnapshot.of(
                        session.look,
                        session.plan,
                        session.prepared,
                        session.prepared.design().id(),
                        session.plan.variants().get(index).id(),
                        false),
                false);
    }

    /**
     * Save the design under the name typed, into the save folder, check it as a player's, and load
     * the definitions again so it is among the designs.
     */
    private void save() {
        if (session == null) {
            return;
        }
        if (creatorSave != null) {
            saveForPlayer();
            return;
        }
        if (current.saveFolder() == null || current.saveNamespace() == null) {
            saveStatus = "Saving is off; pick a folder to save to on the Content tab";
            return;
        }
        String name = saveName.get().trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_");
        if (name.isEmpty()) {
            saveStatus = "Type a name to save as";
            return;
        }
        Id id = Id.parse(current.saveNamespace() + ":design/" + name);
        Design design =
                DesignSnapshot.of(
                        session.look,
                        session.plan,
                        session.prepared,
                        id,
                        session.plan.variants().get(Math.max(0, session.look.variant())).id(),
                        true);
        List<Problem> problems = design.validate(registry.get(), SLIDER_CONTEXT);
        if (!problems.isEmpty()) {
            saveStatus = NOT_SAVED + problems.getFirst().message();
            return;
        }
        Path file = current.saveFolder().resolve("design").resolve(name + ".json");
        try {
            SafeFiles.write(
                    file,
                    new GsonBuilder().setPrettyPrinting().create().toJson(DataFormat.write(design))
                            + "\n");
        } catch (IOException e) {
            saveStatus = NOT_SAVED + e.getMessage();
            return;
        }
        int bytes = DesignCodec.encode(design, registry.get()).length;
        current.reload().run();
        designIndex = Math.max(0, designs().stream().map(Design::id).toList().indexOf(id));
        session.id = id;
        characterName.set(id.toString());
        saveStatus = "Saved " + id + "; " + bytes + " bytes to send";
        log.info("Saved the design {} to {}, {} bytes encoded", id, file, bytes);
    }

    /**
     * Press Save, for scripts.
     *
     * @return What the save did.
     */
    String pressSave() {
        save();
        return saveStatus;
    }

    /** Check the design shown as a player's and hand it to the game, in the creator. */
    private void saveForPlayer() {
        Design design =
                DesignSnapshot.of(
                        session.look,
                        session.plan,
                        session.prepared,
                        PlayerDesigns.ID,
                        session.plan.variants().get(Math.max(0, session.look.variant())).id(),
                        true);
        List<Problem> problems = design.validate(registry.get(), SLIDER_CONTEXT);
        if (!problems.isEmpty()) {
            saveStatus = NOT_SAVED + problems.getFirst().message();
            return;
        }
        creatorSave.accept(design);
        saveStatus = "Saved; you wear this look in games from now on";
    }

    /**
     * Change the look, then show the change.
     *
     * @param change What to do to the look.
     */
    private void changeLook(Consumer<CharacterLook> change) {
        if (session == null) {
            return;
        }
        change.accept(session.look);
        sync.applySliders(session);
        sync.showWorn(session, CharacterLook.NO_PREVIEW, 0);
    }

    /**
     * Read the settings again after the Content tab changed the folders or which files are read,
     * and show the design again as it stands, reading its files again.
     */
    private void contentChanged() {
        readFiles = Collections.synchronizedMap(new HashMap<>());
        controls.filesChanged();
        current = settings.get();
        showAgain();
    }

    /**
     * Show the design again, with the changes made to it since it was shown: the one still loading
     * or that failed to, if there is one, or the one on the stage. Shows a loaded one if its plan
     * is no longer loaded.
     */
    private void showAgain() {
        final CharacterRegistry definitions = registry.get();
        final boolean shown = session != null && !loadFailed && finishedLoad == loads.get();
        if (asked == null || definitions.get(BodyPlan.class, asked.plan()) == null) {
            showDesign(designIndex);
        } else if (shown) {
            showDesign(
                    DesignSnapshot.of(
                            session.look,
                            session.plan,
                            session.prepared,
                            session.id,
                            session.plan.variants().get(Math.max(0, session.look.variant())).id(),
                            true),
                    true);
        } else {
            final Design now = definitions.get(Design.class, asked.id());
            showDesign(now == null ? asked : now, false);
        }
    }

    /**
     * Show the baked files after a bake: read the design's files again and show it, if the editor
     * is open and reads baked files. Call on the render thread.
     */
    public void filesBaked() {
        if (back != null && CharacterFiles.readsBaked()) {
            contentChanged();
        }
    }

    /**
     * Find a plan's sliders.
     *
     * @param body The plan.
     * @return The sliders, grouped as the panel shows them.
     */
    private List<Slider> findSliders(BodyPlan body) {
        if (body.sliders() == null) {
            slidersTitle.set("No sliders: " + body.id() + " has none");
            return List.of();
        }
        List<Slider> found =
                new ArrayList<>(body.matchingSliders(registry.get().all(Slider.class)));
        // Grouped for the panel, in the order the groups first come
        List<String> groups = found.stream().map(LookTabs::groupOf).distinct().toList();
        found.sort(Comparator.comparingInt(slider -> groups.indexOf(LookTabs.groupOf(slider))));
        slidersTitle.set(body.id() + ", " + found.size() + " sliders");
        return found;
    }

    /**
     * Change what worn wings do, keeping it for wings put on later.
     *
     * @param state What they do, or null to follow the character's motion.
     */
    void setWingState(WingMotion.State state) {
        sync.setWingState(state);
    }

    /**
     * Draw the look panel: a Scales tab with the sliders and a Colors tab with the palette
     * channels. A drag of a slider or the color picker is one change to undo.
     *
     * @param frame The UI frame.
     */
    private void drawSliders(@NonNull UiFrame frame) {
        if (session == null) {
            return;
        }
        if (!session.editing && session.beforeEditVersion != session.look.version()) {
            // Only taken when the look changed, so idle frames don't copy it
            session.beforeEdit = session.look.snapshot();
            session.beforeEditVersion = session.look.version();
        }
        int hovered = LookTabs.NO_SWATCH;
        if (IkGui.beginTabBar("##look-tabs")) {
            if (IkGui.beginTabItem("Scales")) {
                lookTabs.drawScales(session);
                IkGui.endTabItem();
            }
            if (IkGui.beginTabItem("Colors")) {
                hovered = lookTabs.drawColors(session);
                IkGui.endTabItem();
            }
            if (IkGui.beginTabItem("Effects")) {
                lookTabs.drawEffects(session);
                IkGui.endTabItem();
            }
            if (!isCreator() && IkGui.beginTabItem("Equipment")) {
                controls.drawEquipment(session);
                IkGui.endTabItem();
            }
            if (IkGui.beginTabItem("Motion")) {
                controls.drawMotion(session);
                IkGui.endTabItem();
            }
            if (!isCreator() && IkGui.beginTabItem("Align")) {
                drawAlign();
                IkGui.endTabItem();
            }
            IkGui.endTabBar();
        }
        if (session.editing && !IkGui.isAnyItemActive()) {
            session.editing = false;
        }
        // The next frame's tick shows it, see tickFrame
        previewChannel = hovered == LookTabs.NO_SWATCH ? null : lookTabs.colorChannel();
        previewCode = hovered;
    }

    /**
     * Keep the shown character in step with the look, every frame whether or not the GUI is drawn,
     * so scripts and captures work with the GUI off: its effects, its motion, and its colors with
     * any swatch the Colors tab has hovered.
     */
    private void tickFrame() {
        if (session == null) {
            return;
        }
        sync.showFx(session, fxEffects);
        if (session.look.version() != settledVersion || registry.get() != settledFrom) {
            settledVersion = session.look.version();
            settledFrom = registry.get();
            aligner.settle(sync.alignStage(session));
        }
        controls.tickMotion(session);
        if (controls.showBones()) {
            boneView.draw(session.shown, sync.onChain(), sync.springChains(), controls.boneNames());
        }
        sync.showColors(session, previewChannel, previewCode);
        // The Colors tab sets it again each frame it is drawn
        previewChannel = null;
        previewCode = LookTabs.NO_SWATCH;
    }

    /** Remember the look before a drag for undo, once, when the drag starts changing it. */
    private void startEdit() {
        if (!session.editing) {
            session.look.push(session.beforeEdit);
            session.editing = true;
        }
    }

    /** Draw the Align tab: lining up accessories, or posing wings when wings are worn. */
    private void drawAlign() {
        if (!sync.wornWings().isEmpty() && sync.wingMotion() != null) {
            if (IkGui.radioButton("Accessories##align-accessories", !posingWings)) {
                posingWings = false;
            }
            IkGui.sameLine();
            if (IkGui.radioButton("Wings##align-wings", posingWings)) {
                posingWings = true;
            }
        } else {
            posingWings = false;
        }
        if (posingWings) {
            wingPoser.draw(new WingPoser.Stage(session.shown, sync.wornWings(), sync.wingMotion()));
        } else {
            aligner.draw(sync.alignStage(session));
        }
    }

    /**
     * Turn the camera with the mouse where no panel is: left drag turns around the character,
     * middle drag pans, and the wheel zooms. The right button still flies, as everywhere. Moves the
     * camera on through any glide to frame a region.
     */
    private void handleMouse() {
        final IkIO io = IkGui.getIO();
        final Camera camera = GraphicsManager.getScene().getCamera();
        orbit.follow(camera);
        if (IkGui.isMouseClicked(MouseButton.LEFT)) {
            // A press on the Align tab's handles drags them, not the camera
            pressedOnStage =
                    !io.wantCaptureMouse && !aligner.wantsMouse() && !wingPoser.wantsMouse();
        }
        if (IkGui.isMouseClicked(MouseButton.MIDDLE)) {
            middlePressedOnStage = !io.wantCaptureMouse;
        }
        if (pressedOnStage && IkGui.isMouseDragging(MouseButton.LEFT, DRAG_SLOP)) {
            orbit.turn(camera, io.mouseDelta.x, io.mouseDelta.y);
        } else if (middlePressedOnStage && IkGui.isMouseDragging(MouseButton.MIDDLE, DRAG_SLOP)) {
            orbit.pan(camera, io.mouseDelta.x, io.mouseDelta.y, io.displaySize.y);
        }
        if (!io.wantCaptureMouse && io.mouseWheel != 0) {
            orbit.zoom(camera, io.mouseWheel);
        }
        orbit.glide(camera, io.deltaTime / MILLISECONDS);
    }

    /**
     * The crowd scripts show for measuring.
     *
     * @return The crowd.
     */
    CharacterCrowd crowd() {
        return crowd;
    }

    /** Close the editor, putting back what it changed, and go back to what opened it. */
    public void close() {
        if (back == null) {
            return;
        }
        final Runnable goBack = back;
        back = null;
        creatorSave = null;
        loads.incrementAndGet();
        panels.forEach(SpecInstance::close);
        panels.clear();
        GraphicsManager.getWindowManager().removeWindow(INPUT_WINDOW);
        graphics.removeFrameTask(frameTick);
        if (session != null) {
            session.close();
            session = null;
        }
        aligner.release(false);
        wingPoser.release(false);
        sync.forget();
        asked = null;
        motion.detach();
        crowd.clear();
        readFiles = Collections.synchronizedMap(new HashMap<>());
        graphics.particles().setHotReload(false);
        fxEffects.close();
        fxEffects = null;
        stage.leave();
        goBack.run();
    }

    /**
     * Let go of the editor after the plugin's graphics closed, as when the plugin is disabled after
     * them: stop the shown character's timer and forget what was shown, without touching the UI or
     * anything else on the GPU, which went with the graphics. Doesn't go back to what opened it.
     * Call on the thread disabling the plugin, since the render thread is gone.
     *
     * <p>Safe off the render thread: the plugin's graphics only read as closed while it is being
     * disabled once graphics shut down, which closes every context on the render thread as its last
     * tick, so no UI code of the editor runs any more; an unloaded plugin's context closes only
     * after its disabling. What this does touch from other threads is locked or volatile: the shown
     * character's timer is shut down and waited for before its effects close, and the effects and
     * emitters take their own locks.
     */
    public void abandon() {
        if (back == null) {
            return;
        }
        back = null;
        creatorSave = null;
        loads.incrementAndGet();
        panels.clear();
        if (session != null) {
            // Stops its timer, and skips releasing graphics once they are closed
            session.close();
            session = null;
        }
        aligner.release(false);
        wingPoser.release(false);
        sync.forget();
        asked = null;
        motion.detach();
        // Stops their timers, and skips releasing graphics once they are closed
        crowd.clear();
        readFiles = Collections.synchronizedMap(new HashMap<>());
        if (fxEffects != null) {
            // Skips unloading effects once graphics are closed
            fxEffects.close();
            fxEffects = null;
        }
    }

    /**
     * Stop building designs and reading clips, when the plugin is disabled. Builds in flight are
     * interrupted and waited for briefly; ones not started are dropped. Doesn't need graphics, and
     * can be called from any thread. The editor can't show designs afterward.
     */
    public void stopWork() {
        builds.shutdownNow();
        try {
            if (!builds.awaitTermination(STOP_WAIT_MS, TimeUnit.MILLISECONDS)) {
                log.warn("Character editor builds did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Whether the character stands at rest: on the Body tab, so the ruler reads its height true, or
     * when a script asked.
     *
     * @return True if it stands at rest.
     */
    private boolean standsStill() {
        return onBodyTab() || scriptStill;
    }

    /**
     * Whether the parts panel shows the Body tab, rather than the Costume tab.
     *
     * @return True on the Body tab.
     */
    private boolean onBodyTab() {
        return parts.bodyTab();
    }

    /**
     * For scripts: show a design by its ID. Call on the render thread.
     *
     * @param id The design's ID, like "characters:design/fighter".
     * @return False if the editor is closed or no design has that ID.
     */
    boolean showDesignNamed(@NonNull String id) {
        if (back == null) {
            return false;
        }
        List<Design> designs = designs();
        for (int i = 0; i < designs.size(); ++i) {
            if (designs.get(i).id().toString().equals(id)) {
                designIndex = i;
                showDesign(designs.get(i), false);
                return true;
            }
        }
        return false;
    }

    /**
     * For scripts: whether the design asked for last is shown, or failed to load, so what is on the
     * stage won't change by itself. Call on the render thread.
     *
     * @return True once it is.
     */
    boolean isSettled() {
        return back != null && loads.get() > 0 && finishedLoad == loads.get();
    }

    /** For scripts: take off everything that can be taken off. Call on the render thread. */
    void bare() {
        changeLook(CharacterLook::clear);
    }

    /**
     * For scripts: wear a decal, or none. Call on the render thread.
     *
     * @param decalId The decal's ID, or null or empty for none.
     * @param place The plan's decal place, or null for its first.
     * @param first The palette channel the decal's first color takes, or null for its default.
     * @param second The channel its second color takes, or null.
     * @return False if nothing is shown or the plan has no decal places.
     */
    boolean wearDecal(String decalId, String place, String first, String second) {
        return lookTabs.wearDecal(session, decalId, place, first, second);
    }

    /**
     * For scripts: set a slider, as dragging it would. Call on the render thread.
     *
     * @param sliderId The slider's ID.
     * @param value Its value, on every axis of a vector slider.
     * @return False if nothing is shown or the design has no such slider.
     */
    boolean setSlider(@NonNull String sliderId, float value) {
        if (session == null) {
            return false;
        }
        float[] values = session.look.values().get(Id.parse(sliderId));
        if (values == null) {
            return false;
        }
        startEdit();
        Arrays.fill(values, value);
        session.look.touch();
        sync.applySliders(session);
        return true;
    }

    /**
     * For scripts: wear a part, filling the slot that offers it. Call on the render thread.
     *
     * @param partId The part's ID.
     * @return False if nothing is shown or no slot offers the part.
     */
    boolean wear(@NonNull String partId) {
        if (session == null) {
            return false;
        }
        int[] found = PreparedDesign.findOption(session.prepared.optionIds(), partId);
        if (found == null) {
            return false;
        }
        changeLook(changed -> changed.choose(found[0], found[1]));
        return true;
    }

    /**
     * For scripts: draw debug shapes, like the Align tab's markers, or not. Call on the render
     * thread.
     *
     * @param show Whether to draw them.
     */
    void showMarkers(boolean show) {
        stage.showDebug(show);
    }

    /**
     * For scripts: draw the bones over the character, or not. Call on the render thread.
     *
     * @param show Whether to draw them.
     * @param names Whether to name the chains' bones.
     */
    void showBones(boolean show, boolean names) {
        controls.setBones(show, names);
    }

    /**
     * For scripts: where bones are posed now. Call on the render thread.
     *
     * @param prefix What the bones' names start with.
     * @return Each bone's name, head in model space and y axis, joined by "; ", or an empty string.
     */
    String posedHeads(String prefix) {
        if (session == null) {
            return "";
        }
        Skeleton skeleton = session.shown.getSkeleton();
        float[] posed = new float[skeleton.size() * ShownCharacter.BONE_FLOATS];
        if (!session.shown.posedBones(posed)) {
            return "";
        }
        List<String> heads = new ArrayList<>();
        for (int b = 0; b < skeleton.size(); ++b) {
            if (skeleton.name(b).startsWith(prefix)) {
                int at = b * ShownCharacter.BONE_FLOATS;
                heads.add(
                        String.format(
                                Locale.ROOT,
                                "%s %.3f %.3f %.3f along %.2f %.2f %.2f",
                                skeleton.name(b),
                                posed[at],
                                posed[at + 1],
                                posed[at + 2],
                                posed[at + 3],
                                posed[at + 4],
                                posed[at + 5]));
            }
        }
        return String.join("; ", heads);
    }

    /**
     * For scripts: what the shown character draws, to compare with a game's build of the same
     * design. Call on the render thread.
     *
     * @return The description, or an empty string if nothing is shown.
     */
    String fingerprint() {
        return session == null ? "" : session.shown.fingerprint();
    }

    /**
     * For scripts: the parts worn, as the game would show them. Call on the render thread.
     *
     * @return The part IDs, in slot order, or none if nothing is shown.
     */
    List<String> wornIds() {
        List<String> ids = new ArrayList<>();
        if (session == null) {
            return ids;
        }
        for (int slot = 0; slot < session.look.slots().slots().size(); ++slot) {
            int choice = session.look.choice(slot);
            if (choice != CharacterLook.EMPTY && session.look.hiddenBy(slot) == null) {
                String form = session.look.formOf(slot);
                ids.add(
                        session.prepared.optionIds().get(slot).get(choice)
                                + (form == null ? "" : Part.FORM_SEPARATOR + form));
            }
        }
        return ids;
    }

    /**
     * For scripts: put pairs on together, or choose sides alone. Call on the render thread.
     *
     * @param both Whether pairs go on together.
     */
    void setBothSides(boolean both) {
        if (session != null) {
            session.look.setBothSides(both);
        }
    }

    /**
     * For scripts: stand the character at rest, or let it move again. Call on the render thread.
     * Letting it move also leaves the Body tab's rest stance, which headless scripts can't click
     * away from; with the GUI drawn, the tab shown decides again on the next frame.
     *
     * @param still Whether it stands at rest.
     */
    void setStill(boolean still) {
        scriptStill = still;
        if (!still) {
            parts.leaveBodyTab();
        }
        if (session != null) {
            controls.playClip(session, session.clipIndex);
        }
    }

    /**
     * For scripts: move at a speed, as the Motion tab's slider does. Call on the render thread.
     *
     * @param metersPerSecond The speed, 0 to stand.
     */
    void setSpeed(float metersPerSecond) {
        motion.setSpeed(metersPerSecond);
    }

    /**
     * For scripts: look at what the character wears or at one part, from far enough away to see it
     * whole, without gliding. Call on the render thread.
     *
     * @param partId The part to frame, or null for the whole character.
     * @param pitch The pitch, positive looking down.
     * @param yaw The yaw, as {@link OrbitCamera#look} takes it.
     * @param smallest The smallest radius framed, in meters.
     * @return False if nothing is shown or no slot offers the part.
     */
    boolean frame(String partId, double pitch, double yaw, double smallest) {
        if (session == null) {
            return false;
        }
        Vector3f min = new Vector3f();
        Vector3f max = new Vector3f();
        if (partId == null) {
            // What is worn, not every part offered, which reaches far wider
            PartCategories.bounds(
                    session.prepared.character(),
                    session.look.worn(CharacterLook.NO_PREVIEW, 0),
                    min,
                    max);
        } else {
            int[] found = PreparedDesign.findOption(session.prepared.optionIds(), partId);
            if (found == null) {
                return false;
            }
            // A pair, like gloves, is looked at by its left piece
            PartCategories.framedBounds(
                    session.prepared.character(),
                    session.prepared.slots().slots().get(found[0]).options().get(found[1]),
                    min,
                    max);
        }
        Vector3d center =
                new Vector3d((min.x + max.x) / 2.0, (min.y + max.y) / 2.0, (min.z + max.z) / 2.0)
                        .add(CharacterStage.origin());
        double radius = Math.max(smallest, new Vector3f(max).sub(min).length() / 2);
        orbit.look(
                GraphicsManager.getScene().getCamera(),
                center,
                pitch,
                yaw,
                orbit.frameDistance(radius));
        return true;
    }

    /** Reads the mouse each frame for the orbit camera. Draws no window. */
    private final class InputWindow extends GuiWindow {
        /** Set up the window. */
        InputWindow() {
            super(INPUT_WINDOW, WindowFlags.NO_SAVED_SETTINGS);
        }

        @Override
        public void draw(final int width, final int height) {
            handleMouse();
        }

        @Override
        public boolean handleGuiInput(@NonNull Scene scene) {
            return false;
        }
    }
}
