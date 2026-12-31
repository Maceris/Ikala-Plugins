package com.ikalagaming.rpg.server;

import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.ThingId;
import com.ikalagaming.rpg.talk.Consequence;
import com.ikalagaming.rpg.talk.Script;
import com.ikalagaming.rpg.talk.ScriptReader;
import com.ikalagaming.scripting.interpreter.ScriptRuntime;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Runs scripts of packs, a little of each with every step of time, so that they go the same way
 * whenever the game does.
 */
@Slf4j
@RequiredArgsConstructor
final class Scripts {

    /** The most instructions of a script in one step of time. */
    private static final int MOST = 5000;

    /** The playthrough. */
    private final GameState state;

    /** What is around characters. */
    private final Surroundings surroundings;

    /** Told what happens. */
    private final Party party;

    /** Changes states and rolls dice. */
    private final Happenings happenings;

    private final Guide guide;

    /** Those that have begun, by number. What isn't in here starts at its label. */
    private final Map<Integer, Live> live = new HashMap<>();

    /** Gets people ready for what scripts have them do. */
    interface Guide {
        /**
         * Have someone know what is around them, and be able to do things.
         *
         * @param who Who.
         * @param thing What they know of even if they never saw it, or {@link Names#NOBODY}.
         */
        void prepare(long who, long thing);
    }

    /** A script that has begun. */
    private static final class Live {
        private final ScriptRuntime runtime;
        private final ScriptGame game;

        /** Whether it wants to go on with the next step of time. */
        private boolean isYielding;

        Live(@NonNull ScriptRuntime runtime, @NonNull ScriptGame game) {
            this.runtime = runtime;
            this.game = game;
            runtime.setYieldHandler((script, tag) -> isYielding = true);
        }
    }

    private Running.All all() {
        final Running.All out = state.shared(Parts.SCRIPTS);
        return out == null ? Running.All.NONE : out;
    }

    /**
     * Start a script. It begins with the next step of time.
     *
     * @param what What to run.
     * @param who The character who talks.
     * @param cast Who has which part.
     * @param number How much was said.
     * @param result How it went if something was tried, or null.
     * @param isAwaited Whether the conversation goes on afterwards.
     */
    void start(
            @NonNull Consequence.Run what,
            @NonNull ThingId who,
            @NonNull List<ToClient.Part> cast,
            int number,
            String result,
            boolean isAwaited) {
        final Running.All before = all();
        final int id = before.made() + 1;
        final List<Running> now = new ArrayList<>(before.all());
        now.add(new Running(id, who, cast, what.script(), what.label(), number, result, isAwaited));
        state.share(Parts.SCRIPTS, new Running.All(now, id));
    }

    /**
     * Whether a conversation waits for a script.
     *
     * @param who The character who talks.
     * @param number How much was said.
     * @return True if so.
     */
    boolean isAwaited(@NonNull ThingId who, int number) {
        return all().all().stream()
                .anyMatch(
                        one -> one.isAwaited() && one.number() == number && one.who().equals(who));
    }

    /**
     * Whether someone besides the character who talked has a part in a script.
     *
     * @param who Who.
     * @return True if so.
     */
    boolean isIn(@NonNull ThingId who) {
        return all().all().stream()
                .anyMatch(
                        one ->
                                !one.who().equals(who)
                                        && one.cast().stream()
                                                .anyMatch(part -> part.who().equals(who)));
    }

    /**
     * Go on with all of them.
     *
     * @param done Told about each that is over.
     */
    void pass(@NonNull Consumer<Running> done) {
        for (Running one : all().all()) {
            final Live now = live.computeIfAbsent(one.id(), id -> begin(one));
            if (now == null || run(one, now)) {
                live.remove(one.id());
                final List<Running> left = new ArrayList<>(all().all());
                left.remove(one);
                state.share(Parts.SCRIPTS, new Running.All(left, all().made()));
                done.accept(one);
            }
        }
    }

    private Live begin(@NonNull Running one) {
        final Script script = state.getPacks().talks().scripts().get(one.script());
        if (script == null) {
            log.warn("There is no script {} any more", one.script());
            return null;
        }
        final ScriptRuntime runtime = script.program().copyProgram();
        ScriptReader.globals().forEach(runtime::setGlobal);
        final ScriptGame game = new ScriptGame(state, surroundings, party, happenings, guide, one);
        runtime.setGlobal(ScriptReader.GAME, game);
        if (!runtime.startAt(one.label())) {
            log.warn("Script {} has no label {} any more", one.script(), one.label());
            return null;
        }
        return new Live(runtime, game);
    }

    /**
     * Go on with a script for one step of time.
     *
     * @param one The script.
     * @param now How far it is.
     * @return True once it is over.
     */
    private boolean run(@NonNull Running one, @NonNull Live now) {
        final String tag = now.runtime.getAwaitTag();
        if (tag != null) {
            if (!isReady(now.game, tag)) {
                return false;
            }
            now.runtime.resumeWith(null);
        }
        now.isYielding = false;
        try {
            for (int left = MOST;
                    left > 0 && !now.isYielding && !now.runtime.hasTerminated();
                    --left) {
                now.runtime.step();
            }
        } catch (RuntimeException e) {
            log.warn("Script {} broke", one.script(), e);
            now.runtime.halt();
        }
        return now.runtime.hasTerminated();
    }

    private boolean isReady(@NonNull ScriptGame game, @NonNull String tag) {
        if (tag.startsWith(ScriptGame.UNTIL)) {
            return party.time() >= Long.parseLong(tag.substring(ScriptGame.UNTIL.length()));
        }
        if (tag.startsWith(ScriptGame.IDLE)) {
            final long who = game.entity(tag.substring(ScriptGame.IDLE.length()));
            final Orders orders = who == Names.NOBODY ? null : state.get(Parts.ORDERS, who);
            return orders == null || orders.steps().isEmpty() || surroundings.isHelpless(who);
        }
        log.warn("A script waits for {}, which nothing tells it", tag);
        return true;
    }
}
