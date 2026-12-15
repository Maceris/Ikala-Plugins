package com.ikalagaming.graphics.options;

import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.GraphicsSettings;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * The graphics options players choose on the Graphics screen, see {@link GraphicsOptionsScreen},
 * and the file they are saved in. Each option is a list of choices that sets some of the {@link
 * GraphicsSettings}; every one takes effect from the next frame. The file holds only the options a
 * player has chosen, by option and choice key, so new defaults reach everyone else; options and
 * choices it doesn't know are ignored. Main thread only.
 */
@Slf4j
public final class GraphicsOptions {

    /** The settings file's map of option to choice. */
    public static final String OPTIONS_KEY = "options";

    /** The choice key of a toggle that is on. */
    public static final String ON = "true";

    /** The choice key of a toggle that is off. */
    public static final String OFF = "false";

    /** The choice key of a low setting, for the quality and the point light shadows. */
    public static final String LOW = "low";

    /** The choice key of a medium setting, for the quality and the point light shadows. */
    public static final String MEDIUM = "medium";

    /** The choice key of a high setting, for the quality and the point light shadows. */
    public static final String HIGH = "high";

    /** The choice key of path-traced Ultra quality. */
    public static final String ULTRA = "ultra";

    /** The general rendering quality. */
    public static final String QUALITY = "quality";

    /** Temporal anti-aliasing. */
    public static final String ANTI_ALIASING = "anti-aliasing";

    /** Bloom. */
    public static final String BLOOM = "bloom";

    /** Ambient occlusion, from the occupancy volume and the depth buffer. */
    public static final String AMBIENT_OCCLUSION = "ambient-occlusion";

    /** How many point lights cast shadows, from shadow maps. */
    public static final String POINT_SHADOWS = "point-shadows";

    /** Shadows from see-through surfaces, tinted by them. */
    public static final String TRANSLUCENT_SHADOWS = "translucent-shadows";

    /** The most frames a second. */
    public static final String FRAME_RATE = "frame-rate";

    /** How much brighter or darker than the exposure picked the image shows. */
    public static final String EXPOSURE_COMPENSATION = "exposure-compensation";

    /**
     * One choice of an option.
     *
     * @param key How it is saved.
     * @param label The key of its name in the Graphics plugin's strings.
     * @param available Whether it is offered, asked each time the choices are shown, for choices
     *     only some devices have.
     */
    public record Choice(
            @NonNull String key, @NonNull String label, @NonNull BooleanSupplier available) {

        /**
         * A choice always offered.
         *
         * @param key How it is saved.
         * @param label The key of its name in the Graphics plugin's strings.
         */
        public Choice(@NonNull String key, @NonNull String label) {
            this(key, label, () -> true);
        }
    }

