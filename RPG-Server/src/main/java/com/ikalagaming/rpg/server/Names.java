package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.Relation;
import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.rules.Dice;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.rules.Rules;
import com.ikalagaming.rpg.rules.Scope;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Held;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.util.Map;
import java.util.function.ToLongFunction;

/** What names in formulas stand for. */
@RequiredArgsConstructor
class Names implements Scope {

    /** Nobody, for a role that nobody has. Nothing is true of them. */
    static final long NOBODY = -1;

    /** The playthrough. */
    protected final GameState state;

    /** Finds who or what has a role, or {@link #NOBODY}. */
    private final ToLongFunction<String> roles;

    /** The names that aren't anybody's. */
    @Getter(AccessLevel.PACKAGE)
    private final Map<String, Long> locals;

    /**
     * Who or what has a role.
     *
     * @param role The role.
     * @return The entity, or {@link #NOBODY}.
     */
    protected final long entity(@NonNull String role) {
        return roles.applyAsLong(role);
    }

    @Override
    public long number(@NonNull Formula.Name name, @NonNull Dice dice) {
        if (name.role() == null) {
            return locals.getOrDefault(name.name(), 0L);
        }
        final long entity = entity(name.role());
        if (entity == NOBODY) {
            return 0;
        }
        return name.name().startsWith(Rules.CARRIED)
                ? carried(entity, name.name().substring(Rules.CARRIED.length()), dice)
                : own(entity, name.name(), dice);
    }

    /**
     * A number of one thing.
     *
     * @param entity The thing.
     * @param name The number.
     * @param dice Rolls dice, if the number has any.
     * @return The number, in thousandths.
     */
    private long own(long entity, @NonNull String name, @NonNull Dice dice) {
        final Rules rules = state.getPacks().rules();
        final long full = rules.number(state.blueprint(entity), name, dice);
        return rules.isPool(name) ? full - state.get(GameState.LOST, entity).of(name) : full;
    }

    /**
     * A number added up over everything that is on something.
     *
     * @param entity What it is on.
     * @param name The number.
     * @param dice Rolls dice, if the number has any.
     * @return The sum, in thousandths.
     */
    private long carried(long entity, @NonNull String name, @NonNull Dice dice) {
        long out = 0;
        for (long thing : state.on(entity)) {
            out += own(thing, name, dice) + carried(thing, name, dice);
        }
        return out;
    }

    @Override
    public long attitude(@NonNull String who, @NonNull String whom) {
        final long one = entity(who);
        final long other = entity(whom);
        final Attitudes out =
                one == NOBODY || other == NOBODY ? null : state.get(Parts.ATTITUDES, one);
        return out == null ? 0 : out.of(state.get(GameState.KIND, other).id()) * (long) Formula.ONE;
    }

    @Override
    public boolean has(@NonNull String role, @NonNull String tag) {
        final long entity = entity(role);
        return entity != NOBODY && state.blueprint(entity).has(tag);
    }

    @Override
    public boolean is(@NonNull String role, @NonNull String written) {
        final long entity = entity(role);
        final State wanted = State.parse(written).orElseThrow();
        return entity != NOBODY
                && wanted.equals(state.get(GameState.STATES, entity).of(wanted.group()));
    }

    @Override
    public boolean carries(@NonNull String holder, @NonNull String role) {
        final long who = entity(holder);
        final long what = entity(role);
        return who != NOBODY && what != NOBODY && state.isOn(what, who);
    }

    @Override
    public boolean holds(@NonNull String holder, @NonNull String role) {
        final long who = entity(holder);
        final long what = entity(role);
        if (who == NOBODY || what == NOBODY) {
            return false;
        }
        final Held held = state.get(GameState.HELD, what);
        return held != null && held.relation() == Relation.HELD_BY && held.holder() == who;
    }
}
