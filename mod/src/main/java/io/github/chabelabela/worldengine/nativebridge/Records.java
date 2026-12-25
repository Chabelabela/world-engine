package io.github.chabelabela.worldengine.nativebridge;

import java.util.Arrays;

/** Records of one kind for the core, {@code width} numbers each. */
final class Records {
    private final int width;
    private double[] values = new double[0];
    private int count;

    Records(int width) {
        this.width = width;
    }

    void add(double... record) {
        if (record.length != width) {
            throw new IllegalArgumentException(width + " numbers, not " + record.length);
        }
        if (width * (count + 1) > values.length) {
            values = Arrays.copyOf(values, Math.max(4 * width, 2 * values.length));
        }
        System.arraycopy(record, 0, values, width * count++, width);
    }

    int count() {
        return count;
    }

    /** All the numbers of {@code kinds}, one kind after the other. */
    static double[] all(Records... kinds) {
        int length = 0;
        for (Records kind : kinds) {
            length += kind.width * kind.count;
        }
        double[] all = new double[length];
        int at = 0;
        for (Records kind : kinds) {
            System.arraycopy(kind.values, 0, all, at, kind.width * kind.count);
            at += kind.width * kind.count;
        }
        return all;
    }
}
