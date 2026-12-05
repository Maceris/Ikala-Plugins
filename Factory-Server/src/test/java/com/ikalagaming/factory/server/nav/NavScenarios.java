package com.ikalagaming.factory.server.nav;

import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.gen.WorldGenerator;
import com.ikalagaming.factory.world.gen.WorldType;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

/**
 * Scenario runs over seeded generated terrain, built from fixture worldgen data: start and goal
 * pairs with each pair's cheapest cost stored, like the Moving AI benchmark files. See the
 * Navigation design doc, "Testing".
 */
final class NavScenarios {

    /** The scenarios, in the test resources. */
    static final String RESOURCE = "/nav/scenarios.txt";

    /** The fixture worldgen content folder, as a plugin's data folder. */
    private static final String WORLDGEN = "/nav/worldgen/Test/data";

    /** The fixture world type. */
    private static final String WORLD_TYPE = "test:world";

    /** The fixture's blocks. */
    private static final Set<String> BLOCKS =
            Set.of(
                    "test:stone",
                    "test:grass",
                    "test:dirt",
                    "test:moss",
                    "test:sand",
                    "test:basalt",
                    "test:deepstone",
                    "test:water");

    /** The lowest chunk layer generated. */
    private static final int LOW = -1;

    /** The highest chunk layer generated; the layers between get nav chunks. */
    private static final int HIGH = 2;

    /** Starts a world's line in the file. */
    private static final String WORLD = "world";

    /** Starts a comment in the file. */
    private static final String COMMENT = "#";

    /** The cost stored for a pair that can't be reached. */
    static final long UNREACHABLE = -1;

    /**
     * A start and goal, and the cheapest cost between them.
     *
     * @param start The packed start.
     * @param goal The packed goal.
     * @param optimal The cheapest cost, or {@link #UNREACHABLE}.
     */
    record Pair(long start, long goal, long optimal) {}

    /**
     * A world's pairs.
     *
     * @param seed The world seed.
     * @param side Chunks along x and z.
     * @param pairs The pairs.
     */
    record Scenario(long seed, int side, List<Pair> pairs) {}

    /** Not made. */
    private NavScenarios() {}

    /**
     * Generate a world from the fixture worldgen data: side by side chunks, in the layers around
     * the surface.
     *
     * @param seed The seed.
     * @param side Chunks along x and z.
     * @return The chunks.
     */
    static Map<ChunkPos, Chunk> world(long seed, int side) {
        final Path folder;
        try {
            folder =
                    Path.of(
                            Objects.requireNonNull(NavScenarios.class.getResource(WORLDGEN))
                                    .toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
        final WorldgenCompiler compiler =
                new WorldgenCompiler(WorldgenData.load(List.of(folder)), seed, BLOCKS);
        final WorldType type =
                compiler.worldType(WORLD_TYPE, null)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                compiler.getDiagnostics().toString()));
        final WorldGenerator generator = new WorldGenerator(type, seed);
        final Map<ChunkPos, Chunk> world = new HashMap<>();
        for (int cy = LOW; cy <= HIGH; ++cy) {
            for (int cz = 0; cz < side; ++cz) {
                for (int cx = 0; cx < side; ++cx) {
                    final ChunkPos pos = new ChunkPos(cx, cy, cz);
                    world.put(pos, generator.generate(pos));
                }
            }
        }
        return world;
    }

    /**
     * The chunks with nav chunks in a generated world.
     *
     * @param side Chunks along x and z.
     * @return The chunks.
     */
    static List<ChunkPos> middle(int side) {
        final List<ChunkPos> chunks = new ArrayList<>();
        for (int cy = LOW + 1; cy < HIGH; ++cy) {
            for (int cz = 1; cz < side - 1; ++cz) {
                for (int cx = 1; cx < side - 1; ++cx) {
                    chunks.add(new ChunkPos(cx, cy, cz));
                }
            }
        }
        return chunks;
    }

    /**
     * Read the stored scenarios.
     *
     * @return The scenarios, in file order.
     */
    static List<Scenario> read() {
        final List<Scenario> scenarios = new ArrayList<>();
        try (BufferedReader reader =
                new BufferedReader(
                        new InputStreamReader(
                                Objects.requireNonNull(
                                        NavScenarios.class.getResourceAsStream(RESOURCE)),
                                StandardCharsets.UTF_8))) {
            List<Pair> pairs = null;
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                final String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith(COMMENT)) {
                    continue;
                }
                final String[] parts = trimmed.split("\\s+");
                if (WORLD.equals(parts[0])) {
                    pairs = new ArrayList<>();
                    scenarios.add(
                            new Scenario(
                                    Long.parseLong(parts[1]), Integer.parseInt(parts[2]), pairs));
                    continue;
                }
                Objects.requireNonNull(pairs, "A pair before any world");
                pairs.add(
                        new Pair(
                                NavView.pack(
                                        Integer.parseInt(parts[0]),
                                        Integer.parseInt(parts[1]),
                                        Integer.parseInt(parts[2])),
                                NavView.pack(
                                        Integer.parseInt(parts[3]),
                                        Integer.parseInt(parts[4]),
                                        Integer.parseInt(parts[5])),
                                Long.parseLong(parts[6])));
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return scenarios;
    }

    /**
     * Pick pairs for a world and store their cheapest costs.
     *
     * @param navigation The world's navigation.
     * @param places The places pairs are picked from.
     * @param seed The seed pairs are picked with.
     * @param count How many pairs.
     * @return The pairs.
     */
    static List<Pair> pick(Navigation navigation, List<Long> places, long seed, int count) {
        final Random random = new Random(seed);
        final List<Pair> pairs = new ArrayList<>();
        while (pairs.size() < count) {
            final long start = places.get(random.nextInt(places.size()));
            final long goal = places.get(random.nextInt(places.size()));
            if (LevelSearch.distance(start, goal) < LevelSearch.SHORT_TRIP) {
                continue;
            }
            final NavPath best =
                    PathSearch.search(
                            navigation.view(),
                            TestScenarios.PROFILE,
                            start,
                            goal,
                            Integer.MAX_VALUE);
            pairs.add(new Pair(start, goal, best.reached() ? best.cost() : UNREACHABLE));
        }
        return pairs;
    }

    /**
     * Write scenarios to a file.
     *
     * @param file The file.
     * @param scenarios The scenarios.
     * @throws IOException If it can't be written.
     */
    static void write(Path file, List<Scenario> scenarios) throws IOException {
        final StringBuilder text = new StringBuilder();
        text.append(COMMENT)
                .append(" Navigation scenarios: start and goal places on fixture terrain, with the")
                .append(" cheapest cost between them\n")
                .append(COMMENT)
                .append(" (-1 when there is none). Written by TestScenarios; see its docs.\n");
        for (Scenario scenario : scenarios) {
            text.append(WORLD)
                    .append(' ')
                    .append(scenario.seed())
                    .append(' ')
                    .append(scenario.side())
                    .append('\n');
            for (Pair pair : scenario.pairs()) {
                text.append(
                        String.format(
                                Locale.ROOT,
                                "%d %d %d %d %d %d %d%n",
                                NavView.unpackX(pair.start()),
                                NavView.unpackY(pair.start()),
                                NavView.unpackZ(pair.start()),
                                NavView.unpackX(pair.goal()),
                                NavView.unpackY(pair.goal()),
                                NavView.unpackZ(pair.goal()),
                                pair.optimal()));
            }
        }
        Files.writeString(file, text.toString().replace("\r\n", "\n"), StandardCharsets.UTF_8);
    }
}
