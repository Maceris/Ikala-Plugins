package com.ikalagaming.characters.editor;

import com.ikalagaming.characters.data.DataFormat;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.data.Scale;
import com.ikalagaming.characters.data.Vec3;
import com.ikalagaming.characters.definition.Part;
import com.ikalagaming.characters.definition.Rig;
import com.ikalagaming.characters.gltf.ImportedCharacter;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.characters.view.PartAssembler;
import com.ikalagaming.characters.view.ShownCharacter;
import com.ikalagaming.graphics.DebugDraw;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.gizmo.GizmoView;
import com.ikalagaming.graphics.gizmo.TransformGizmo;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.Viewport;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.scene.OrbitCamera;
import com.ikalagaming.graphics.scene.debug.DebugLine;
import com.ikalagaming.graphics.scene.debug.DebugSphere;

import com.google.gson.JsonObject;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The character editor's Align tab: lines an accessory up on its socket by hand. Its placement
 * (offset along the model's axes, turn and scale about its socket on the rig's reference body, see
 * {@link Part.Placement}) previews live as an extra transform on the socket bone, measures show
 * where the head shows through and how far the accessory sits above the brow, and Save writes the
 * placement into the part's definition, for the design's variant or every variant.
 *
 * @author Ches Burks
 */
@Slf4j
final class AccessoryAligner {
    /** How far a drag moves the offset per pixel, in millimeters. */
    private static final float OFFSET_SPEED = 0.5f;

    /** How far a drag turns per pixel, in degrees. */
    private static final float TURN_SPEED = 0.25f;

    /** How far a drag scales per pixel. */
    private static final float SCALE_SPEED = 0.002f;

    /** How far above the brow bone an accessory's bottom snaps to, in meters. */
    static final float BROW_GAP = 0.035f;

    /** How far above the head an accessory rests, in meters. */
    static final float REST_GAP = 0.004f;

    /** How far away the view buttons put the camera, in meters. */
    private static final double VIEW_DISTANCE = 0.9;

    /** How big the markers for points of the head that show are, in meters. */
    private static final double MARKER_RADIUS = 0.004;

    /** The most markers drawn, so a hat far off doesn't draw thousands. */
    private static final int MAX_MARKERS = 400;

    /** Markers for points of the head that show: orange. */
    private static final int SHOWING_COLOR = Color.rgba(255, 140, 0, 255);

    /** The brow line: cyan. */
    private static final int BROW_COLOR = Color.rgba(0, 220, 255, 255);

    /** The bone the accessory's bottom snaps above. */
    static final String BROW_BONE = "brow.L";

    /** The slot whose parts are the head. */
    static final String HEAD_SLOT = "head";

    /** What Ctrl snaps moves to, in meters. */
    private static final float SNAP_MOVE = 0.005f;

    /** What Ctrl snaps turns to, in degrees. */
    private static final float SNAP_TURN = 5;

    /** What Ctrl snaps scales to. */
    private static final float SNAP_SCALE = 0.05f;

    /** The smallest scale the handles set, as the field allows. */
    private static final float MIN_SCALE = 0.2f;

    /** The largest scale the handles set, as the field allows. */
    private static final float MAX_SCALE = 5;

    /** Millimeters per meter. */
    private static final float MILLIMETERS = 1000;

    /**
     * An accessory being worn.
     *
     * @param socket The socket it is on.
     * @param part Its definition, as loaded now.
     * @param built Its definition when its shown meshes were built, which a save since then leaves
     *     behind.
     * @param meshes Its meshes among the character's parts.
     */
    record Worn(
            @NonNull String socket,
            @NonNull Part part,
            @NonNull Part built,
            @NonNull List<Integer> meshes) {
        /**
         * Its saved placement, if the shown meshes were built with another.
         *
         * @param variant The design's variant.
         * @return The placement, or null if they show it.
         */
        Part.Placement movedTo(@NonNull String variant) {
            final Part.Placement saved = part.placementFor(variant);
            return saved.equals(built.placementFor(variant)) ? null : saved;
        }
    }

    /**
     * Where an accessory is held.
     *
     * @param bone The socket bone, or -1.
     * @param rest The bone's rest transform in model space, on the shown skeleton.
     * @param pivot Where the socket is on the rig's rest skeleton, which placements turn about.
     */
    private record Mount(int bone, Matrix4f rest, Vector3f pivot) {}

