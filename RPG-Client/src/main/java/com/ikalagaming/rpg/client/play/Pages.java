package com.ikalagaming.rpg.client.play;

import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;

import java.util.HashMap;
import java.util.Map;

/** Which page each of the party shows. They don't have to show the same. For one thread. */
public final class Pages {

    /** What those show who were set by themselves. */
    private final Map<ThingId, Page> own = new HashMap<>();

    /** What all others show. */
    private Page common = Page.ITEMS;

    /**
     * What someone shows.
     *
     * @param who The character.
     * @return The page.
     */
    public Page of(@NonNull ThingId who) {
        return own.getOrDefault(who, common);
    }

    /**
     * Have one character show something, whatever the others do.
     *
     * @param who The character.
     * @param page The page.
     */
    public void show(@NonNull ThingId who, @NonNull Page page) {
        own.put(who, page);
    }

    /**
     * Have everyone show the same, including those who join later.
     *
     * @param page The page.
     */
    public void showAll(@NonNull Page page) {
        own.clear();
        common = page;
    }
}
