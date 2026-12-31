package com.ikalagaming.rpg.network;

import com.ikalagaming.networking.auth.GameName;

import lombok.NonNull;

import java.net.InetSocketAddress;
import java.text.Normalizer;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What both ends of a game over a network have to agree on. */
public final class RpgNetwork {

    /** What players' keys are made from. It can never change, or nobody gets their characters. */
    public static final GameName GAME = new GameName("rpg");

    /** Goes up whenever a game with older messages could no longer play along. */
    public static final int PROTOCOL = 10;

    /** The UDP port that games are hosted on unless told otherwise. */
    public static final int DEFAULT_PORT = 25_740;

    /** The highest port there is. */
    public static final int LAST_PORT = 65_535;

    /** The longest a player's name can be, in characters. */
    public static final int LONGEST_NAME = 24;

    /** Words of letters and digits in any script, with nothing that could mess up what is read. */
    private static final Pattern NAME =
            Pattern.compile("\\p{L}[\\p{L}\\p{M}\\p{Nd}]*(?:[ _'-][\\p{L}\\p{M}\\p{Nd}]+)*");

    /** A computer and maybe a port. An IPv6 address needs brackets to have a port. */
    private static final Pattern ADDRESS =
            Pattern.compile("(?:\\[([^\\[\\]]+)]|([^:\\[\\]]+))(?::(\\d{1,5}))?");

    /**
     * A name as others see it.
     *
     * @param wanted What a player wants to be called, which can be anything.
     * @return The name, or empty if nobody can be called that.
     */
    public static Optional<String> name(String wanted) {
        if (wanted == null || wanted.length() > 2 * LONGEST_NAME) {
            return Optional.empty();
        }
        // The same letters can be written in several ways, and names are compared
        final String name = Normalizer.normalize(wanted.strip(), Normalizer.Form.NFC);
        return name.length() <= LONGEST_NAME && NAME.matcher(name).matches()
                ? Optional.of(name)
                : Optional.empty();
    }

    /**
     * Read a port.
     *
     * @param text The number.
     * @return The port, where 0 means any that is free.
     * @throws IllegalArgumentException If it isn't one.
     */
    public static int port(@NonNull String text) {
        final int port = Integer.parseInt(text);
        if (port < 0 || port > LAST_PORT) {
            throw new IllegalArgumentException(text + " isn't a port");
        }
        return port;
    }

    /**
     * Read where a game is, and look it up if it is a name. That can take a moment.
     *
     * @param text A computer's name or address, and maybe a port, like {@code example.org:25740} or
     *     {@code [::1]:25740}.
     * @return Where it is. If there is no such computer, it is unresolved.
     * @throws IllegalArgumentException If it isn't an address.
     */
    public static InetSocketAddress address(@NonNull String text) {
        final Matcher matcher = ADDRESS.matcher(text.strip());
        if (!matcher.matches()) {
            throw new IllegalArgumentException(text + " isn't an address");
        }
        return new InetSocketAddress(
                matcher.group(1) == null ? matcher.group(2) : matcher.group(1),
                matcher.group(3) == null ? DEFAULT_PORT : port(matcher.group(3)));
    }

    private RpgNetwork() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
