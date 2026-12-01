package com.ikalagaming.characters.anim;

import com.ikalagaming.characters.data.Id;
import com.ikalagaming.characters.definition.BodyPlan;
import com.ikalagaming.characters.pose.Skeleton;
import com.ikalagaming.characters.registry.CharacterRegistry;

import lombok.NonNull;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Builds characters' animators, for the editor and the game alike: the actions a plan, variant and
 * styles play, with their clips read on another thread first so the caller doesn't stall. Clips are
 * read once per plan and shared by every character of it, until the definitions are reloaded. Safe
 * from any thread.
 *
 * @author Ches Burks
 */
public final class CharacterAnimations {
    /** Readers of the plans' clips, by plan, for the registry they were made for. */
    private final Map<Id, ClipLibrary> libraries = new HashMap<>();

    /** The registry the libraries read for, or null. */
    private CharacterRegistry librariesFor;

    /** Guards the libraries. */
    private final ReentrantLock lock = new ReentrantLock();

    /**
     * The clip reader for a plan, made the first time it is asked for. A new registry, after the
     * definitions are reloaded, drops every reader made for the old one.
     *
     * @param registry The loaded definitions.
     * @param plan The plan.
     * @param reference The rig's reference file.
     * @param skeleton A skeleton of the plan's rig.
     * @return The reader.
     */
    public ClipLibrary library(
            @NonNull CharacterRegistry registry,
            @NonNull BodyPlan plan,
            @NonNull Path reference,
            @NonNull Skeleton skeleton) {
        lock.lock();
        try {
            if (librariesFor != registry) {
                libraries.clear();
                librariesFor = registry;
            }
            return libraries.computeIfAbsent(
                    plan.id(), id -> new ClipLibrary(registry, reference, skeleton));
        } finally {
            lock.unlock();
        }
    }

    /**
     * Build an animator for a character, reading its actions' clips first. It stands idle until
     * told to move. Clips that can't be read are left out, with a warning, rather than fail it.
     *
     * @param registry The loaded definitions.
     * @param plan The character's plan.
     * @param variant Its variant.
     * @param styles Its styles, the first winning, like its items' and then its design's.
     * @param reference The rig's reference file.
     * @param skeleton The character's skeleton, which the animator poses.
     * @param readOn Where the clips are read.
     * @return The animator once its clips are read, null if the plan has no actions or the executor
     *     no longer takes tasks, as while the plugin is being disabled.
     */
    public CompletableFuture<Animator> animator(
            @NonNull CharacterRegistry registry,
            @NonNull BodyPlan plan,
            @NonNull String variant,
            @NonNull List<Id> styles,
            @NonNull Path reference,
            @NonNull Skeleton skeleton,
            @NonNull Executor readOn) {
        ActionLookup lookup = new ActionLookup(registry, plan.id(), variant, styles);
        if (lookup.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        ClipLibrary clips = library(registry, plan, reference, skeleton);
        CompletableFuture<Void> reading;
        try {
            reading =
                    CompletableFuture.runAsync(
                            () -> lookup.actions().forEach(a -> clips.clips(lookup.resolve(a))),
                            readOn);
        } catch (RejectedExecutionException e) {
            return CompletableFuture.completedFuture(null);
        }
        // The library warns about clips it couldn't read; the animator plays the rest
        return reading.handle(
                (done, failure) ->
                        new Animator(lookup, clips::clips, skeleton, plan, new SplittableRandom()));
    }
}
