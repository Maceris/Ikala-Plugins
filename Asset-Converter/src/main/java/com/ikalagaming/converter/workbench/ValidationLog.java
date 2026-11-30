package com.ikalagaming.converter.workbench;

import com.ikalagaming.converter.index.AssetIndex;
import com.ikalagaming.converter.workbench.FileChecks.Finding;
import com.ikalagaming.graphics.gui.IkGui;
import com.ikalagaming.graphics.gui.data.IkString;
import com.ikalagaming.graphics.gui.enums.ColorType;
import com.ikalagaming.graphics.gui.util.Color;
import com.ikalagaming.graphics.ui.UiFrame;
import com.ikalagaming.graphics.ui.style.ActiveTheme;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javax.annotation.Nullable;

/**
 * The validation log: every check run on every indexed file, in the background after each scan,
 * with results kept by file time so only changed files are read again. Files edited in the Details
 * panel and not saved are checked again from their edits. The panel lists what was found; clicking
 * an entry opens its file and marks the field at fault.
 */
@Slf4j
public final class ValidationLog implements AutoCloseable {
    /** Error text, if the theme has no {@code converter.error} token. */
    private static final int ERROR_COLOR = Color.rgba(1.0f, 0.35f, 0.35f, 1.0f);

    /** Warning text, if the theme has no {@code converter.warning} token. */
    private static final int WARNING_COLOR = Color.rgba(1.0f, 0.85f, 0.3f, 1.0f);

    /** The most entries listed, so a broken folder can't fill the panel for ever. */
    static final int MAX_SHOWN = 500;

    /** Errors first, then by file, then as found. */
    private static final Comparator<Finding> ORDER =
            Comparator.comparing((Finding finding) -> !finding.error())
                    .thenComparing(Finding::file);

    /**
     * A file's findings, as of a time.
     *
     * @param modified The file's time.
     * @param signature The index's signature, for checks that read other files, else 0.
     * @param found What was found.
     */
    private record Cached(long modified, long signature, List<Finding> found) {}

    /**
     * A file's findings from its edits.
     *
     * @param values The edits checked.
     * @param found What was found.
     */
    private record Live(Map<String, Object> values, List<Finding> found) {}

    /** The asset index, as of now. */
    private final Supplier<AssetIndex.Snapshot> index;

    /** The Details panel, whose unsaved edits are checked. */
    private final DetailsPanel details;

    /** Opens a file and marks a field at fault, or none. */
    private final BiConsumer<Path, String> pick;

    /** Runs the checks, one run at a time. */
    private final ExecutorService runner =
            Executors.newSingleThreadExecutor(
                    runnable -> {
                        final Thread thread = new Thread(runnable, "Validation");
                        thread.setDaemon(true);
                        thread.setPriority(Thread.MIN_PRIORITY);
                        return thread;
                    });

    /** Each file's findings as of its time. Runner thread. */
    private final Map<Path, Cached> cache = new HashMap<>();

    /** The signature of the index last checked. Runner thread. */
    private long checkedSignature;

    /** What the last run found, in order. */
    private volatile List<Finding> found = List.of();

    /** How many files the last run checked. */
    private volatile int checkedFiles;

    /** Whether a run is going. */
    private volatile boolean running;

    /** Whether any run finished. */
    private volatile boolean ran;

    /** The snapshot last handed to a run. Render thread. */
    private @Nullable AssetIndex.Snapshot submitted;

    /** Findings from unsaved edits, by file. Render thread. */
    private final Map<Path, Live> live = new HashMap<>();

    /** The search text. */
    private final IkString search = new IkString(128);

    /** Whether errors are listed. */
    private boolean showErrors = true;

    /** Whether warnings are listed. */
    private boolean showWarnings = true;

    /**
     * Make the log.
     *
     * @param index The asset index, as of now.
     * @param details The Details panel.
     * @param pick Opens a file and marks the field at fault, which may be null.
     */
    public ValidationLog(
            @NonNull Supplier<AssetIndex.Snapshot> index,
            @NonNull DetailsPanel details,
            @NonNull BiConsumer<Path, String> pick) {
        this.index = index;
        this.details = details;
        this.pick = pick;
    }

    /** Start a run if the index changed since the last. Render thread, each frame. */
    public void update() {
        final AssetIndex.Snapshot snapshot = index.get();
        if (snapshot == submitted || running) {
            return;
        }
        submitted = snapshot;
        running = true;
        runner.execute(() -> run(snapshot));
    }

