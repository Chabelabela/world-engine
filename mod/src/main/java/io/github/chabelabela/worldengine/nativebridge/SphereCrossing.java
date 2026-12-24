package io.github.chabelabela.worldengine.nativebridge;

/**
 * When something that coasts gets into another body's sphere of influence: after so many seconds, into that of the body
 * {@code into}. If it doesn't within the {@code looked} seconds that were looked ahead, {@code after} is infinite and
 * {@code into} -1.
 */
public record SphereCrossing(double after, int into, double looked) {
}
