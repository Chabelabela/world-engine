package io.github.chabelabela.worldengine.physics;

import io.github.chabelabela.worldengine.nativebridge.NativeCore;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Runs a native physics world on a thread of its own, so the server thread never waits on it.
 *
 * <p>The server thread queues commands ({@link #submit}) and, once per server tick, {@link #tick()}: three physics
 * steps of 1/60 s, after which the ships' states are published. It reads the last published states with
 * {@link #latest()}, which never blocks: usually the previous tick's. Commands and ticks run in the order they were
 * queued.
 *
 * <p>If a command or a tick throws, the world stops: later commands and ticks are skipped, {@link #latest()} keeps
 * the last good states, and {@link #failure()} returns what was thrown, so the host can report it instead of
 * crashing the server. {@link #inline} runs everything on the calling thread instead, for deterministic tests.
 */
public final class PhysicsThread implements AutoCloseable {
    /** Physics steps per 20 Hz server tick. */
    public static final int STEPS_PER_TICK = 3;
    public static final String THREAD_NAME = "World Engine physics";

    private final NativeCore.PhysicsWorld world;
    private final ExecutorService executor;
    /** What an {@link #untimely} world hasn't done yet, or null. */
    private final Deque<Runnable> waiting;
    private volatile PhysicsSnapshot latest = PhysicsSnapshot.EMPTY;
    private volatile Throwable failure;
    private final AtomicInteger pendingTicks = new AtomicInteger();
    private long ticks; // only touched by queued tasks
    private long queuedTicks; // only touched by the owning thread
    private boolean closed; // only touched by the owning thread

    private PhysicsThread(NativeCore.PhysicsWorld world, ExecutorService executor, Deque<Runnable> waiting) {
        this.world = world;
        this.executor = executor;
        this.waiting = waiting;
    }

    /** A new, empty physics world on its own daemon thread. */
    public static PhysicsThread start(NativeCore core) {
        ExecutorService executor = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, THREAD_NAME);
            thread.setDaemon(true);
            return thread;
        });
        return new PhysicsThread(core.newPhysicsWorld(), executor, null);
    }

    /** A new, empty physics world whose commands and ticks run at once, on the calling thread. */
    public static PhysicsThread inline(NativeCore core) {
        return new PhysicsThread(core.newPhysicsWorld(), null, null);
    }

    /**
     * For tests: as {@link #inline}, but all that is queued runs right after somebody has looked at {@link #latest()}.
     * A thread of its own does that when it is least convenient, and only now and then.
     */
    public static PhysicsThread untimely(NativeCore core) {
        return new PhysicsThread(core.newPhysicsWorld(), null, new ArrayDeque<>());
    }

    /** Queues {@code command} to run on the physics thread with the world. */
    public void submit(Consumer<NativeCore.PhysicsWorld> command) {
        queue(() -> command.accept(world), true);
    }

    /** Queues one server tick: {@link #STEPS_PER_TICK} steps, then publishes the ships' states. */
    public void tick() {
        tick(1);
    }

    /** As {@link #tick()}, with the clocks and the ships in orbit {@code warp} times as fast. */
    public void tick(double warp) {
        tick(warp, (world, ships) -> { });
    }

    /** As {@link #tick(double)}, and then has {@code after} look at the ships' states, on the physics thread. */
    public void tick(double warp, BiConsumer<NativeCore.PhysicsWorld, List<ShipState>> after) {
        pendingTicks.incrementAndGet();
        queuedTicks++;
        queue(() -> {
            try {
                world.advance(STEPS_PER_TICK, warp);
                ticks++;
                latest = new PhysicsSnapshot(ticks, world.clock(), world.ships());
                after.accept(world, latest.ships());
            } finally {
                pendingTicks.decrementAndGet();
            }
        }, true);
    }

    /** Ticks queued but not finished yet; always 0 for {@link #inline} threads. */
    public int pendingTicks() {
        return pendingTicks.get();
    }

    /** All ticks queued so far: what is submitted now runs before any later {@link PhysicsSnapshot#tick}. */
    public long queuedTicks() {
        return queuedTicks;
    }

    /** The ships' states after the last tick that has finished. Never blocks. */
    public PhysicsSnapshot latest() {
        PhysicsSnapshot now = latest;
        catchUp();
        return now;
    }

    private void catchUp() {
        while (waiting != null && !waiting.isEmpty()) {
            waiting.remove().run();
        }
    }

    /** The first thing that was thrown, which stopped the world, or null if it is running. */
    public Throwable failure() {
        return failure;
    }

    /**
     * Waits until everything queued so far has run, for at most {@code timeout}; true if it has. For tests and
     * shutdown only: the server thread must never wait on physics, but for {@link #ask}.
     */
    public boolean awaitIdle(Duration timeout) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        queue(done::countDown, false);
        catchUp();
        return done.await(timeout.toNanos(), TimeUnit.NANOSECONDS);
    }

    /**
     * What {@code question} finds in the world once everything queued so far has run, or null if the world has stopped.
     * The caller waits for that, up to {@link #pendingTicks} ticks' work: only for what happens now and then, and has to
     * be known at once, such as how the pieces go on of a ship that comes apart.
     */
    public <T> T ask(Function<NativeCore.PhysicsWorld, T> question) {
        CompletableFuture<T> answer = new CompletableFuture<>();
        queue(() -> {
            try {
                if (failure == null) {
                    answer.complete(question.apply(world));
                }
            } finally {
                answer.complete(null); // unless it has one
            }
        }, false);
        catchUp();
        return answer.join();
    }

    private void queue(Runnable task, boolean skipIfFailed) {
        if (closed) {
            throw new IllegalStateException("Physics thread closed");
        }
        Runnable guarded = () -> {
            if (skipIfFailed && failure != null) {
                return;
            }
            try {
                task.run();
            } catch (Throwable t) {
                if (failure == null) {
                    failure = t;
                }
            }
        };
        if (waiting != null) {
            waiting.add(guarded);
        } else if (executor == null) {
            guarded.run();
        } else {
            executor.execute(guarded);
        }
    }

    /** Runs what is queued, frees the world and stops the thread. Waits up to 5 seconds. */
    @Override
    public void close() throws InterruptedException {
        if (closed) {
            return;
        }
        queue(world::close, false);
        catchUp();
        closed = true;
        if (executor != null) {
            executor.shutdown();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("The physics thread didn't stop within 5 seconds");
            }
        }
    }
}
