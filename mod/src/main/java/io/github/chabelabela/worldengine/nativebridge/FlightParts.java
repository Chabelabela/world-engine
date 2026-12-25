package io.github.chabelabela.worldengine.nativebridge;

/**
 * What a ship has to fly with, all in its frame, for {@link NativeCore.PhysicsWorld#setShipParts}: engines and gas jets,
 * which draw from the {@link ShipTank tanks} with their number, wings, parachutes and legs.
 */
public final class FlightParts {
    /** Most parts a ship may have here; keep equal to {@code we_physics::MAX_SHIP_PARTS}. */
    public static final int MOST = 4096;
    /** For engines and jets that need no tanks. */
    public static final int ENDLESS = -1;

    private final Records engines = new Records(11);
    private final Records jets = new Records(6);
    private final Records surfaces = new Records(8);
    private final Records chutes = new Records(5);
    private final Records legs = new Records(13);

    private void requireRoom() {
        if (size() == MOST) {
            throw new IllegalStateException("A ship flies with at most " + MOST + " parts");
        }
    }

    /**
     * An engine at (x, y, z) that pushes the ship by (fx, fy, fz) newtons at full power in a vacuum, by the share {@code
     * dense} of that at sea level, and burns {@code flow} kg/s. It can {@code swivel} so many radians to steer, and runs
     * at {@code power}, 0 to 1.
     */
    public FlightParts engine(double x, double y, double z, double fx, double fy, double fz, double dense, double flow,
            double swivel, double power, int tanks) {
        requireRoom();
        engines.add(x, y, z, fx, fy, fz, dense, flow, swivel, power, tanks);
        return this;
    }

    /** Gas jets at (x, y, z) that push any way by up to {@code push} newtons, for {@code flow} kg/s. */
    public FlightParts jet(double x, double y, double z, double push, double flow, int tanks) {
        requireRoom();
        jets.add(x, y, z, push, flow, tanks);
        return this;
    }

    /** A plate of {@code area} m² across the unit vector (nx, ny, nz), which {@code turns} up to so many radians. */
    public FlightParts surface(double x, double y, double z, double nx, double ny, double nz, double area,
            double turns) {
        requireRoom();
        surfaces.add(x, y, z, nx, ny, nz, area, turns);
        return this;
    }

    /** A parachute that is out, of {@code area} m², with lines that hold {@code most} newtons. */
    public FlightParts chute(double x, double y, double z, double area, double most) {
        requireRoom();
        chutes.add(x, y, z, area, most);
        return this;
    }

    /**
     * A leg that is out: it stands out along the unit vector (wx, wy, wz) for {@code length} metres, gives way by {@code
     * stroke} of them and holds {@code most} newtons. With a wheel, that rolls along the unit vector (rx, ry, rz) and is
     * braked by {@code brake}, 0 to 1; with a foot, those are 0.
     */
    public FlightParts leg(double x, double y, double z, double wx, double wy, double wz, double length, double stroke,
            double most, double rx, double ry, double rz, double brake) {
        requireRoom();
        legs.add(x, y, z, wx, wy, wz, length, stroke, most, rx, ry, rz, brake);
        return this;
    }

    public int size() {
        return engines.count() + jets.count() + surfaces.count() + chutes.count() + legs.count();
    }

    /** How many engines, jets, surfaces, parachutes and legs there are. */
    int[] counts() {
        return new int[] {engines.count(), jets.count(), surfaces.count(), chutes.count(), legs.count()};
    }

    /** All of them, in that order. */
    double[] values() {
        return Records.all(engines, jets, surfaces, chutes, legs);
    }
}
