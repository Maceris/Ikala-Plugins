package com.ikalagaming.factory.registry;

import com.ikalagaming.factory.world.BreakRule;
import com.ikalagaming.factory.world.Medium;
import com.ikalagaming.factory.world.MovementProfile;
import com.ikalagaming.factory.world.OrientKind;
import com.ikalagaming.factory.world.PlaceKind;
import com.ikalagaming.factory.world.RelativeFace;
import com.ikalagaming.util.schema.Field;
import com.ikalagaming.util.schema.Schema;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The fields of the game's flat content files, by kind folder: what their readers read, with the
 * defaults they use, so the game checks files and editors make forms from the same declarations.
 * Block, item and water looks are read by the client, but declared here, where tools that don't
 * load the client can find them. World generation's kinds declare theirs with their factories.
 */
public final class ContentSchemas {
    /** The kind folder of block looks. */
    public static final String LOOKS_FOLDER = "looks/block";

    /** The kind folder of item looks. */
    public static final String ITEM_LOOKS_FOLDER = "looks/item";

    /** The kind folder of water looks. */
    public static final String WATER_LOOKS_FOLDER = "looks/water";

    /** The model block looks use when they name none. */
    public static final String DEFAULT_MODEL = "lotomation:block/cube_all";

    /** The highest tier a block may need. */
    public static final int MAX_TIER = 20;

    /** The longest a block may take to break with the right tool, in seconds. */
    public static final double MAX_HARDNESS = 3600;

    /** The model name of a fluid, whose shape is made in code. */
    public static final String FLUID_MODEL = "fluid";

    /**
     * The model name of a form drawn as nothing, like a door's upper half, which its lower half's
     * model two cells tall draws.
     */
    public static final String NO_MODEL = "none";

    /** The field naming a texture. */
    public static final String KEY_TEXTURE = "texture";

    /** The field naming a render material. */
    public static final String KEY_MATERIAL = "material";

    /** The folder textures are in. */
    public static final String TEXTURES_FOLDER = "textures";

    /** The folder render materials are in. */
    public static final String RENDER_MATERIALS_FOLDER = "render_materials";

    /** How a collision or selection box is described. */
    private static final String DESC_BOX = "A box within the block's cell";

    /** A material: what blocks and items are made of. */
    public static final Schema MATERIAL =
            Schema.of(
                    "material",
                    Field.textList(
                            DefinitionLoader.KEY_TAGS,
                            DefinitionLoader.TAGS_KIND,
                            "Its tags, like solid or flammable"),
                    Field.reference(
                            DefinitionLoader.KEY_PARENT,
                            DefinitionLoader.MATERIALS_FOLDER,
                            null,
                            "The material this one is a kind of, whose tags it has too"));

    /**
     * One box of a block's collision, in 1/16 m grid steps from the low corner of its cell, 0 to
     * 16.
     */
    public static final Schema BOX =
            Schema.of(
                    "box",
                    Field.numbers(DefinitionLoader.KEY_FROM, 3, "The low corner: x, y, z")
                            .asRequired(),
                    Field.numbers(DefinitionLoader.KEY_TO, 3, "The high corner: x, y, z")
                            .asRequired());

    /** How a block is broken. */
    public static final Schema BREAK =
            Schema.of(
                    "break",
                    Field.choice(
                            DefinitionLoader.KEY_ACTION,
                            BreakRule.BREAK,
                            "The action a tool needs to break it well: break for hard blocks, chop"
                                    + " for wood and plants, dig for loose blocks. Bare hands and"
                                    + " other actions take "
                                    + BreakRule.WRONG_TOOL_FACTOR
                                    + " times as long",
                            BreakRule.BREAK,
                            BreakRule.CHOP,
                            BreakRule.DIG),
                    Field.integer(
                            DefinitionLoader.KEY_TIER,
                            0,
                            0,
                            MAX_TIER,
                            "The tier a tool needs to break it at all; 0 for none, so bare hands"
                                    + " can"),
                    Field.number(
                            DefinitionLoader.KEY_HARDNESS,
                            BreakRule.DEFAULT.hardnessMillis() / 1000.0,
                            0,
                            MAX_HARDNESS,
                            "Seconds to break with the right tool at speed 1; 0 breaks at once"));

