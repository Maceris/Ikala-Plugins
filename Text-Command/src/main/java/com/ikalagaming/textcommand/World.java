package com.ikalagaming.textcommand;

import lombok.NonNull;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What someone knows, which is all their words can be about. It never changes.
 *
 * @param <T> What the game calls things.
 */
public interface World<T> {

    /**
     * Whoever acts.
     *
     * @return Who, or null if there is nobody.
     */
    T self();

    /**
     * Everything they know of, themselves included or not.
     *
     * @return The things, always in the same order.
     */
    Collection<T> known();

    /**
     * Whether something can be called by a noun.
     *
     * @param thing The thing.
     * @param noun What the noun was added to the language as.
     * @return True if it can.
     */
    boolean isCalled(@NonNull T thing, @NonNull String noun);

    /**
     * Whether an adjective is true of something.
     *
     * @param thing The thing.
     * @param adjective What the adjective was added to the language as.
     * @return True if it is, as far as they know.
     */
    boolean is(@NonNull T thing, @NonNull String adjective);

    /**
     * Whether something is at a place.
     *
     * @param thing The thing.
     * @param relation How, as the language's {@code places} call it.
     * @param place What the place is.
     * @return True if it is.
     */
    boolean isAt(@NonNull T thing, @NonNull String relation, @NonNull T place);

    /**
     * Whether something would be taken from a place, however it is there.
     *
     * @param thing The thing.
     * @param place What the place is.
     * @return True if so.
     */
    boolean isFrom(@NonNull T thing, @NonNull T place);

    /**
     * Whether nobody would care which of two they get, like two chairs.
     *
     * @param one The one.
     * @param other The other.
     * @return True if so.
     */
    boolean areAlike(@NonNull T one, @NonNull T other);

    /**
     * Whether two things are of one kind, so that the one at hand is meant unless told otherwise.
     *
     * @param one The one.
     * @param other The other.
     * @return True if so.
     */
    boolean areOneKind(@NonNull T one, @NonNull T other);

    /**
     * Whether whoever acts has something on them.
     *
     * @param thing The thing.
     * @return True if so.
     */
    boolean isCarried(@NonNull T thing);

    /**
     * How far away something is, to tell which is closer.
     *
     * @param thing The thing.
     * @return The distance, in anything.
     */
    long distance(@NonNull T thing);

    /**
     * How much speaks against doing something, as far as they know. What they can't know has to
     * count neither way, or the choice would give it away.
     *
     * @param action The ID of the action.
     * @param things What it would involve, by the name of the role. Some may be missing still.
     * @return How many things, or 0 if it makes sense.
     */
    int against(@NonNull String action, @NonNull Map<String, T> things);

    /**
     * What speaks against doing something, in words for whoever looks into why something was
     * understood the way it was. It should be the same that {@link #against} counts.
     *
     * @param action The ID of the action.
     * @param things What it would involve, by the name of the role.
     * @return The reasons, or none if it makes sense or the game doesn't tell.
     */
    default List<String> objections(@NonNull String action, @NonNull Map<String, T> things) {
        return List.of();
    }

    /**
     * What they would know after doing something.
     *
     * @param order What.
     * @return The world as they expect it then.
     */
    World<T> after(@NonNull Order<T> order);

    /**
     * The same for someone else, whom they can tell what to do.
     *
     * @param who Who.
     * @return What the other knows, or empty if they can't.
     */
    Optional<World<T>> as(@NonNull T who);
}
