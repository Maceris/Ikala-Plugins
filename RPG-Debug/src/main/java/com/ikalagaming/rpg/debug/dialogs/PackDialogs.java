package com.ikalagaming.rpg.debug.dialogs;

import com.ikalagaming.dialog.editor.EditorGame;
import com.ikalagaming.dialog.editor.Project;
import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.check.PackChecker;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.rules.Formula;
import com.ikalagaming.rpg.talk.Consequence;

import lombok.NonNull;

import java.nio.file.Path;
import java.util.List;

/** The conversations of a pack and those it needs, to be written. */
public final class PackDialogs implements EditorGame<Formula, Consequence> {

    private final List<Path> folders;
    private final String pack;

    /** What was read last, which is what there is while the packs don't fit together. */
    private PackProject last;

    /**
     * Get ready to read packs.
     *
     * @param folders Where packs are.
     * @param pack The ID of the pack, usually of a campaign.
     */
    public PackDialogs(@NonNull List<Path> folders, @NonNull String pack) {
        this.folders = List.copyOf(folders);
        this.pack = pack;
    }

    /**
     * Read the packs and look for mistakes.
     *
     * @return Everything there is.
     * @throws IllegalArgumentException If they never fitted together so far.
     */
    @Override
    public Project<Formula, Consequence> load() {
        final PackLibrary library = PackLibrary.find(folders);
        final Problems problems = new Problems();
        problems.addAll(library.problems());
        try {
            final PackSet packs = PackSet.resolve(library, List.of(pack));
            final LoadedPacks loaded = LoadedPacks.read(packs, problems);
            PackChecker.check(packs, problems);
            last = new PackProject(loaded, problems.all());
        } catch (PackException e) {
            if (last == null) {
                throw new IllegalArgumentException(e.getMessage(), e);
            }
            last = new PackProject(last.getPacks(), e.getProblems());
        }
        return last;
    }
}
