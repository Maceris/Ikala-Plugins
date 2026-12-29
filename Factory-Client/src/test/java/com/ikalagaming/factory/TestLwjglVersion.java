package com.ikalagaming.factory;

import com.ikalagaming.graphics.GraphicsManager;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.lwjgl.Version;

/**
 * Tests that the client is compiled against the LWJGL it runs with: Ikala-Graphics brings the one
 * loaded in the game, and calls compiled against another version may not be there.
 */
class TestLwjglVersion {

    /**
     * The version this was compiled against, whose constants the compiler copied in, is the one
     * loaded.
     *
     * @throws ReflectiveOperationException If LWJGL doesn't have its version any more.
     */
    @Test
    void testCompiledAgainstTheVersionLoaded() throws ReflectiveOperationException {
        Assertions.assertNotNull(GraphicsManager.class, "Graphics isn't there to bring LWJGL");
        final String compiled =
                Version.VERSION_MAJOR
                        + "."
                        + Version.VERSION_MINOR
                        + "."
                        + Version.VERSION_REVISION;
        final String loaded =
                constant("VERSION_MAJOR")
                        + "."
                        + constant("VERSION_MINOR")
                        + "."
                        + constant("VERSION_REVISION");
        Assertions.assertEquals(loaded, compiled);
    }

    /**
     * A constant of the version loaded, read as it runs rather than copied in.
     *
     * @param name The constant.
     * @return Its value.
     * @throws ReflectiveOperationException If there is none.
     */
    private static int constant(String name) throws ReflectiveOperationException {
        return Version.class.getField(name).getInt(null);
    }
}
