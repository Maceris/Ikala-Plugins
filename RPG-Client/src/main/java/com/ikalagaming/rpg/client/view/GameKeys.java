package com.ikalagaming.rpg.client.view;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.input.Controls;
import com.ikalagaming.graphics.input.InputAction;
import com.ikalagaming.graphics.input.KeyBinding;
import com.ikalagaming.rpg.client.ClientStrings;
import com.ikalagaming.rpg.client.Moment;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.play.Hotbar;
import com.ikalagaming.rpg.language.GameCommand;
import com.ikalagaming.rpg.message.ToClient;

import lombok.NonNull;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Everything there is a key for besides the camera, all of which players can change. */
final class GameKeys {

    private static final String TEXT = "rpg:game_text";
    private static final String CANCEL = "rpg:game_cancel";
    private static final String PAUSE = "rpg:game_pause";
    private static final String TURNS = "rpg:game_turns";
    private static final String NAMES = "rpg:game_names";
    private static final String OUTLINES = "rpg:game_outlines";
    private static final String WALK = "rpg:game_walk";
    private static final String AFTERWARDS = "rpg:game_afterwards";
    private static final String LOG = "rpg:game_log";
    private static final String ITEMS = "rpg:game_items";
    private static final String PARTY = "rpg:game_party";
    private static final String GROUP = "rpg:game_group";
    private static final String SHEET = "rpg:game_sheet";
    private static final String EXAMINE = "rpg:game_examine";
    private static final String NEARBY = "rpg:game_nearby";
    private static final String QUESTS = "rpg:game_quests";
    private static final String PREVIOUS = "rpg:game_previous";
    private static final String NEXT = "rpg:game_next";

    /** Selects a character of the player's, with a number from 1 after it. */
    private static final String CHARACTER = "rpg:game_character_";

    private static final String END_TURN = "rpg:game_end_turn";
    private static final String THROW = "rpg:game_throw";
    private static final String HIDE = "rpg:game_hide";

    private static final String SNEAK = "rpg:game_sneak";
    private static final String SNEAK_ALL = "rpg:game_sneak_all";

    private static final String QUICK_SAVE = "rpg:game_quick_save";
    private static final String QUICK_LOAD = "rpg:game_quick_load";

    /** Uses a place of the bar, with a number from 1 after it. */
    private static final String SLOT = "rpg:game_slot_";

    /** The keys of the bar, along the top of the keyboard. */
    private static final List<String> SLOT_KEYS =
            List.of(
                    "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "zero",
                    "minus", "equals");

    /** And on the number pad. */
    private static final List<String> SLOT_PAD =
            List.of(
                    "numpad_one",
                    "numpad_two",
                    "numpad_three",
                    "numpad_four",
                    "numpad_five",
                    "numpad_six",
                    "numpad_seven",
                    "numpad_eight",
                    "numpad_nine",
                    "numpad_zero",
                    "numpad_subtract",
                    "numpad_add");

    /** What keys whose names are longer than what is on them look like. */
    private static final Map<String, String> SIGNS =
            Map.ofEntries(
                    Map.entry("one", "1"),
                    Map.entry("two", "2"),
                    Map.entry("three", "3"),
                    Map.entry("four", "4"),
                    Map.entry("five", "5"),
                    Map.entry("six", "6"),
                    Map.entry("seven", "7"),
                    Map.entry("eight", "8"),
                    Map.entry("nine", "9"),
                    Map.entry("zero", "0"),
                    Map.entry("minus", "-"),
                    Map.entry("equals", "="));

    /** The key of each place, and what was last written for it. */
    private static final KeyBinding[] BOUND = new KeyBinding[Hotbar.COLUMNS];

    private static final String[] WRITTEN = new String[Hotbar.COLUMNS];

    /** Where the debug overlay goes, as its own key selects a character. */
    private static final String DEBUG_KEY = "ctrl+f3";

    /** How many characters have a key. */
    private static final int CHARACTERS = 4;

    /**
     * Let players use and change the keys.
     *
     * @param graphics The plugin's graphics.
     */
    static void register(@NonNull GraphicsContext graphics) {
        register(graphics, TEXT, "enter");
        register(graphics, CANCEL, "escape");
        register(graphics, PAUSE, "space");
        register(graphics, TURNS, "shift+space");
        register(graphics, NAMES, "left_alt");
        register(graphics, OUTLINES, "grave_accent");
        register(graphics, WALK, "left_shift");
        register(graphics, AFTERWARDS, "left_ctrl");
        register(graphics, LOG, "l");
        register(graphics, ITEMS, "i");
        register(graphics, SHEET, "n");
        register(graphics, PARTY, "tab");
        register(graphics, GROUP, "g");
        register(graphics, EXAMINE, "t");
        register(graphics, NEARBY, "b");
        register(graphics, QUESTS, "j");
        register(graphics, PREVIOUS, "left_bracket");
        register(graphics, NEXT, "right_bracket");
        register(graphics, END_TURN, "backspace");
        register(graphics, THROW, "x");
        register(graphics, SNEAK, "c");
        register(graphics, SNEAK_ALL, "shift+c");
        register(graphics, HIDE, "f10");
        register(graphics, QUICK_SAVE, "f5");
        register(graphics, QUICK_LOAD, "f8");
        for (int i = 0; i < Hotbar.COLUMNS; ++i) {
            graphics.registerAction(
                    new InputAction(
                            SLOT + (i + 1),
                            ClientStrings.format("KEYS_BAR"),
                            ClientStrings.format("game_slot", i + 1),
                            KeyBinding.parse(SLOT_KEYS.get(i)),
                            KeyBinding.parse(SLOT_PAD.get(i))));
        }
        graphics.moveDefaultKey(GraphicsManager.DEBUG_OVERLAY_ACTION, KeyBinding.parse(DEBUG_KEY));
        for (int i = 1; i <= CHARACTERS; ++i) {
            graphics.registerAction(
                    new InputAction(
                            CHARACTER + i,
                            ClientStrings.format("KEYS_GAME"),
                            ClientStrings.format("game_character", i),
                            KeyBinding.parse("f" + i)));
        }
    }

