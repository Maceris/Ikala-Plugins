package com.ikalagaming.music.genre;

import lombok.NonNull;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** How a part chooses its notes. The README says what each sounds like. */
public enum Style {
    /** Whole chords, or the chord's lowest note, held until it changes. */
    HELD(Role.PAD, Role.BASS),
    /** Gongs marking a cycle. */
    CYCLE(Role.PAD),
    /** The chord a note at a time, on a rhythm. */
    PICKED(Role.KEYS, Role.ARP),
    /** Short chords on a rhythm. */
    STABS(Role.KEYS, Role.ARP),
    /** The chord a note at a time, up and down. */
    UPDOWN(Role.KEYS, Role.ARP),
    /** The same, with each note played over for a beat. */
    REPEATED(Role.KEYS, Role.ARP),
    /** A figure that belongs to the theme. */
    RIFF(Role.KEYS, Role.ARP, Role.BASS),
    /** Scattered single notes. */
    DROPS(Role.KEYS, Role.ARP),
    /** Two parts that fill each other's holes. */
    INTERLOCK(Role.KEYS, Role.ARP),
    /** A second guitar ringing over the first. */
    BACKING(Role.KEYS, Role.ARP),
    /** A blues guitar's rhythm. */
    SHUFFLE(Role.KEYS, Role.ARP),
    /** A pianist's left hand. */
    ACCOMPANY(Role.KEYS, Role.ARP),
    /** Fast scales and broken chords. */
    RUNS(Role.KEYS, Role.ARP),
    /** One player of a group. */
    VOICE(Role.KEYS, Role.ARP),
    /** Fills the holes between licks. */
    ANSWER(Role.KEYS, Role.ARP),
    /** The root, with a fifth answering. */
    ROOT(Role.BASS),
    /** Between the beats. */
    OFFBEAT(Role.BASS),
    /** Two notes a beat. */
    EIGHTHS(Role.BASS),
    /** Fills the holes between kicks. */
    RUMBLE(Role.BASS),
    /** Along with the kick. */
    KICK(Role.BASS),
    /** A jazz bass, a step a beat. */
    WALK(Role.BASS),
    /** A blues bass. */
    BOOGIE(Role.BASS),
    /** A tune under the tune. */
    LINE(Role.BASS),
    /** Held, with a breath between notes. */
    LONG(Role.BASS),
    /** The theme's tune. */
    MOTIF(Role.LEAD),
    /** The tune in held notes, some slid into. */
    SUNG(Role.LEAD),
    /** Blues licks, in a genre with a form. */
    LICK(Role.LEAD),
    /** A written rhythm. */
    PATTERN(Role.KICK, Role.SNARE, Role.HATS, Role.PERC),
    /** Drums tuned to the home note and its fifth, with a band that swells along. */
    TIMPANI(Role.KICK),
    /** Only plays with kettledrums as they build and arrive. */
    FIELD(Role.SNARE);

    /** The roles that can play it. */
    private final Set<Role> roles;

    /**
     * Describe a style.
     *
     * @param roles The roles that can play it.
     */
    Style(Role... roles) {
        this.roles = Set.of(roles);
    }

    /**
     * Find a style a role can play.
     *
     * @param role The role.
     * @param name The style's name in a genre file, or empty for the role's usual one.
     * @return The style.
     * @throws IllegalArgumentException If the role has no such style.
     */
    public static Style named(@NonNull Role role, @NonNull String name) {
        final List<Style> known =
                Arrays.stream(values()).filter(style -> style.roles.contains(role)).toList();
        if (name.isEmpty() && !known.isEmpty()) {
            return known.getFirst();
        }
        return known.stream()
                .filter(style -> style.toString().equals(name))
                .findFirst()
                .orElseThrow(
                        () ->
                                new IllegalArgumentException(
                                        "%s has no style named %s, only %s"
                                                .formatted(role, name, known)));
    }

    /**
     * Its name in genre files.
     *
     * @return The name.
     */
    @Override
    public String toString() {
        return name().toLowerCase(Locale.ROOT);
    }
}
