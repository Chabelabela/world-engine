package io.github.chabelabela.worldengine.nativebridge;

/**
 * A celestial body: its {@code index}, its {@code name}, the index of the body it goes round (-1 for none), its
 * gravitational parameter {@code mu} (m³/s²), {@code radius} (m) and the radius of its sphere of influence (m, infinite
 * for one that goes round none); then the blocks across a face of its surface, the seconds it takes to turn once, and
 * the angle (rad) it has turned by when the planets' clock is 0.
 */
public record Body(int index, String name, int parent, double mu, double radius, double influence, int cells,
        double day, double phase) {
}
