package com.ikalagaming.factory.client;

import com.ikalagaming.factory.FactoryClientPlugin;
import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.input.InputAction;
import com.ikalagaming.graphics.input.KeyBinding;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;

/**
 * The actions Lotomation registers for players to bind. Each one's name and category come from the
 * plugin's strings, as {@code CONTROL_<name>} and {@code CONTROL_CATEGORY_<category>}.
 */
public final class GameControls {

    /** The namespace of the IDs. */
    private static final String NAMESPACE = "lotomation:";

    /** Category string keys. */
    private static final String MOVEMENT = "MOVEMENT";

    private static final String INTERFACE = "INTERFACE";

    private static final String HOTBAR = "HOTBAR";

    /** The category of doing things to the world. */
    private static final String ACTIONS = "ACTIONS";

    public static final String FORWARD = NAMESPACE + "forward";
    public static final String BACK = NAMESPACE + "back";
    public static final String LEFT = NAMESPACE + "left";
    public static final String RIGHT = NAMESPACE + "right";
    public static final String JUMP = NAMESPACE + "jump";
    public static final String SNEAK = NAMESPACE + "sneak";
    public static final String SPRINT = NAMESPACE + "sprint";
    public static final String PAUSE = NAMESPACE + "pause";
    public static final String CHAT = NAMESPACE + "chat";
    public static final String CHAT_ALTERNATE = NAMESPACE + "chat_alternate";
    public static final String COMMAND = NAMESPACE + "command";
    public static final String FREE_MOUSE = NAMESPACE + "free_mouse";
    public static final String INVENTORY = NAMESPACE + "inventory";
    public static final String PLACE = NAMESPACE + "place";
    public static final String USE = NAMESPACE + "use";
    public static final String DROP = NAMESPACE + "drop";
    public static final String DROP_ALL = NAMESPACE + "drop_all";
    public static final String PICK_BLOCK = NAMESPACE + "pick_block";
    public static final String NEXT_SLOT = NAMESPACE + "next_slot";
    public static final String PREVIOUS_SLOT = NAMESPACE + "previous_slot";
    public static final String NEXT_HOTBAR = NAMESPACE + "next_hotbar";
    public static final String PREVIOUS_HOTBAR = NAMESPACE + "previous_hotbar";

    /** The keys of the hotbar slots and of showing each hotbar, in order: 1 to 9, then 0. */
    private static final List<String> NUMBER_KEYS =
            List.of("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "zero");

    /** Selecting each slot of the shown hotbar, from the first. */
    public static final List<String> HOTBAR_SLOTS = numbered("hotbar_slot_");

    /** Showing each hotbar, from the first. */
    public static final List<String> SHOW_HOTBARS = numbered("show_hotbar_");

    /**
     * An action's definition before its text is looked up.
     *
     * @param id The ID.
     * @param category The category's string key suffix.
     * @param binding The default binding.
     */
    private record Definition(
            @NonNull String id, @NonNull String category, @NonNull String binding) {}

    /** Every action, in the order the Controls screen lists them within a category. */
    private static final List<Definition> DEFINITIONS =
            List.of(
                    new Definition(FORWARD, MOVEMENT, "w"),
                    new Definition(BACK, MOVEMENT, "s"),
                    new Definition(LEFT, MOVEMENT, "a"),
                    new Definition(RIGHT, MOVEMENT, "d"),
                    new Definition(JUMP, MOVEMENT, "space"),
                    new Definition(SNEAK, MOVEMENT, "left_shift"),
                    new Definition(SPRINT, MOVEMENT, "left_ctrl"),
                    new Definition(PAUSE, INTERFACE, "escape"),
                    new Definition(CHAT, INTERFACE, "t"),
                    new Definition(CHAT_ALTERNATE, INTERFACE, "enter"),
                    new Definition(COMMAND, INTERFACE, "forward_slash"),
                    new Definition(FREE_MOUSE, INTERFACE, "left_alt"),
                    new Definition(INVENTORY, INTERFACE, "e"),
                    new Definition(PLACE, ACTIONS, "mouse_right"),
                    new Definition(USE, ACTIONS, "mouse_left"),
                    new Definition(DROP, ACTIONS, "q"),
                    new Definition(DROP_ALL, ACTIONS, "ctrl+q"),
                    new Definition(PICK_BLOCK, ACTIONS, "mouse_middle"));

    /**
     * The hotbar actions: a number key for each slot, and Ctrl with it to show each hotbar.
     *
     * @return The definitions.
     */
    private static List<Definition> hotbarDefinitions() {
        final List<Definition> definitions = new java.util.ArrayList<>();
        for (int i = 0; i < NUMBER_KEYS.size(); ++i) {
            definitions.add(new Definition(HOTBAR_SLOTS.get(i), HOTBAR, NUMBER_KEYS.get(i)));
        }
        for (int i = 0; i < NUMBER_KEYS.size(); ++i) {
            definitions.add(
                    new Definition(SHOW_HOTBARS.get(i), HOTBAR, "ctrl+" + NUMBER_KEYS.get(i)));
        }
        definitions.add(new Definition(NEXT_SLOT, HOTBAR, "wheel_down"));
        definitions.add(new Definition(PREVIOUS_SLOT, HOTBAR, "wheel_up"));
        definitions.add(new Definition(NEXT_HOTBAR, HOTBAR, "ctrl+wheel_down"));
        definitions.add(new Definition(PREVIOUS_HOTBAR, HOTBAR, "ctrl+wheel_up"));
        return definitions;
    }

    /**
     * Action IDs numbered from 1, one per number key.
     *
     * @param prefix The ID's start after the namespace.
     * @return The IDs.
     */
    private static List<String> numbered(@NonNull String prefix) {
        final List<String> ids = new java.util.ArrayList<>();
        for (int i = 1; i <= NUMBER_KEYS.size(); ++i) {
            ids.add(NAMESPACE + prefix + i);
        }
        return List.copyOf(ids);
    }

    /** Not made. */
    private GameControls() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }

    /**
     * Register every action.
     *
     * @param graphics The plugin's graphics.
     */
    public static void register(@NonNull GraphicsContext graphics) {
        final List<Definition> all = new java.util.ArrayList<>(DEFINITIONS);
        all.addAll(hotbarDefinitions());
        for (Definition definition : all) {
            final String suffix = definition.id().substring(NAMESPACE.length());
            graphics.registerAction(
                    new InputAction(
                            definition.id(),
                            text("CONTROL_CATEGORY_" + definition.category()),
                            text("CONTROL_" + suffix.toUpperCase(Locale.ROOT)),
                            KeyBinding.parse(definition.binding())));
        }
    }

    /**
     * A string from the plugin's bundle.
     *
     * @param key The key.
     * @return The string.
     */
    private static String text(@NonNull String key) {
        return SafeResourceLoader.getString(key, FactoryClientPlugin.getResourceBundle());
    }
}
