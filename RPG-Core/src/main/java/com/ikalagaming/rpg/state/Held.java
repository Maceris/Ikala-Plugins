package com.ikalagaming.rpg.state;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.map.Point;

import lombok.NonNull;

/**
 * Where something is that is on another thing, which it moves and turns with.
 *
 * @param relation How it is on it.
 * @param holder The entity it is on.
 * @param offset How far it is from the holder's middle, as if the holder weren't turned.
 * @param turn How far it is turned from how the holder is.
 */
public record Held(@NonNull Relation relation, long holder, @NonNull Point offset, int turn) {

    /**
     * Whether it is in the holder's hands, worn by it or put away on it.
     *
     * @return False if it is only on or in it.
     */
    public boolean isCarried() {
        return relation == Relation.HELD_BY
                || relation == Relation.WORN_BY
                || relation == Relation.CARRIED_BY;
    }
}
