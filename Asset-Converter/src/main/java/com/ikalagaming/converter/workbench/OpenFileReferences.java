package com.ikalagaming.converter.workbench;

import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.ui.UiFrame;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;

import java.nio.file.Path;
import java.util.List;

/**
 * The Properties panel's section on what the workbench's open file references and what references
 * it.
 */
@RequiredArgsConstructor
final class OpenFileReferences {
    /** The workbench. */
    private final Workbench workbench;

    /** A missing reference's text, if the theme has no {@code converter.error} token. */
    private static final int MISSING_COLOR =
            com.ikalagaming.graphics.gui.util.Color.rgba(1.0f, 0.35f, 0.35f, 1.0f);

    /**
     * Draw what the open file references and what references it, from the asset index; a click
     * opens one.
     *
     * @param frame The current frame.
     */
    void draw(@NonNull UiFrame frame) {
        if (workbench.openFile == null) {
            return;
        }
        IkGui.separator();
        if (!IkGui.collapsingHeader(
                "References", com.ikalagaming.graphics.gui.flags.TreeNodeFlags.DEFAULT_OPEN)) {
            return;
        }
        final com.ikalagaming.converter.index.AssetIndex.Snapshot snapshot =
                workbench.getAssets().getSnapshot();
        final com.ikalagaming.converter.index.AssetIndex.Entry entry =
                snapshot.entry(workbench.openFile);
        if (entry == null) {
            IkGui.textDisabled(
                    workbench.getAssets().isScanning()
                            ? "Reading the asset roots..."
                            : "Not under an asset root; add its folder as one to see its"
                                    + " references.");
            return;
        }
        IkGui.textUnformatted(entry.type() + (entry.id() == null ? "" : ", " + entry.id()));
        if (IkGui.button("Show references")) {
            final Path shown = workbench.openFile;
            frame.fire(() -> workbench.showReferences(shown));
        }
        final List<Path> providers = snapshot.providers(workbench.openFile);
        if (providers.size() > 1) {
            IkGui.textUnformatted("Provided by " + providers.size() + " folders, the last wins:");
            for (int i = 0; i < providers.size(); ++i) {
                final Path provider = providers.get(i);
                link(
                        frame,
                        "provider" + i,
                        provider,
                        provider + (i == providers.size() - 1 ? "  (wins)" : ""));
            }
        }
        final List<com.ikalagaming.converter.index.AssetIndex.Link> uses =
                snapshot.uses(workbench.openFile);
        IkGui.textUnformatted(uses.isEmpty() ? "Uses nothing" : "Uses:");
        final int missing = frame.theme().color("converter.error", MISSING_COLOR);
        for (int i = 0; i < uses.size(); ++i) {
            final com.ikalagaming.converter.index.AssetIndex.Link use = uses.get(i);
            if (use.file() == null) {
                IkGui.textColored(missing, "  " + use.label() + ": " + use.name() + " (missing)");
            } else {
                link(frame, "use" + i, use.file(), use.label() + ": " + use.name());
            }
        }
        final List<com.ikalagaming.converter.index.AssetIndex.Link> usedBy =
                snapshot.usedBy(workbench.openFile);
        IkGui.textUnformatted(usedBy.isEmpty() ? "Used by nothing" : "Used by:");
        for (int i = 0; i < usedBy.size(); ++i) {
            final com.ikalagaming.converter.index.AssetIndex.Link user = usedBy.get(i);
            link(frame, "user" + i, user.file(), user.label() + " in " + user.file().getFileName());
        }
    }

    /**
     * A reference as a line that opens its file when clicked.
     *
     * @param frame The current frame.
     * @param id Its ID, unique in the section.
     * @param file The file.
     * @param text What it shows.
     */
    private void link(UiFrame frame, String id, Path file, String text) {
        if (IkGui.selectable("  " + text + "##" + id)) {
            frame.fire(() -> workbench.open(file));
        }
        if (IkGui.isItemHovered()) {
            IkGui.setTooltip(file.toString());
        }
    }
}
