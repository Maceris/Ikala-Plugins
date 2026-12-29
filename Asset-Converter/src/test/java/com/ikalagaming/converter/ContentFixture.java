package com.ikalagaming.converter;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.index.AssetType;
import com.ikalagaming.converter.index.EditorTypes;
import com.ikalagaming.converter.index.GameTypes;
import com.ikalagaming.converter.scene.ImportedScene;
import com.ikalagaming.converter.scene.MeshExport;
import com.ikalagaming.converter.scene.SceneImporter;
import com.ikalagaming.converter.texgraph.Baker;
import com.ikalagaming.converter.texgraph.Evaluator;
import com.ikalagaming.converter.texgraph.TextureGraph;
import com.ikalagaming.converter.texgraph.TextureLibraries;
import com.ikalagaming.converter.texture.TextureConvert;
import com.ikalagaming.graphics.asset.AssetMetadata;
import com.ikalagaming.graphics.asset.AssetWriter;
import com.ikalagaming.graphics.asset.MeshSection;

import lombok.NonNull;
import org.joml.Vector3d;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * A small game content tree for tests, copied from the test resources into a temporary folder and
 * finished there: its models, render materials and textures are built from their sources with the
 * converter's own code, so no binary file is committed. The tree is clean: indexing and checking it
 * finds nothing wrong, so a test can change it and look for exactly what it changed.
 *
 * <p>What it holds, under the {@value #NAMESPACE} namespace:
 *
 * <ul>
 *   <li>blocks {@code stone} (made of the game material {@code quartz}) and {@code grass}, both
 *       tagged {@code solid}, each with a look
 *   <li>models {@code block/cube_all} and {@code block/cube_column}, from {@code .obj} sources
 *   <li>the render material {@code block/stone}, from its {@code .material.yml}
 *   <li>the texture {@code block/stone}, baked from its texture graph into PNG maps in the art
 *       folder, then converted to the {@code .ika} that ships
 *   <li>world generation: the density functions {@code height} and {@code base}, base naming
 *       height, and the block rules {@code surface}, naming both blocks
 * </ul>
 *
 * @param root The temporary folder the tree is in.
 * @param data The plugin's content folder.
 * @param art The art sources.
 */
public record ContentFixture(@NonNull Path root, @NonNull Path data, @NonNull Path art) {
    /** The test resource folder holding the content tree. */
    public static final String CONTENT = "fixtures/content";

    /** The test resource folder holding starter texture graphs. */
    public static final String STARTERS = "fixtures/starters";

    /** The content folder, under the tree. */
    public static final String DATA = "plugins/Fixture/data";

    /** The art sources folder, under the tree. */
    public static final String ART = "art";

    /** The content's namespace, from its plugin's folder name. */
    public static final String NAMESPACE = "fixture";

    /** The version written in the metadata of the files the fixture builds. */
    public static final String VERSION = "fixture";

    /** The models folder, in the content and art folders alike. */
    private static final String MODELS = "models";

    /** The render materials folder, in the content and art folders alike. */
    private static final String RENDER_MATERIALS = "render_materials";

    /** The textures folder, in the content and art folders alike. */
    private static final String TEXTURES = "textures";

    /** A model source's ending. */
    private static final String OBJ = ".obj";

    /** A shipped file's ending. */
    private static final String IKA = ".ika";

    /**
     * Copy the content tree into a folder and build its shipped files.
     *
     * @param folder An empty folder, usually a {@code @TempDir}.
     * @return The fixture.
     * @throws IOException If a file can't be copied, read or written.
     */
    public static ContentFixture create(@NonNull Path folder) throws IOException {
        copy(resource(CONTENT), folder);
        final ContentFixture fixture =
                new ContentFixture(folder, folder.resolve(DATA), folder.resolve(ART));
        fixture.buildModels();
        fixture.buildMaterials();
        fixture.buildTextures();
        return fixture;
    }

    /**
     * A test resource folder or file, as a path.
     *
     * @param name Its name under the test resources, like {@value #STARTERS}.
     * @return The path.
     * @throws IllegalArgumentException If there is no such resource.
     */
    public static Path resource(@NonNull String name) {
        final URL url = ContentFixture.class.getClassLoader().getResource(name);
        if (url == null) {
            throw new IllegalArgumentException("No test resource " + name);
        }
        try {
            return Path.of(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Can't find test resource " + name, e);
        }
    }

    /**
     * The starter texture graphs in the test resources.
     *
     * @return Their files, sorted.
     * @throws IOException If they can't be listed.
     */
    public static List<Path> starters() throws IOException {
        final List<Path> files;
        try (Stream<Path> list = Files.list(resource(STARTERS))) {
            files = list.filter(f -> f.toString().endsWith(TextureGraph.SUFFIX)).sorted().toList();
        }
        if (files.isEmpty()) {
            throw new IllegalStateException("No starters in the test resources");
        }
        return files;
    }

    /**
     * Copy a folder's files and folders into another.
     *
     * @param from The folder to copy.
     * @param to Where its contents go; made if missing.
     * @throws IOException If something can't be copied.
     */
    public static void copy(@NonNull Path from, @NonNull Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.toList()) {
                final Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(file, target);
                }
            }
        }
    }

    /**
     * Write a file, making its folder if missing.
     *
     * @param file The file.
     * @param text What it holds.
     * @throws IOException If it can't be written.
     */
    public static void write(@NonNull Path file, @NonNull String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    /**
     * An index of the game's and the editor's types, as the workbench makes.
     *
     * @return The index.
     */
    public static AssetIndex index() {
        final List<AssetType> types = new ArrayList<>(GameTypes.all());
        types.addAll(EditorTypes.all());
        return new AssetIndex(types);
    }

    /**
     * The folders indexed: the content folder, then the art.
     *
     * @return The roots.
     */
    public List<AssetIndex.Root> roots() {
        return List.of(AssetIndex.Root.of(data), AssetIndex.Root.of(art));
    }

    /**
     * Index the tree as it is now.
     *
     * @return The snapshot.
     */
    public AssetIndex.Snapshot scan() {
        return index().scan(roots(), null);
    }

    /**
     * A file under the tree, absolute and normalized as the index has it.
     *
     * @param relative Its path under the tree, like {@code art/textures/block/stone.png}.
     * @return The path.
     */
    public Path file(@NonNull String relative) {
        return root.resolve(relative).toAbsolutePath().normalize();
    }

    /**
     * Export every model source as the model it makes, like the editor's export to a content
     * folder.
     *
     * @throws IOException If a source can't be listed.
     */
    private void buildModels() throws IOException {
        for (Path source : sources(art.resolve(MODELS), OBJ)) {
            final ImportedScene scene = SceneImporter.read(source, message -> {});
            final MeshExport.Result result = MeshExport.gather(scene, scene.root(), new Vector3d());
            if (result == null) {
                throw new IOException(source + " has no triangles");
            }
            final Path target = shipped(MODELS, source, OBJ);
            Files.createDirectories(target.getParent());
            new AssetWriter()
                    .metadata(
                            AssetMetadata.of(MeshExport.EXPORTER, VERSION)
                                    .with(AssetMetadata.SOURCE, source.getFileName().toString()))
                    .section(
                            MeshSection.TAG,
                            MeshSection.VERSION,
                            true,
                            MeshSection.encode(result.mesh()))
                    .write(target);
        }
    }

    /**
     * Convert every render material source to its shipped form.
     *
     * @throws IOException If a source can't be listed or converted.
     */
    private void buildMaterials() throws IOException {
        for (Path source : sources(art.resolve(RENDER_MATERIALS), AssetConvert.MATERIAL_TEXT)) {
            final Path target = shipped(RENDER_MATERIALS, source, AssetConvert.MATERIAL_TEXT);
            Files.createDirectories(target.getParent());
            try {
                AssetConvert.convert(source, target);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }
    }

    /**
     * Bake every texture graph into its maps, then convert the maps to the texture that ships, as
     * {@code bin/buildTextures} does.
     *
     * @throws IOException If a graph can't be read or baked, or its texture written.
     */
    private void buildTextures() throws IOException {
        for (Path file : sources(art.resolve(TEXTURES), TextureGraph.SUFFIX)) {
            final TextureGraph graph = new TextureGraph(TextureLibraries.standard());
            final List<String> problems =
                    new ArrayList<>(graph.read(Files.readString(file), file.getParent()));
            if (problems.isEmpty()) {
                problems.addAll(
                        Baker.bake(graph, new Evaluator(graph.getLibrary()), file.getParent(), null)
                                .problems());
            }
            if (!problems.isEmpty()) {
                throw new IOException(file + " doesn't bake: " + problems);
            }
            final Path maps = file.getParent().resolve(graph.getMaps()).normalize();
            final Path shipped = Baker.shipped(graph, file.getParent());
            TextureConvert.convert(
                    maps.resolve(graph.getTexture() + TextureConvert.PNG), shipped, VERSION);
        }
    }

    /**
     * The source files under a folder with an ending.
     *
     * @param folder The folder.
     * @param ending The ending.
     * @return The files, sorted.
     * @throws IOException If the folder can't be listed.
     */
    private static List<Path> sources(Path folder, String ending) throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(f -> f.getFileName().toString().endsWith(ending)).sorted().toList();
        }
    }

    /**
     * Where a source's shipped file goes: the same path under the content folder's folder of its
     * kind, ending in {@value #IKA}.
     *
     * @param kind The kind's folder, in both the art and content folders.
     * @param source The source.
     * @param ending The source's ending.
     * @return The shipped file.
     */
    private Path shipped(String kind, Path source, String ending) {
        final String relative = art.resolve(kind).relativize(source).toString().replace('\\', '/');
        return data.resolve(kind)
                .resolve(relative.substring(0, relative.length() - ending.length()) + IKA);
    }
}
