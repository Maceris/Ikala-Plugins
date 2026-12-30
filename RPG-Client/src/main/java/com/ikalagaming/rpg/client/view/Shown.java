package com.ikalagaming.rpg.client.view;

import com.ikalagaming.rpg.client.play.Preview;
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
     * Show a copy of a thing where it would be, until the next time this is called.
     *
     * @param landing Where, or null for none.
     * @return The box around the copy, or null if there is none.
     */
    Bounds imagine(Preview.Landing landing);

    /**
     * The things that are shown.
     *
     * @return Their IDs.
     */
    Set<ThingId> shown();
}
