package com.ikalagaming.rpg.console;

import com.ikalagaming.launcher.AppPaths;

import java.io.Console;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Starts the game in a console. This class must not log, since it decides where the log files go
 * before anything else sets up logging.
 */
public final class Play {

    /**
     * Play, and exit with what {@link com.ikalagaming.rpg.console.Console#run} returns.
     *
     * @param args The arguments, which the usage explains.
     */
    public static void main(String[] args) {
        if (System.getProperty(AppPaths.LOG_DIR_PROPERTY) == null) {
            System.setProperty(AppPaths.LOG_DIR_PROPERTY, AppPaths.logs().toString());
        }
        final Console terminal = System.console();
        final Charset charset = terminal == null ? StandardCharsets.UTF_8 : terminal.charset();
        System.exit(
                com.ikalagaming.rpg.console.Console.run(
                        List.of(args),
                        new InputStreamReader(System.in, charset),
                        System.out,
                        System.err));
    }

    private Play() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