    /**
     * What the tab works on this frame.
     *
     * @param character The shown character's parts, at rest in model space.
     * @param shown The shown character.
     * @param accessories The accessories worn.
     * @param head The meshes of the worn head.
     * @param variant The design's variant.
     * @param origin Where the character stands; it faces +Z, unturned.
     */
    record Stage(
            @NonNull ImportedCharacter character,
            @NonNull ShownCharacter shown,
            @NonNull List<Worn> accessories,
            @NonNull List<Integer> head,
            @NonNull String variant,
            @NonNull Vector3dc origin) {}

    /** Points the editor's camera. */
    interface Views {
        /**
         * Look at a point.
         *
         * @param point The point, in world space.
         * @param pitch The pitch, positive looking down.
         * @param yaw The yaw, 0 looking along -z.
         * @param distance How far away to be.
         */
        void look(Vector3dc point, double pitch, double yaw, double distance);
    }

    /** Draws the markers. */
    private final DebugDraw debug;

    /** The loaded definitions. */
    private final Supplier<CharacterRegistry> registry;

    /** Loads the definitions again, after a save. */
    private final Runnable reload;

    /** Points the camera. */
    private final Views views;

    /** The socket being lined up, or null before one is picked. */
    private String socket;

    /** The accessory being lined up, or null. */
    private Id partId;

    /** The shown character the placement was read for. */
    private ShownCharacter readFor;

    /** The placement built into the shown mesh, which the preview moves on from. */
    private Part.Placement built = Part.Placement.NONE;

    /** The placement as saved, which undoing goes back to. */
    private Part.Placement saved = Part.Placement.NONE;

    /**
     * Whether the next read keeps an unsaved placement, when the same character was built again.
     */
    private boolean keepUnsaved;

    /** The bones of the shown character moved to their accessories' saved placements. */
    private final Set<Integer> settled = new HashSet<>();

    /** The placement's offset, in millimeters. */
    private final float[] offset = new float[3];

    /** The placement's turn, in degrees. */
    private final float[] turn = new float[3];

    /** The placement's scale along its turned x, y and z axes. */
    private final float[] scale = {1, 1, 1};

    /** The scale field for all three axes at once, as the scales' geometric mean. */
    private final float[] overall = {1};

    /** Whether Save writes the placement for every variant rather than the design's. */
    private boolean everyVariant;

    /** The socket bone, or -1. */
    private int bone = -1;

    /** The socket bone's rest transform in model space, on the shown skeleton. */
    private final Matrix4f socketRest = new Matrix4f();

    /** Where the socket is on the rig's rest skeleton, which placements turn about. */
    private final Vector3f pivot = new Vector3f();

    /** The definitions the rest skeleton was built from. */
    private CharacterRegistry restFrom;

    /** The rig the rest skeleton is of. */
    private Id restRig;

    /** The rig's rest skeleton, or null if it gives none. */
    private Skeleton restSkeleton;

    /** The last measures, or null to measure again. */
    private AccessoryFit.Seat seat;

    /** The accessory's lowest point less the brow's height, as last measured. */
    private float browGap = Float.NaN;

    /** What the last save or snap did, or null. */
    private String status;

    /** Whether the placement changed since it was read or saved. */
    private boolean unsaved;

    /** The handles drawn on the accessory for moving, turning and scaling it with the mouse. */
    private final TransformGizmo gizmo = new TransformGizmo();

    /** The offset when the handles' drag started, in millimeters. */
    private final float[] dragOffset = new float[3];

    /** The turn when the handles' drag started, in degrees. */
    private final float[] dragTurn = new float[3];

    /** The scale when the handles' drag started. */
    private final float[] dragScale = {1, 1, 1};

    /** Whether the handles were being dragged last frame, to tell when a drag starts. */
    private boolean wasDragging;

    /** The IkGui frame the handles were last updated in, to tell whether the tab is open. */
    private int gizmoFrame = -1;

    /**
     * Set up the tab.
     *
     * @param debug Draws the markers.
     * @param registry The loaded definitions.
     * @param reload Loads the definitions again.
     * @param views Points the camera.
     */
    AccessoryAligner(
            @NonNull DebugDraw debug,
            @NonNull Supplier<CharacterRegistry> registry,
            @NonNull Runnable reload,
            @NonNull Views views) {
        this.debug = debug;
        this.registry = registry;
        this.reload = reload;
        this.views = views;
        gizmo.setSnap(SNAP_MOVE, SNAP_TURN, SNAP_SCALE);
    }