    /** One form of a block: a shape its states may take, and what it is aimed at and stands on. */
    public static final Schema FORM =
            Schema.of(
                    "form",
                    collision("What of this form stops movement, as it faces north"),
                    Field.list(
                            DefinitionLoader.KEY_OUTLINE,
                            Field.object("box", ContentSchemas.BOX, DESC_BOX),
                            "What of this form is aimed at, when that isn't its collision or the"
                                    + " block's outline"),
                    Field.choice(
                            DefinitionLoader.KEY_SUPPORT,
                            DefinitionLoader.CLIMB_NONE,
                            "The face this form needs held, as it faces north; left out, the"
                                    + " block's: down for a torch on a floor, front on a wall",
                            climbNames()));

    /** A block. */
    public static final Schema BLOCK =
            Schema.of(
                    "block",
                    Field.reference(
                            DefinitionLoader.KEY_MATERIAL,
                            DefinitionLoader.MATERIALS_FOLDER,
                            null,
                            "What it is made of"),
                    Field.textList(
                            DefinitionLoader.KEY_TAGS,
                            DefinitionLoader.TAGS_KIND,
                            "Its own tags, beside its material's"),
                    collision(
                            "What of it stops movement: full (the default), a whole block; none;"
                                    + " or boxes on the 1/16 m grid, as it faces north"),
                    Field.list(
                            DefinitionLoader.KEY_OUTLINE,
                            Field.object("box", ContentSchemas.BOX, DESC_BOX),
                            "What of it is aimed at and outlined, when that isn't its collision:"
                                    + " boxes on the 1/16 m grid, as it faces north, for a block"
                                    + " without collision such as a grass tuft"),
                    Field.choice(
                            DefinitionLoader.KEY_CLIMB,
                            DefinitionLoader.CLIMB_NONE,
                            "The face of its cell a body inside climbs by, as it faces north:"
                                    + " front for a ladder against the wall it faces",
                            climbNames()),
                    Field.choice(
                            DefinitionLoader.KEY_SUPPORT,
                            DefinitionLoader.CLIMB_NONE,
                            "The face of its cell that must be against a solid face of the block"
                                    + " beyond, as it faces north, or it breaks: front for a"
                                    + " ladder's wall",
                            climbNames()),
                    Field.map(
                            DefinitionLoader.KEY_STATES,
                            Field.textList("values", null, "The values, the default first"),
                            "Its state keys, each with the values it can take"),
                    Field.choice(
                            DefinitionLoader.KEY_ORIENT,
                            OrientKind.NONE.fileName(),
                            "How its state turns it: none; facing (north, east, south, west);"
                                    + " facing6 (the four and up, down); axis (x, y, z); stairs"
                                    + " (facing, half, shape); slab (half)",
                            orientNames()),
                    Field.map(
                            DefinitionLoader.KEY_FORMS,
                            Field.object("form", FORM, "A form and its collision"),
                            "Its forms, when its states take different shapes; a state key picks"
                                    + " one by value, or stairs by shape"),
                    Field.choice(
                            DefinitionLoader.KEY_PLACE,
                            PlaceKind.PLAIN.fileName(),
                            "How placing it sets its state: plain; facing_player; facing_face;"
                                    + " axis_face; stairs; slab; door; floor_or_wall",
                            placeNames()),
                    Field.choice(
                            DefinitionLoader.KEY_MEDIUM,
                            Medium.AIR.fileName(),
                            "What fills the rest of its cell: air, a fluid to swim in, or thick,"
                                    + " passable but slow like a cobweb",
                            mediumNames()),
                    Field.flag(
                            DefinitionLoader.KEY_ITEM,
                            true,
                            "Whether it is also an item, with its material and tags"),
                    Field.object(
                            DefinitionLoader.KEY_BREAK,
                            BREAK,
                            "How it is broken; 1 s with a pick, 5 s by hand when left out"));

