package com.ikalagaming.factory.world.gen;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.ikalagaming.factory.world.Block;
import com.ikalagaming.factory.world.Chunk;
import com.ikalagaming.factory.world.ChunkPos;
import com.ikalagaming.factory.world.World;
import com.ikalagaming.factory.world.gen.data.Diagnostic;
import com.ikalagaming.factory.world.gen.data.Kind;
import com.ikalagaming.factory.world.gen.data.WorldgenCompiler;
import com.ikalagaming.factory.world.gen.data.WorldgenData;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** Worlds built from the fixture and the test mods, and ways to look at what stands in them. */
final class StructureFixtures {

    /**
     * A test mod's data folder.
     *
     * @param name The folder under {@code /worldgen}, which holds the mod's plugin folder.
     * @return The data folder.
     */
    static Path mod(String name) {
        try (Stream<Path> plugins =
                Files.list(
                        Path.of(
                                StructureFixtures.class
                                        .getResource("/worldgen/" + name)
                                        .toURI()))) {
            return plugins.findFirst().orElseThrow().resolve("data");
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The fixture plus some mods.
     *
     * @param mods The mods' folder names under {@code /worldgen}.
     * @return A new generator, with empty caches.
     */
    static WorldGenerator generator(String... mods) {
        final List<Path> folders = new ArrayList<>();
        folders.add(WorldgenFixtures.folder());
        for (String name : mods) {
            folders.add(mod(name));
        }
        return generator(folders);
    }

    /**
     * A generator over some data folders.
     *
     * @param folders The folders, the fixture's first.
     * @return A new generator, with empty caches.
     */
    static WorldGenerator generator(List<Path> folders) {
        final WorldgenCompiler compiler =
                new WorldgenCompiler(WorldgenData.load(folders), WorldgenFixtures.SEED, null);
        final WorldType type =
                compiler.worldType(WorldgenFixtures.WORLD, null)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                compiler.getDiagnostics().toString()));
        assertFalse(compiler.hasErrors(), () -> compiler.getDiagnostics().toString());
        return new WorldGenerator(type, WorldgenFixtures.SEED);
    }

    /**
     * What a set places in the cells around the origin, which must be something.
     *
     * @param structures The layer.
     * @param set The set's index.
     * @param cells How many cells each way from the origin to look at.
     * @return The placements that hold a structure.
     */
    static List<Structures.Placement> placed(Structures structures, int set, int cells) {
        final List<Structures.Placement> out = new ArrayList<>();
        final List<String> reasons = new ArrayList<>();
        for (int cz = -cells; cz <= cells; ++cz) {
            for (int cx = -cells; cx <= cells; ++cx) {
                final Structures.Placement placement = structures.placement(set, cx, cz);
                if (placement.structure() != null) {
                    out.add(placement);
                } else {
                    reasons.add(cx + " " + cz + ": " + placement.reason());
                }
            }
        }
        assertFalse(
                out.isEmpty(),
                () -> "None of " + structures.sets().get(set).id() + " fits: " + reasons);
        return out;
    }

    /**
     * Whether a column is inside a box.
     *
     * @param box The box.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if so.
     */
    static boolean inside(Footprint box, long x, long z) {
        return x >= box.minX() && x <= box.maxX() && z >= box.minZ() && z <= box.maxZ();
    }

    /**
     * Whether a column is inside any of a placement's pieces.
     *
     * @param placement The placement.
     * @param x The column's x.
     * @param z The column's z.
     * @return True if inside one.
     */
    static boolean insideAny(Structures.Placement placement, long x, long z) {
        return placement.pieces().stream().anyMatch(piece -> inside(piece.bounds(), x, z));
    }

    /**
     * Whether two boxes keep a gap between them across, whatever their heights.
     *
     * @param a One box.
     * @param b The other.
     * @param gap The gap, in blocks.
     * @return True if they do.
     */
    static boolean apart(Footprint a, Footprint b, int gap) {
        return a.minX() - gap > b.maxX()
                || a.maxX() + gap < b.minX()
                || a.minZ() - gap > b.maxZ()
                || a.maxZ() + gap < b.minZ();
    }

