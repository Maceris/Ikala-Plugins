package com.ikalagaming.rpg.server;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.ikalagaming.rpg.map.Point;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.state.GameState;
import com.ikalagaming.rpg.state.Position;
import com.ikalagaming.rpg.state.ThingId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;

/** A game with one player, Ann, and ways to look into it and let time pass. */
abstract class GameFixture {

    static final String PERSON = "rules:person";
    static final ThingId TABLE = new ThingId(TestPacks.HOUSE, "table");
    static final ThingId MUG = new ThingId(TestPacks.HOUSE, "mug");
    static final ThingId HIDDEN_MUG = new ThingId(TestPacks.HOUSE, "hidden_mug");
    static final ThingId DOOR = new ThingId(TestPacks.HOUSE, "middle");
    static final ThingId GOOSE = new ThingId(TestPacks.HOUSE, "goose");

    /** How many steps of time a round has. */
    static final int ROUND = 6 * Game.STEPS_PER_SECOND;

    @TempDir Path folder;
    TestPacks packs;
    Game game;
    GameState state;
    TestPlayer ann;

    /** Ann's character, in the west room. */
    ThingId mira;

    @BeforeEach
    void start() {
        packs = new TestPacks(folder.resolve("packs"));
        start(1);
    }

    /**
     * Start over.
     *
     * @param seed Decides all rolls.
     */
    void start(long seed) {
        game = Game.start(packs.load(), "ann", seed);
        state = game.getState();
        mira = game.enter(PERSON, "ann");
        ann = new TestPlayer(game, "ann");
    }

    /**
     * Go on with a save, which Ann joins.
     *
     * @param save The save.
     * @throws IOException If the file can't be read.
     * @throws PackException If it can't be played.
     */
    void load(Path save) throws IOException, PackException {
        game = Game.load(save, packs.library());
        state = game.getState();
        ann.join(game);
    }

    /** A place on the floor of the house. */
    static Position at(int x, int y) {
        return new Position(TestPacks.HOUSE, new Point(x, y), 0, 0);
    }

    long entity(ThingId id) {
        return state.find(id).orElseThrow();
    }

    /** Make something, and give everyone a step of time to see it. */
    ThingId made(String blueprint, Position position) {
        final long made = state.make(blueprint, position);
        tick(1);
        return state.get(GameState.KIND, made).id();
    }

    void tick(int times) {
        for (int i = 0; i < times; ++i) {
            game.tick();
        }
    }

    /** Let time pass, at least one step, until something is so, but not forever. */
    void until(BooleanSupplier isSo) {
        for (int i = 0; i < 40 * ROUND; ++i) {
            game.tick();
            if (isSo.getAsBoolean()) {
                return;
            }
        }
        assertTrue(isSo.getAsBoolean(), () -> "It never happened. Told " + ann.told);
    }
}
