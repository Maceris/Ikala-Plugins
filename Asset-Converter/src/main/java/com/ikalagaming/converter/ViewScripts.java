package com.ikalagaming.converter;

import static com.ikalagaming.converter.ConverterScripts.onWorkbench;
import static com.ikalagaming.converter.ConverterScripts.showMenu;

import com.ikalagaming.converter.workbench.Comparison;
import com.ikalagaming.converter.workbench.ContainerViewer;
import com.ikalagaming.converter.workbench.SceneView;
import com.ikalagaming.converter.workbench.Swatch;
import com.ikalagaming.converter.workbench.TextureViewer;
import com.ikalagaming.converter.workbench.Viewer;
import com.ikalagaming.converter.workbench.Workbench;
import com.ikalagaming.graphics.PreviewView;
import com.ikalagaming.graphics.asset.MaterialSection;
import com.ikalagaming.graphics.asset.MeshSection;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** What {@link ConverterScripts} does with the workbench's viewer and 3D view. */
@Slf4j
final class ViewScripts {
    /** Does {@link ConverterScripts#savePreviews(String, String)}. */
    static void savePreviews(String folder, String label) {
        onWorkbench(
                workbench -> {
                    final Path target = Path.of(folder, label);
                    try {
                        Files.createDirectories(target);
                    } catch (IOException e) {
                        log.warn("Script: can't make {}: {}", target, e.getMessage());
                        return;
                    }
                    workbench
                            .getPreviewPanel()
                            .save(target)
                            .whenComplete(
                                    (done, error) -> {
                                        if (error == null) {
                                            log.info("Script: Saved the previews to {}", target);
                                        } else {
                                            log.warn(
                                                    "Script: saving the previews failed: {}",
                                                    error.getMessage());
                                        }
                                    });
                });
    }

    /** Does {@link ConverterScripts#logViewer()}. */
    static void logViewer() {
        onWorkbench(
                workbench -> {
                    final Viewer viewer = workbench.getHost().getViewer();
                    if (viewer == null) {
                        log.info("Script: Viewer shows nothing");
                        return;
                    }
                    final Path file = viewer.file();
                    final String name = file == null ? "" : " " + file.getFileName();
                    if (viewer instanceof ContainerViewer container) {
                        log.info(
                                "Script: Viewer {}{}: {}, {} sections",
                                viewer.kind(),
                                name,
                                container.getContainer().status(),
                                container.getContainer().inspection().entries().size());
                    } else {
                        log.info("Script: Viewer {}{}", viewer.kind(), name);
                    }
                });
    }

    /** Does {@link ConverterScripts#measureViewer()}. */
    static void measureViewer() {
        onWorkbench(
                workbench -> {
                    final TextureViewer viewer = textureViewer(workbench);
                    if (viewer == null) {
                        log.warn("Script: no texture is shown to measure");
                        return;
                    }
                    viewer.measure();
                    final float[] measured = viewer.getMeasured();
                    if (measured == null) {
                        log.warn("Script: the texture can't be measured");
                        return;
                    }
                    log.info(
                            String.format(
                                    "Script: Measured %s: R %.4f G %.4f B %.4f luminance %.4f",
                                    viewer.getImage().path().getFileName(),
                                    measured[0],
                                    measured[1],
                                    measured[2],
                                    measured[3]));
                });
    }

    /** Does {@link ConverterScripts#tileViewer(boolean)}. */
    static void tileViewer(boolean tiled) {
        onWorkbench(
                workbench -> {
                    final TextureViewer viewer = textureViewer(workbench);
                    if (viewer != null) {
                        viewer.setTiled(tiled);
                    }
                });
    }

    /** Does {@link ConverterScripts#lightScene(String)}. */
    static void lightScene(String name) {
        onWorkbench(
                workbench -> {
                    if (workbench.getSceneView().usePreset(name)) {
                        log.info("Script: Lit by {}", name);
                    } else {
                        log.warn("Script: no scene, or no lighting preset called {}", name);
                    }
                });
    }

    /** Does {@link ConverterScripts#showScene(String)}. */
    static void showScene(String mode) {
        onWorkbench(
                workbench -> {
                    if (workbench.getSceneView().useViewMode(mode)) {
                        log.info("Script: Showing {}", mode);
                    } else {
                        log.warn("Script: no scene, or no view mode called {}", mode);
                    }
                });
    }