    /**
     * Whether two boxes share any block.
     *
     * @param a One box.
     * @param b The other.
     * @return True if they do.
     */
    static boolean overlap(Footprint a, Footprint b) {
        return !apart(a, b, 0) && a.minY() <= b.maxY() && a.maxY() >= b.minY();
    }

    /**
     * Compile a structure, {@code test:x}, beside the one-block template {@code test:p} and the
     * group {@code test:g} that holds it.
     *
     * @param type The structure's type, which is also the field that describes it.
     * @param text That field's value.
     * @return The errors.
     */
    static List<Diagnostic> compileStructure(String type, String text) {
        return errors(
                new WorldgenFixtures.Text()
                        .add(
                                Kind.TEMPLATE,
                                "test:t",
                                "{palette:[N;{key:\"#\", block:\"test:stone\"}],"
                                        + " layers:[N;{rows:[T;\"#\"]}]}")
                        .add(Kind.STRUCTURE, "test:p", "{type:\"template\", template:\"test:t\"}")
                        .add(
                                Kind.STRUCTURE,
                                "test:g",
                                "{type:\"group\", group:{pieces:[N;{id:\"test:p\"}]}}")
                        .add(
                                Kind.STRUCTURE,
                                "test:x",
                                "{type:\"" + type + "\", " + type + ":" + text + "}")
                        .compileAll());
    }

    /**
     * What a compiler found wrong, leaving out what are only warnings.
     *
     * @param compiler The compiler.
     * @return The errors.
     */
    static List<Diagnostic> errors(WorldgenCompiler compiler) {
        return compiler.getDiagnostics().stream()
                .filter(d -> d.severity() == Diagnostic.Severity.ERROR)
                .toList();
    }

    /**
     * Whether any diagnostic has a code.
     *
     * @param diagnostics The diagnostics.
     * @param code The code.
     * @return True if one has it.
     */
    static boolean hasCode(List<Diagnostic> diagnostics, String code) {
        return diagnostics.stream().anyMatch(d -> code.equals(d.code()));
    }

    /**
     * A generated world's blocks, each chunk generated once, when first asked for.
     *
     * @param generator The generator.
     * @param chunks The chunks generated so far.
     */
    record Blocks(WorldGenerator generator, Map<ChunkPos, Chunk> chunks) {

        /**
         * A world with nothing generated yet.
         *
         * @param generator The generator.
         */
        Blocks(WorldGenerator generator) {
            this(generator, new ConcurrentHashMap<>());
        }

        /**
         * The block at a position.
         *
         * @param x The x.
         * @param y The y.
         * @param z The z.
         * @return The block.
         */
        Block at(long x, long y, long z) {
            final int mask = World.CHUNK_SIZE - 1;
            return chunks.computeIfAbsent(ChunkPos.containing(x, y, z), generator::generate)
                    .getBlock((int) x & mask, (int) y & mask, (int) z & mask);
        }

        /**
         * The name of the block at a position.
         *
         * @param x The x.
         * @param y The y.
         * @param z The z.
         * @return The name.
         */
        String nameAt(long x, long y, long z) {
            return at(x, y, z).getName();
        }

        /**
         * Whether one of some blocks is in the ring of columns just outside a piece.
         *
         * @param piece The piece.
         * @param slack How far below and above the piece to look.
         * @param names The blocks' names.
         * @return True if one is.
         */
        boolean beside(Structures.Instance piece, int slack, Set<String> names) {
            final Footprint in = piece.bounds();
            for (long z = in.minZ() - 1; z <= in.maxZ() + 1; ++z) {
                for (long x = in.minX() - 1; x <= in.maxX() + 1; ++x) {
                    if (inside(in, x, z)) {
                        continue;
                    }
                    for (long y = in.minY() - slack; y <= in.maxY() + slack; ++y) {
                        if (names.contains(nameAt(x, y, z))) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    private StructureFixtures() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
