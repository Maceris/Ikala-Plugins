package com.ikalagaming.music;

import com.ikalagaming.audio.AudioMixer;
import com.ikalagaming.audio.AudioPlugin;
import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.music.play.MusicPlayer;
import com.ikalagaming.plugins.Plugin;
import com.ikalagaming.plugins.PluginManager;
import com.ikalagaming.scripting.HostClass;
import com.ikalagaming.scripting.ScriptManager;

import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** Composes and plays music as it goes. Nothing plays until something asks for it. */
@Slf4j
public class MusicPlugin extends Plugin {
    /** The plugin's name, which must match plugin.yml. */
    public static final String PLUGIN_NAME = "Ikala-Music";

    /** The console command. */
    public static final String COMMAND = "music";

    /** The folder in the app's home that genre files are read from. */
    public static final String FOLDER = "music";

    /** The player, while enabled. */
    private static volatile MusicPlayer player;

    /**
     * What plays the music.
     *
     * @return The player, or empty while the plugin is disabled.
     */
    public static Optional<MusicPlayer> getPlayer() {
        return Optional.ofNullable(player);
    }

    /**
     * The folder of files for music: genres to edit, recordings and ratings.
     *
     * @return The folder, which may be missing.
     */
    public static Path folder() {
        return AppPaths.home().resolve(FOLDER);
    }

    @Override
    public boolean onEnable() {
        final Optional<AudioMixer> mixer = AudioPlugin.getMixer();
        if (mixer.isEmpty()) {
            log.warn("There is no audio mixer, so there is no music");
            return false;
        }
        player =
                new MusicPlayer(
                        mixer.get(),
                        this,
                        folder().resolve("genres"),
                        System.nanoTime() >>> 12 & 0xFFFFF);
        ScriptManager.unregisterGlobal(MusicScripts.GLOBAL);
        ScriptManager.registerGlobal(
                MusicScripts.GLOBAL, getName(), owner -> HostClass.of(MusicScripts.class));
        PluginManager.getInstance().registerCommand(COMMAND, this::onCommand, getName());
        log.info("{} genres of music are ready", player.getLibrary().genres().size());
        return true;
    }

    @Override
    public boolean onDisable() {
        PluginManager.getInstance().unregisterCommand(COMMAND);
        ScriptManager.unregisterGlobal(MusicScripts.GLOBAL);
        final MusicPlayer closing = player;
        player = null;
        if (closing != null) {
            closing.close();
        }
        return true;
    }

    private void onCommand(List<String> args) {
        final String verb = args.isEmpty() ? "" : args.getFirst();
        final String value = args.size() > 1 ? args.get(1) : "";
        try {
            switch (verb) {
                case "play" -> {
                    if (!value.isEmpty()) {
                        MusicScripts.genre(value);
                    }
                    MusicScripts.play();
                }
                case "stop" -> MusicScripts.stop();
                case "genre" -> MusicScripts.genre(value);
                case "energy" -> MusicScripts.energy(Double.parseDouble(value));
                case "tension" -> MusicScripts.tension(Double.parseDouble(value));
                case "seed" -> MusicScripts.seed(Long.parseLong(value));
                case "way" -> MusicScripts.way(value);
                case "reload" -> MusicScripts.reload();
                case "status" -> log.info("{}", MusicScripts.status());
                default ->
                        log.info(
                                "Use music play [genre], stop, genre <id>, energy <0-10>, tension"
                                        + " <0-10>, seed <number>, way <way>, reload or status."
                                        + " Genres: {}",
                                String.join(", ", MusicScripts.genres()));
            }
        } catch (IllegalArgumentException | IllegalStateException e) {
            log.warn("{}", e.getMessage());
        }
    }
}
