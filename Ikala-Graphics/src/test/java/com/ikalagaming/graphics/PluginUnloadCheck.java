package com.ikalagaming.graphics;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Shared pieces of the tests that load a stand-in plugin's classes through their own class loader,
 * unload the plugin, and check nothing keeps those classes alive. These tests are tagged {@code
 * leak} and run in the {@code leakTest} task, a fork of their own with a small heap, because the
 * check may fill the heap.
 */
final class PluginUnloadCheck {

    /** The tag of the tests that fill the heap, which only the leakTest task runs. */
    static final String LEAK_TAG = "leak";

    /** The package of the stand-in plugin's classes. */
    static final String PLUGIN_PACKAGE = "com.ikalagaming.graphics.testplugin.";

    /** How long to wait for a collection, each time garbage collection is asked for. */
    private static final Duration WAIT = Duration.ofSeconds(2);

    /** How long one wait on the queue lasts before asking for another collection. */
    private static final long POLL_MILLIS = 50;

    /**
     * Loads the stand-in plugin's classes itself, like a plugin class loader, and the rest from its
     * parent.
     */
    static final class PluginLoader extends ClassLoader {
        private final ReentrantLock lock = new ReentrantLock();

        /**
         * Create a loader for the stand-in plugin.
         *
         * @param parent Where every other class comes from.
         */
        PluginLoader(ClassLoader parent) {
            super(parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(PLUGIN_PACKAGE)) {
                return super.loadClass(name, resolve);
            }
            lock.lock();
            try {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    String resource = name.replace('.', '/') + ".class";
                    try (InputStream stream = getParent().getResourceAsStream(resource)) {
                        if (stream == null) {
                            throw new ClassNotFoundException(name);
                        }
                        byte[] bytes = stream.readAllBytes();
                        loaded = defineClass(name, bytes, 0, bytes.length);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
                return loaded;
            } finally {
                lock.unlock();
            }
        }
    }

    /**
     * Watches one object for collection, through a weak reference registered with a queue.
     *
     * @param reference The weak reference to the object.
     * @param queue Where the reference goes once the object is collected.
     */
    record Watch(WeakReference<Object> reference, ReferenceQueue<Object> queue) {

        /**
         * Start watching an object. Callers should not keep the object anywhere afterwards.
         *
         * @param target The object to watch.
         * @return The watch.
         */
        static Watch of(Object target) {
            ReferenceQueue<Object> queue = new ReferenceQueue<>();
            return new Watch(new WeakReference<>(target, queue), queue);
        }

        /**
         * Whether the object has been collected.
         *
         * @return True once the object is gone.
         */
        boolean collected() {
            return reference.refersTo(null);
        }
    }

    private PluginUnloadCheck() {}

    /**
     * Ask for garbage collection until the watched object is collected, or the wait runs out.
     *
     * @param watch The watched object.
     * @param wait The longest to wait.
     * @return Whether it was collected.
     * @throws InterruptedException If interrupted while waiting.
     */
    static boolean awaitCollected(Watch watch, Duration wait) throws InterruptedException {
        final long deadline = System.nanoTime() + wait.toNanos();
        while (!watch.collected()) {
            final long left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (left <= 0) {
                return false;
            }
            System.gc();
            Reference<?> enqueued = watch.queue().remove(Math.min(POLL_MILLIS, left));
            if (enqueued == watch.reference()) {
                return true;
            }
        }
        return true;
    }

    /**
     * Assert the watched object can be collected. If plain collection doesn't free it, the heap is
     * filled to clear soft references first: the JDK links a record's equals and toString through
     * method handles it caches softly, so a plugin that used its records stays softly reachable
     * until memory runs low. Soft references don't keep anything alive past that, so the pressure
     * is fair.
     *
     * <p>Stop any threads the test started (the script runner, for example) before calling this, so
     * they don't run out of memory along with the filler.
     *
     * @param watch The watched object, usually a plugin class loader.
     * @param message What failed, if it is still reachable.
     * @throws InterruptedException If interrupted while waiting.
     */
    static void assertCollected(Watch watch, String message) throws InterruptedException {
        if (!awaitCollected(watch, WAIT)) {
            clearSoftReferences();
        }
        assertTrue(awaitCollected(watch, WAIT), message);
    }

    /** Fill the heap until soft references are cleared, which the JVM does before running out. */
    private static void clearSoftReferences() {
        try {
            List<long[]> filler = new ArrayList<>();
            while (true) {
                filler.add(new long[16 << 20]);
            }
        } catch (OutOfMemoryError e) {
            // Expected: the filler is dropped here, and soft references were cleared to make room
        }
    }
}
