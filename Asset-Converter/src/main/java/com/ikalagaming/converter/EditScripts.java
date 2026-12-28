package com.ikalagaming.converter;

import static com.ikalagaming.converter.ConverterScripts.SPACES;
import static com.ikalagaming.converter.ConverterScripts.onWorkbench;
import static com.ikalagaming.converter.ConverterScripts.rest;

import com.ikalagaming.converter.workbench.DetailsPanel;
import com.ikalagaming.converter.workbench.LookEditor;
import com.ikalagaming.converter.workbench.SceneView;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** What {@link ConverterScripts} does with the values, looks and slots the workbench edits. */
@Slf4j
final class EditScripts {
    /** Does {@link ConverterScripts#slot(String)}. */
    static void slot(String action) {
        onWorkbench(
                workbench -> {
                    if (!"log".equals(action)) {
                        log.warn("Script: no slot command {}", action);
                        return;
                    }
                    log.info(
                            "Script: Slots {}",
                            workbench.getAssetSlots().shown().stream()
                                    .map(
                                            shown ->
                                                    shown.label()
                                                            + "="
                                                            + (shown.file() == null
                                                                    ? (shown.filled()
                                                                            ? "no file"
                                                                            : "empty")
                                                                    : shown.file().getFileName()
                                                                            + (shown.missing()
                                                                                    ? " (missing)"
                                                                                    : "")))
                                    .toList());
                });
    }