    /**
     * A collision field: a whole block, none, or boxes.
     *
     * @param description What it is.
     * @return The field.
     */
    private static Field collision(@NonNull String description) {
        return Field.union(
                DefinitionLoader.KEY_COLLISION,
                description,
                Field.choice(
                        "name",
                        DefinitionLoader.COLLISION_FULL,
                        "A whole block, or none",
                        DefinitionLoader.COLLISION_FULL,
                        DefinitionLoader.COLLISION_NONE),
                Field.list(
                        "boxes",
                        Field.object("box", ContentSchemas.BOX, DESC_BOX),
                        "Boxes within the block's cell"));
    }

    /**
     * The names a block's climb or support may take: none, or a face.
     *
     * @return The names.
     */
    private static String[] climbNames() {
        final List<String> names = new ArrayList<>();
        names.add(DefinitionLoader.CLIMB_NONE);
        for (RelativeFace face : RelativeFace.values()) {
            names.add(face.fileName());
        }
        return names.toArray(String[]::new);
    }

    /**
     * The names of the orient kinds.
     *
     * @return The names.
     */
    private static String[] orientNames() {
        return Arrays.stream(OrientKind.values()).map(OrientKind::fileName).toArray(String[]::new);
    }

    /**
     * The names of the place kinds.
     *
     * @return The names.
     */
    private static String[] placeNames() {
        return Arrays.stream(PlaceKind.values()).map(PlaceKind::fileName).toArray(String[]::new);
    }

    /**
     * The names of the media.
     *
     * @return The names.
     */
    private static String[] mediumNames() {
        return Arrays.stream(Medium.values()).map(Medium::fileName).toArray(String[]::new);
    }

    /** What using an item on a block does. */
    public static final Schema USE =
            Schema.of(
                    "use",
                    Field.reference(
                            DefinitionLoader.KEY_PLACE,
                            DefinitionLoader.BLOCKS_FOLDER,
                            null,
                            "The block it places by the rules of placing that block, without being"
                                    + " used up, like fire from a flint and steel"));

    /** An item that isn't a block. */
    public static final Schema ITEM =
            Schema.of(
                    "item",
                    Field.reference(
                            DefinitionLoader.KEY_MATERIAL,
                            DefinitionLoader.MATERIALS_FOLDER,
                            null,
                            "What it is made of"),
                    Field.textList(
                            DefinitionLoader.KEY_TAGS, DefinitionLoader.TAGS_KIND, "Its tags"),
                    Field.object(
                            DefinitionLoader.KEY_USE,
                            USE,
                            "What using it on a block does; left out, nothing"));

    /** The key for a look's forms. */
    public static final String KEY_LOOK_FORMS = "forms";

    /** The key for a look's slots. */
    public static final String KEY_SLOTS = "slots";

    /** The key for the light a look gives off. */
    public static final String KEY_LIGHT = "light";

    /** The key for a look's particle effects. */
    public static final String KEY_EFFECTS = "effects";

    /** The key for a light's color. */
    public static final String KEY_COLOR = "color";

    /** The key for a light's intensity. */
    public static final String KEY_INTENSITY = "intensity";

    /** The key for how far a light reaches. */
    public static final String KEY_RANGE = "range";

    /** The key for how much a light flickers. */
    public static final String KEY_FLICKER = "flicker";

    /** The key for where in its cell a light or effect is. */
    public static final String KEY_AT = "at";

    /** The key for an effect's name. */
    public static final String KEY_EFFECT = "effect";

    /** The folder particle effects are in. */
    public static final String EFFECTS_FOLDER = "effects";

    /** The middle of a cell, in sixteenths: where lights and effects are unless they say. */
    private static final List<Double> MIDDLE = List.of(8.0, 8.0, 8.0);

    /** The light a look gives off: a point light in its cell. */
    public static final Schema LIGHT =
            Schema.of(
                    KEY_LIGHT,
                    Field.numbers(
                            KEY_COLOR,
                            List.of(1.0, 1.0, 1.0),
                            "Its color, linear RGB, brightest channel 1"),
                    Field.number(
                            KEY_INTENSITY, 0, 0, Double.MAX_VALUE, "How bright it is, in candela"),
                    Field.number(
                            KEY_RANGE,
                            0,
                            0,
                            64,
                            "How far it reaches, in meters; 0 for as far as its intensity carries"),
                    Field.number(
                            KEY_FLICKER,
                            0,
                            0,
                            1,
                            "How much it flickers: the most of its intensity a flicker takes away"),
                    Field.numbers(
                            KEY_AT,
                            MIDDLE,
                            "Where it is in the cell, in sixteenths, as the block faces north"));