    /**
     * Whether the handles want the mouse this frame, so the editor's camera should leave it alone.
     *
     * @return True while the mouse is on a handle or dragging one, with the tab open.
     */
    boolean wantsMouse() {
        return gizmoFrame >= IkGui.getFrameCount() - 1 && gizmo.wantsMouse();
    }

    /**
     * The rest skeleton of a character's rig, which placements turn about, built again when the
     * definitions are reloaded.
     *
     * @param character The character.
     * @return The skeleton, or the character's own if its rig gives no rest.
     */
    private Skeleton restSkeleton(ImportedCharacter character) {
        CharacterRegistry definitions = registry.get();
        Id rigId = character.rig().id();
        if (definitions != restFrom || !rigId.equals(restRig)) {
            restFrom = definitions;
            restRig = rigId;
            Rig rig = definitions.get(Rig.class, rigId);
            restSkeleton = rig != null && rig.hasRest() ? rig.skeleton() : null;
        }
        return restSkeleton == null ? character.skeleton() : restSkeleton;
    }

    /**
     * Draw the tab and preview the placement.
     *
     * @param stage What it works on.
     */
    void draw(@NonNull Stage stage) {
        if (stage.accessories().isEmpty()) {
            IkGui.textDisabled("Put an accessory on a socket to line it up");
            return;
        }
        Worn worn = pickSocket(stage);
        if (readFor != stage.shown() || !worn.part().id().equals(partId)) {
            read(stage, worn);
        }
        IkGui.text(worn.part().id().toString());
        IkGui.textDisabled(
                "Body type "
                        + stage.variant()
                        + (worn.part().placement().containsKey(stage.variant())
                                ? ", its own placement"
                                : ""));

        boolean changed = false;
        IkGui.separatorText("Placement: x across, y up, z forward");
        changed |= IkGui.dragFloat3("Offset (mm)", offset, OFFSET_SPEED, -500, 500, "%.1f");
        changed |= IkGui.dragFloat3("Turn (deg)", turn, TURN_SPEED, -180, 180, "%.1f");
        changed |= IkGui.dragFloat3("Scale", scale, SCALE_SPEED, MIN_SCALE, MAX_SCALE, "%.3f");
        overall[0] = (float) Math.cbrt(scale[0] * scale[1] * scale[2]);
        float before = overall[0];
        if (IkGui.dragFloat("Scale all", overall, SCALE_SPEED, MIN_SCALE, MAX_SCALE, "%.3f")
                && before > 0) {
            // Every axis grows by the same share, keeping their proportions
            float factor = overall[0] / before;
            for (int i = 0; i < 3; ++i) {
                scale[i] = Math.clamp(scale[i] * factor, MIN_SCALE, MAX_SCALE);
            }
            changed = true;
        }
        if (IkGui.button("Bottom to brow")) {
            changed |= snapToBrow(stage, worn);
        }
        IkGui.sameLine();
        if (IkGui.button("Rest on head")) {
            changed |= restOnHead(stage, worn);
        }
        IkGui.sameLine();
        if (IkGui.button("Center")) {
            changed |= center(stage, worn);
        }
        changed |= drawHandles(stage);
        if (changed) {
            unsaved = true;
            status = null;
            preview(stage);
        }

        IkGui.separatorText("Fit");
        if (seat == null) {
            measure(stage, worn);
        }
        IkGui.text(
                Float.isNaN(browGap)
                        ? "No brow bone"
                        : String.format(
                                Locale.ROOT,
                                "Bottom %.1f mm above the brow",
                                browGap * MILLIMETERS));
        IkGui.text(
                Float.isNaN(seat.gap())
                        ? "Nothing of it is over the head"
                        : String.format(
                                Locale.ROOT,
                                "Could drop %.1f mm before resting on the head",
                                seat.gap() * MILLIMETERS));
        if (seat.showingCount() == 0) {
            IkGui.text("No head shows through");
        } else {
            IkGui.textColored(
                    SHOWING_COLOR, seat.showingCount() + " points of the head show (orange)");
        }
        drawMarkers(stage);

        IkGui.separatorText("View");
        Vector3d middle = middle(stage, worn);
        if (IkGui.button("Front")) {
            views.look(middle, 0, 0, VIEW_DISTANCE);
        }
        IkGui.sameLine();
        if (IkGui.button("Side")) {
            views.look(middle, 0, Math.PI / 2, VIEW_DISTANCE);
        }
        IkGui.sameLine();
        if (IkGui.button("Back")) {
            views.look(middle, 0, Math.PI, VIEW_DISTANCE);
        }
        IkGui.sameLine();
        if (IkGui.button("Top")) {
            views.look(middle, OrbitCamera.MAX_PITCH, 0, VIEW_DISTANCE);
        }

        IkGui.separatorText("Save");
        if (IkGui.checkbox("For every body type", everyVariant)) {
            everyVariant = !everyVariant;
        }
        if (IkGui.button(unsaved ? "Save*" : "Save")) {
            save(worn, stage.variant());
        }
        IkGui.sameLine();
        if (IkGui.button("Undo changes")) {
            setFields(saved);
            unsaved = false;
            preview(stage);
        }
        IkGui.sameLine();
        if (IkGui.button("Clear")) {
            setFields(Part.Placement.NONE);
            unsaved = true;
            preview(stage);
        }
        if (status != null) {
            IkGui.textWrapped(status);
        }
    }

