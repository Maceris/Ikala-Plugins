package com.ikalagaming.converter;

import static com.ikalagaming.converter.ConverterScripts.SELECT;
import static com.ikalagaming.converter.ConverterScripts.SPACES;
import static com.ikalagaming.converter.ConverterScripts.onWorkbench;
import static com.ikalagaming.converter.ConverterScripts.rest;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.workbench.AssetBrowser;
import com.ikalagaming.converter.workbench.FileChecks;
import com.ikalagaming.converter.workbench.ReferenceViewer;
import com.ikalagaming.converter.workbench.RenameDialog;
import com.ikalagaming.converter.workbench.Renames;
import com.ikalagaming.converter.workbench.ValidationLog;
import com.ikalagaming.converter.workbench.Workbench;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javax.annotation.Nullable;

/**
 * What {@link ConverterScripts} does with the workbench's asset index and the panels that show it.
 */
@Slf4j
final class AssetScripts {
    /** Does {@link ConverterScripts#index(String)}. */
    static void index(String command) {
        onWorkbench(
                workbench -> {
                    final var assets = workbench.getAssets();
                    assets.start();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "roots" -> log.info("Script: Index roots {}", assets.getRoots());
                        case "add" ->
                                log.info("Script: Index added {}", assets.addRoot(Path.of(rest)));
                        case "remove" ->
                                log.info(
                                        "Script: Index removed {}",
                                        assets.removeRoot(Path.of(rest)));
                        case "scan" -> {
                            final var snapshot = assets.scan().join();
                            log.info(
                                    "Script: Index read {} files, {} problems",
                                    snapshot.entries().size(),
                                    snapshot.problems().size());
                        }
                        case "uses" ->
                                log.info(
                                        "Script: Index {} uses {}",
                                        Path.of(rest).getFileName(),
                                        assets.getSnapshot().uses(Path.of(rest)).stream()
                                                .map(
                                                        link ->
                                                                link.label()
                                                                        + " "
                                                                        + link.name()
                                                                        + (link.file() == null
                                                                                ? " (missing)"
                                                                                : ""))
                                                .toList());
                        case "usedby" ->
                                log.info(
                                        "Script: Index {} is used by {}",
                                        Path.of(rest).getFileName(),
                                        assets.getSnapshot().usedBy(Path.of(rest)).stream()
                                                .map(link -> link.file().getFileName().toString())
                                                .sorted()
                                                .toList());
                        case "problems" ->
                                log.info(
                                        "Script: Index problems {}",
                                        assets.getSnapshot().problems().stream()
                                                .map(
                                                        problem ->
                                                                problem.file().getFileName()
                                                                        + ": "
                                                                        + problem.label()
                                                                        + " "
                                                                        + problem.name())
                                                .toList());
                        case "go" -> {
                            workbench.showRoot(Integer.parseInt(words[1]));
                            log.info(
                                    "Script: Index showing {}",
                                    workbench.getBrowser().getDirectory());
                        }
                        default -> log.warn("Script: no index command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#browser(String)}. */
    static void browser(String command) {
        onWorkbench(
                workbench -> {
                    workbench.getAssets().start();
                    final AssetBrowser assets = workbench.getAssetBrowser();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "search" -> assets.search(rest);
                        case "type" -> assets.setType("any".equals(rest) ? null : rest);
                        case "folder" ->
                                assets.setFolder("all".equals(rest) ? null : Path.of(rest));
                        case "collection" ->
                                assets.showCollection("none".equals(rest) ? null : rest);
                        case "mode" -> assets.setListed("list".equals(rest));
                        case SELECT -> {
                            final Path file = shownNamed(assets, rest);
                            assets.select(file);
                            log.info("Script: Browser selected {}", file);
                        }
                        case "save" -> assets.saveSearch(rest);
                        case "also" -> {
                            final Path file = shownNamed(assets, rest);
                            if (file != null) {
                                assets.toggle(file);
                            }
                            log.info("Script: Browser selection {}", assets.getSelection().size());
                        }
                        case "pick" -> {
                            if (assets.getSelected() != null) {
                                assets.pick(rest, assets.getSelected());
                            }
                        }
                        case "list" ->
                                log.info(
                                        "Script: Browser shows {} files: {}",
                                        assets.getShown().size(),
                                        assets.getShown().stream()
                                                .limit(12)
                                                .map(entry -> entry.file().getFileName().toString())
                                                .toList());
                        case "thumbnails" ->
                                log.info(
                                        "Script: Browser has {} thumbnails, {} made this run",
                                        assets.awaitThumbnails(),
                                        assets.thumbnailsMade());
                        case "renders" ->
                                log.info(
                                        "Script: Browser {} {} files: {} cached, {} renders"
                                                + " left",
                                        rest,
                                        assets.getShown().size(),
                                        assets.cachedCount(),
                                        assets.rendersLeft());
                        case "cached" -> {
                            final Path file = shownNamed(assets, rest);
                            log.info(
                                    "Script: Browser thumbnail of {} cached {}",
                                    rest,
                                    file != null && assets.isCached(file));
                        }
                        case "uploaded" -> {
                            final Path file = shownNamed(assets, rest);
                            log.info(
                                    "Script: Browser thumbnail of {} shown {}",
                                    rest,
                                    file != null && assets.hasThumbnail(file));
                        }
                        default -> log.warn("Script: no browser command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#references(String)}. */
    static void references(String command) {
        onWorkbench(
                workbench -> {
                    workbench.getAssets().start();
                    final ReferenceViewer viewer = workbench.getReferenceViewer();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "show" -> workbench.showReferences(Path.of(rest));
                        case SELECT ->
                                log.info(
                                        "Script: References selected {} {}",
                                        rest,
                                        viewer.selectTitled(rest));
                        case "back" -> viewer.goBack();
                        case "log" -> logReferences(viewer, rest);
                        case "grep" -> grepLooks(workbench, viewer);
                        default -> log.warn("Script: no references command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#validation(String)}. */
    static void validation(String command) {
        onWorkbench(
                workbench -> {
                    final ValidationLog validation = workbench.getValidationLog();
                    final String[] words = command.trim().split(SPACES);
                    switch (words[0]) {
                        case "log" -> {
                            final List<FileChecks.Finding> all = validation.findings();
                            final List<FileChecks.Finding> listed = validation.listed(all);
                            log.info(
                                    "Script: Validation {}: running {}, {} errors, {} warnings,"
                                            + " {} listed",
                                    rest(words, 1),
                                    validation.isRunning(),
                                    all.stream().filter(FileChecks.Finding::error).count(),
                                    all.stream().filter(finding -> !finding.error()).count(),
                                    listed.size());
                            listed.stream()
                                    .limit(20)
                                    .forEach(
                                            finding ->
                                                    log.info(
                                                            "Script: Validation   {} {} {}",
                                                            finding.error() ? "error" : "warning",
                                                            finding.check(),
                                                            ValidationLog.line(finding)));
                        }
                        case "filter" ->
                                validation.filter(
                                        words.length > 1 && Boolean.parseBoolean(words[1]),
                                        words.length > 2 && Boolean.parseBoolean(words[2]),
                                        rest(words, 3));
                        case "pick" -> {
                            final FileChecks.Finding finding =
                                    validation.pick(
                                            words.length > 1 ? Integer.parseInt(words[1]) : 0);
                            log.info(
                                    "Script: Validation picked {}, Details marks {}",
                                    finding == null ? null : ValidationLog.line(finding),
                                    workbench.getDetailsPanel().getFocusField());
                        }
                        default -> log.warn("Script: no validation command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#rename(String)}. */
    static void rename(String command) {
        onWorkbench(
                workbench -> {
                    final RenameDialog dialog = workbench.getRenameDialog();
                    final String[] words = command.trim().split(SPACES);
                    switch (words[0]) {
                        case "start" -> dialog.start(Path.of(rest(words, 1)));
                        case "name" -> dialog.setName(rest(words, 1));
                        case "log" -> {
                            final Renames.Plan plan = dialog.currentPlan();
                            if (plan == null) {
                                log.info("Script: Rename {}: closed", rest(words, 1));
                                return;
                            }
                            log.info(
                                    "Script: Rename {}: can {}, {} moves, {} rewrites",
                                    rest(words, 1),
                                    plan.canApply(),
                                    plan.moves().size(),
                                    plan.changes().size());
                            plan.refusals().stream()
                                    .limit(20)
                                    .forEach(r -> log.info("Script: Rename   refused: {}", r));
                            plan.warnings().stream()
                                    .limit(20)
                                    .forEach(w -> log.info("Script: Rename   warning: {}", w));
                            plan.moves().stream()
                                    .limit(20)
                                    .forEach(
                                            m ->
                                                    log.info(
                                                            "Script: Rename   move {} to {}",
                                                            m.from().getFileName(),
                                                            m.to().getFileName()));
                            plan.changes().stream()
                                    .limit(20)
                                    .forEach(
                                            c ->
                                                    log.info(
                                                            "Script: Rename   rewrite {}: {}",
                                                            c.file().getFileName(),
                                                            String.join("; ", c.what())));
                        }
                        case "confirm" -> log.info("Script: Rename confirmed {}", dialog.confirm());
                        case "cancel" -> dialog.cancel();
                        default -> log.warn("Script: no rename command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#action(String)}. */
    static void action(String command) {
        onWorkbench(
                workbench -> {
                    final String[] words = command.trim().split(SPACES);
                    final Path file = Path.of(rest(words, 1));
                    switch (words[0]) {
                        case "copyName" ->
                                log.info(
                                        "Script: Action copied {}, clipboard {}",
                                        workbench.copyName(file),
                                        com.ikalagaming.graphics.gui.IkGui.getClipboardText());
                        case "look", "duplicate" -> {
                            final Path made =
                                    "look".equals(words[0])
                                            ? workbench.makeLook(file)
                                            : workbench.duplicate(file);
                            String text = null;
                            try {
                                text = made == null ? null : Files.readString(made);
                            } catch (IOException e) {
                                text = e.getMessage();
                            }
                            log.info(
                                    "Script: Action {} made {}: {}",
                                    words[0],
                                    made == null ? null : made.getFileName(),
                                    text == null ? null : text.replace('\n', ' ').trim());
                        }
                        default -> log.warn("Script: no action {}", words[0]);
                    }
                });
    }

    /**
     * Log what the References panel shows.
     *
     * @param viewer The panel.
     * @param label What to call this point in the log.
     */
    private static void logReferences(ReferenceViewer viewer, String label) {
        final ReferenceViewer.Around around = viewer.getAround();
        final ReferenceViewer.Built built = viewer.getBuilt();
        if (around == null || built == null) {
            log.info("Script: References {} shows nothing", label);
            return;
        }
        final java.util.List<String> comments = new java.util.ArrayList<>();
        for (var node : built.graph().nodes()) {
            if (node.getComment() != null) {
                comments.add(node.getComment());
            }
        }
        log.info(
                "Script: References {} of {}: used by {}, uses {}, missing {}, bubbles {}, canvas"
                        + " {}",
                label,
                around.center().getFileName(),
                names(around.users()),
                names(around.uses()),
                built.errors().values(),
                comments,
                rectText(viewer.getEditor().getCanvas().getRect()));
    }

    /**
     * A rectangle as text, its corners in pixels.
     *
     * @param rect The rectangle.
     * @return The text.
     */
    private static String rectText(com.ikalagaming.graphics.gui.util.RectFloat rect) {
        return String.format(
                java.util.Locale.ROOT,
                "(%.0f, %.0f)-(%.0f, %.0f)",
                rect.getLeft(),
                rect.getTop(),
                rect.getRight(),
                rect.getBottom());
    }

    /**
     * The names of the files beside the middle, or what a missing one names.
     *
     * @param sides The files.
     * @return The names.
     */
    private static java.util.List<String> names(java.util.List<ReferenceViewer.Side> sides) {
        return sides.stream()
                .map(
                        side ->
                                side.file() == null
                                        ? side.name()
                                        : side.file().getFileName().toString())
                .toList();
    }

    /**
     * Log whether the looks shown using the middle file are the looks, under the asset roots, whose
     * text names its ID: a search of the looks, as by hand.
     *
     * @param workbench The workbench.
     * @param viewer The References panel.
     */
    private static void grepLooks(Workbench workbench, ReferenceViewer viewer) {
        final ReferenceViewer.Around around = viewer.getAround();
        final var snapshot = workbench.getAssets().getSnapshot();
        final var entry = around == null ? null : snapshot.entry(around.center());
        if (entry == null || entry.id() == null) {
            log.info("Script: References grep has no ID to search for");
            return;
        }
        final java.util.Set<Path> grep = new java.util.TreeSet<>();
        for (var other : snapshot.entries()) {
            if (!other.file().toString().endsWith(".kvt")
                    || !other.file().toString().replace('\\', '/').contains("/looks/")) {
                continue;
            }
            try {
                final String text = java.nio.file.Files.readString(other.file());
                if (text.contains("\"" + entry.id() + "\"")
                        || text.contains("\"" + entry.id() + "#")) {
                    grep.add(other.file());
                }
            } catch (java.io.IOException e) {
                log.warn("Script: References grep can't read {}", other.file());
            }
        }
        final java.util.Set<Path> shown = new java.util.TreeSet<>();
        for (ReferenceViewer.Side side : around.users()) {
            if (side.file() != null && grep.contains(side.file())) {
                shown.add(side.file());
            } else if (side.file() != null
                    && side.file().toString().replace('\\', '/').contains("/looks/")) {
                shown.add(side.file());
            }
        }
        log.info(
                "Script: References grep of {}: {} looks name it, {} shown, same {}",
                entry.id(),
                grep.size(),
                shown.size(),
                grep.equals(shown));
    }

    /**
     * A shown file with a name.
     *
     * @param assets The Assets panel.
     * @param name The file's name.
     * @return The file, or null if none shown has it.
     */
    private static @Nullable Path shownNamed(AssetBrowser assets, String name) {
        return assets.getShown().stream()
                .map(AssetIndex.Entry::file)
                .filter(file -> file.getFileName().toString().equals(name))
                .findFirst()
                .orElse(null);
    }

    private AssetScripts() {}
}