    /** A particle effect a look shows in its cell. */
    public static final Schema EFFECT =
            Schema.of(
                    KEY_EFFECT,
                    Field.reference(KEY_EFFECT, EFFECTS_FOLDER, null, "The effect").asRequired(),
                    Field.numbers(
                            KEY_AT,
                            MIDDLE,
                            "Where it comes from in the cell, in sixteenths, as the block faces"
                                    + " north"));

    /** How one form of a block is drawn. */
    public static final Schema LOOK_FORM =
            Schema.of(
                    "look form",
                    Field.reference(
                            "model",
                            "models",
                            null,
                            "The form's model, as it faces north, or none to draw nothing, as for"
                                    + " a door's upper half"),
                    Field.object(
                            KEY_LIGHT,
                            LIGHT,
                            "The light this form gives off, where it differs from the look's"),
                    Field.list(
                            KEY_EFFECTS,
                            Field.object(KEY_EFFECT, EFFECT, "A particle effect"),
                            "The effects this form shows, where they differ from the look's"));

    /** What one material slot of a model is drawn with. */
    public static final Schema SLOT =
            Schema.of(
                    "slot",
                    Field.reference(KEY_TEXTURE, TEXTURES_FOLDER, null, "The slot's texture"),
                    Field.reference(
                            KEY_MATERIAL,
                            RENDER_MATERIALS_FOLDER,
                            null,
                            "How the slot's surface reflects light; the default is matte"));

    /** A block's look: what it is drawn with. */
    public static final Schema LOOK =
            Schema.of(
                    "look",
                    Field.reference(
                            "model",
                            "models",
                            DEFAULT_MODEL,
                            "Its model, or fluid for a fluid, whose shape follows its level"),
                    Field.reference(KEY_TEXTURE, TEXTURES_FOLDER, null, "Its texture"),
                    Field.reference(
                            KEY_MATERIAL,
                            RENDER_MATERIALS_FOLDER,
                            null,
                            "How its surface reflects light; the default is matte"),
                    Field.map(
                            KEY_LOOK_FORMS,
                            Field.object("form", LOOK_FORM, "How the form is drawn"),
                            "A model for each of the block's forms, by form name"),
                    Field.map(
                            KEY_SLOTS,
                            Field.object("slot", SLOT, "What the slot is drawn with"),
                            "A texture and material for each of the model's slots, by slot name;"
                                    + " slots left out take the look's own"),
                    Field.object(KEY_LIGHT, LIGHT, "The light it gives off, if any"),
                    Field.list(
                            KEY_EFFECTS,
                            Field.object(KEY_EFFECT, EFFECT, "A particle effect"),
                            "Particle effects it shows, like flames and smoke"));

    /**
     * An item's look: a picture its icon shows and its model is made from. Items that aren't blocks
     * need one; a block's item looks like its block unless it has one, as a torch's does.
     */
    public static final Schema ITEM_LOOK =
            Schema.of(
                    "item look",
                    Field.reference(
                            KEY_TEXTURE,
                            TEXTURES_FOLDER,
                            null,
                            "Its picture, 16 by 16 pixels: its icon, and lying in the world a"
                                    + " model one pixel thick with its clear pixels left out"),
                    Field.reference(
                            KEY_MATERIAL,
                            RENDER_MATERIALS_FOLDER,
                            null,
                            "How its surface reflects light; the default is matte"));