    /**
     * Draw the handles' settings and key hints, update the handles on the accessory, and apply
     * their drag to the fields.
     *
     * @param stage What the tab works on.
     * @return Whether the fields changed.
     */
    private boolean drawHandles(Stage stage) {
        IkGui.separatorText("Handles");
        TransformGizmo.Mode mode = gizmo.getMode();
        if (IkGui.radioButton("Move##handle-move", mode == TransformGizmo.Mode.MOVE)) {
            gizmo.setMode(TransformGizmo.Mode.MOVE);
        }
        IkGui.sameLine();
        if (IkGui.radioButton("Turn##handle-turn", mode == TransformGizmo.Mode.ROTATE)) {
            gizmo.setMode(TransformGizmo.Mode.ROTATE);
        }
        IkGui.sameLine();
        if (IkGui.radioButton("Scale##handle-scale", mode == TransformGizmo.Mode.SCALE)) {
            gizmo.setMode(TransformGizmo.Mode.SCALE);
        }
        IkGui.sameLine();
        boolean local = gizmo.getSpace() == TransformGizmo.Space.LOCAL;
        if (IkGui.checkbox("Its own axes", local)) {
            gizmo.setSpace(local ? TransformGizmo.Space.WORLD : TransformGizmo.Space.LOCAL);
        }
        for (String hint : TransformGizmo.KEY_HINTS) {
            IkGui.textDisabled(hint);
        }
        if (bone < 0) {
            return false;
        }
        gizmoFrame = IkGui.getFrameCount();
        gizmo.handleKeys();

        Viewport viewport = IkGui.getMainViewport();
        GizmoView view =
                GizmoView.of(
                        GraphicsManager.getScene(),
                        viewport.position.x,
                        viewport.position.y,
                        viewport.size.x,
                        viewport.size.y);
        // Placements turn and scale about the socket on the reference body, moved by the offset
        Vector3d at =
                new Vector3d(stage.origin())
                        .add(
                                pivot.x + offset[0] / MILLIMETERS,
                                pivot.y + offset[1] / MILLIMETERS,
                                pivot.z + offset[2] / MILLIMETERS);
        TransformGizmo.Drag drag =
                gizmo.update(view, at, turnMatrix(turn), TransformGizmo.Input.fromIkGui());
        gizmo.draw(IkGui.getBackgroundDrawList());
        boolean started = gizmo.isDragging() && !wasDragging;
        wasDragging = gizmo.isDragging();
        if (drag == null) {
            return false;
        }
        if (started) {
            System.arraycopy(offset, 0, dragOffset, 0, 3);
            System.arraycopy(turn, 0, dragTurn, 0, 3);
            System.arraycopy(scale, 0, dragScale, 0, 3);
        }
        float[] before = fieldValues();
        applyDrag(drag);
        float[] after = fieldValues();
        // A click on a handle that doesn't move it changes nothing to save
        return !Arrays.equals(before, after);
    }

