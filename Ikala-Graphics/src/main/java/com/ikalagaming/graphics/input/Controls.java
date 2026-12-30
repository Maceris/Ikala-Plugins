package com.ikalagaming.graphics.input;

import com.ikalagaming.graphics.gui.enums.Key;
import com.ikalagaming.util.SafeFiles;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Every action players can bind, their bindings, and which are held. Plugins register actions, the
 * player rebinds them on the Controls screen, and the bindings that differ from the defaults are
 * saved to a file. Each drawn frame, {@link #update} reads the keys once; code then asks {@link
 * #isDown} for held actions like walking and {@link #wasPressed} for presses like opening a menu.
 *
 * <p>An action can have two bindings, one for each {@link BindingSlot}, and is held while either
 * is. Pressing one while the other is held isn't a new press.
 *
 * <p>When two held bindings share a key, the one with more modifiers wins that frame, so Ctrl+F3
 * doesn't also press F3. Bindings for actions no plugin has registered, as when a mod is unloaded,
 * are kept and saved.
 */
@Slf4j
public final class Controls {

    /** The settings file's map of action ID to binding. */
    public static final String BINDINGS_KEY = "bindings";

    /** The same for the second binding of actions. */
    public static final String SECOND_BINDINGS_KEY = "second_bindings";

    private static final List<BindingSlot> SLOTS = List.of(BindingSlot.values());

    /** An action and the plugin that registered it. */
    private record Registered(@NonNull InputAction action, @NonNull String owner) {}

    /** Guards everything here. */
    private final ReentrantLock lock = new ReentrantLock();

    /**
     * The most modifiers among held bindings, by key ordinal, -1 for none, as {@link #update} finds
     * them. Guarded by {@link #lock}.
     */
    private final int[] mostScratch = new int[Key.values().length];

    /** Registered actions by ID, in registration order. */
    private final Map<String, Registered> actions = new LinkedHashMap<>();

    /** A default binding in place of an action's own, and the plugin that wants it. */
    private record Moved(@NonNull KeyBinding binding, @NonNull String owner) {}

    /** First bindings that actions start on instead of their own, by action ID. */
    private final Map<String, Moved> moved = new HashMap<>();

    /** Bindings that differ from the defaults, by action ID, including unregistered actions. */
    private final Map<BindingSlot, Map<String, KeyBinding>> overrides =
            new EnumMap<>(BindingSlot.class);

    /** The binding each action was held with as of the last update, or none if it wasn't. */
    private final Map<String, KeyBinding> down = new HashMap<>();

    /** The actions pressed or released by the last update. */
    private final Map<String, Boolean> pressed = new HashMap<>();

    private final Map<String, Boolean> released = new HashMap<>();

    /**
     * Whether the keyboard was taken at the last update. A key still held when it comes back, like
     * the Enter that sent a chat line, isn't a new press.
     */
    private boolean wasBlocked;

    /** Whether every action reads as up, as while the Controls screen waits for a key. */
    private boolean suspended;

    /** Where bindings are saved, or null to not save them. */
    private volatile Path file;

    /** Nothing registered, and nothing bound. */
    public Controls() {
        SLOTS.forEach(slot -> overrides.put(slot, new TreeMap<>()));
    }

    /**
     * Read the saved bindings from a file, and save to it from now on. A missing file is no
     * bindings; a broken entry is skipped with a warning.
     *
     * @param settingsFile The settings file, or null to keep bindings only in memory.
     */
    public void open(Path settingsFile) {
        file = settingsFile;
        load();
    }

    /**
     * Register an action. Registering the same action again from the same owner replaces it.
     *
     * @param owner Who registered it, so it goes when they unload.
     * @param action The action.
     * @throws IllegalArgumentException If another owner registered the ID.
     */
    public void register(@NonNull String owner, @NonNull InputAction action) {
        lock.lock();
        try {
            final Registered existing = actions.get(action.id());
            if (existing != null && !existing.owner().equals(owner)) {
                throw new IllegalArgumentException(
                        action.id() + " is already registered by " + existing.owner());
            }
            actions.put(action.id(), new Registered(action, owner));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Have an action start on another key than whoever registered it wants, such as when a game
     * needs that key itself. What the player bound it to stays, and resetting it goes back to this.
     *
     * @param owner Who wants it, so it goes when they unload.
     * @param id The action's ID, which may be registered later.
     * @param binding The first binding to start on.
     */
    public void moveDefault(
            @NonNull String owner, @NonNull String id, @NonNull KeyBinding binding) {
        lock.lock();
        try {
            moved.put(id, new Moved(binding, owner));
        } finally {
            lock.unlock();
        }
    }

    /** What an action starts on. The lock is held. */
    private KeyBinding defaultBinding(@NonNull InputAction action, @NonNull BindingSlot slot) {
        final Moved other = slot == BindingSlot.FIRST ? moved.get(action.id()) : null;
        return other == null ? action.defaultBinding(slot) : other.binding();
    }

    /**
     * Remove every action an owner registered. Their bindings are kept.
     *
     * @param owner The owner.
     * @return How many were removed.
     */
    public int removeAllOwnedBy(@NonNull String owner) {
        lock.lock();
        try {
            final List<String> gone =
                    actions.values().stream()
                            .filter(registered -> registered.owner().equals(owner))
                            .map(registered -> registered.action().id())
                            .toList();
            for (String id : gone) {
                actions.remove(id);
                down.remove(id);
                pressed.remove(id);
                released.remove(id);
            }
            moved.values().removeIf(other -> other.owner().equals(owner));
            return gone.size();
        } finally {
            lock.unlock();
        }
    }

    /**
     * The registered actions, by category and then in registration order, as the Controls screen
     * lists them.
     *
     * @return A copy of the list.
     */
    public List<InputAction> actions() {
        lock.lock();
        try {
            final Map<String, Integer> categoryOrder = new HashMap<>();
            final List<InputAction> list = new ArrayList<>();
            for (Registered registered : actions.values()) {
                categoryOrder.putIfAbsent(registered.action().category(), categoryOrder.size());
                list.add(registered.action());
            }
            list.sort(Comparator.comparingInt(action -> categoryOrder.get(action.category())));
            return list;
        } finally {
            lock.unlock();
        }
    }

    /**
     * A registered action.
     *
     * @param id Its ID.
     * @return The action, if registered.
     */
    public Optional<InputAction> action(@NonNull String id) {
        lock.lock();
        try {
            return Optional.ofNullable(actions.get(id)).map(Registered::action);
        } finally {
            lock.unlock();
        }
    }

    /**
     * The key to tell players about for an action.
     *
     * @param id The action's ID.
     * @return Its first binding, or its second if the first is empty.
     */
    public KeyBinding binding(@NonNull String id) {
        final KeyBinding first = binding(id, BindingSlot.FIRST);
        return first.isNone() ? binding(id, BindingSlot.SECOND) : first;
    }

    /**
     * What an action is bound to.
     *
     * @param id The action's ID.
     * @param slot Which of its bindings.
     * @return The player's binding, else the action's default, else {@link KeyBinding#NONE}.
     */
    public KeyBinding binding(@NonNull String id, @NonNull BindingSlot slot) {
        lock.lock();
        try {
            final KeyBinding override = overrides.get(slot).get(id);
            if (override != null) {
                return override;
            }
            final Registered registered = actions.get(id);
            return registered == null ? KeyBinding.NONE : defaultBinding(registered.action(), slot);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Bind the first key of an action, and save.
     *
     * @param id The action's ID.
     * @param binding The new binding, which may be {@link KeyBinding#NONE}.
     */
    public void rebind(@NonNull String id, @NonNull KeyBinding binding) {
        rebind(id, BindingSlot.FIRST, binding);
    }

    /**
     * Bind an action to a key, and save. Binding it to its default forgets the override.
     *
     * @param id The action's ID.
     * @param slot Which of its bindings.
     * @param binding The new binding, which may be {@link KeyBinding#NONE}.
     */
    public void rebind(@NonNull String id, @NonNull BindingSlot slot, @NonNull KeyBinding binding) {
        lock.lock();
        try {
            final Registered registered = actions.get(id);
            if (registered != null && defaultBinding(registered.action(), slot).equals(binding)) {
                overrides.get(slot).remove(id);
            } else {
                overrides.get(slot).put(id, binding);
            }
        } finally {
            lock.unlock();
        }
        save();
    }

    /**
     * Put both bindings of an action back on their defaults, and save.
     *
     * @param id The action's ID.
     */
    public void reset(@NonNull String id) {
        lock.lock();
        try {
            overrides.values().forEach(changed -> changed.remove(id));
        } finally {
            lock.unlock();
        }
        save();
    }

    /** Put every registered action back on its default, and save. */
    public void resetAll() {
        lock.lock();
        try {
            overrides.values().forEach(changed -> changed.keySet().removeIf(actions::containsKey));
        } finally {
            lock.unlock();
        }
        save();
    }

    /**
     * Whether the player changed either binding of an action.
     *
     * @param id The action's ID.
     * @return True if it isn't on its defaults.
     */
    public boolean isChanged(@NonNull String id) {
        lock.lock();
        try {
            return overrides.values().stream().anyMatch(changed -> changed.containsKey(id));
        } finally {
            lock.unlock();
        }
    }

    /**
     * The other registered actions that share a key with the same modifiers with one.
     *
     * @param id The action's ID.
     * @return Their IDs, empty if it is unbound.
     */
    public List<String> conflicts(@NonNull String id) {
        lock.lock();
        try {
            final List<KeyBinding> own =
                    SLOTS.stream()
                            .map(slot -> binding(id, slot))
                            .filter(binding -> !binding.isNone())
                            .toList();
            return actions.keySet().stream()
                    .filter(other -> !other.equals(id))
                    .filter(
                            other ->
                                    SLOTS.stream()
                                            .map(slot -> binding(other, slot))
                                            .anyMatch(own::contains))
                    .toList();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Read the keys and work out which actions are held, pressed and released since the last
     * update. Once per drawn frame, on the main thread.
     *
     * @param keys The keys held now.
     */
    public void update(@NonNull KeyState keys) {
        lock.lock();
        try {
            final KeyState state = suspended ? KeyState.NONE : keys;
            // The most modifiers among held bindings on each key wins. Kept between updates, as
            // the main loop runs this many times a frame
            final int[] most = mostScratch;
            Arrays.fill(most, -1);
            for (String id : actions.keySet()) {
                for (int i = 0; i < SLOTS.size(); ++i) {
                    final KeyBinding binding = binding(id, SLOTS.get(i));
                    if (binding.isHeld(state)) {
                        final int key = binding.key().ordinal();
                        most[key] = Math.max(most[key], binding.modifierCount());
                    }
                }
            }
            for (String id : actions.keySet()) {
                final KeyBinding binding = winner(id, state);
                final boolean now = !binding.isNone();
                final KeyBinding last = down.put(id, binding);
                final boolean before = last != null && !last.isNone();
                // Each update the wheel turns in is a notch of its own, so a press
                final boolean turn = binding.wheel() != 0;
                pressed.put(id, now && (!before || turn) && !wasBlocked);
                released.put(id, !now && before);
            }
            wasBlocked = keys.keyboardBlocked();
        } finally {
            lock.unlock();
        }
    }

    /**
     * The binding of an action that is held and has the most modifiers of all on its key. The lock
     * is held.
     *
     * @param id The action's ID.
     * @param state The keys held.
     * @return The first such one, or {@link KeyBinding#NONE}.
     */
    private KeyBinding winner(@NonNull String id, @NonNull KeyState state) {
        for (int i = 0; i < SLOTS.size(); ++i) {
            final KeyBinding binding = binding(id, SLOTS.get(i));
            if (binding.isHeld(state)
                    && binding.modifierCount() == mostScratch[binding.key().ordinal()]) {
                return binding;
            }
        }
        return KeyBinding.NONE;
    }

    /**
     * Which binding an action is held with, as of the last update, for what depends on the key.
     *
     * @param id The action's ID.
     * @return The binding, the first if both are held, or {@link KeyBinding#NONE} if neither is.
     */
    public KeyBinding heldBinding(@NonNull String id) {
        lock.lock();
        try {
            return down.getOrDefault(id, KeyBinding.NONE);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether an action is held, as of the last update.
     *
     * @param id The action's ID.
     * @return True if held; false if not, or if it isn't registered.
     */
    public boolean isDown(@NonNull String id) {
        return !heldBinding(id).isNone();
    }

    /**
     * Whether the last update saw an action go down.
     *
     * @param id The action's ID.
     * @return True on the one update it was pressed.
     */
    public boolean wasPressed(@NonNull String id) {
        lock.lock();
        try {
            return Boolean.TRUE.equals(pressed.get(id));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether the last update saw an action come up.
     *
     * @param id The action's ID.
     * @return True on the one update it was released.
     */
    public boolean wasReleased(@NonNull String id) {
        lock.lock();
        try {
            return Boolean.TRUE.equals(released.get(id));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Make every action read as up until resumed, as while the player picks a key to bind, so the
     * key they press doesn't also do what it is bound to.
     *
     * @param suspend True to suspend, false to resume.
     */
    public void setSuspended(boolean suspend) {
        lock.lock();
        try {
            suspended = suspend;
        } finally {
            lock.unlock();
        }
    }

    /** Forget what is held, as when a menu takes the keys, so nothing stays held or fires later. */
    public void clearHeld() {
        update(KeyState.NONE);
    }

    /** Read the saved bindings from the file. */
    private void load() {
        final Path file = this.file;
        if (file == null || !Files.isRegularFile(file)) {
            return;
        }
        final Object root;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = new Yaml().load(reader);
        } catch (IOException | RuntimeException e) {
            log.warn("Could not read the key bindings in {}", file, e);
            return;
        }
        if (!(root instanceof Map<?, ?> map)) {
            return;
        }
        for (BindingSlot slot : SLOTS) {
            if (map.get(keyOf(slot)) instanceof Map<?, ?> saved) {
                load(slot, saved, file);
            }
        }
    }

    /** Where the settings file has the bindings of a slot. */
    private static String keyOf(@NonNull BindingSlot slot) {
        return switch (slot) {
            case FIRST -> BINDINGS_KEY;
            case SECOND -> SECOND_BINDINGS_KEY;
        };
    }

    private void load(@NonNull BindingSlot slot, @NonNull Map<?, ?> saved, @NonNull Path file) {
        lock.lock();
        try {
            final Map<String, KeyBinding> changed = overrides.get(slot);
            changed.clear();
            for (Map.Entry<?, ?> entry : saved.entrySet()) {
                try {
                    changed.put(
                            String.valueOf(entry.getKey()),
                            KeyBinding.parse(String.valueOf(entry.getValue())));
                } catch (IllegalArgumentException e) {
                    log.warn("Skipping the key binding {} in {}: {}", entry, file, e.getMessage());
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** Write the bindings that differ from the defaults, if there is a file. */
    public void save() {
        final Path file = this.file;
        if (file == null) {
            return;
        }
        final Map<String, Map<String, String>> saved = new LinkedHashMap<>();
        lock.lock();
        try {
            for (BindingSlot slot : SLOTS) {
                if (!overrides.get(slot).isEmpty()) {
                    final Map<String, String> bindings = new LinkedHashMap<>();
                    overrides
                            .get(slot)
                            .forEach((id, binding) -> bindings.put(id, binding.toString()));
                    saved.put(keyOf(slot), bindings);
                }
            }
        } finally {
            lock.unlock();
        }
        if (saved.isEmpty() && !Files.exists(file)) {
            return;
        }
        final DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        try {
            SafeFiles.write(
                    file,
                    "# Key bindings that differ from the defaults, by action ID\n"
                            + new Yaml(options).dump(saved));
        } catch (IOException e) {
            log.warn("Could not save the key bindings to {}", file, e);
        }
    }
}
