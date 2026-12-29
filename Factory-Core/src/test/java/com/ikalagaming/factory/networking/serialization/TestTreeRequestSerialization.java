package com.ikalagaming.factory.networking.serialization;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.content.kvt.KVT;
import com.ikalagaming.content.kvt.Node;
import com.ikalagaming.factory.networking.ComplexRequest;
import com.ikalagaming.factory.networking.SimpleRequest;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

class TestTreeRequestSerialization {
    private ComplexRequest expectedRequest;

    @BeforeEach
    void setup() {
        KVT tree = new Node();
        tree.addInteger("age", 5);
        tree.addStringArray("steps", List.of("penguin", "dog", "whale-dog"));
        KVT timers = new Node();
        timers.addIntegerArray("timers", List.of(4, 5, 6, -1));
        KVT elapsed = new Node();
        elapsed.addFloat("elapsedTime", 0.003f);

        expectedRequest = new ComplexRequest();

        expectedRequest.setBoolValue(true);
        expectedRequest.setByteValue((byte) 1);
        expectedRequest.setDoubleValue(2.01);
        expectedRequest.setFloatValue(3.14f);
        expectedRequest.setIntValue(5);
        expectedRequest.setLongValue(6);
        expectedRequest.setKvtValue(tree);
        expectedRequest.setShortValue((short) 7);
        expectedRequest.setStringValue("lotomation:ice");
        expectedRequest.setEnumValue(ComplexRequest.SampleEnum.COUCH);

        expectedRequest.setBoolList(List.of(true, false, true));
        expectedRequest.setByteList(List.of((byte) 3, (byte) 3, (byte) 3, (byte) 4, (byte) 42));
        expectedRequest.setDoubleList(List.of(4.2, .01, Double.NaN));
        expectedRequest.setFloatList(List.of(1.0f, Float.NaN, -4.3f));
        expectedRequest.setIntList(List.of(9, 0, 1));
        expectedRequest.setLongList(List.of(Long.MAX_VALUE, 123345645L));
        expectedRequest.setKvtList(List.of(timers, elapsed));
        expectedRequest.setShortList(List.of((short) 1234, (short) -1));
        expectedRequest.setStringList(List.of("Ice", "Fire", "Water", "Florida"));
        expectedRequest.setEnumList(
                List.of(ComplexRequest.SampleEnum.COUCH, ComplexRequest.SampleEnum.CHAIR));
    }

    /**
     * Turn a request into a tree and back.
     *
     * @param request The request.
     * @return What came back.
     */
    private static ComplexRequest roundTrip(ComplexRequest request) {
        var encoded = TreeRequestSerialization.fromObject(request).orElseThrow();
        return TreeRequestSerialization.toObject(encoded, ComplexRequest.class).orElseThrow();
    }

    @Test
    void testComplexSerialization() {
        assertEquals(expectedRequest, roundTrip(expectedRequest));
    }

    /** Fields never set come back as their defaults. */
    @Test
    void testNullSerialization() {
        assertEquals(new ComplexRequest(), roundTrip(new ComplexRequest()));
    }

    /**
     * A class's fields are found by name, without statics, the same each time, and can't be
     * changed.
     */
    @Test
    void testFieldsOf() {
        Map<String, Field> fields = TreeRequestSerialization.fieldsOf(Holder.class);
        assertEquals(List.of("count", "name"), List.copyOf(fields.keySet()));
        assertEquals(fields, TreeRequestSerialization.fieldsOf(Holder.class));
        assertThrows(UnsupportedOperationException.class, fields::clear);
    }

    /** Many threads can serialize at once, the cache filling as they go. */
    @Test
    void testConcurrentSerialization() throws Exception {
        final int threads = 8;
        final int rounds = 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int t = 0; t < threads; ++t) {
                results.add(
                        pool.submit(
                                () -> {
                                    for (int r = 0; r < rounds; ++r) {
                                        assertEquals(expectedRequest, roundTrip(expectedRequest));
                                    }
                                }));
            }
            for (Future<?> result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Caching a class doesn't keep it in memory, so a plugin's classes can go when it unloads. The
     * class here is loaded by a class loader of its own, standing in for a plugin's. It waits on
     * the garbage collector, so it runs in slowTest.
     */
    @Tag("slow")
    @Test
    void testCacheDoesNotKeepClasses() throws Exception {
        final ReferenceQueue<Class<?>> collected = new ReferenceQueue<>();
        final WeakReference<Class<?>> loaded = loadAndCache(collected);
        assertTrue(awaitCollected(collected, loaded), "The cached class was kept in memory");
    }

    /**
     * Ask for collections until a reference is cleared and queued, for at most {@link
     * #GC_WAIT_MILLIS}.
     *
     * @param queue The queue the reference was made with.
     * @param reference The reference to wait for.
     * @return Whether it was collected in time.
     * @throws InterruptedException If interrupted while waiting.
     */
    private static boolean awaitCollected(ReferenceQueue<?> queue, Reference<?> reference)
            throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(GC_WAIT_MILLIS);
        while (System.nanoTime() < deadline) {
            System.gc();
            if (queue.remove(GC_PAUSE_MS) == reference) {
                return true;
            }
        }
        return reference.refersTo(null);
    }

    /**
     * Load {@link Holder} again by a class loader of its own, and cache its fields.
     *
     * @param queue Gets the class's reference once it is collected.
     * @return The class loaded, weakly held.
     * @throws IOException If its class file can't be read.
     */
    private static WeakReference<Class<?>> loadAndCache(ReferenceQueue<Class<?>> queue)
            throws IOException {
        byte[] bytes;
        try (InputStream in =
                TestTreeRequestSerialization.class.getResourceAsStream(
                        "TestTreeRequestSerialization$Holder.class")) {
            assertNotNull(in);
            bytes = in.readAllBytes();
        }
        Class<?> copy = new OneClassLoader().define(Holder.class.getName(), bytes);
        assertNotSame(Holder.class, copy);
        assertEquals(2, TreeRequestSerialization.fieldsOf(copy).size());
        return new WeakReference<>(copy, queue);
    }

    /** The longest to wait for a collection, in milliseconds. */
    private static final long GC_WAIT_MILLIS = 10_000;

    /** How long to wait for the reference after each request for a collection, in milliseconds. */
    private static final long GC_PAUSE_MS = 50;

    /** A class with fields to find. */
    public static class Holder {
        /** Shared, so not serialized. */
        static int shared;

        /** A number. */
        private int count;

        /** A name. */
        private String name;
    }

    /** Defines one class, standing in for a plugin's class loader. */
    private static final class OneClassLoader extends ClassLoader {
        /** Look up everything else through the test's class loader. */
        OneClassLoader() {
            super(TestTreeRequestSerialization.class.getClassLoader());
        }

        /**
         * Define a class from its bytes.
         *
         * @param name The class's name.
         * @param bytes Its class file.
         * @return The class.
         */
        Class<?> define(String name, byte[] bytes) {
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    @Test
    void testSimpleSerialization() {
        var original = new SimpleRequest();

        var encoded = TreeRequestSerialization.fromObject(original);
        assertNotNull(encoded);
        assertTrue(encoded.isPresent());

        var decoded = TreeRequestSerialization.toObject(encoded.get(), SimpleRequest.class);
        assertNotNull(decoded);
        assertTrue(decoded.isPresent());
    }
}