    /**
     * Every field's value, to tell whether a drag changed any.
     *
     * @return The offset, turn and scale.
     */
    private float[] fieldValues() {
        return new float[] {
            offset[0], offset[1], offset[2], turn[0], turn[1], turn[2], scale[0], scale[1], scale[2]
        };
    }

    /**
     * Set the fields from what they were when the drag started and the drag so far.
     *
     * @param drag The drag.
     */
    private void applyDrag(TransformGizmo.Drag drag) {
        System.arraycopy(dragOffset, 0, offset, 0, 3);
        System.arraycopy(dragTurn, 0, turn, 0, 3);
        System.arraycopy(dragScale, 0, scale, 0, 3);
        if (drag.canceled()) {
            return;
        }
        switch (drag.mode()) {
            case MOVE -> {
                offset[0] += drag.move().x() * MILLIMETERS;
                offset[1] += drag.move().y() * MILLIMETERS;
                offset[2] += drag.move().z() * MILLIMETERS;
            }
            case ROTATE -> {
                Matrix3f turned =
                        new Matrix3f()
                                .rotation(drag.angle(), drag.axis())
                                .mul(turnMatrix(dragTurn));
                Vector3f angles = turned.getEulerAnglesXYZ(new Vector3f());
                turn[0] = (float) Math.toDegrees(angles.x);
                turn[1] = (float) Math.toDegrees(angles.y);
                turn[2] = (float) Math.toDegrees(angles.z);
            }
            case SCALE -> {
                // Scale handles follow the placement's own turned axes, which it scales along
                float[] grown = {drag.scale().x(), drag.scale().y(), drag.scale().z()};
                for (int i = 0; i < 3; ++i) {
                    scale[i] = Math.clamp(dragScale[i] * grown[i], MIN_SCALE, MAX_SCALE);
                }
            }
        }
    }

    /**
     * A placement's turn as a matrix, built the way {@link Part.Placement#matrix} builds it.
     *
     * @param degrees The turn about x, y and z, in degrees.
     * @return The matrix.
     */
    static Matrix3f turnMatrix(float[] degrees) {
        return new Matrix3f()
                .rotationXYZ(
                        (float) Math.toRadians(degrees[0]),
                        (float) Math.toRadians(degrees[1]),
                        (float) Math.toRadians(degrees[2]));
    }

    /**
     * Let go of the shown character, as another replaces it or the editor closes.
     *
     * @param again Whether the same character comes back, built again, so an unsaved placement is
     *     kept.
     */
    void release(boolean again) {
        readFor = null;
        settled.clear();
        unsaved &= again;
        keepUnsaved = unsaved;
    }

    /**
     * Show each accessory where it is saved, whether or not the tab is open: the shown meshes keep
     * the placement they were built with. The one being lined up stays where the fields put it, for
     * as long as it is worn. Call when what is worn or the definitions change.
     *
     * @param stage What is worn.
     */
    void settle(@NonNull Stage stage) {
        final Set<Integer> before = new HashSet<>(settled);
        settled.clear();
        boolean editing = false;
        for (Worn worn : stage.accessories()) {
            final Mount mount = mount(stage, worn);
            if (mount.bone() < 0) {
                continue;
            }
            if (readFor == stage.shown()
                    && worn.socket().equals(socket)
                    && worn.part().id().equals(partId)) {
                editing = true;
                settled.add(mount.bone());
                continue;
            }
            final Part.Placement moved = worn.movedTo(stage.variant());
            if (moved != null) {
                stage.shown()
                        .setAdjustment(
                                mount.bone(),
                                adjustment(
                                        mount, worn.built().placementFor(stage.variant()), moved));
                settled.add(mount.bone());
            }
        }
        if (!editing && readFor == stage.shown()) {
            before.add(bone);
            readFor = null;
            unsaved = false;
        }
        before.removeAll(settled);
        before.forEach(left -> stage.shown().setAdjustment(left, null));
    }

    /**
     * How a socket bone moves to show an accessory's meshes placed another way than they were
     * built, in the bone's space at rest.
     *
     * @param mount Where the accessory is held.
     * @param from The placement its meshes were built with.
     * @param to The placement to show.
     * @return The transform.
     */
    private static Matrix4f adjustment(Mount mount, Part.Placement from, Part.Placement to) {
        return new Matrix4f(mount.rest())
                .invert()
                .mul(to.matrix(mount.pivot(), new Matrix4f()))
                .mul(from.matrix(mount.pivot(), new Matrix4f()).invert())
                .mul(mount.rest());
    }

