package com.ikalagaming.music.compose;

/** How a theme is played this time, chosen by how well it is known. */
enum Treatment {
    /** As it was made. */
    PLAIN("plain"),
    /** The same start with a new ending. */
    NEW_ENDING("new ending"),
    /** Extra notes between leaps. */
    ORNAMENT("ornamented"),
    /** Only its main notes. */
    THIN("thinned"),
    /** Its first half, repeated. */
    FRAGMENT("fragments"),
    /** With a second line below. */
    DOUBLED("doubled");

    /** What people see. */
    final String label;

    Treatment(String label) {
        this.label = label;
    }

    /**
     * Change a motif.
     *
     * @param motif The motif as it was made.
     * @return How to play it.
     */
    Motif apply(Motif motif) {
        return switch (this) {
            case ORNAMENT -> motif.ornamented();
            case THIN -> motif.thinned();
            case FRAGMENT -> motif.fragment();
            case PLAIN, NEW_ENDING, DOUBLED -> motif;
        };
    }
}