    /** How water looks in a biome: what is in it, and how far the wind has blown over it. */
    public static final Schema WATER_LOOK =
            Schema.of(
                    "water look",
                    Field.number(
                            "chlorophyll",
                            0,
                            0,
                            Double.MAX_VALUE,
                            "Algae, in mg/m^3: green, and cloudier as it rises"),
                    Field.number(
                            "cdom",
                            0,
                            0,
                            Double.MAX_VALUE,
                            "Dissolved organic matter, absorption at 440 nm per meter: yellow"
                                    + " brown"),
                    Field.number(
                            "sediment",
                            0,
                            0,
                            Double.MAX_VALUE,
                            "Suspended sediment, in g/m^3: silty and scattering"),
                    Field.number(
                            "fetch",
                            Double.POSITIVE_INFINITY,
                            0,
                            Double.POSITIVE_INFINITY,
                            "How far the wind has blown over the water, in meters; waves grow with"
                                    + " it, without limit by default"));

    /** How a kind of creature moves, for navigation. */
    public static final Schema MOVEMENT =
            Schema.of(
                    "movement",
                    Field.choice(
                            DefinitionLoader.KEY_SIZE,
                            "medium",
                            "The box it plans with: tiny (half a block), small (one block),"
                                    + " medium (1 x 2 x 1), large (2), huge (3) or gargantuan (4)",
                            "tiny",
                            "small",
                            "medium",
                            "large",
                            "huge",
                            "gargantuan"),
                    Field.number(
                            DefinitionLoader.KEY_WALK_SPEED,
                            4.3,
                            0.1,
                            100,
                            "How fast it walks, in m/s"),
                    Field.number(
                            DefinitionLoader.KEY_SPRINT_SPEED,
                            5.6,
                            0.1,
                            100,
                            "How fast it sprints, in m/s"),
                    Field.number(
                            DefinitionLoader.KEY_JUMP_HEIGHT,
                            1.25,
                            0,
                            16,
                            "How high its feet rise in a jump, in meters; it jumps onto ledges up"
                                    + " to this high"),
                    Field.integer(
                            DefinitionLoader.KEY_GAP,
                            2,
                            0,
                            16,
                            "The most empty blocks in a row it jumps across"),
                    Field.number(
                            DefinitionLoader.KEY_SAFE_DROP,
                            3,
                            0,
                            256,
                            "The highest drop that doesn't hurt it, in meters"),
                    Field.number(
                            DefinitionLoader.KEY_MAX_DROP,
                            12,
                            0,
                            256,
                            "The highest drop it takes at all, in meters"),
                    Field.number(
                            DefinitionLoader.KEY_HURT_COST,
                            500,
                            0,
                            1_000_000,
                            "What each meter of drop beyond the safe one costs, in milliseconds"),
                    Field.choice(
                            DefinitionLoader.KEY_CLIMBING,
                            "none",
                            "What it climbs: none; climbable, blocks with climbable faces such as"
                                    + " ladders; or any, every solid face that isn't unclimbable,"
                                    + " ceilings included",
                            "none",
                            "climbable",
                            "any"),
                    Field.number(
                            DefinitionLoader.KEY_CLIMB_SPEED,
                            2.35,
                            0.1,
                            100,
                            "How fast it climbs, in m/s"),
                    Field.flag(
                            DefinitionLoader.KEY_DOORS,
                            false,
                            "Whether it opens doors and gates; for one that doesn't, a closed door"
                                    + " is a wall"),
                    Field.choice(
                            DefinitionLoader.KEY_HARMFUL,
                            "avoid",
                            "What it does about places with harmful blocks such as fire: ignore"
                                    + " them; avoid them, entering one only when the way round"
                                    + " costs more than harmful_cost; or refuse to enter them",
                            "ignore",
                            "avoid",
                            "refuse"),
                    Field.number(
                            DefinitionLoader.KEY_HARMFUL_COST,
                            MovementProfile.HARMFUL_COST,
                            0,
                            1_000_000,
                            "What entering a harmful place costs on top of the move, in"
                                    + " milliseconds, for a profile that avoids them"),
                    Field.number(
                            DefinitionLoader.KEY_FLY_SPEED,
                            0,
                            0,
                            100,
                            "How fast it flies, in m/s; 0, the default, for one that doesn't"
                                    + " fly"),
                    Field.number(
                            DefinitionLoader.KEY_SWIM_SPEED,
                            0,
                            0,
                            100,
                            "How fast it swims, in m/s; 0, the default, for one that sinks"
                                    + " and walks the bottom"),
                    Field.flag(
                            DefinitionLoader.KEY_LEAVES_FLUID,
                            true,
                            "Whether it leaves water; false for a fish, which must swim"),
                    Field.integer(
                            DefinitionLoader.KEY_LEAP,
                            0,
                            0,
                            MovementProfile.Specials.MOST_BLOCKS,
                            "The longest leap it makes, in blocks across, with the ability"
                                    + " button; 0, the default, for one that doesn't leap"),
                    Field.number(
                            DefinitionLoader.KEY_LEAP_HEIGHT,
                            0,
                            0,
                            16,
                            "How high its feet rise in a leap, in meters"),
                    Field.number(
                            DefinitionLoader.KEY_GLIDE_SPEED,
                            0,
                            0,
                            100,
                            "How fast it moves across while gliding, in m/s; 0, the default, for"
                                    + " one that doesn't glide"),
                    Field.number(
                            DefinitionLoader.KEY_GLIDE_SINK,
                            0,
                            0,
                            100,
                            "How fast it falls while gliding, in m/s"),
                    Field.number(
                            DefinitionLoader.KEY_TELEPORT,
                            0,
                            0,
                            MovementProfile.Specials.MOST_BLOCKS,
                            "How far it teleports, in blocks, through anything in between; 0,"
                                    + " the default, for one that doesn't"),
                    Field.number(
                            DefinitionLoader.KEY_TELEPORT_TIME,
                            0,
                            0,
                            100,
                            "How long a teleport takes, in seconds"),
                    Field.number(
                            DefinitionLoader.KEY_TELEPORT_COOLDOWN,
                            0,
                            0,
                            3600,
                            "How long after a teleport it can teleport again, in seconds; 0,"
                                    + " the default, for a blink, which paths plan with"));

