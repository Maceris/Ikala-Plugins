package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.content.State;
import com.ikalagaming.rpg.message.Step;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.pack.PackIds;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import lombok.AccessLevel;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;

/**
 * What scripts of packs call {@code game}. People are called what the dialog calls them, such as
 * {@code actor}. What takes a while returns what to wait for, as in {@code
 * await(game.walkInto("smith", "yard"))}.
 */
@Slf4j
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class ScriptGame {

    /** What goes before the role of someone to wait for. */
    static final String IDLE = "idle ";

    /** What goes before the step of time to wait for. */
    static final String UNTIL = "until ";

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what happens. */
    private final Party party;

    /** Changes states and rolls dice. */
    private final Happenings happenings;

    /** Has people know where they are sent. */
    private final Scripts.Guide guide;

    /** The script. */
    private final Running running;

    /**
     * Find someone.
     *
     * @param role What the dialog calls them.
     * @return Them, or {@link Names#NOBODY} if they aren't there.
     */
    long entity(@NonNull String role) {
        for (ToClient.Part part : running.cast()) {
            if (part.role().equals(role)) {
                return state.find(part.who()).orElse(Names.NOBODY);
            }
        }
        log.warn("Script {} is about {}, who isn't there", running.script(), role);
        return Names.NOBODY;
    }

    private String order(@NonNull String role, Step step, ThingId thing) {
        final long who = entity(role);
        if (who != Names.NOBODY && step != null) {
            guide.prepare(
                    who, thing == null ? Names.NOBODY : state.find(thing).orElse(Names.NOBODY));
            state.attach(Parts.ORDERS, who, Orders.only(step));
        }
        return IDLE + role;
    }

    /**
     * Have someone walk into an area of the map they are on.
     *
     * @param role Who.
     * @param area The area's name.
     * @return What to wait for, which is that they are there or gave up.
     */
    public String walkInto(@NonNull String role, @NonNull String area) {
        final Position at = at(role);
        return order(role, at == null ? null : new Step.WalkInto(at.map(), area), null);
    }

    /**
     * Have someone walk up to a thing or a person.
     *
     * @param role Who.
     * @param what The role of the other, or the name of a thing on the map they are on.
     * @return What to wait for.
     */
    public String goTo(@NonNull String role, @NonNull String what) {
        final ThingId thing = thing(role, what);
        return order(role, thing == null ? null : new Step.GoTo(thing), thing);
    }

    /**
     * Have someone do something to a thing or a person.
     *
     * @param role Who.
     * @param action The ID of the action.
     * @param what The role of the other, or the name of a thing on the map they are on.
     * @return What to wait for.
     */
    public String act(@NonNull String role, @NonNull String action, @NonNull String what) {
        final ThingId thing = thing(role, what);
        return order(role, thing == null ? null : new Step.Act(within(action), thing, null), thing);
    }

    /**
     * Let some time pass.
     *
     * @param seconds How long.
     * @return What to wait for.
     */
    public String seconds(double seconds) {
        return UNTIL + (party.time() + Math.round(seconds * Game.STEPS_PER_SECOND));
    }

    /**
     * Put someone into a state.
     *
     * @param role Who.
     * @param now The state, such as {@code mood!angry}.
     */
    public void setState(@NonNull String role, @NonNull String now) {
        final long who = entity(role);
        final State wanted = State.parse(now).orElse(null);
        if (wanted == null) {
            log.warn("Script {} sets {}, which isn't a state", running.script(), now);
        } else if (who != Names.NOBODY) {
            happenings.set(who, who, wanted);
        }
    }

    /**
     * Whether someone is in a state.
     *
     * @param role Who.
     * @param wanted The state.
     * @return True if so.
     */
    public boolean isIn(@NonNull String role, @NonNull String wanted) {
        final long who = entity(role);
        return who != Names.NOBODY
                && State.parse(wanted)
                        .filter(one -> one.equals(state.get(GameState.STATES, who).of(one.group())))
                        .isPresent();
    }

    /**
     * Tell players who see it that something happens.
     *
     * @param role Who does it, which is {@code {who}} in the message.
     * @param message The ID of the message.
     */
    public void say(@NonNull String role, @NonNull String message) {
        final long who = entity(role);
        if (who != Names.NOBODY) {
            party.tellAround(who, who, within(message), List.of());
        }
    }

    /**
     * Roll a die. Unlike other random numbers, it falls the same way when a save is played again.
     *
     * @param sides How many sides it has.
     * @return The side.
     */
    public int roll(int sides) {
        return happenings.roll(Math.max(1, sides));
    }

    private String within(@NonNull String id) {
        return PackIds.within(PackIds.packOf(running.script()), id);
    }

    private Position at(@NonNull String role) {
        final long who = entity(role);
        return who == Names.NOBODY ? null : state.whereIs(who);
    }

    private ThingId thing(@NonNull String role, @NonNull String what) {
        for (ToClient.Part part : running.cast()) {
            if (part.role().equals(what)) {
                return part.who();
            }
        }
        final Position at = at(role);
        final ThingId out = at == null ? null : new ThingId(at.map(), what);
        if (out != null && state.find(out).isEmpty()) {
            log.warn("Script {} is about {}, which isn't there", running.script(), out);
        }
        return out;
    }
}