    /**
     * Find where an accessory is held.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     * @return Its mount.
     */
    private Mount mount(Stage stage, Worn worn) {
        ImportedCharacter.Part mesh = stage.character().parts().get(worn.meshes().getFirst());
        int joint = mesh.joints().length == 0 ? -1 : mesh.joints()[0];
        Matrix4f rest = new Matrix4f();
        Vector3f at = new Vector3f();
        if (joint >= 0) {
            stage.character().skeleton().inverseBind(joint, rest).invert();
            PartAssembler.restPosition(restSkeleton(stage.character()), joint, at);
        }
        return new Mount(joint, rest, at);
    }

    /**
     * Draw the socket picker and find the accessory on the picked socket.
     *
     * @param stage What the tab works on.
     * @return The accessory.
     */
    private Worn pickSocket(Stage stage) {
        Worn picked =
                stage.accessories().stream()
                        .filter(worn -> worn.socket().equals(socket))
                        .findFirst()
                        .orElse(stage.accessories().getFirst());
        if (IkGui.beginCombo("Socket", picked.socket())) {
            for (Worn worn : stage.accessories()) {
                if (IkGui.selectable(worn.socket(), worn == picked)) {
                    picked = worn;
                }
            }
            IkGui.endCombo();
        }
        if (!picked.socket().equals(socket)) {
            // Moving to another socket drops the unsaved preview on this one
            socket = picked.socket();
            settle(stage);
        }
        return picked;
    }

    /**
     * Start on an accessory: read its saved placement, and the one its shown mesh was built with.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     */
    private void read(Stage stage, Worn worn) {
        final boolean keep = keepUnsaved && worn.part().id().equals(partId);
        keepUnsaved = false;
        readFor = stage.shown();
        partId = worn.part().id();
        built = worn.built().placementFor(stage.variant());
        saved = worn.part().placementFor(stage.variant());
        if (!keep) {
            setFields(saved);
            unsaved = false;
        }
        status = null;
        Mount mount = mount(stage, worn);
        bone = mount.bone();
        socketRest.set(mount.rest());
        pivot.set(mount.pivot());
        // What was on the bone last may not have been this accessory
        settle(stage);
        preview(stage);
        seat = null;
    }

    /**
     * Show the fields' values.
     *
     * @param placement The placement.
     */
    private void setFields(Part.Placement placement) {
        Vec3 moved = placement.offset() == null ? Vec3.ZERO : placement.offset();
        offset[0] = moved.x() * MILLIMETERS;
        offset[1] = moved.y() * MILLIMETERS;
        offset[2] = moved.z() * MILLIMETERS;
        Vec3 turned = placement.rotate() == null ? Vec3.ZERO : placement.rotate();
        turn[0] = turned.x();
        turn[1] = turned.y();
        turn[2] = turned.z();
        scale[0] = placement.scale().x();
        scale[1] = placement.scale().y();
        scale[2] = placement.scale().z();
        seat = null;
    }

    /**
     * The placement the fields hold.
     *
     * @return The placement, rounded to a tenth of a millimeter and a hundredth of a degree.
     */
    Part.Placement placement() {
        Vec3 moved =
                new Vec3(
                        DefinitionFiles.round(offset[0] / MILLIMETERS, 4),
                        DefinitionFiles.round(offset[1] / MILLIMETERS, 4),
                        DefinitionFiles.round(offset[2] / MILLIMETERS, 4));
        Vec3 turned =
                new Vec3(
                        DefinitionFiles.round(turn[0], 2),
                        DefinitionFiles.round(turn[1], 2),
                        DefinitionFiles.round(turn[2], 2));
        return new Part.Placement(
                Vec3.ZERO.equals(moved) ? null : moved,
                Vec3.ZERO.equals(turned) ? null : turned,
                new Scale(
                        Math.max(0.01f, DefinitionFiles.round(scale[0], 4)),
                        Math.max(0.01f, DefinitionFiles.round(scale[1], 4)),
                        Math.max(0.01f, DefinitionFiles.round(scale[2], 4))));
    }