    /** A creature kind: how it moves and the box it moves as. */
    public static final Schema CREATURE =
            Schema.of(
                    "creature",
                    Field.reference(
                            DefinitionLoader.KEY_MOVEMENT,
                            DefinitionLoader.MOVEMENT_FOLDER,
                            null,
                            "The movement profile it plans and moves with"),
                    Field.number(
                            DefinitionLoader.KEY_WIDTH,
                            0.6,
                            0.0625,
                            4,
                            "Its body's width along x and z, in meters; no wider than its"
                                    + " profile's size"),
                    Field.number(
                            DefinitionLoader.KEY_HEIGHT,
                            1.8,
                            0.0625,
                            4,
                            "Its body's height, in meters; no taller than its profile's size"),
                    Field.number(
                            DefinitionLoader.KEY_EYE_HEIGHT,
                            1.62,
                            0,
                            4,
                            "Its eyes' height above its feet, in meters; within its body"),
                    Field.color(
                            DefinitionLoader.KEY_COLOR,
                            null,
                            "The color its box is drawn in; one is picked from its name if"
                                    + " none is given"));

    /** The schemas by kind folder. */
    private static final Map<String, Schema> BY_FOLDER =
            Map.of(
                    DefinitionLoader.MATERIALS_FOLDER,
                    MATERIAL,
                    DefinitionLoader.BLOCKS_FOLDER,
                    BLOCK,
                    DefinitionLoader.ITEMS_FOLDER,
                    ITEM,
                    LOOKS_FOLDER,
                    LOOK,
                    ITEM_LOOKS_FOLDER,
                    ITEM_LOOK,
                    WATER_LOOKS_FOLDER,
                    WATER_LOOK,
                    DefinitionLoader.MOVEMENT_FOLDER,
                    MOVEMENT,
                    DefinitionLoader.CREATURES_FOLDER,
                    CREATURE);

    /** Not made. */
    private ContentSchemas() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * The schema of a kind of content file.
     *
     * @param folder The kind folder, like {@code blocks} or {@code looks/water}.
     * @return The schema, or empty if the kind has none here.
     */
    public static Optional<Schema> forFolder(@NonNull String folder) {
        return Optional.ofNullable(BY_FOLDER.get(folder));
    }
}
