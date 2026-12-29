package com.ikalagaming.networking.auth;

import lombok.Getter;
import lombok.NonNull;

/** The other end didn't prove who it is, so the connection should end. */
@Getter
public final class SignInException extends Exception {
    private static final long serialVersionUID = 1L;

    /** What was wrong. */
    public enum Reason {
        /** What it sent can't be read. */
        MALFORMED,
        /** Its signature doesn't prove what it says. */
        UNPROVEN,
        /** A server's key isn't the one it had before, so it may be another server. */
        HOST_KEY_CHANGED
    }

    /**
     * What was wrong, for the game to put into words.
     *
     * @return The reason.
     */
    private final Reason reason;

    /**
     * A failed sign-in.
     *
     * @param reason What was wrong.
     */
    SignInException(@NonNull Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    /**
     * A failed sign-in.
     *
     * @param reason What was wrong.
     * @param cause What caused it.
     */
    SignInException(@NonNull Reason reason, @NonNull Throwable cause) {
        super(reason.name(), cause);
        this.reason = reason;
    }
}
