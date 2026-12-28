package com.ikalagaming.rpg.pack;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The packs of one playthrough, with everything they need, in the order they load: each after the
 * packs it needs, and otherwise rulesets, then their expansions, then the campaign, then its
 * expansions. A later pack's overrides win.
 */
public final class PackSet {

    /** The packs, in the order they load. */
    private final Map<String, PackManifest> packs = new LinkedHashMap<>();

    /** Each pack with every pack it needs, directly or not, and itself. */
    private final SortedMap<String, SortedSet<String>> closures = new TreeMap<>();

    /**
     * Packs that are already in order.
     *
     * @param ordered The packs, in the order they load.
     */
    private PackSet(@NonNull List<PackManifest> ordered) {
        for (PackManifest pack : ordered) {
            packs.put(pack.id(), pack);
            final SortedSet<String> closure = new TreeSet<>();
            closure.add(pack.id());
            for (String need : pack.needs().keySet()) {
                closure.addAll(closures.get(need));
            }
            closures.put(pack.id(), closure);
        }
    }

    /**
     * Work out which packs to load, and in what order.
     *
     * @param library The packs there are.
     * @param chosen The packs picked: a campaign and any expansions, or any pack by itself to check
     *     it. What they need comes along.
     * @return The packs.
     * @throws PackException If one is missing or has the wrong version, or they don't go together.
     */
    public static PackSet resolve(@NonNull PackLibrary library, @NonNull Collection<String> chosen)
            throws PackException {
        final Problems problems = new Problems();
        final Map<String, PackManifest> found = new LinkedHashMap<>();
        for (String id : chosen) {
            final PackManifest pack = library.pack(id).orElse(null);
            if (pack == null) {
                problems.add(id, "", ProblemKind.PACK_MISSING, id);
            } else {
                gather(pack, library, new LinkedHashSet<>(), found, problems);
            }
        }
        found.values().forEach(pack -> checkKinds(pack, found, problems));
        final List<String> campaigns =
                found.values().stream()
                        .filter(pack -> pack.kind() == PackKind.CAMPAIGN)
                        .map(PackManifest::id)
                        .toList();
        if (campaigns.size() > 1) {
            problems.add(
                    campaigns.get(1),
                    "",
                    ProblemKind.PACK_TWO_CAMPAIGNS,
                    String.join(", ", campaigns));
        }
        if (!problems.errors().isEmpty()) {
            throw new PackException(problems.errors());
        }
        return new PackSet(order(found));
    }

    /**
     * Collect a pack and what it needs.
     *
     * @param pack The pack.
     * @param library The packs there are.
     * @param path The packs that led here, which finds loops.
     * @param found The packs collected so far.
     * @param problems Told about what is wrong.
     */
    private static void gather(
            @NonNull PackManifest pack,
            @NonNull PackLibrary library,
            @NonNull Set<String> path,
            @NonNull Map<String, PackManifest> found,
            @NonNull Problems problems) {
        if (!path.add(pack.id())) {
            problems.add(pack.file(), "needs", ProblemKind.PACK_LOOP, String.join(" -> ", path));
            return;
        }
        if (found.putIfAbsent(pack.id(), pack) == null) {
            pack.needs()
                    .forEach(
                            (id, range) -> {
                                final String field = "needs." + id;
                                final PackManifest other = library.pack(id).orElse(null);
                                if (other == null) {
                                    problems.add(pack.file(), field, ProblemKind.PACK_MISSING, id);
                                    return;
                                }
                                if (!range.allows(other.version())) {
                                    problems.add(
                                            pack.file(),
                                            field,
                                            ProblemKind.PACK_WRONG_VERSION,
                                            id,
                                            range,
                                            other.version());
                                }
                                gather(other, library, path, found, problems);
                            });
        } else if (path.size() > 1) {
            // Seen before, so only its loops back to where we came from are of interest
            for (String need : pack.needs().keySet()) {
                if (path.contains(need) && found.containsKey(need)) {
                    problems.add(
                            pack.file(),
                            "needs",
                            ProblemKind.PACK_LOOP,
                            String.join(" -> ", path) + " -> " + need);
                }
            }
        }
        path.remove(pack.id());
    }

