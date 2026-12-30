package com.ikalagaming.rpg.check;

import com.ikalagaming.rpg.LoadedPacks;
import com.ikalagaming.rpg.content.DefinitionReader;
import com.ikalagaming.rpg.look.Looks;
import com.ikalagaming.rpg.map.GameMap;
import com.ikalagaming.rpg.map.MapLink;
import com.ikalagaming.rpg.map.MapReader;
import com.ikalagaming.rpg.pack.PackException;
import com.ikalagaming.rpg.pack.PackKind;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.PackManifest;
import com.ikalagaming.rpg.pack.PackSet;
import com.ikalagaming.rpg.pack.ProblemKind;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.talk.TalkReader;

import lombok.NonNull;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds what is wrong with packs. Everything that loading notices is an error or a warning here
 * too, and then there is what only makes sense to look for before shipping a pack, such as a chair
 * in a wall or a map nobody can reach. That part waits until everything loads.
 */
public final class PackChecker {

    /** Folders that a ruleset shouldn't have, since they hold a setting. */
    private static final List<String> SETTING_FOLDERS =
            List.of(
                    MapReader.MAPS_FOLDER,
                    DefinitionReader.PEOPLE_FOLDER,
                    TalkReader.QUESTS_FOLDER,
                    "facts");

    /**
     * Check packs, each with what it needs.
     *
     * @param library The packs there are.
     * @param ids The packs to check.
     * @return What is wrong, each problem once.
     */
    public static Problems check(@NonNull PackLibrary library, @NonNull Collection<String> ids) {
        final Problems problems = new Problems();
        problems.addAll(library.problems());
        for (String id : ids) {
            try {
                check(PackSet.resolve(library, List.of(id)), problems);
            } catch (PackException e) {
                e.getProblems()
                        .forEach(
                                problem ->
                                        problems.add(
                                                problem.file(),
                                                problem.field(),
                                                problem.kind(),
                                                problem.args().toArray()));
            }
        }
        return problems;
    }

    /**
     * Check packs that are loaded together.
     *
     * @param packs The packs.
     * @param problems Told about whatever is wrong.
     */
    public static void check(@NonNull PackSet packs, @NonNull Problems problems) {
        final Problems found = new Problems();
        final LoadedPacks loaded = LoadedPacks.read(packs, found);
        for (PackManifest pack : packs.packs()) {
            if (pack.kind() == PackKind.RULESET) {
                for (String folder : SETTING_FOLDERS) {
                    final Path path = pack.folder().resolve(folder);
                    if (Files.isDirectory(path)) {
                        found.add(pack.file(path), "", ProblemKind.RULESET_SETTING);
                    }
                }
            }
        }
        if (!found.errors().isEmpty()) {
            // The rest would mostly find what is missing because of these
            problems.addAll(found);
            return;
        }
        for (GameMap map : loaded.maps().values()) {
            new MapChecker(loaded, map, found).check();
        }
        new RuleChecker(loaded, found).check();
        final WordChecker words = new WordChecker(loaded, found);
        words.check();
        new TalkChecker(loaded, found).check(words.getRead());
        // Whoever checks packs isn't playing, so what is found here is all there is to do with them
        Looks.read(loaded, found);
        packs.campaign()
                .ifPresent(
                        campaign -> {
                            checkReachable(loaded, campaign, found);
                            if (found.errors().isEmpty()) {
                                new SaveChecker(loaded).check(campaign, found);
                            }
                        });
        problems.addAll(found);
    }

    /**
     * Check that every map can be reached from where the campaign starts.
     *
     * @param packs The packs.
     * @param campaign The campaign.
     * @param problems Told about maps that can't be.
     */
    private static void checkReachable(
            @NonNull LoadedPacks packs,
            @NonNull PackManifest campaign,
            @NonNull Problems problems) {
        if (!packs.maps().containsKey(campaign.start().map())) {
            return;
        }
        final Set<String> reached = new HashSet<>(Set.of(campaign.start().map()));
        final Deque<String> next = new ArrayDeque<>(reached);
        while (!next.isEmpty()) {
            for (MapLink link : packs.maps().get(next.remove()).links().values()) {
                if (packs.maps().containsKey(link.to()) && reached.add(link.to())) {
                    next.add(link.to());
                }
            }
        }
        for (GameMap map : packs.maps().values()) {
            if (!reached.contains(map.id())) {
                problems.add(map.file(), "", ProblemKind.MAP_UNREACHABLE);
            }
        }
    }

    private PackChecker() {
        throw new UnsupportedOperationException("This utility class should not be instantiated");
    }
}
