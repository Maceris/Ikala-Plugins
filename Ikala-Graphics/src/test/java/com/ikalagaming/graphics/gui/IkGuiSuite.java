package com.ikalagaming.graphics.gui;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

/** A shared base for the suite ports, which drives a new context in each test. */
abstract class IkGuiSuite {
    /** Drives the context under test. */
    protected IkGuiTestContext ctx;

    @BeforeEach
    final void createTestContext() {
        ctx = new IkGuiTestContext();
    }

    /** Destroy the context. Fails if the library reported errors that the test didn't expect. */
    @AfterEach
    final void destroyTestContext() {
        try {
            ctx.assertNoErrors();
        } finally {
            ctx.destroy();
        }
    }
}