    /**
     * Check that a pack needs the right kinds of packs.
     *
     * @param pack The pack.
     * @param found Every pack collected.
     * @param problems Told about what is wrong.
     */
    private static void checkKinds(
            @NonNull PackManifest pack,
            @NonNull Map<String, PackManifest> found,
            @NonNull Problems problems) {
        final List<PackKind> kinds =
                pack.needs().keySet().stream()
                        .map(found::get)
                        .filter(need -> need != null)
                        .map(PackManifest::kind)
                        .toList();
        final long rulesets = kinds.stream().filter(PackKind.RULESET::equals).count();
        final boolean good =
                switch (pack.kind()) {
                    case RULESET ->
                            pack.needs().isEmpty() || kinds.size() == rulesets && rulesets == 1;
                    case CAMPAIGN -> rulesets == 1 && !kinds.contains(PackKind.CAMPAIGN);
                    case EXPANSION -> !pack.needs().isEmpty();
                };
        if (!good && kinds.size() == pack.needs().size()) {
            problems.add(
                    pack.file(),
                    "needs",
                    switch (pack.kind()) {
                        case RULESET -> ProblemKind.PACK_RULESET_NEEDS;
                        case CAMPAIGN -> ProblemKind.PACK_CAMPAIGN_NEEDS;
                        case EXPANSION -> ProblemKind.PACK_EXPANSION_NEEDS;
                    });
        }
    }

    /**
     * Put packs in the order they load.
     *
     * @param found The packs, without loops.
     * @return The packs, each after those it needs.
     */
    private static List<PackManifest> order(@NonNull Map<String, PackManifest> found) {
        final List<PackManifest> waiting = new ArrayList<>(found.values());
        final List<PackManifest> out = new ArrayList<>();
        final Set<String> done = new LinkedHashSet<>();
        while (!waiting.isEmpty()) {
            PackManifest next = null;
            for (PackManifest pack : waiting) {
                if (done.containsAll(pack.needs().keySet())
                        && (next == null || rank(pack) < rank(next))) {
                    next = pack;
                }
            }
            if (next == null) {
                throw new IllegalStateException("The packs need each other");
            }
            waiting.remove(next);
            done.add(next.id());
            out.add(next);
        }
        return out;
    }

    /**
     * Which of two packs that could both load goes first. An expansion that could load before the
     * campaign doesn't need it, so it is the ruleset's.
     *
     * @param pack The pack.
     * @return Lower for earlier.
     */
    private static int rank(@NonNull PackManifest pack) {
        return switch (pack.kind()) {
            case RULESET -> 0;
            case EXPANSION -> 1;
            case CAMPAIGN -> 2;
        };
    }

    /**
     * The packs, in the order they load.
     *
     * @return The packs.
     */
    public Collection<PackManifest> packs() {
        return Collections.unmodifiableCollection(packs.values());
    }

    /**
     * A file of every pack that has it.
     *
     * @param path Where it is in a pack, such as {@code turns.yml}.
     * @return The files, in the order the packs load.
     */
    public List<PackFile> files(@NonNull String path) {
        return packs.values().stream().flatMap(pack -> pack.find(path).stream()).toList();
    }

    /**
     * A pack.
     *
     * @param id Its ID.
     * @return The pack, or empty if it isn't one of these.
     */
    public Optional<PackManifest> pack(@NonNull String id) {
        return Optional.ofNullable(packs.get(id));
    }

    /**
     * The campaign.
     *
     * @return The campaign, or empty if there is none, as when checking a ruleset by itself.
     */
    public Optional<PackManifest> campaign() {
        return packs.values().stream().filter(pack -> pack.kind() == PackKind.CAMPAIGN).findFirst();
    }

    /**
     * Whether a pack may use what is in another: its own, and that of the packs it needs, directly
     * or not.
     *
     * @param user The pack using something.
     * @param namespace The pack it is in.
     * @return True if it may.
     */
    public boolean mayUse(@NonNull String user, @NonNull String namespace) {
        return closures.getOrDefault(user, Collections.emptySortedSet()).contains(namespace);
    }
}
