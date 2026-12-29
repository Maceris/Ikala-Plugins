package com.ikalagaming.networking;

import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;

import java.util.SplittableRandom;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * A connection that behaves like a bad network, for testing the netcode without one. Each message
 * sent through it is held for a delay plus a random jitter before it goes on to the connection it
 * wraps. Unreliable messages may also be lost, and jitter can reorder them; reliable messages are
 * never lost and always arrive in order, as a real transport would make them.
 *
 * <p>It covers one direction: wrap each end's connection to make both directions bad. {@link
 * #disconnect()} stops it, dropping anything still on the way.
 *
 * @param <M> The game's messages.
 */
@Slf4j
public final class SimulatedLink<M> implements Connection<M> {

    /**
     * How bad the link is.
     *
     * @param delayMillis The least time a message takes, one way, in milliseconds.
     * @param jitterMillis The most extra time a message can take, spread evenly, in milliseconds.
     * @param loss The share of unreliable messages lost, from 0 to 1.
     */
    public record Settings(long delayMillis, long jitterMillis, double loss) {

        /** The system property for {@link #delayMillis}. */
        public static final String DELAY_PROPERTY = "ikala.net.delay";

        /** The system property for {@link #jitterMillis}. */
        public static final String JITTER_PROPERTY = "ikala.net.jitter";

        /** The system property for {@link #loss}. */
        public static final String LOSS_PROPERTY = "ikala.net.loss";

        /** A perfect link. */
        public static final Settings PERFECT = new Settings(0, 0, 0);

        /**
         * Settings.
         *
         * @param delayMillis The least time a message takes, one way, in milliseconds.
         * @param jitterMillis The most extra time a message can take, in milliseconds.
         * @param loss The share of unreliable messages lost, from 0 to 1.
         * @throws IllegalArgumentException If a value is out of range.
         */
        public Settings {
            if (delayMillis < 0 || jitterMillis < 0 || !(loss >= 0 && loss <= 1)) {
                throw new IllegalArgumentException(
                        "A link needs a delay and jitter of 0 or more and a loss from 0 to 1, not "
                                + delayMillis
                                + ", "
                                + jitterMillis
                                + ", "
                                + loss);
            }
        }

        /**
         * The settings the system properties ask for, a perfect link if none are set.
         *
         * @return The settings.
         */
        public static Settings fromProperties() {
            try {
                return new Settings(
                        Long.getLong(DELAY_PROPERTY, 0),
                        Long.getLong(JITTER_PROPERTY, 0),
                        Double.parseDouble(System.getProperty(LOSS_PROPERTY, "0")));
            } catch (IllegalArgumentException e) {
                log.warn("Ignoring the simulated link settings: {}", e.getMessage());
                return PERFECT;
            }
        }

        /**
         * Whether the link is anything but perfect.
         *
         * @return True if messages are held or lost.
         */
        public boolean isActive() {
            return delayMillis > 0 || jitterMillis > 0 || loss > 0;
        }
    }

    /** The connection messages go on to. */
    private final Connection<M> inner;

    /** Whether a message must arrive. */
    private final Predicate<? super M> reliable;

    /** How bad the link is. */
    private final Settings settings;

    /**
     * A message on its way.
     *
     * @param <M> The game's messages.
     * @param message The message.
     * @param due When it arrives, from {@link System#nanoTime()}.
     * @param order Breaks ties in the order messages were sent, keeping reliable order.
     */
    private record InFlight<M>(M message, long due, long order) implements Delayed {
        @Override
        public long getDelay(@NonNull TimeUnit unit) {
            return unit.convert(due - System.nanoTime(), TimeUnit.NANOSECONDS);
        }

        @Override
        public int compareTo(@NonNull Delayed other) {
            final InFlight<?> that = (InFlight<?>) other;
            if (due != that.due) {
                return due - that.due < 0 ? -1 : 1;
            }
            return Long.compare(order, that.order);
        }
    }

    /** Messages on their way, soonest first. */
    private final DelayQueue<InFlight<M>> inFlight = new DelayQueue<>();

    /** Hands messages on as they come due. */
    private final Thread delivery;

    /** The next order number. Guarded by {@link #lock}. */
    private long nextOrder;

    /** Guards {@link #random}, {@link #lastReliableNanos} and {@link #nextOrder}. */
    private final ReentrantLock lock = new ReentrantLock();

    /** Decides delays and losses. */
    private final SplittableRandom random;

    /** When the last reliable message is due, so later ones never overtake it. */
    private long lastReliableNanos = Long.MIN_VALUE;

    /** Messages sent through the link. */
    private final AtomicLong sent = new AtomicLong();

    /** Messages lost on the way. */
    private final AtomicLong lost = new AtomicLong();

    /**
     * A link.
     *
     * @param inner The connection messages go on to.
     * @param reliable Whether a message must arrive.
     * @param settings How bad the link is.
     * @param seed Seeds the delays and losses, so a test can repeat them.
     */
    public SimulatedLink(
            @NonNull Connection<M> inner,
            @NonNull Predicate<? super M> reliable,
            @NonNull Settings settings,
            long seed) {
        this.inner = inner;
        this.reliable = reliable;
        this.settings = settings;
        random = new SplittableRandom(seed);
        delivery = new Thread(this::deliverAll, "Simulated link");
        delivery.setDaemon(true);
        delivery.start();
    }

    @Override
    public void connect() {
        inner.connect();
    }

    @Override
    public void disconnect() {
        delivery.interrupt();
        inFlight.clear();
        inner.disconnect();
    }

    @Override
    public boolean isLocal() {
        return inner.isLocal();
    }

    @Override
    public void receive(@NonNull M message) {
        inner.receive(message);
    }

    @Override
    public void send(@NonNull M message) {
        sent.incrementAndGet();
        final boolean mustArrive = reliable.test(message);
        final long now = System.nanoTime();
        lock.lock();
        try {
            if (!mustArrive && random.nextDouble() < settings.loss()) {
                lost.incrementAndGet();
                return;
            }
            final long jitter =
                    settings.jitterMillis() == 0
                            ? 0
                            : random.nextLong(
                                    TimeUnit.MILLISECONDS.toNanos(settings.jitterMillis()) + 1);
            long at = now + TimeUnit.MILLISECONDS.toNanos(settings.delayMillis()) + jitter;
            if (mustArrive) {
                if (lastReliableNanos != Long.MIN_VALUE && at - lastReliableNanos < 0) {
                    at = lastReliableNanos;
                }
                lastReliableNanos = at;
            }
            if (delivery.isAlive()) {
                inFlight.add(new InFlight<>(message, at, nextOrder++));
            }
        } finally {
            lock.unlock();
        }
    }

    /** Hand messages on as they come due, until disconnected. */
    private void deliverAll() {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                deliver(inFlight.take().message());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Pass a message on, keeping the delivery thread alive if the receiver throws.
     *
     * @param message The message.
     */
    private void deliver(M message) {
        try {
            inner.send(message);
        } catch (RuntimeException e) {
            log.warn(
                    "Delivering {} over a simulated link failed",
                    message.getClass().getSimpleName(),
                    e);
        }
    }

    /**
     * How many messages were sent through the link.
     *
     * @return The count.
     */
    public long getSent() {
        return sent.get();
    }

    /**
     * How many messages the link lost.
     *
     * @return The count.
     */
    public long getLost() {
        return lost.get();
    }
}
