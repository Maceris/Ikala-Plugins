package com.ikalagaming.factory.networking.serialization;

import static org.junit.jupiter.api.Assertions.*;

import com.ikalagaming.factory.kvt.KVT;
import com.ikalagaming.factory.kvt.Node;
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
    private boolean expectedBoolValue;
    private byte expectedByteValue;
    private double expectedDoubleValue;
    private float expectedFloatValue;
    private int expectedIntValue;
    private long expectedLongValue;
    private KVT expectedKvtValue;
    private short expectedShortValue;

    private String expectedStringValue;
    private ComplexRequest.SampleEnum expectedEnumValue;
    private List<Boolean> expectedBoolList;
    private List<Byte> expectedByteList;
    private List<Double> expectedDoubleList;
    private List<Float> expectedFloatList;
    private List<Integer> expectedIntList;
    private List<Long> expectedLongList;
    private List<KVT> expectedKvtList;
    private List<Short> expectedShortList;

    private List<String> expectedStringList;

    private List<ComplexRequest.SampleEnum> expectedEnumList;

    private ComplexRequest expectedRequest;

    @BeforeEach
    void setup() {
        expectedBoolValue = true;
        expectedByteValue = 1;
        expectedDoubleValue = 2.01;
        expectedFloatValue = 3.14f;
        expectedIntValue = 5;
        expectedLongValue = 6;
        expectedKvtValue = new Node();
        expectedKvtValue.addInteger("age", 5);
        expectedKvtValue.addStringArray("steps", List.of("penguin", "dog", "whale-dog"));
        expectedShortValue = 7;
        expectedStringValue = "lotomation:ice";
        expectedEnumValue = ComplexRequest.SampleEnum.COUCH;

        expectedBoolList = List.of(true, false, true);
        expectedByteList = List.of((byte) 3, (byte) 3, (byte) 3, (byte) 4, (byte) 42);
        expectedDoubleList = List.of(4.2, .01, Double.NaN);
        expectedFloatList = List.of(1.0f, Float.NaN, -4.3f);
        expectedIntList = List.of(9, 0, 1);
        expectedLongList = List.of(Long.MAX_VALUE, 123345645L);
        KVT node1 = new Node();
        node1.addIntegerArray("timers", List.of(4, 5, 6, -1));
        KVT node2 = new Node();
        node2.addFloat("elapsedTime", 0.003f);
        expectedKvtList = List.of(node1, node2);
        expectedShortList = List.of((short) 1234, (short) -1);
        expectedStringList = List.of("Ice", "Fire", "Water", "Florida");
        expectedEnumList =
                List.of(ComplexRequest.SampleEnum.COUCH, ComplexRequest.SampleEnum.CHAIR);

        expectedRequest = new ComplexRequest();

        expectedRequest.setBoolValue(expectedBoolValue);
        expectedRequest.setByteValue(expectedByteValue);
        expectedRequest.setDoubleValue(expectedDoubleValue);
        expectedRequest.setFloatValue(expectedFloatValue);
        expectedRequest.setIntValue(expectedIntValue);
        expectedRequest.setLongValue(expectedLongValue);
        expectedRequest.setKvtValue(expectedKvtValue);
        expectedRequest.setShortValue(expectedShortValue);
        expectedRequest.setStringValue(expectedStringValue);
        expectedRequest.setEnumValue(expectedEnumValue);

        expectedRequest.setBoolList(expectedBoolList);
        expectedRequest.setByteList(expectedByteList);
        expectedRequest.setDoubleList(expectedDoubleList);
        expectedRequest.setFloatList(expectedFloatList);
        expectedRequest.setIntList(expectedIntList);
        expectedRequest.setLongList(expectedLongList);
        expectedRequest.setKvtList(expectedKvtList);
        expectedRequest.setShortList(expectedShortList);
        expectedRequest.setStringList(expectedStringList);
        expectedRequest.setEnumList(expectedEnumList);
    }

    @Test
    void testComplexSerialization() {
        var encoded = TreeRequestSerialization.fromObject(expectedRequest);
        assertNotNull(encoded);
        assertTrue(encoded.isPresent());

        var decoded = TreeRequestSerialization.toObject(encoded.get(), ComplexRequest.class);
        assertNotNull(decoded);
        assertTrue(decoded.isPresent());

        var result = decoded.get();
        assertEquals(expectedBoolValue, result.isBoolValue());
        assertEquals(expectedByteValue, result.getByteValue());
        assertEquals(expectedDoubleValue, result.getDoubleValue());
        assertEquals(expectedFloatValue, result.getFloatValue());
        assertEquals(expectedIntValue, result.getIntValue());
        assertEquals(expectedLongValue, result.getLongValue());
        assertEquals(expectedKvtValue, result.getKvtValue());
        assertEquals(expectedShortValue, result.getShortValue());
        assertEquals(expectedStringValue, result.getStringValue());
        assertEquals(expectedEnumValue, result.getEnumValue());

        assertArrayEquals(expectedBoolList.toArray(), result.getBoolList().toArray());
        assertArrayEquals(expectedByteList.toArray(), result.getByteList().toArray());
        assertArrayEquals(expectedDoubleList.toArray(), result.getDoubleList().toArray());
        assertArrayEquals(expectedFloatList.toArray(), result.getFloatList().toArray());
        assertArrayEquals(expectedIntList.toArray(), result.getIntList().toArray());
        assertArrayEquals(expectedLongList.toArray(), result.getLongList().toArray());
        assertArrayEquals(expectedKvtList.toArray(), result.getKvtList().toArray());
        assertArrayEquals(expectedShortList.toArray(), result.getShortList().toArray());
        assertArrayEquals(expectedStringList.toArray(), result.getStringList().toArray());
        assertArrayEquals(expectedEnumList.toArray(), result.getEnumList().toArray());
    }

    @Test
    void testNullSerialization() {
        var empty = new ComplexRequest();
        var encoded = TreeRequestSerialization.fromObject(empty);
        assertNotNull(encoded);
        assertTrue(encoded.isPresent());

        var decoded = TreeRequestSerialization.toObject(encoded.get(), ComplexRequest.class);
        assertNotNull(decoded);
        assertTrue(decoded.isPresent());

        var result = decoded.get();
        assertFalse(result.isBoolValue());
        assertEquals((byte) 0, result.getByteValue());
        assertEquals(0d, result.getDoubleValue());
        assertEquals(0f, result.getFloatValue());
        assertEquals(0, result.getIntValue());
        assertEquals(0L, result.getLongValue());
        assertNull(result.getKvtValue());
        assertEquals((short) 0, result.getShortValue());
        assertNull(result.getStringValue());
        assertNull(result.getEnumValue());

        assertNull(result.getBoolList());
        assertNull(result.getByteList());
        assertNull(result.getDoubleList());
        assertNull(result.getFloatList());
        assertNull(result.getIntList());
        assertNull(result.getLongList());
        assertNull(result.getKvtList());
        assertNull(result.getShortList());
        assertNull(result.getStringList());
        assertNull(result.getEnumList());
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
            List<Future<Boolean>> results = new ArrayList<>();
            for (int t = 0; t < threads; ++t) {
                results.add(
                        pool.submit(
                                () -> {
                                    for (int r = 0; r < rounds; ++r) {
                                        var encoded =
                                                TreeRequestSerialization.fromObject(
                                                        expectedRequest);
                                        var decoded =
                                                TreeRequestSerialization.toObject(
                                                        encoded.orElseThrow(),
                                                        ComplexRequest.class);
                                        if (decoded.isEmpty()
                                                || decoded.get().getIntValue()
                                                        != expectedIntValue) {
                                            return false;
                                        }
                                    }
                                    return true;
                                }));
            }
            for (Future<Boolean> result : results) {
                assertTrue(result.get(30, TimeUnit.SECONDS));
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
