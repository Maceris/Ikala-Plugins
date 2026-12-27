package com.ikalagaming.rpg.pack;

import lombok.NonNull;

import java.util.Arrays;
import java.util.Locale;

/** What a pack is for. */
public enum PackKind {
    /** A game system. It may build on one other ruleset. */
    RULESET,
    /** A setting and its story, for one ruleset. */
    CAMPAIGN,
    /** More of a ruleset or a campaign. */
    EXPANSION;

    /**
     * How a manifest writes it.
     *
     * @return The name in lower case.
     */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Every kind as manifests write them.
     *
     * @return The keys.
     */
    public static String[] keys() {
        return Arrays.stream(values()).map(PackKind::key).toArray(String[]::new);
    }

    /**
     * The kind a manifest names.
     *
     * @param key One of {@link #keys()}.
     * @return The kind.
     */
    public static PackKind of(@NonNull String key) {
        return valueOf(key.toUpperCase(Locale.ROOT));
    }
}
