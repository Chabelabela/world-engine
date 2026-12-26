package io.github.chabelabela.worldengine.nativebridge;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_DOUBLE;
import static java.lang.foreign.ValueLayout.JAVA_INT;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The celestial bodies, orbits about them, and the way between a planet's surface frame and space (M3): the core's
 * {@code bodies.rs}. Stateless and thread-safe. Get it from {@link NativeCore#orbits}.
 */
public final class NativeOrbits {
    private final MethodHandle bodyNameFn;
    private final MethodHandle bodyFn;
    private final MethodHandle bodyStateFn;
    private final MethodHandle propagateFn;
    private final MethodHandle conicFn;
    private final MethodHandle nextCrossingFn;
    private final MethodHandle toSpaceFn;
    private final MethodHandle toSurfaceFn;
    private final List<Body> bodies;

    NativeOrbits(SymbolLookup lib) {
        MethodHandle bodyCountFn = NativeCore.handle(lib, "we_body_count", FunctionDescriptor.of(JAVA_INT));
        bodyNameFn = NativeCore.handle(lib, "we_body_name",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT));
        bodyFn = NativeCore.handle(lib, "we_body", FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS));
        bodyStateFn = NativeCore.handle(lib, "we_body_state",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_DOUBLE, ADDRESS));
        propagateFn = NativeCore.handle(lib, "we_orbit_propagate",
                FunctionDescriptor.of(JAVA_INT, JAVA_DOUBLE, ADDRESS, JAVA_DOUBLE, ADDRESS));
        conicFn = NativeCore.handle(lib, "we_orbit_conic",
                FunctionDescriptor.of(JAVA_INT, JAVA_DOUBLE, ADDRESS, ADDRESS));
        nextCrossingFn = NativeCore.handle(lib, "we_orbit_next_crossing",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, JAVA_DOUBLE, ADDRESS));
        toSpaceFn = NativeCore.handle(lib, "we_surface_to_space",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_DOUBLE, JAVA_DOUBLE, JAVA_DOUBLE, ADDRESS,
                        ADDRESS, ADDRESS));
        toSurfaceFn = NativeCore.handle(lib, "we_space_to_surface",
                FunctionDescriptor.of(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        try {
            int count = (int) bodyCountFn.invokeExact();
            NativeCore.check(count, "we_body_count");
            List<Body> all = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                all.add(readBody(i));
            }
            bodies = List.copyOf(all);
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    private Body readBody(int index) throws Throwable {
        try (Arena arena = Arena.ofConfined()) {
            int length = (int) bodyNameFn.invokeExact(index, MemorySegment.NULL, 0);
            NativeCore.check(length, "we_body_name");
            MemorySegment name = arena.allocate(Math.max(length, 1));
            NativeCore.check((int) bodyNameFn.invokeExact(index, name, length), "we_body_name");
            MemorySegment out = arena.allocate(JAVA_DOUBLE, 7);
            NativeCore.check((int) bodyFn.invokeExact(index, out), "we_body");
            double[] b = out.toArray(JAVA_DOUBLE);
            return new Body(index, new String(name.asSlice(0, length).toArray(JAVA_BYTE), StandardCharsets.UTF_8),
                    (int) b[0], b[1], b[2], b[3], (int) b[4], b[5], b[6]);
        }
    }

    /** All bodies, by index, parents before what goes round them. */
    public List<Body> bodies() {
        return bodies;
    }

    /** The body with this index. */
    public Body body(int index) {
        return bodies.get(index);
    }

    /** Where body {@code index} is about its parent when the planets' clock says {@code planets} (seconds). */
    public SpaceState bodyState(int index, double planets) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, 6);
            NativeCore.check((int) bodyStateFn.invokeExact(index, planets, out), "we_body_state");
            return SpaceState.fromArray(out.toArray(JAVA_DOUBLE));
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /**
     * Where the middle of body {@code index} is from that of the one all others go round (x, y, z) when the planets'
     * clock says {@code planets}.
     */
    public double[] centre(int index, double planets) {
        double[] centre = new double[3];
        for (int b = index; body(b).parent() >= 0; b = body(b).parent()) {
            SpaceState at = bodyState(b, planets);
            centre[0] += at.x();
            centre[1] += at.y();
            centre[2] += at.z();
        }
        return centre;
    }

    /** Where something is that has coasted from {@code from} about {@code body} for {@code seconds}, or back. */
    public SpaceState propagate(int body, SpaceState from, double seconds) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment state = arena.allocateFrom(JAVA_DOUBLE, from.toArray());
            NativeCore.check((int) propagateFn.invokeExact(body(body).mu(), state, seconds, state),
                    "we_orbit_propagate");
            return SpaceState.fromArray(state.toArray(JAVA_DOUBLE));
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /** The path something at {@code from} about {@code body} coasts on. */
    public Conic conic(int body, SpaceState from) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, Conic.LENGTH);
            NativeCore.check((int) conicFn.invokeExact(body(body).mu(),
                    arena.allocateFrom(JAVA_DOUBLE, from.toArray()), out), "we_orbit_conic");
            return Conic.fromArray(out.toArray(JAVA_DOUBLE));
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /**
     * When something that coasts from {@code from} about {@code body} at {@code now} next gets into another sphere of
     * influence, looking at most {@code horizon} seconds ahead.
     */
    public SphereCrossing nextCrossing(int body, SpaceState from, SpaceClock now, double horizon) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, 3);
            NativeCore.check((int) nextCrossingFn.invokeExact(body, arena.allocateFrom(JAVA_DOUBLE, from.toArray()),
                    arena.allocateFrom(JAVA_DOUBLE, now.toArray()), horizon, out), "we_orbit_next_crossing");
            double[] r = out.toArray(JAVA_DOUBLE);
            return new SphereCrossing(r[0], (int) r[1], r[2]);
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /** How something is in space at {@code now} that is over a point of {@code body}'s surface and moves as said. */
    public InSpace toSpace(int body, OverGround at, SpaceClock now) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, 10);
            NativeCore.check((int) toSpaceFn.invokeExact(body, at.face(), at.x(), at.altitude(), at.z(),
                    arena.allocateFrom(JAVA_DOUBLE, at.vx(), at.vy(), at.vz()),
                    arena.allocateFrom(JAVA_DOUBLE, now.toArray()), out), "we_surface_to_space");
            double[] r = out.toArray(JAVA_DOUBLE);
            return new InSpace(SpaceState.fromArray(r), r[6], r[7], r[8], r[9]);
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }

    /** Which point of {@code body}'s surface something at {@code from} about it is over at {@code now}. */
    public OverGround toSurface(int body, SpaceState from, SpaceClock now) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_DOUBLE, 7);
            NativeCore.check((int) toSurfaceFn.invokeExact(body, arena.allocateFrom(JAVA_DOUBLE, from.toArray()),
                    arena.allocateFrom(JAVA_DOUBLE, now.toArray()), out), "we_space_to_surface");
            double[] r = out.toArray(JAVA_DOUBLE);
            return new OverGround((int) r[0], r[1], r[2], r[3], r[4], r[5], r[6]);
        } catch (Throwable t) {
            throw NativeCore.wrap(t);
        }
    }
}
