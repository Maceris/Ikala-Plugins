package com.ikalagaming.factory.saves;

import com.ikalagaming.factory.FactoryPlugin;
import com.ikalagaming.factory.auth.LotomationKeys;
import com.ikalagaming.launcher.AppPaths;
import com.ikalagaming.networking.auth.Identity;
import com.ikalagaming.networking.auth.KnownHosts;
import com.ikalagaming.util.SafeFiles;
import com.ikalagaming.util.SafeResourceLoader;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The player's identity in the application's Home: the master secret their key for every server
 * comes from, and the host keys of servers they have joined. See the Accounts and Identity design
 * doc.
 */
@Slf4j
public class UserDataUtil {

    /** The folder in the application's Home that holds this computer's identity. */
    public static final String IDENTITY_FOLDER = "identity";

    /** The file in the identity folder that holds the master secret. */
    public static final String KEYS_FILE_NAME = "identity.key";

    /** The folder in the Home that holds the player's own character. */
    public static final String CHARACTER_FOLDER = "character";

    /** The file in {@link #CHARACTER_FOLDER} that holds the design the creator saved. */
    public static final String LOOK_FILE_NAME = "look.json";

    /** Guards loading the identity. */
    private static final ReentrantLock LOCK = new ReentrantLock();

    /** The identity, once loaded. */
    private static Identity identity;

    /** Create the identity folder in the Home if it does not already exist. */
    public static void createUserDataFolder() {
        final Path folder = keysFile().getParent();
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            log.error(
                    SafeResourceLoader.getStringFormatted(
                            "DATA_FOLDER_CREATION_FAILED",
                            FactoryPlugin.getResourceBundle(),
                            folder.toString()),
                    e);
        }
    }

    /**
     * The file that holds the master secret.
     *
     * @return The file, in the identity folder in the application's Home.
     */
    private static Path keysFile() {
        return AppPaths.home().resolve(IDENTITY_FOLDER).resolve(KEYS_FILE_NAME);
    }

    /**
     * The player's identity, made the first time it is needed.
     *
     * @return The identity.
     * @throws UncheckedIOException If the file can't be read or written.
     */
    public static Identity identity() {
        LOCK.lock();
        try {
            if (identity == null) {
                identity = Identity.loadOrCreate(LotomationKeys.GAME, keysFile());
            }
            return identity;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * The file the character creator saves the player's design to.
     *
     * @return The file, in the character folder in the application's Home.
     */
    public static Path lookFile() {
        return AppPaths.home().resolve(CHARACTER_FOLDER).resolve(LOOK_FILE_NAME);
    }

    /**
     * The design the player saved in the character creator, as its text.
     *
     * @return The text, or empty if they haven't saved one or it can't be read.
     */
    public static Optional<String> look() {
        final Path file = lookFile();
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            final String text = Files.readString(file, StandardCharsets.UTF_8).strip();
            return text.isEmpty() ? Optional.empty() : Optional.of(text);
        } catch (IOException e) {
            log.warn("Couldn't read the saved character from {}", file, e);
            return Optional.empty();
        }
    }

    /**
     * Keep the design the player saved in the character creator, replacing the last.
     *
     * @param text The design as text.
     * @throws IOException If it can't be written.
     */
    public static void saveLook(@NonNull String text) throws IOException {
        SafeFiles.write(lookFile(), text + System.lineSeparator());
    }

    /**
     * The host keys of servers the player has joined.
     *
     * @return The known hosts, in the Home.
     */
    public static KnownHosts knownHosts() {
        return new KnownHosts(AppPaths.home().resolve(KnownHosts.FILE));
    }

    /** Private constructor so that this class is not instantiated. */
    private UserDataUtil() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