    /**
     * An option.
     *
     * @param id How it is saved.
     * @param label The key of its name in the Graphics plugin's strings.
     * @param choices Its choices.
     * @param current Which choice the settings hold now, by key; an unknown key shows none.
     * @param apply Sets the settings for a choice, by key.
     */
    public record Option(
            @NonNull String id,
            @NonNull String label,
            @NonNull List<Choice> choices,
            @NonNull Function<GraphicsSettings, String> current,
            @NonNull BiConsumer<GraphicsSettings, String> apply) {

        /**
         * The index of the choice the settings hold now.
         *
         * @param settings The settings.
         * @return The index, or -1 if they hold none of the choices.
         */
        public int selected(@NonNull GraphicsSettings settings) {
            final String key = current.apply(settings);
            final List<Choice> offered = offered();
            for (int i = 0; i < offered.size(); ++i) {
                if (offered.get(i).key().equals(key)) {
                    return i;
                }
            }
            return -1;
        }

        /**
         * The choices offered on this device, in order, which the screen lists.
         *
         * @return The available choices.
         */
        public List<Choice> offered() {
            final List<Choice> offered = new ArrayList<>(choices.size());
            for (Choice choice : choices) {
                if (choice.available().getAsBoolean()) {
                    offered.add(choice);
                }
            }
            return offered;
        }

        /**
         * Whether a key names one of the choices.
         *
         * @param key The key.
         * @return True if it does.
         */
        public boolean has(String key) {
            for (Choice choice : choices) {
                if (choice.key().equals(key)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** The choices of a toggle. */
    private static final List<Choice> TOGGLE =
            List.of(new Choice(ON, "GRAPHICS_ON"), new Choice(OFF, "GRAPHICS_OFF"));

    /** The point light shadow budgets, by choice key. */
    private static final Map<String, Integer> SHADOW_BUDGETS =
            Map.of("off", 0, LOW, 2, MEDIUM, 4, HIGH, 8);

    /** The exposure compensations, in stops, by choice key. */
    private static final Map<String, Float> COMPENSATIONS =
            Map.of(
                    "-2", -2f, "-1.5", -1.5f, "-1", -1f, "-0.5", -0.5f, "0", 0f, "0.5", 0.5f, "1",
                    1f, "1.5", 1.5f, "2", 2f);

    /** The frame rate limits, by choice key; 0 follows the display. */
    private static final Map<String, Integer> FRAME_RATES =
            Map.of("display", 0, "30", 30, "60", 60, "120", 120, "144", 144, "240", 240);

    /** Every option, in the order the screen shows them. */
    public static final List<Option> OPTIONS =
            List.of(
                    new Option(
                            QUALITY,
                            "GRAPHICS_QUALITY",
                            List.of(
                                    new Choice(LOW, "GRAPHICS_LOW"),
                                    new Choice(MEDIUM, "GRAPHICS_MEDIUM"),
                                    new Choice(HIGH, "GRAPHICS_HIGH"),
                                    new Choice(
                                            ULTRA,
                                            "GRAPHICS_ULTRA",
                                            GraphicsManager::supportsUltra)),
                            settings -> qualityOf(settings).name().toLowerCase(Locale.ROOT),
                            (settings, key) ->
                                    setQuality(
                                            settings,
                                            GraphicsSettings.Quality.valueOf(
                                                    key.toUpperCase(Locale.ROOT)))),
                    new Option(
                            ANTI_ALIASING,
                            "GRAPHICS_ANTI_ALIASING",
                            TOGGLE,
                            settings -> String.valueOf(settings.taa),
                            (settings, key) -> settings.taa = ON.equals(key)),
                    new Option(
                            BLOOM,
                            "GRAPHICS_BLOOM",
                            TOGGLE,
                            settings -> String.valueOf(settings.bloom),
                            (settings, key) -> settings.bloom = ON.equals(key)),
                    new Option(
                            AMBIENT_OCCLUSION,
                            "GRAPHICS_AMBIENT_OCCLUSION",
                            TOGGLE,
                            settings -> String.valueOf(settings.occupancyAo || settings.contactAo),
                            (settings, key) -> {
                                settings.occupancyAo = ON.equals(key);
                                settings.contactAo = ON.equals(key);
                            }),
                    new Option(
                            POINT_SHADOWS,
                            "GRAPHICS_POINT_SHADOWS",
                            List.of(
                                    new Choice("off", "GRAPHICS_OFF"),
                                    new Choice(LOW, "GRAPHICS_LOW"),
                                    new Choice(MEDIUM, "GRAPHICS_MEDIUM"),
                                    new Choice(HIGH, "GRAPHICS_HIGH")),
                            settings -> keyOf(SHADOW_BUDGETS, settings.pointShadowBudget),
                            (settings, key) ->
                                    settings.pointShadowBudget = SHADOW_BUDGETS.get(key)),
                    new Option(
                            TRANSLUCENT_SHADOWS,
                            "GRAPHICS_TRANSLUCENT_SHADOWS",
                            TOGGLE,
                            settings -> String.valueOf(settings.translucentShadows),
                            (settings, key) -> settings.translucentShadows = ON.equals(key)),
                    new Option(
                            EXPOSURE_COMPENSATION,
                            "GRAPHICS_EXPOSURE_COMPENSATION",
                            List.of(
                                    new Choice("-2", "GRAPHICS_EV_MINUS_2"),
                                    new Choice("-1.5", "GRAPHICS_EV_MINUS_1_5"),
                                    new Choice("-1", "GRAPHICS_EV_MINUS_1"),
                                    new Choice("-0.5", "GRAPHICS_EV_MINUS_0_5"),
                                    new Choice("0", "GRAPHICS_EV_0"),
                                    new Choice("0.5", "GRAPHICS_EV_PLUS_0_5"),
                                    new Choice("1", "GRAPHICS_EV_PLUS_1"),
                                    new Choice("1.5", "GRAPHICS_EV_PLUS_1_5"),
                                    new Choice("2", "GRAPHICS_EV_PLUS_2")),
                            settings -> keyOf(COMPENSATIONS, settings.exposureCompensation),
                            (settings, key) ->
                                    settings.exposureCompensation = COMPENSATIONS.get(key)),
                    new Option(
                            FRAME_RATE,
                            "GRAPHICS_FRAME_RATE",
                            List.of(
                                    new Choice("display", "GRAPHICS_FRAME_RATE_DISPLAY"),
                                    new Choice("30", "GRAPHICS_FRAME_RATE_30"),
                                    new Choice("60", "GRAPHICS_FRAME_RATE_60"),
                                    new Choice("120", "GRAPHICS_FRAME_RATE_120"),
                                    new Choice("144", "GRAPHICS_FRAME_RATE_144"),
                                    new Choice("240", "GRAPHICS_FRAME_RATE_240")),
                            settings -> keyOf(FRAME_RATES, Math.max(0, settings.targetFPS)),
                            (settings, key) -> setTargetFps(settings, FRAME_RATES.get(key))));

    /** The settings' choices as they were before any were applied, to tell what a player chose. */
    private final Map<String, String> defaults = new LinkedHashMap<>();

    /** The choices players made, by option. */
    private final Map<String, String> chosen = new LinkedHashMap<>();

    /** The settings they apply to. */
    private final GraphicsSettings settings;

    /** Where they are saved, or null to not save them. */
    private Path file;

    /**
     * Options for some settings, remembering what the settings hold now as the defaults.
     *
     * @param settings The settings.
     */
    public GraphicsOptions(@NonNull GraphicsSettings settings) {
        this.settings = settings;
        for (Option option : OPTIONS) {
            defaults.put(option.id(), option.current().apply(settings));
        }
    }

    /**
     * Read the saved choices from a file and apply them, and save to it from now on. A missing file
     * is no choices.
     *
     * @param settingsFile The settings file, or null to keep choices only in memory.
     */
    public void open(Path settingsFile) {
        file = settingsFile;
        if (file == null || !Files.exists(file)) {
            return;
        }
        final Object root;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = new Yaml().load(reader);
        } catch (IOException | RuntimeException e) {
            log.warn("Could not read the graphics options from {}", file, e);
            return;
        }
        if (!(root instanceof Map<?, ?> map)
                || !(map.get(OPTIONS_KEY) instanceof Map<?, ?> saved)) {
            return;
        }
        for (Option option : OPTIONS) {
            final Object value = saved.get(option.id());
            if (value == null) {
                continue;
            }
            // A hand edited "on" or true reads as a boolean
            final String key = String.valueOf(value);
            if (option.has(key)) {
                chosen.put(option.id(), key);
                option.apply().accept(settings, key);
            } else {
                log.warn("Unknown choice {} for the graphics option {}", key, option.id());
            }
        }
    }

    /**
     * Choose an option's choice, apply it and save.
     *
     * @param id The option.
     * @param index The choice's index.
     * @return True if the option and choice exist.
     */
    public boolean choose(@NonNull String id, int index) {
        for (Option option : OPTIONS) {
            final List<Choice> offered = option.offered();
            if (option.id().equals(id) && index >= 0 && index < offered.size()) {
                final String key = offered.get(index).key();
                option.apply().accept(settings, key);
                if (key.equals(defaults.get(id))) {
                    chosen.remove(id);
                } else {
                    chosen.put(id, key);
                }
                save();
                return true;
            }
        }
        return false;
    }

    /** Put every option back on its default, and save. */
    public void resetAll() {
        for (Option option : OPTIONS) {
            final String key = defaults.get(option.id());
            if (option.has(key)) {
                option.apply().accept(settings, key);
            }
        }
        chosen.clear();
        save();
    }

    /**
     * The choices players made, by option, for tests.
     *
     * @return A copy.
     */
    Map<String, String> chosen() {
        return Map.copyOf(chosen);
    }

    /**
     * The settings they apply to.
     *
     * @return The settings.
     */
    GraphicsSettings settings() {
        return settings;
    }

    /** Save the choices players made, replacing the file in one step. */
    public void save() {
        final Path file = this.file;
        if (file == null || (chosen.isEmpty() && !Files.exists(file))) {
            return;
        }
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            final Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                final DumperOptions options = new DumperOptions();
                options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
                new Yaml(options).dump(Map.of(OPTIONS_KEY, new LinkedHashMap<>(chosen)), writer);
            }
            Files.move(
                    temporary,
                    file,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            log.warn("Could not save the graphics options to {}", file, e);
        }
    }

    /**
     * Whether settings are the running graphics', whose quality and frame rate change through the
     * graphics manager.
     *
     * @param settings The settings.
     * @return True if they are and graphics have started.
     */
    private static boolean live(@NonNull GraphicsSettings settings) {
        return settings == GraphicsManager.getSettings() && GraphicsManager.isInitialized();
    }

    /**
     * The quality settings hold, or for the running graphics', the one last asked for.
     *
     * @param settings The settings.
     * @return The quality.
     */
    private static GraphicsSettings.Quality qualityOf(@NonNull GraphicsSettings settings) {
        return live(settings) ? GraphicsManager.getRequestedQuality() : settings.quality;
    }

    /**
     * Set the quality: directly before graphics start, through the graphics manager after.
     *
     * @param settings The settings.
     * @param quality The quality.
     */
    private static void setQuality(
            @NonNull GraphicsSettings settings, @NonNull GraphicsSettings.Quality quality) {
        if (live(settings)) {
            GraphicsManager.setQuality(quality);
        } else {
            settings.quality = quality;
        }
    }

    /**
     * Set the frame rate limit, through the graphics manager for the running graphics' settings.
     *
     * @param settings The settings.
     * @param target The frames a second, 0 to follow the display.
     */
    private static void setTargetFps(@NonNull GraphicsSettings settings, int target) {
        if (settings == GraphicsManager.getSettings()) {
            GraphicsManager.setTargetFPS(target);
        } else {
            settings.targetFPS = target;
        }
    }

    /**
     * The key a value is under.
     *
     * @param map Values by key.
     * @param value The value.
     * @return Its key, or the value as text if no key has it.
     */
    private static <T> String keyOf(@NonNull Map<String, T> map, T value) {
        for (Map.Entry<String, T> entry : map.entrySet()) {
            if (entry.getValue().equals(value)) {
                return entry.getKey();
            }
        }
        return String.valueOf(value);
    }
}
