package com.ikalagaming.rpg.client.view;

import com.ikalagaming.rpg.client.scene.Bounds;
import com.ikalagaming.rpg.state.ThingId;

import lombok.NonNull;
import org.joml.Vector3dc;

import java.util.Set;

/** The things that are drawn, for finding what is where on the screen. */
interface Shown {

    /**
     * What is seen in some direction.
     *
     * @param eye Where from.
     * @param way Which way, one meter long.
     * @return The closest thing, or null.
     */
    ThingId pick(@NonNull Vector3dc eye, @NonNull Vector3dc way);

    /**
     * What is around a thing where it is drawn.
     *
     * @param thing The thing.
     * @return The box, or null if it isn't shown.
     */
    Bounds bounds(@NonNull ThingId thing);

    /**
     * The things that are shown.
     *
     * @return Their IDs.
     */
    Set<ThingId> shown();
}