    /**
     * How the placement moves the shown mesh, which was built with {@link #built}, in model space.
     *
     * @param out Where to put it.
     * @return out.
     */
    private Matrix4f moveFromBuilt(Matrix4f out) {
        return placement().matrix(pivot, out).mul(built.matrix(pivot, new Matrix4f()).invert());
    }

    /**
     * Show the fields' placement on the character.
     *
     * @param stage What the tab works on.
     */
    private void preview(Stage stage) {
        if (bone < 0) {
            return;
        }
        Part.Placement placed = unsaved ? placement() : saved;
        stage.shown()
                .setAdjustment(
                        bone,
                        placed.equals(built)
                                ? null
                                : adjustment(new Mount(bone, socketRest, pivot), built, placed));
        seat = null;
    }

    /**
     * Measure how the accessory sits, as placed now.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     */
    private void measure(Stage stage, Worn worn) {
        AccessoryFit.Mesh accessory = accessoryMesh(stage, worn);
        AccessoryFit.Mesh head = headMesh(stage);
        seat =
                head == null
                        ? new AccessoryFit.Seat(new float[0], Float.NaN)
                        : AccessoryFit.seat(head, accessory);
        float brow = browHeight(stage);
        browGap = Float.isNaN(brow) ? Float.NaN : accessory.bottom() - brow;
    }

    /**
     * The accessory's triangles as placed now.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     * @return The triangles.
     */
    private AccessoryFit.Mesh accessoryMesh(Stage stage, Worn worn) {
        return AccessoryFit.mesh(
                worn.meshes().stream().map(stage.character().parts()::get).toList(),
                moveFromBuilt(new Matrix4f()));
    }

    /**
     * The worn head's triangles.
     *
     * @param stage What the tab works on.
     * @return The triangles, or null if no head is worn.
     */
    private static AccessoryFit.Mesh headMesh(Stage stage) {
        if (stage.head().isEmpty()) {
            return null;
        }
        return AccessoryFit.mesh(
                stage.head().stream().map(stage.character().parts()::get).toList(), null);
    }

    /**
     * The brow bone's height at rest on the rig's reference body, which accessories are fitted to.
     * A skeleton moved onto the rig from another can have its brow elsewhere, as the brow turns
     * with a head bone that points another way.
     *
     * @param stage What the tab works on.
     * @return The height, or NaN if the rig has no brow bone.
     */
    private float browHeight(Stage stage) {
        Skeleton skeleton = restSkeleton(stage.character());
        int brow = skeleton.index(BROW_BONE);
        if (brow < 0) {
            return Float.NaN;
        }
        return PartAssembler.restPosition(skeleton, brow, new Vector3f()).y;
    }

    /**
     * Move the placement by a distance in model space.
     *
     * @param model The distance, in meters.
     */
    private void moveBy(Vector3f model) {
        offset[0] += model.x * MILLIMETERS;
        offset[1] += model.y * MILLIMETERS;
        offset[2] += model.z * MILLIMETERS;
    }

    /**
     * Raise or lower the accessory so its bottom is {@link #BROW_GAP} above the brow.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     * @return Whether it moved.
     */
    private boolean snapToBrow(Stage stage, Worn worn) {
        float brow = browHeight(stage);
        if (Float.isNaN(brow) || bone < 0) {
            status = "The rig has no " + BROW_BONE + " bone";
            return false;
        }
        float bottom = accessoryMesh(stage, worn).bottom();
        moveBy(new Vector3f(0, brow + BROW_GAP - bottom, 0));
        status =
                String.format(
                        Locale.ROOT,
                        "Bottom moved to %.0f mm above the brow",
                        BROW_GAP * MILLIMETERS);
        return true;
    }

    /**
     * Drop or raise the accessory until it rests {@link #REST_GAP} above the head.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     * @return Whether it moved.
     */
    private boolean restOnHead(Stage stage, Worn worn) {
        AccessoryFit.Mesh head = headMesh(stage);
        if (head == null || bone < 0) {
            status = "No head is worn";
            return false;
        }
        AccessoryFit.Seat now = AccessoryFit.seat(head, accessoryMesh(stage, worn));
        if (Float.isNaN(now.gap())) {
            status = "Nothing of it is over the head";
            return false;
        }
        moveBy(new Vector3f(0, REST_GAP - now.gap(), 0));
        status = "Dropped onto the head";
        return true;
    }