    /** Does {@link ConverterScripts#overlayScene(String, boolean)}. */
    static void overlayScene(String name, boolean on) {
        onWorkbench(
                workbench -> {
                    final SceneView view = workbench.getSceneView();
                    final PreviewView preview = view.getPreview();
                    switch (name) {
                        case "grid" -> view.getOverlays().setGrid(on);
                        case "bounds" -> view.getOverlays().setBounds(on);
                        case "offgrid" -> view.getOverlays().setOffGrid(on);
                        case "normals", "wireframe" -> {
                            if (preview == null) {
                                log.warn("Script: no scene for the {} overlay", name);
                                return;
                            }
                            if ("normals".equals(name)) {
                                preview.getScene().getDebugVisualizers().setNormals(on);
                            } else {
                                preview.getScene().getDebugVisualizers().setWireframe(on);
                            }
                        }
                        default -> {
                            log.warn("Script: no overlay called {}", name);
                            return;
                        }
                    }
                    log.info("Script: Overlay {} {}", name, on ? "on" : "off");
                    if ("offgrid".equals(name) && on) {
                        // Checked now rather than on the next frame the view is drawn
                        view.getOverlays().update(view.getPlacement(), preview);
                        log.info(
                                "Script: {} vertices off the grid",
                                view.getOverlays().getOffGridCount());
                    }
                });
    }

    /** Does {@link ConverterScripts#pinScene(String)}. */
    static void pinScene(String mode) {
        onWorkbench(
                workbench -> {
                    final SceneView view = workbench.getSceneView();
                    if (view.getPreview() == null) {
                        log.warn("Script: no scene to pin");
                        return;
                    }
                    if (!view.pinLive()) {
                        view.getComparison().pin(view.getPreview());
                    }
                    view.getComparison()
                            .setMode(
                                    "split".equalsIgnoreCase(mode)
                                            ? Comparison.Mode.SPLIT
                                            : Comparison.Mode.SIDE_BY_SIDE);
                    log.info("Script: Pinning as B, {}", mode);
                });
    }

    /** Does {@link ConverterScripts#containerInThreeD(String)}. */
    static void containerInThreeD(String what) {
        onWorkbench(
                workbench -> {
                    final ContainerViewer viewer =
                            workbench.getHost().viewer(ContainerViewer.class);
                    final int tag = "material".equals(what) ? MaterialSection.TAG : MeshSection.TAG;
                    if (viewer != null && viewer.showInThreeD(tag)) {
                        log.info("Script: Showing the container's {}", what);
                    } else {
                        log.warn("Script: no container with a {} is open", what);
                    }
                });
    }

    /** Does {@link ConverterScripts#pickScene(String)}. */
    static void pickScene(String name) {
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    if (workbench.getScenes().pickScene(name)) {
                        log.info("Script: Picked {}", name);
                    } else {
                        log.warn("Script: no scene called {}", name);
                    }
                });
    }

    /** Does {@link ConverterScripts#showSwatch(int)}. */
    static void showSwatch(int size) {
        final float[] rgba = new float[size * size * 4];
        for (int y = 0; y < size; ++y) {
            for (int x = 0; x < size; ++x) {
                final int first = (y * size + x) * 4;
                rgba[first] = (x + 0.5f) / size;
                rgba[first + 1] = (y + 0.5f) / size;
                rgba[first + 3] = 1;
            }
        }
        onWorkbench(
                workbench -> {
                    showMenu(false);
                    workbench.setVisible(true);
                    workbench.showSwatch("gradient", rgba, size, size);
                });
    }

    /**
     * The texture viewer the workbench's viewer panel shows, on its own or inside a swatch.
     *
     * @param workbench The workbench.
     * @return The viewer, or null if neither is shown.
     */
    private static TextureViewer textureViewer(Workbench workbench) {
        final Swatch swatch = workbench.getHost().viewer(Swatch.class);
        return swatch != null
                ? swatch.getViewer()
                : workbench.getHost().viewer(TextureViewer.class);
    }

    private ViewScripts() {}
}
