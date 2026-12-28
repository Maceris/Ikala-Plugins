package com.ikalagaming.graphics.ui.automation;

import lombok.NonNull;

/** An automation step failed: what it was looking for wasn't there, or the UI didn't respond. */
public class UiAutomationException extends RuntimeException {
    /**
     * Create the exception.
     *
     * @param message What went wrong, including the step.
     */
    public UiAutomationException(@NonNull String message) {
        super(message);
    }

    /**
     * Create the exception for a step that threw something else.
     *
     * @param message What went wrong, including the step.
     * @param cause What the step threw.
     */
    public UiAutomationException(@NonNull String message, @NonNull Throwable cause) {
        super(message, cause);
    }
}
