package com.ikalagaming.converter.modelgraph.export;

import com.ikalagaming.converter.modelgraph.mesh.BuiltMesh;
import com.ikalagaming.graphics.asset.AssetMetadata;
import com.ikalagaming.graphics.asset.AssetWriter;
import com.ikalagaming.graphics.asset.MeshSection;
import com.ikalagaming.graphics.asset.SlotSection;

import lombok.NonNull;

import java.nio.ByteBuffer;
import java.nio.file.Path;

/**
 * Writes a generated model as an asset container: its mesh as a required {@code MESH} section, and
 * its slots as an optional {@code SLOT} section, so code that only reads meshes still opens it. The
 * bytes depend only on the mesh, the recipe's name and the exporter's version, so building the same
 * recipe twice writes the same file.
 */
public final class ModelExport {
    /** The exporter named in the container's metadata. */
    public static final String EXPORTER = "Ikala model graph";

    /** Not made. */
    private ModelExport() {}

    /**
     * Encode a model as a whole container.
     *
     * @param mesh The model.
     * @param source The recipe it came from, named in the metadata.
     * @param exporterVersion The exporter's version.
     * @return The container's bytes.
     */
    public static ByteBuffer encode(
            @NonNull BuiltMesh mesh, @NonNull String source, @NonNull String exporterVersion) {
        return writer(mesh, source, exporterVersion).toBuffer();
    }

    /**
     * Write a model to a file.
     *
     * @param mesh The model.
     * @param source The recipe it came from.
     * @param exporterVersion The exporter's version.
     * @param target The file.
     */
    public static void write(
            @NonNull BuiltMesh mesh,
            @NonNull String source,
            @NonNull String exporterVersion,
            @NonNull Path target) {
        writer(mesh, source, exporterVersion).write(target);
    }

    /**
     * Set up a container for a model.
     *
     * @param mesh The model.
     * @param source The recipe it came from.
     * @param exporterVersion The exporter's version.
     * @return The writer, with the metadata and both sections.
     */
    private static AssetWriter writer(
            @NonNull BuiltMesh mesh, @NonNull String source, @NonNull String exporterVersion) {
        return new AssetWriter()
                .metadata(
                        AssetMetadata.of(EXPORTER, exporterVersion)
                                .with(AssetMetadata.SOURCE, source))
                .section(
                        MeshSection.TAG, MeshSection.VERSION, true, MeshSection.encode(mesh.mesh()))
                .section(
                        SlotSection.TAG,
                        SlotSection.VERSION,
                        false,
                        SlotSection.encode(mesh.slots()));
    }
}
