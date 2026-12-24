package io.github.chabelabela.worldengine.ship.sync;

/**
 * A ship's rotation in one long instead of four floats: the "smallest three" encoding. Of a unit quaternion's four
 * components, the largest in size is left out (it follows from the others, and q and -q are the same rotation, so it
 * can be taken positive); the other three lie within ±1/√2 and keep {@link #BITS} bits each. The rotation comes back
 * within 4e-6 radians: two millimetres at the far end of a 512-block ship.
 */
public final class PoseCodec {
    /** Bits per kept component. */
    public static final int BITS = 20;

    private static final long MASK = (1L << BITS) - 1;
    /** The steps a component comes in: an even number, so that 0 is one of them, and an upright ship stays upright. */
    private static final long STEPS = MASK - 1;
    private static final double RANGE = Math.sqrt(0.5);

    private PoseCodec() {
    }

    /** Packs the unit quaternion (x, y, z, w). */
    public static long pack(double x, double y, double z, double w) {
        double[] q = {x, y, z, w};
        double norm = Math.sqrt(x * x + y * y + z * z + w * w);
        if (!(norm > 0)) {
            q = new double[] {0, 0, 0, 1};
            norm = 1;
        }
        int largest = 0;
        for (int i = 1; i < 4; i++) {
            if (Math.abs(q[i]) > Math.abs(q[largest])) {
                largest = i;
            }
        }
        double sign = q[largest] < 0 ? -1 : 1;
        long packed = (long) largest << (3 * BITS);
        int shift = 2 * BITS;
        for (int i = 0; i < 4; i++) {
            if (i != largest) {
                packed |= quantise(sign * q[i] / norm) << shift;
                shift -= BITS;
            }
        }
        return packed;
    }

    /** The unit quaternion (x, y, z, w) that {@code packed} holds. */
    public static double[] unpack(long packed) {
        int largest = (int) (packed >>> (3 * BITS)) & 3;
        double[] q = new double[4];
        double sum = 0;
        int shift = 2 * BITS;
        for (int i = 0; i < 4; i++) {
            if (i != largest) {
                q[i] = dequantise(packed >>> shift & MASK);
                sum += q[i] * q[i];
                shift -= BITS;
            }
        }
        q[largest] = Math.sqrt(Math.max(0, 1 - sum));
        double norm = Math.sqrt(sum + q[largest] * q[largest]);
        for (int i = 0; i < 4; i++) {
            q[i] /= norm;
        }
        return q;
    }

    private static long quantise(double v) {
        double t = (Math.clamp(v, -RANGE, RANGE) / RANGE + 1) / 2;
        return Math.round(t * STEPS);
    }

    private static double dequantise(long bits) {
        return ((double) bits / STEPS * 2 - 1) * RANGE;
    }
}
