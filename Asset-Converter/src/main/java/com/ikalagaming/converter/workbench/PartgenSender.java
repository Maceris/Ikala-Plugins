package com.ikalagaming.converter.workbench;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javax.annotation.Nullable;

/**
 * Sends a saved part graph to partgen to be fitted to the mannequin, as {@code partgen.py graph}:
 * the part is built at full detail, its brief taken from the part output, and fitted, rigged and
 * written to partgen's content, which the editor then loads like any generated part. What partgen
 * printed is kept beside the graph, in a file ending in {@value #LOG_SUFFIX}.
 *
 * <p>partgen is found beside the graph: the first folder up from it with {@code partgen.py}, as
 * graphs live in {@code tools/partgen/hand}, or the {@value #DIR_PROPERTY} system property. It runs
 * with the Python of the ComfyUI folder its {@code config.json} names, or the {@value
 * #PYTHON_PROPERTY} system property, or {@code python}.
 */
@Slf4j
final class PartgenSender {
    /** The system property naming partgen's folder. */
    static final String DIR_PROPERTY = "ikala.partgen.dir";

    /** The system property naming the Python partgen runs with. */
    static final String PYTHON_PROPERTY = "ikala.partgen.python";

    /** partgen's script. */
    static final String SCRIPT = "partgen.py";

    /** partgen's settings, beside its script. */
    static final String CONFIG = "config.json";

    /** The config key naming the ComfyUI folder, whose venv partgen runs in. */
    static final String COMFY = "comfy";

    /** The partgen command fitting a graph. */
    static final String COMMAND = "graph";

    /** What partgen's output, written beside the graph, ends in. */
    static final String LOG_SUFFIX = ".partgen.log";

    /** How many of the output's last lines a failure shows. */
    static final int TAIL_LINES = 3;

    /** Where partgen runs. */
    private final Executor background;

    /** Whether partgen is running. */
    private final AtomicBoolean running = new AtomicBoolean();

    /**
     * Set up the sender.
     *
     * @param background Where partgen is waited on.
     */
    PartgenSender(@NonNull Executor background) {
        this.background = background;
    }

    /**
     * Whether a part is being sent.
     *
     * @return True while partgen runs.
     */
    boolean busy() {
        return running.get();
    }

    /**
     * partgen's folder for a graph.
     *
     * @param graph The graph's file.
     * @return The folder with partgen's script, or null if none is found.
     */
    static @Nullable Path folderFor(@NonNull Path graph) {
        final String set = System.getProperty(DIR_PROPERTY);
        if (set != null && !set.isBlank()) {
            return Path.of(set);
        }
        for (Path at = graph.toAbsolutePath().getParent(); at != null; at = at.getParent()) {
            if (Files.isRegularFile(at.resolve(SCRIPT))) {
                return at;
            }
        }
        return null;
    }

    /**
     * The Python partgen runs with.
     *
     * @param partgen partgen's folder.
     * @return The program.
     */
    static String python(@NonNull Path partgen) {
        final String set = System.getProperty(PYTHON_PROPERTY);
        if (set != null && !set.isBlank()) {
            return set;
        }
        final Path config = partgen.resolve(CONFIG);
        if (Files.isRegularFile(config)) {
            try {
                // JSON is YAML
                final Object read =
                        new Yaml().load(Files.readString(config, StandardCharsets.UTF_8));
                if (read instanceof Map<?, ?> map && map.get(COMFY) instanceof String comfy) {
                    for (String venv : List.of(".venv/Scripts/python.exe", ".venv/bin/python")) {
                        final Path found = Path.of(comfy).resolve(venv);
                        if (Files.isRegularFile(found)) {
                            return found.toString();
                        }
                    }
                }
            } catch (IOException | RuntimeException e) {
                log.warn("Can't read partgen's config {}: {}", config, e.getMessage());
            }
        }
        return "python";
    }

    /**
     * The command sending a graph.
     *
     * @param python The Python to run.
     * @param graph The graph's file.
     * @return The command line.
     */
    static List<String> command(@NonNull String python, @NonNull Path graph) {
        return List.of(python, SCRIPT, COMMAND, graph.toAbsolutePath().normalize().toString());
    }

    /**
     * Send a graph to partgen, unless a send is already running. Reports how it went.
     *
     * @param graph The graph's file, saved.
     * @param report Told what happened, on the background thread.
     * @return Whether it started.
     */
    boolean send(@NonNull Path graph, @NonNull Consumer<String> report) {
        final Path partgen = folderFor(graph);
        if (partgen == null) {
            report.accept(
                    "Can't find partgen beside "
                            + graph.getFileName()
                            + "; set -D"
                            + DIR_PROPERTY
                            + " to its folder");
            return false;
        }
        if (!running.compareAndSet(false, true)) {
            return false;
        }
        final List<String> command = command(python(partgen), graph);
        report.accept("Sending " + graph.getFileName() + " to partgen...");
        background.execute(
                () -> {
                    try {
                        report.accept(run(partgen, command, graph));
                    } finally {
                        running.set(false);
                    }
                });
        return true;
    }

    /**
     * Run partgen and wait for it.
     *
     * @param partgen Its folder.
     * @param command The command.
     * @param graph The graph sent.
     * @return What happened.
     */
    private static String run(Path partgen, List<String> command, Path graph) {
        // Beside the graph, where whoever sent it looks
        final Path log = graph.resolveSibling(stem(graph) + LOG_SUFFIX);
        try {
            Files.createDirectories(log.getParent());
            final Process process =
                    new ProcessBuilder(command)
                            .directory(partgen.toFile())
                            .redirectErrorStream(true)
                            .redirectOutput(log.toFile())
                            .start();
            final int code = process.waitFor();
            final List<String> tail = tail(log);
            if (code != 0) {
                return "partgen failed on "
                        + graph.getFileName()
                        + ": "
                        + String.join(" / ", tail)
                        + " (see "
                        + log
                        + ")";
            }
            return "partgen fitted "
                    + graph.getFileName()
                    + (tail.isEmpty() ? "" : ": " + tail.getLast());
        } catch (IOException e) {
            return "Can't run partgen: " + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Sending to partgen was stopped";
        }
    }

    /**
     * A graph's name without its suffix.
     *
     * @param graph The graph's file.
     * @return The name.
     */
    private static String stem(Path graph) {
        final String name = graph.getFileName().toString();
        final int dot = name.indexOf('.');
        return dot < 0 ? name : name.substring(0, dot);
    }

    /**
     * The last few lines of a log that aren't blank.
     *
     * @param log The log.
     * @return Up to {@link #TAIL_LINES} lines.
     */
    private static List<String> tail(Path log) {
        try {
            final List<String> lines = new ArrayList<>();
            for (String line : Files.readAllLines(log, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    lines.add(line.strip());
                }
            }
            return lines.subList(Math.max(0, lines.size() - TAIL_LINES), lines.size());
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }
}