    /**
     * Center the accessory side to side over the head. Front to back stays, since a cap's visor or
     * a hat's feather would pull a box's middle off the head.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     * @return Whether it moved.
     */
    private boolean center(Stage stage, Worn worn) {
        AccessoryFit.Mesh head = headMesh(stage);
        if (head == null || bone < 0) {
            status = "No head is worn";
            return false;
        }
        AccessoryFit.Mesh accessory = accessoryMesh(stage, worn);
        float headMiddle = AccessoryFit.middleAbove(head, accessory.bottom());
        float middle = AccessoryFit.middleAbove(accessory, accessory.bottom());
        if (Float.isNaN(headMiddle) || Float.isNaN(middle)) {
            status = "The head doesn't reach the accessory";
            return false;
        }
        moveBy(new Vector3f(headMiddle - middle, 0, 0));
        status = "Centered side to side";
        return true;
    }

    /**
     * The middle of the accessory as placed now, in world space.
     *
     * @param stage What the tab works on.
     * @param worn The accessory.
     * @return The point.
     */
    private Vector3d middle(Stage stage, Worn worn) {
        AccessoryFit.Mesh accessory = accessoryMesh(stage, worn);
        Vector3f middle = new Vector3f(accessory.min()).add(accessory.max()).mul(0.5f);
        return new Vector3d(stage.origin()).add(middle.x, middle.y, middle.z);
    }

    /**
     * Mark the points of the head that show, and the brow line.
     *
     * @param stage What the tab works on.
     */
    private void drawMarkers(Stage stage) {
        Vector3dc origin = stage.origin();
        float[] showing = seat.showing();
        int step = Math.max(1, showing.length / 3 / MAX_MARKERS);
        for (int i = 0; i < showing.length; i += 3 * step) {
            debug.draw(
                    new DebugSphere(
                            new Vector3d(origin).add(showing[i], showing[i + 1], showing[i + 2]),
                            MARKER_RADIUS,
                            SHOWING_COLOR,
                            true));
        }
        float brow = browHeight(stage);
        if (!Float.isNaN(brow)) {
            double y = origin.y() + brow;
            debug.draw(
                    new DebugLine(
                            new Vector3d(origin.x() - 0.15, y, origin.z() + 0.15),
                            new Vector3d(origin.x() + 0.15, y, origin.z() + 0.15),
                            BROW_COLOR,
                            true));
        }
    }

    /**
     * Write the placement into the part's definition file, then load the definitions again.
     *
     * @param worn The accessory.
     * @param variant The design's variant.
     */
    private void save(Worn worn, String variant) {
        Id id = worn.part().id();
        Path file;
        try {
            file = DefinitionFiles.find(registry.get(), id);
        } catch (IOException e) {
            status = "Not saved: " + e.getMessage();
            return;
        }
        if (file == null) {
            status = "Not saved: no definition file of " + id + " is on disk";
            return;
        }
        String key = everyVariant ? Part.ANY_VARIANT : variant;
        try {
            writePlacement(file, id, key, placement());
            saved = placement();
        } catch (IOException | IllegalArgumentException e) {
            status = "Not saved: " + e.getMessage();
            return;
        }
        unsaved = false;
        status =
                "Saved the placement for "
                        + (everyVariant ? "every body type" : variant)
                        + " to "
                        + file.getFileName();
        log.info("Saved the placement of {} for {} to {}", id, key, file);
        reload.run();
    }

    /**
     * Write a placement into a definition file. Comment lines at the top of the file stay; a file
     * with comments further down is left alone, since writing it again would drop them.
     *
     * @param file The file.
     * @param id The part's ID.
     * @param variant The variant to place it for, or {@link Part#ANY_VARIANT}.
     * @param placement The placement.
     * @throws IOException If the file can't be read or written.
     * @throws IllegalArgumentException If the file has comments past its top or lacks the part.
     */
    static void writePlacement(Path file, Id id, String variant, Part.Placement placement)
            throws IOException {
        DefinitionFiles.write(
                file,
                id,
                definition -> {
                    JsonObject placements =
                            definition.has(Part.FIELD_PLACEMENT)
                                    ? definition.getAsJsonObject(Part.FIELD_PLACEMENT)
                                    : new JsonObject();
                    placements.add(variant, DataFormat.write(placement));
                    definition.add(Part.FIELD_PLACEMENT, placements);
                });
    }
}
