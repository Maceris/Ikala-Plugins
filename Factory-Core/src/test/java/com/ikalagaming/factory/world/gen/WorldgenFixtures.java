package com.ikalagaming.factory.world.gen;

import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** The test data set, and ways to build small data sets from text. */
public final class WorldgenFixtures {

    /** The fixture world type. */
    public static final String WORLD = "test:world";

    /** A seed for tests that only need one. */
    public static final long SEED = 20261010L;

    /** How long a test waits for work on other threads, in seconds. */
    static final long WAIT_SECONDS = 120;

    /** The blocks the fixture uses. */
    public static final Set<String> BLOCKS =
            Set.of(
                    "test:stone",
                    "test:grass",
                    "test:dirt",
                    "test:moss",
                    "test:sand",
                    "test:basalt",
                    "test:deepstone",
                    "test:water");

    /**
     * The fixture's content folder, as if it were the data folder of a plugin named {@code Test}.
     *
     * @return The folder holding {@code worldgen} and {@code blocks}.
     */
    public static Path folder() {
        try {
            return Path.of(
                    WorldgenFixtures.class.getResource("/worldgen/fixture/Test/data").toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Load and compile the fixture.
     *
     * @param seed The world seed.
     * @return The compiler, with nothing compiled yet.
     */
    public static WorldgenCompiler compiler(long seed) {
        return new WorldgenCompiler(WorldgenData.load(List.of(folder())), seed, BLOCKS);
    }

    /**
     * The fixture's generator.
     *
     * @param seed The world seed.
     * @return The generator.
     */
    public static WorldGenerator generator(long seed) {
        final WorldgenCompiler compiler = compiler(seed);
        final WorldType type =
                compiler.worldType(WORLD, null)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                compiler.getDiagnostics().toString()));
        return new WorldGenerator(type, seed);
    }

    /**
     * Work something out for each of some keys on a pool of threads, giving up after {@value
     * #WAIT_SECONDS} seconds.
     *
     * @param <K> The type of key.
     * @param keys The keys, in the order the threads take them.
     * @param threads How many threads.
     * @param work What to work out.
     * @return What it came to for each key.
     * @throws Exception If the work fails or doesn't finish in time.
     */
    static <K> Map<K, Long> onThreads(List<K> keys, int threads, Function<K, Long> work)
            throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            final List<Callable<Long>> tasks = new ArrayList<>();
            for (K key : keys) {
                tasks.add(() -> work.apply(key));
            }
            // Those not finished in time are canceled, and throw when asked for
            final List<Future<Long>> done = pool.invokeAll(tasks, WAIT_SECONDS, TimeUnit.SECONDS);
            final Map<K, Long> out = new HashMap<>();
            for (int i = 0; i < done.size(); ++i) {
                out.put(keys.get(i), done.get(i).get());
            }
            return out;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Builds a data set from text, kind by kind. */
    public static final class Text {
        /** The files by kind and ID. */
        private final Map<Kind, Map<String, String>> files = new EnumMap<>(Kind.class);

        /**
         * Add a file.
         *
         * @param kind The kind.
         * @param id The ID.
         * @param text The contents.
         * @return This, for chaining.
         */
        public Text add(Kind kind, String id, String text) {
            files.computeIfAbsent(kind, k -> new TreeMap<>()).put(id, text);
            return this;
        }

        /**
         * Compile every file.
         *
         * @return The compiler, after compiling everything.
         */
        public WorldgenCompiler compileAll() {
            WorldgenCompiler compiler =
                    new WorldgenCompiler(WorldgenData.fromText(files), SEED, null);
            compiler.compileAll();
            return compiler;
        }
    }

    private WorldgenFixtures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
