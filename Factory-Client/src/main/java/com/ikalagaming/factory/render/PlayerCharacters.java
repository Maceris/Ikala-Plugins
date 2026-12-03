package com.ikalagaming.factory.render;

import com.ikalagaming.characters.CharacterPlugin;
import com.ikalagaming.characters.registry.ContentSource;
import com.ikalagaming.characters.view.CharacterFiles;
import com.ikalagaming.ecs.World;
import com.ikalagaming.factory.FactoryClientPlugin;
import com.ikalagaming.factory.registry.ContentFolders;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginManager;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Draws the players a game has as characters, built by Ikala-Characters on low-priority threads of
 * its own. Main thread only.
 *
 * @author Ches Burks
 */
@Slf4j
public final class PlayerCharacters implements AutoCloseable {

    /** The folder in a content folder that holds character definitions and their files. */
    public static final String CHARACTERS_FOLDER = "characters";

    /** How many threads build looks. */
    private static final int THREADS = 2;

    /** Builds looks. */
    private final ExecutorService builders;

    /** The shown looks. */
    private final CharacterLooks looks;

    /** Builds the looks. */
    private final CharacterLookBuilder builder;

    /** The plugin, which loads the game's character folders while this is open. */
    private final CharacterPlugin characters;

    /**
     * Draw characters through a plugin.
     *
     * @param characters The character plugin.
     */
    private PlayerCharacters(@NonNull CharacterPlugin characters) {
        this.characters = characters;
        // A game reads only baked character files, unless told to try raw ones
        CharacterFiles.readBakedUnlessRaw();
        characters.setGameFolders(characterFolders(ContentFolders.installed()));
        final AtomicInteger count = new AtomicInteger();
        final ThreadFactory threads =
                task -> {
                    final Thread thread =
                            new Thread(task, "Character builds " + count.incrementAndGet());
                    thread.setDaemon(true);
                    // Below the render thread, so building a crowd never makes frames stutter
                    thread.setPriority(Thread.MIN_PRIORITY);
                    return thread;
                };
        builders = Executors.newFixedThreadPool(THREADS, threads);
        builder =
                new CharacterLookBuilder(
                        FactoryClientPlugin.PLUGIN_NAME, characters::getRegistry, builders);
        looks = new CharacterLooks(builder);
    }

    /**
     * Start drawing players, if Ikala-Characters is loaded.
     *
     * @return The drawing, or null without the plugin.
     */
    public static PlayerCharacters open() {
        final Plugin plugin =
                PluginManager.getInstance().getLoadedPlugins().get(CharacterPlugin.PLUGIN_NAME);
        if (plugin instanceof CharacterPlugin characters) {
            return new PlayerCharacters(characters);
        }
        log.warn("Ikala-Characters isn't loaded, so players aren't drawn");
        return null;
    }

    /**
     * The character folders in content folders, in the same order, each in its content folder's
     * namespace. Content folders without one, or without a namespace, are left out.
     *
     * @param contentFolders The content folders, like {@code plugins/Lotomation/data}.
     * @return The character folders.
     */
    static List<ContentSource> characterFolders(@NonNull List<Path> contentFolders) {
        final List<ContentSource> folders = new ArrayList<>();
        for (Path folder : contentFolders) {
            final Path inside = folder.resolve(CHARACTERS_FOLDER);
            final Optional<String> namespace = ContentFolders.namespace(folder);
            if (namespace.isPresent() && Files.isDirectory(inside)) {
                folders.add(new ContentSource(namespace.get(), inside));
            }
        }
        return folders;
    }

    /**
     * Swap in, start and place looks for the players in a world. Call once a drawn frame.
     *
     * @param players The players, with their appearances and movement.
     */
    public void update(@NonNull World players) {
        looks.update(players);
    }

    /**
     * Name the player the camera views from inside, whose head only casts shadows.
     *
     * @param entity Their entity in the world given to {@link #update}, or -1 for none.
     */
    public void setFirstPerson(long entity) {
        looks.setFirstPerson(entity);
    }

    /**
     * What a player's shown look draws, to compare with the character editor's.
     *
     * @param entity Their entity in the world given to {@link #update}.
     * @return The description, or an empty string if they have no look shown.
     */
    public String fingerprint(long entity) {
        return looks.fingerprint(entity);
    }

    /**
     * Whether a player has a look shown.
     *
     * @param entity Their entity in the world given to {@link #update}.
     * @return True if so.
     */
    public boolean isShown(long entity) {
        return looks.isShown(entity);
    }

    /**
     * How many players have a look shown.
     *
     * @return The count.
     */
    public int shownCount() {
        return looks.shownCount();
    }

    @Override
    public void close() {
        looks.close();
        builders.shutdownNow();
        builder.close();
        characters.setGameFolders(List.of());
    }
}