    /**
     * Check an index, reusing what was found for files unchanged. Runner thread.
     *
     * @param snapshot The index.
     */
    private void run(AssetIndex.Snapshot snapshot) {
        try {
            final long signature = signature(snapshot);
            if (ran && signature == checkedSignature) {
                return;
            }
            final List<Finding> all = new ArrayList<>(FileChecks.ofIndex(snapshot));
            final Map<Path, Cached> seen = new HashMap<>();
            int files = 0;
            for (AssetIndex.Entry entry : snapshot.entries()) {
                final long depends = FileChecks.readsOthers(entry) ? signature : 0;
                Cached cached = cache.get(entry.file());
                if (cached == null
                        || cached.modified() != entry.modified()
                        || cached.signature() != depends) {
                    List<Finding> checked;
                    try {
                        checked = List.copyOf(FileChecks.check(entry, snapshot));
                    } catch (RuntimeException e) {
                        log.debug("Checking {} failed", entry.file(), e);
                        checked =
                                List.of(
                                        new Finding(
                                                entry.file(),
                                                true,
                                                FileChecks.UNREADABLE,
                                                null,
                                                "Checking it failed: " + e));
                    }
                    cached = new Cached(entry.modified(), depends, checked);
                    ++files;
                }
                seen.put(entry.file(), cached);
                all.addAll(cached.found());
            }
            cache.clear();
            cache.putAll(seen);
            all.sort(ORDER);
            found = List.copyOf(all);
            checkedSignature = signature;
            checkedFiles = files;
            ran = true;
            if (files > 0) {
                log.info(
                        "Validation checked {} files: {} errors, {} warnings",
                        files,
                        all.stream().filter(Finding::error).count(),
                        all.stream().filter(finding -> !finding.error()).count());
            }
        } catch (RuntimeException e) {
            log.warn("Validation failed: {}", e.toString());
        } finally {
            running = false;
        }
    }

    /**
     * A number that changes when any file is added, removed or changed.
     *
     * @param snapshot The index.
     * @return The signature.
     */
    static long signature(AssetIndex.Snapshot snapshot) {
        long signature = snapshot.roots().hashCode();
        for (AssetIndex.Entry entry : snapshot.entries()) {
            signature = signature * 31 + entry.file().hashCode();
            signature = signature * 31 + Long.hashCode(entry.modified());
        }
        return signature;
    }

    /**
     * Whether a run is going or waiting.
     *
     * @return True until the findings are up to date.
     */
    public boolean isRunning() {
        return running || index.get() != submitted;
    }

    /**
     * Everything found: the last run's, with files edited and not saved checked from their edits.
     * Render thread.
     *
     * @return The findings, errors first.
     */
    public List<Finding> findings() {
        final List<DetailsPanel.Edited> edited = details.unsavedStates();
        live.keySet()
                .removeIf(file -> edited.stream().noneMatch(state -> state.file().equals(file)));
        if (edited.isEmpty()) {
            return found;
        }
        final Map<Path, List<Finding>> replaced = new LinkedHashMap<>();
        for (DetailsPanel.Edited state : edited) {
            Live known = live.get(state.file());
            if (known == null || !known.values().equals(state.current())) {
                final Map<String, Object> values = new LinkedHashMap<>(state.loaded().unknown());
                values.putAll(state.current());
                final List<Finding> fresh = new ArrayList<>();
                FileChecks.values(
                        state.file(), state.format().schema().read(values).problems(), fresh);
                known = new Live(new LinkedHashMap<>(state.current()), List.copyOf(fresh));
                live.put(state.file(), known);
            }
            replaced.put(state.file(), known.found());
            checks.add(known);
        }
        // The same as last frame unless the run or an edited file's checks changed
        if (found == mergedFrom && sameItems(checks, mergedChecks)) {
            checks.clear();
            return merged;
        }
        mergedFrom = found;
        mergedChecks.clear();
        mergedChecks.addAll(checks);
        checks.clear();
        final List<Finding> all = new ArrayList<>();
        for (Finding finding : found) {
            if (!(replaced.containsKey(finding.file())
                    && FileChecks.VALUES.equals(finding.check()))) {
                all.add(finding);
            }
        }
        replaced.values().forEach(all::addAll);
        all.sort(ORDER);
        merged = all;
        return all;
    }

