package com.ikalagaming.graphics.asset;

import lombok.NonNull;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * A set of section tags and versions a reader knows how to read. A required section that is not
 * known makes a container unreadable. Graphics lists the sections it reads in {@link #graphics()};
 * a plugin that stores its own sections, for example in a cache, adds them with {@link #with(int,
 * int...)}.
 *
 * <p>Plugins whose sections go in shipped content, like baked characters, also {@link #register}
 * them while loaded, so tools that look at any container, like the asset workbench, read them with
 * {@link #registered()}.
 */
public final class KnownSections {
    /** The sections graphics reads. New section types are added here as they are defined. */
    private static final KnownSections GRAPHICS =
            new KnownSections(
                    Map.of(
                            SectionTag.META,
                            Set.of(AssetMetadata.VERSION),
                            MeshSection.TAG,
                            Set.of(MeshSection.VERSION),
                            MaterialSection.TAG,
                            Set.of(MaterialSection.VERSION),
                            TextureSection.TAG,
                            Set.of(TextureSection.VERSION),
                            SlotSection.TAG,
                            Set.of(SlotSection.VERSION)));

    /** Guards {@link #REGISTERED}. */
    private static final ReentrantLock LOCK = new ReentrantLock();

    /** The sections loaded plugins registered, by plugin, in the order they registered. */
    private static final Map<String, KnownSections> REGISTERED = new LinkedHashMap<>();

    /** Supported versions of each known tag. */
    private final Map<Integer, Set<Integer>> versions;

    /**
     * Whether a required section whose tag isn't known at all is only warned about, as a tool that
     * looks at every container does: it is likely a plugin's that isn't loaded. A known tag at an
     * unsupported version is still an error.
     */
    private final boolean otherTagsWarn;

    /**
     * Create a set of known sections.
     *
     * @param versions The supported versions of each tag.
     * @param otherTagsWarn Whether unknown tags are only warned about.
     */
    private KnownSections(Map<Integer, Set<Integer>> versions, boolean otherTagsWarn) {
        this.versions = versions;
        this.otherTagsWarn = otherTagsWarn;
    }

    /**
     * Create a set of known sections that are errors when unknown.
     *
     * @param versions The supported versions of each tag.
     */
    private KnownSections(Map<Integer, Set<Integer>> versions) {
        this(versions, false);
    }

    /**
     * Have a plugin's sections known to {@link #registered()} while it is loaded, in place of any
     * it registered before.
     *
     * @param plugin The plugin's name.
     * @param sections Its sections; graphics' own may be in them.
     */
    public static void register(@NonNull String plugin, @NonNull KnownSections sections) {
        LOCK.lock();
        try {
            REGISTERED.put(plugin, sections);
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * Forget a plugin's sections, as it unloads.
     *
     * @param plugin The plugin's name.
     */
    public static void unregister(@NonNull String plugin) {
        LOCK.lock();
        try {
            REGISTERED.remove(plugin);
        } finally {
            LOCK.unlock();
        }
    }

    /**
     * The sections graphics and every loaded plugin that registered its own know, for tools that
     * look at any container. A required section of a tag none of them know is only warned about
     * (see {@link #otherTagsWarn()}).
     *
     * @return The known sections.
     */
    public static KnownSections registered() {
        Map<Integer, Set<Integer>> all = new HashMap<>(GRAPHICS.versions);
        LOCK.lock();
        try {
            for (KnownSections sections : REGISTERED.values()) {
                sections.versions.forEach(
                        (tag, supported) -> {
                            Set<Integer> merged = new HashSet<>(all.getOrDefault(tag, Set.of()));
                            merged.addAll(supported);
                            all.put(tag, Set.copyOf(merged));
                        });
            }
        } finally {
            LOCK.unlock();
        }
        return new KnownSections(Map.copyOf(all), true);
    }

    /**
     * The sections graphics knows how to read.
     *
     * @return The known sections.
     */
    public static KnownSections graphics() {
        return GRAPHICS;
    }

    /**
     * Create a copy that also knows some versions of a tag.
     *
     * @param tag The section tag.
     * @param supported The versions of that tag the reader supports.
     * @return The new set of known sections.
     */
    public KnownSections with(int tag, @NonNull int... supported) {
        Map<Integer, Set<Integer>> copy = new HashMap<>(versions);
        Set<Integer> tagVersions = new HashSet<>(copy.getOrDefault(tag, Set.of()));
        for (int version : supported) {
            tagVersions.add(version);
        }
        copy.put(tag, Set.copyOf(tagVersions));
        return new KnownSections(Map.copyOf(copy), otherTagsWarn);
    }

    /**
     * Check whether a section can be read.
     *
     * @param tag The section tag.
     * @param version The section version.
     * @return Whether this tag and version are known.
     */
    public boolean isKnown(int tag, int version) {
        Set<Integer> tagVersions = versions.get(tag);
        return tagVersions != null && tagVersions.contains(version);
    }

    /**
     * Check whether any version of a tag is known.
     *
     * @param tag The section tag.
     * @return Whether the tag is known.
     */
    public boolean isKnownTag(int tag) {
        return versions.containsKey(tag);
    }

    /**
     * Whether a required section whose tag isn't known at all is only warned about, as by {@link
     * #registered()}.
     *
     * @return Whether unknown tags warn rather than make a container unreadable.
     */
    public boolean otherTagsWarn() {
        return otherTagsWarn;
    }
}
