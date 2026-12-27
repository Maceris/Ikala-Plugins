package com.ikalagaming.rpg.map;

import lombok.NonNull;

/**
 * A way off a map. Without a map to go to it is an anchor, which an expansion can use.
 *
 * @param id Its ID on the map.
 * @param area The area it leaves from.
 * @param through The ID of the opening it goes through, which has to be open, or null.
 * @param to The ID of the map it leads to, or null for an anchor.
 * @param arrive The area on that map where one arrives, or null for an anchor.
 */
public record MapLink(
        @NonNull String id, @NonNull String area, String through, String to, String arrive) {}