    /** Does {@link ConverterScripts#look(String)}. */
    static void look(String command) {
        onWorkbench(
                workbench -> {
                    final LookEditor editor = workbench.getLookEditor();
                    final String[] words = command.trim().split("\\s+");
                    final String rest = rest(words, 1);
                    switch (words[0]) {
                        case "log" -> {
                            final var look = editor.getEdited();
                            final var live = editor.getLive();
                            log.info(
                                    "Script: Look {}: {} showing {}, model {}, texture {},"
                                            + " material {}, changed {}, roughness {}",
                                    rest,
                                    look == null ? "none" : look.id(),
                                    editor.isShowing(),
                                    look == null ? null : look.model(),
                                    look == null ? null : look.texture(),
                                    look == null ? null : look.material(),
                                    editor.isDirty(),
                                    live == null ? null : live.getRoughness());
                        }
                        case "choose" ->
                                editor.choose(
                                        LookEditor.Piece.valueOf(
                                                rest.toUpperCase(java.util.Locale.ROOT)));
                        case "roughness" -> {
                            final var live = editor.getLive();
                            if (live != null) {
                                live.setRoughness(Float.parseFloat(rest));
                            }
                        }
                        case "save" -> log.info("Script: Look saved {}", editor.save());
                        case "files" -> logLookFiles(editor);
                        case "revert" -> editor.revert();
                        default -> log.warn("Script: no look command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#edits(String)}. */
    static void edits(String command) {
        onWorkbench(
                workbench -> {
                    final String[] words = command.trim().split(SPACES);
                    switch (words[0]) {
                        case "undo" ->
                                log.info("Script: Edits undid {}", workbench.getEdits().undo());
                        case "redo" ->
                                log.info("Script: Edits redid {}", workbench.getEdits().redo());
                        case "saveAll" ->
                                log.info(
                                        "Script: Edits saved all {}",
                                        workbench.getEdits().saveAll());
                        case "back" -> workbench.getEdits().goBack();
                        case "discard" -> workbench.getEdits().discardAll();
                        case "stay" -> workbench.getEdits().stay();
                        case "open" ->
                                workbench
                                        .getEdits()
                                        .answerReplacing(
                                                switch (words.length > 1 ? words[1] : "") {
                                                    case "save" -> Boolean.TRUE;
                                                    case "discard" -> Boolean.FALSE;
                                                    default -> null;
                                                });
                        case "log" ->
                                log.info(
                                        "Script: Edits {}: undo {}, redo {}, unsaved {}, asking {},"
                                                + " opening over {}",
                                        rest(words, 1),
                                        workbench.getEditHistory().nextUndo(),
                                        workbench.getEditHistory().nextRedo(),
                                        workbench.getEdits().unsaved().stream()
                                                .map(file -> file.getFileName().toString())
                                                .toList(),
                                        workbench.getEdits().isLeaving(),
                                        workbench.getEdits().getReplacing());
                        default -> log.warn("Script: no edits command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#details(String)}. */
    static void details(String command) {
        onWorkbench(
                workbench -> {
                    final DetailsPanel panel = workbench.getDetailsPanel();
                    final String[] words = command.trim().split(SPACES);
                    final var shown = panel.shown();
                    switch (words[0]) {
                        case "log" -> logDetails(rest(words, 1), shown);
                        case "set" -> {
                            if (shown.isEmpty() || words.length < 3) {
                                log.info("Script: Details set nothing");
                                return;
                            }
                            final var field = shown.getFirst().format().schema().field(words[1]);
                            log.info(
                                    "Script: Details set {} {}",
                                    words[1],
                                    field != null
                                            && panel.set(
                                                    words[1], parseValue(field, rest(words, 2))));
                        }
                        case "reset" -> panel.set(rest(words, 1), null);
                        case "show" -> workbench.showDetails();
                        case "path", "append" ->
                                log.info(
                                        "Script: Details {} {} {}",
                                        words[0],
                                        words[1],
                                        panel.setPath(
                                                words[1],
                                                guessValue(rest(words, 2)),
                                                "append".equals(words[0])));
                        case "save" -> log.info("Script: Details saved {}", panel.save(shown));
                        case "revert" -> panel.revert(shown);
                        default -> log.warn("Script: no details command {}", words[0]);
                    }
                });
    }

    /** Does {@link ConverterScripts#logFile(String, String)}. */
    static void logFile(String folder, String name) {
        // In turn with the workbench's steps, so it sees what they saved
        onWorkbench(
                workbench -> {
                    try {
                        log.info(
                                "Script: File {}: {}",
                                name,
                                String.join(" | ", Files.readAllLines(Path.of(folder, name))));
                    } catch (IOException e) {
                        log.info("Script: File {} unreadable: {}", name, e.getMessage());
                    }
                });
    }

    /**
     * Log what the Details panel shows.
     *
     * @param label What to call this point in the log.
     * @param shown The files shown.
     */
    private static void logDetails(String label, java.util.List<DetailsPanel.Edited> shown) {
        if (shown.isEmpty()) {
            log.info("Script: Details {} shows nothing", label);
            return;
        }
        final var schema = shown.getFirst().format().schema();
        final java.util.List<String> fields = new java.util.ArrayList<>();
        for (var field : schema.fields()) {
            final Object first = shown.getFirst().value(field);
            final boolean mixed =
                    shown.stream()
                            .anyMatch(
                                    state ->
                                            !String.valueOf(state.value(field))
                                                    .equals(String.valueOf(first)));
            fields.add(field.name() + "=" + (mixed ? "mixed" : first));
        }
        log.info(
                "Script: Details {}: {} {} files, changed {}: {}",
                label,
                shown.size(),
                schema.name(),
                shown.stream().anyMatch(DetailsPanel.Edited::dirty),
                fields);
    }

    /**
     * A nested value from a script's text, by its look: "none" for none, true or false, a number,
     * {@code x=2, y=100} for an object of numbers, else text.
     *
     * @param text The text.
     * @return The value.
     */
    private static Object guessValue(String text) {
        if ("none".equals(text)) {
            return null;
        }
        if ("true".equals(text) || "false".equals(text)) {
            return Boolean.parseBoolean(text);
        }
        if (text.contains("=")) {
            final java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
            for (String pair : text.split(",")) {
                final String[] parts = pair.split("=", 2);
                map.put(parts[0].trim(), guessValue(parts[1].trim()));
            }
            return map;
        }
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return text;
        }
    }

    /**
     * A field's value from a script's text.
     *
     * @param field The field.
     * @param text The text.
     * @return The value, of the field's Java type.
     */
    private static Object parseValue(com.ikalagaming.util.schema.Field field, String text) {
        return switch (field.kind()) {
            case NUMBER -> Double.parseDouble(text);
            case INTEGER -> Long.parseLong(text);
            case FLAG -> Boolean.parseBoolean(text);
            case TEXT_LIST -> java.util.Arrays.stream(text.split(",")).map(String::trim).toList();
            case NUMBER_LIST ->
                    java.util.Arrays.stream(text.split(","))
                            .map(String::trim)
                            .map(Double::parseDouble)
                            .toList();
            default -> text;
        };
    }

    /**
     * Log the look file's text and its render material file's roughness, as saved.
     *
     * @param editor The look editor.
     */
    private static void logLookFiles(LookEditor editor) {
        final Path file = editor.getFile();
        final var look = editor.getEdited();
        if (file == null || look == null) {
            log.info("Script: Look files: none open");
            return;
        }
        try {
            final Path material =
                    com.ikalagaming.converter.content.BlockContent.materialFile(look).orElse(null);
            log.info(
                    "Script: Look files: {} | material roughness {}",
                    Files.readString(file).strip(),
                    material == null
                            ? null
                            : AssetConvert.readMaterial(material).material().getRoughness());
        } catch (IOException | RuntimeException e) {
            log.info("Script: Look files unreadable: {}", e.getMessage());
        }
    }

    /** Does {@link ConverterScripts#materialSave(String, String)}. */
    static void materialSave(String folder, String name) {
        onWorkbench(
                workbench -> {
                    final SceneView view = workbench.getSceneView();
                    final var placement = view.getPlacement();
                    final Path file = Path.of(folder, name);
                    if (placement == null || !view.getMaterials().saveSelected(placement, file)) {
                        log.info("Script: Material saved nothing, as none is edited");
                        return;
                    }
                    try {
                        log.info(
                                "Script: Material saved {}: {}",
                                name,
                                java.nio.file.Files.readString(file)
                                        .replace("\r", "")
                                        .replace('\n', '|'));
                    } catch (java.io.IOException e) {
                        log.info("Script: Material saved {}, unreadable: {}", name, e.getMessage());
                    }
                });
    }

    private EditScripts() {}
}