    private static void register(
            @NonNull GraphicsContext graphics, @NonNull String id, @NonNull String key) {
        graphics.registerAction(
                new InputAction(
                        id,
                        ClientStrings.format("KEYS_GAME"),
                        ClientStrings.format(id.substring(id.indexOf(':') + 1)),
                        KeyBinding.parse(key)));
    }

    /**
     * Do what was pressed since the keys were read last. Nothing is while the player types.
     *
     * @param window What shows the game.
     * @param player Whose game it is.
     * @param outside What is around the game.
     */
    static void poll(
            @NonNull GameWindow window, @NonNull TextPlayer player, @NonNull Outside outside) {
        final Controls keys = GraphicsManager.getControls();
        final Moment now = player.now();
        if (now == null || IkGui.getIO().wantTextInput) {
            return;
        }
        if (keys.wasPressed(TEXT)) {
            window.openText();
        }
        if (keys.wasPressed(CANCEL) && !window.cancel()) {
            outside.menu();
        }
        if (keys.wasPressed(QUICK_SAVE)) {
            outside.save();
        }
        if (keys.wasPressed(QUICK_LOAD)) {
            outside.load();
        }
        if (keys.wasPressed(LOG)) {
            window.foldLog();
        }
        if (keys.wasPressed(ITEMS)) {
            window.toggleItems();
        }
        if (keys.wasPressed(SHEET)) {
            window.toggleSheet();
        }
        if (keys.wasPressed(PARTY)) {
            window.toggleParty();
        }
        if (keys.wasPressed(GROUP)) {
            window.toggleGroup();
        }
        if (keys.wasPressed(EXAMINE)) {
            window.examine();
        }
        if (keys.wasPressed(NEARBY)) {
            window.toggleNearby();
        }
        if (keys.wasPressed(QUESTS)) {
            window.toggleQuests();
        }
        if (keys.wasPressed(PAUSE)) {
            player.command(now.situation().paused() ? GameCommand.CARRY_ON : GameCommand.PAUSE);
        }
        if (keys.wasPressed(TURNS)) {
            player.command(
                    now.member(now.self()).mode() == ToClient.Mode.REAL_TIME
                            ? GameCommand.TAKE_TURNS
                            : GameCommand.LEAVE_TURNS);
        }
        if (keys.wasPressed(END_TURN)) {
            window.endTurn();
        }
        if (keys.wasPressed(THROW)) {
            window.aimThrow();
        }
        if (keys.wasPressed(SNEAK)) {
            window.sneak(false);
        }
        if (keys.wasPressed(SNEAK_ALL)) {
            window.sneak(true);
        }
        if (keys.wasPressed(HIDE)) {
            window.toggleHidden();
        }
        for (int i = 0; i < Hotbar.COLUMNS; ++i) {
            if (keys.wasPressed(SLOT + (i + 1))) {
                window.use(i);
            }
        }
        final List<?> own = now.own();
        final int current = own.indexOf(now.self());
        if (keys.wasPressed(PREVIOUS)) {
            player.select(now.own().get(Math.floorMod(current - 1, own.size())));
        }
        if (keys.wasPressed(NEXT)) {
            player.select(now.own().get(Math.floorMod(current + 1, own.size())));
        }
        for (int i = 0; i < Math.min(CHARACTERS, own.size()); ++i) {
            if (keys.wasPressed(CHARACTER + (i + 1))) {
                player.select(now.own().get(i));
            }
        }
    }

    /**
     * Whether the names of everything lying around are wanted.
     *
     * @return True while the key is held.
     */
    static boolean isNaming() {
        return isHeld(NAMES);
    }

    /**
     * Whether everyone's outlines are wanted.
     *
     * @return True while the key is held.
     */
    static boolean isOutlining() {
        return isHeld(OUTLINES);
    }

    /**
     * Whether the player only wants to walk, and see where.
     *
     * @return True while the key is held.
     */
    static boolean isWalking() {
        return isHeld(WALK);
    }

    /**
     * Whether what is clicked should be done after what the character does already.
     *
     * @return True while the key is held.
     */
    static boolean isAfterwards() {
        return isHeld(AFTERWARDS);
    }

    /**
     * What to press to have a window about what the mouse is over.
     *
     * @return The key as players know it.
     */
    static String examining() {
        final Controls keys = GraphicsManager.getControls();
        return keys == null ? "" : String.valueOf(keys.binding(EXAMINE)).toUpperCase(Locale.ROOT);
    }

    /**
     * What to press for a place of the bar.
     *
     * @param place Which, from 0.
     * @return The key, as short as it goes.
     */
    static String slot(int place) {
        final Controls keys = GraphicsManager.getControls();
        final KeyBinding now = keys == null ? KeyBinding.NONE : keys.binding(SLOT + (place + 1));
        if (!now.equals(BOUND[place])) {
            BOUND[place] = now;
            final String name = now.toString();
            WRITTEN[place] = SIGNS.getOrDefault(name, now.displayName());
        }
        return WRITTEN[place];
    }

    private static boolean isHeld(@NonNull String id) {
        final Controls keys = GraphicsManager.getControls();
        return keys != null && !IkGui.getIO().wantTextInput && keys.isDown(id);
    }

    private GameKeys() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