    /**
     * Whether two lists hold the same objects, in order.
     *
     * @param a One list.
     * @param b The other.
     * @return True if they do.
     */
    private static boolean sameItems(List<?> a, List<?> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); ++i) {
            if (a.get(i) != b.get(i)) {
                return false;
            }
        }
        return true;
    }

    /** The run's findings {@link #merged} was made from, or null. */
    private @Nullable List<Finding> mergedFrom;

    /** The edited files' checks {@link #merged} was made with. */
    private final List<Live> mergedChecks = new ArrayList<>();

    /** Scratch for this frame's edited files' checks. */
    private final List<Live> checks = new ArrayList<>();

    /** The findings with edited files' checks, as last made. */
    private List<Finding> merged = List.of();

    /** The findings {@link #listedResult} was filtered from, or null. */
    private @Nullable List<Finding> listedFrom;

    /** The search, errors and warnings switches {@link #listedResult} was filtered with. */
    private String listedQuery = "";

    /** Whether {@link #listedResult} had errors shown. */
    private boolean listedErrors;

    /** Whether {@link #listedResult} had warnings shown. */
    private boolean listedWarnings;

    /** The findings listed, as last filtered. */
    private List<Finding> listedResult = List.of();

    /**
     * The findings listed: those the filters and search let through.
     *
     * @param all Everything found.
     * @return The findings listed.
     */
    public List<Finding> listed(@NonNull List<Finding> all) {
        final String query = search.get().trim().toLowerCase(Locale.ROOT);
        if (all == listedFrom
                && query.equals(listedQuery)
                && showErrors == listedErrors
                && showWarnings == listedWarnings) {
            return listedResult;
        }
        listedFrom = all;
        listedQuery = query;
        listedErrors = showErrors;
        listedWarnings = showWarnings;
        listedResult = filter(all, query);
        return listedResult;
    }

    /**
     * The findings the filters and search let through.
     *
     * @param all Everything found.
     * @param query The search, lower case.
     * @return The findings listed.
     */
    private List<Finding> filter(List<Finding> all, String query) {
        return all.stream()
                .filter(finding -> finding.error() ? showErrors : showWarnings)
                .filter(
                        finding ->
                                query.isEmpty()
                                        || line(finding).toLowerCase(Locale.ROOT).contains(query))
                .toList();
    }

    /**
     * One finding as a line.
     *
     * @param finding The finding.
     * @return Its file, field and message.
     */
    public static String line(@NonNull Finding finding) {
        return finding.file().getFileName()
                + (finding.field() == null ? "" : " [" + finding.field() + "]")
                + ": "
                + finding.message();
    }

    /**
     * Set what is listed, for scripts.
     *
     * @param errors Whether errors are listed.
     * @param warnings Whether warnings are listed.
     * @param query The search text.
     */
    public void filter(boolean errors, boolean warnings, @NonNull String query) {
        showErrors = errors;
        showWarnings = warnings;
        search.set(query);
    }

    /**
     * Open the listed finding at an index, as clicking it does, for scripts.
     *
     * @param at Its index among those listed.
     * @return It, or null if there is none there.
     */
    public @Nullable Finding pick(int at) {
        final List<Finding> listed = listed(findings());
        if (at < 0 || at >= listed.size()) {
            return null;
        }
        final Finding finding = listed.get(at);
        pick.accept(finding.file(), finding.field());
        return finding;
    }

    /**
     * Draw the panel.
     *
     * @param frame The current frame.
     */
    public void draw(@NonNull UiFrame frame) {
        update();
        final ActiveTheme theme = frame.theme();
        final int errorColor = theme.color("converter.error", ERROR_COLOR);
        final int warningColor = theme.color("converter.warning", WARNING_COLOR);
        final List<Finding> all = findings();
        final long errors = all.stream().filter(Finding::error).count();
        if (IkGui.checkbox("Errors (" + errors + ")", showErrors)) {
            showErrors = !showErrors;
        }
        IkGui.sameLine();
        if (IkGui.checkbox("Warnings (" + (all.size() - errors) + ")", showWarnings)) {
            showWarnings = !showWarnings;
        }
        IkGui.sameLine();
        IkGui.setNextItemWidth(Math.max(IkGui.getContentRegionAvailableX(), 80));
        IkGui.inputTextWithHint("##search", "search", search);
        if (!ran) {
            IkGui.textDisabled(
                    running ? "Checking every file..." : "Waiting for the asset index...");
            return;
        }
        final List<Finding> listed = listed(all);
        if (all.isEmpty()) {
            IkGui.textDisabled(isRunning() ? "Checking..." : "No problems: every file checks out.");
            return;
        }
        if (listed.isEmpty()) {
            IkGui.textDisabled("Nothing matches.");
            return;
        }
        int shown = 0;
        for (Finding finding : listed) {
            if (++shown > MAX_SHOWN) {
                IkGui.textDisabled((listed.size() - MAX_SHOWN) + " more");
                break;
            }
            IkGui.pushStyleColor(ColorType.TEXT, finding.error() ? errorColor : warningColor);
            final boolean clicked = IkGui.selectable(line(finding) + "##finding" + shown);
            IkGui.popStyleColor();
            if (IkGui.isItemHovered()) {
                IkGui.setTooltip(
                        (finding.error() ? "Error" : "Warning")
                                + " from the "
                                + finding.check()
                                + " check\n"
                                + finding.file());
            }
            if (clicked) {
                final Path file = finding.file();
                final String field = finding.field();
                frame.fire(() -> pick.accept(file, field));
            }
        }
    }

    /**
     * How many files the last run read, rather than reused.
     *
     * @return The count.
     */
    public int getCheckedFiles() {
        return checkedFiles;
    }

    @Override
    public void close() {
        runner.shutdownNow();
        try {
            runner.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
