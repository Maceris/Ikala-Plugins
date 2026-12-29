package com.ikalagaming.rpg.client.scene;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.language.Places;
import com.ikalagaming.rpg.message.ThingView;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.ThingId;

import lombok.Getter;
import lombok.NonNull;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What a player was told about the world, as far as it can be seen. For one thread. */
public final class KnownScene {
    private final LoadedPacks packs;
    private final Map<ThingId, ThingView> things = new LinkedHashMap<>();

    /** The areas the player knows, rooms included. */
    private final Set<ThingId> places = new LinkedHashSet<>();

    /** The player's ID, or empty before the server said. */
    private String player = "";

    /**
     * The character the view follows.
     *
     * @return Its ID, or null before there is one.
     */
    @Getter private ThingId self;

    /**
     * How often anything that can be seen has changed.
     *
     * @return A number that is higher after every change.
     */
    @Getter private int version;

    /**
     * Start without knowing anything.
     *
     * @param packs The packs.
     */
    public KnownScene(@NonNull LoadedPacks packs) {
        this.packs = packs;
    }

    /**
     * Take in something the server says.
     *
     * @param message What.
     */
    public void hear(@NonNull ToClient message) {
        version += 1;
        switch (message) {
            case ToClient.Welcome welcome -> player = welcome.you();
            case ToClient.Seen seen -> see(seen.things());
            case ToClient.Forgotten forgotten -> forgotten.things().forEach(things::remove);
            case ToClient.Situation now -> choose(now);
            default -> {
                // Nothing to look at
            }
        }
    }

    /** Stay with whom the player looks at, unless that isn't one of theirs anymore. */
    private void choose(@NonNull ToClient.Situation now) {
        final List<ThingId> own =
                now.party().stream()
                        .filter(member -> player.equals(member.player()))
                        .map(ToClient.Member::who)
                        .toList();
        if (!own.isEmpty() && !own.contains(self)) {
            self = own.getFirst();
        }
    }

    private void see(@NonNull Collection<ThingView> views) {
        views.forEach(view -> things.put(view.id(), view));
        views.stream()
                .map(view -> view.at().map())
                .distinct()
                .forEach(map -> places.addAll(Places.seen(packs, map, things.values())));
    }

    /**
     * Follow someone else.
     *
     * @param who Whom.
     */
    public void follow(@NonNull ThingId who) {
        self = who;
        version += 1;
    }

    /**
     * What the player knows of each thing.
     *
     * @return The things by ID, which change with what is heard.
     */
    public Map<ThingId, ThingView> things() {
        return Collections.unmodifiableMap(things);
    }

    /**
     * The map the character is on.
     *
     * @return The map's ID, or null if that isn't known yet.
     */
    public String map() {
        final ThingView own = self == null ? null : things.get(self);
        return own == null ? null : own.at().map();
    }

    /**
     * Whether the player knows a room.
     *
     * @param map The map's ID.
     * @param room The room's.
     * @return True if so.
     */
    public boolean knows(@NonNull String map, @NonNull String room) {
        return places.contains(Places.area(map, room));
    }
}
