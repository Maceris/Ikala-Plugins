package com.ikalagaming.factory.gui;

import com.ikalagaming.characters.CharacterPlugin;
import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.Design;
import com.ikalagaming.characters.design.PlayerDesigns;
import com.ikalagaming.characters.registry.CharacterRegistry;
import com.ikalagaming.factory.FactoryPlugin;
import com.ikalagaming.factory.render.PlayerCharacters;
import com.ikalagaming.factory.saves.UserDataUtil;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginManager;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.util.List;

/**
 * The game's character creator: Ikala-Characters' editor without its authoring tools, opened from
 * the main menu while not in a game. The design it saves is kept in the Home and worn in every game
 * joined after, see {@link UserDataUtil#look()}. Render thread only.
 *
 * @author Ches Burks
 */
@Slf4j
public final class CharacterCreator {
    /** The design a player wears until they save their own; the server's default too. */
    public static final String DEFAULT_DESIGN = "lotomation:design/default";

    /**
     * Open the creator on the player's saved design, or the default one, going back to the main
     * menu when it closes.
     *
     * @param menus The menus, hidden while it is open.
     * @return False if it couldn't open, with the reason shown on the main menu.
     */
    public static boolean open(@NonNull GameMenus menus) {
        final CharacterPlugin characters = characters();
        if (characters == null) {
            menus.showMainMenu("Characters aren't loaded, so there is nothing to make one with");
            return false;
        }
        // The game's own characters, as a game loads them
        characters.setGameFolders(
                PlayerCharacters.characterFolders(FactoryPlugin.contentFolders()));
        final Design start = startDesign(characters.getRegistry());
        if (start == null) {
            menus.showMainMenu("There is no character design to start from");
            return false;
        }
        menus.hideAll();
        if (!characters.openCreator(start, CharacterCreator::saved, menus::showMainMenu)) {
            menus.showMainMenu();
            return false;
        }
        return true;
    }

    /**
     * Close the creator if it is open, as the game is disabled: closing later, it would go back to
     * menus that are gone. Can be called from any thread.
     */
    public static void close() {
        final CharacterPlugin characters = characters();
        if (characters != null) {
            characters.closeCreator();
        }
    }

    /**
     * The plugin with the creator.
     *
     * @return The plugin, or null if it isn't loaded.
     */
    private static CharacterPlugin characters() {
        final Plugin plugin =
                PluginManager.getInstance().getLoadedPlugins().get(CharacterPlugin.PLUGIN_NAME);
        return plugin instanceof CharacterPlugin characters ? characters : null;
    }

    /**
     * The design to start from: the one the player saved, if it can still be worn, else the
     * default, else the first loaded.
     *
     * @param registry The loaded definitions.
     * @return The design, or null if none is loaded.
     */
    static Design startDesign(@NonNull CharacterRegistry registry) {
        final var saved = UserDataUtil.look();
        if (saved.isPresent()) {
            try {
                return PlayerDesigns.read(saved.get(), registry);
            } catch (IllegalArgumentException e) {
                log.warn("The saved character can't be worn any more: {}", e.getMessage());
            }
        }
        final Design fallback = registry.get(Design.class, Id.parse(DEFAULT_DESIGN));
        if (fallback != null) {
            return fallback;
        }
        final List<Design> designs = registry.all(Design.class);
        return designs.isEmpty() ? null : designs.getFirst();
    }

    /**
     * Keep a design the creator saved.
     *
     * @param design The design.
     */
    private static void saved(@NonNull Design design) {
        try {
            UserDataUtil.saveLook(PlayerDesigns.write(design));
            log.info("Saved the character to {}", UserDataUtil.lookFile());
        } catch (IOException e) {
            log.warn("Couldn't save the character to {}", UserDataUtil.lookFile(), e);
        }
    }

    /** Static methods only. */
    private CharacterCreator() {}
}
