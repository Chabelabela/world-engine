package io.github.chabelabela.worldengine.ship;

import io.github.chabelabela.worldengine.nativebridge.Matter;
import net.minecraft.world.level.block.state.BlockState;

/** What blocks are made of, as far as ships go: how dense they are, and how much heat and pull they stand. */
public final class BlockMatter {
    /** kg/m³. */
    static final BlockTable.Kind DENSITY = new BlockTable.Kind("density", 0.001, 1_000_000, 1_000);
    /** How hot a block's skin may get, in kelvin, before air burns it away. */
    static final BlockTable.Kind LIMIT = new BlockTable.Kind("limit", 300, 10_000, 1_500);
    /** How hard a full block may be pulled at before it tears, in MPa. */
    static final BlockTable.Kind STRENGTH = new BlockTable.Kind("strength", 0.001, 1_000_000, 5);
    /** The volume, in m³, of a block that doesn't collide (a torch, a flower), so that it still weighs something. */
    public static final double MIN_VOLUME = 0.01;

    private static final BlockProperty DENSITIES = new BlockProperty("block_densities", DENSITY);
    private static final BlockProperty LIMITS = new BlockProperty("block_heat", LIMIT);
    private static final BlockProperty STRENGTHS = new BlockProperty("block_strength", STRENGTH);

    private BlockMatter() {
    }

    /** Reads the tables on every datapack (re)load. Call once, from the mod initializer. */
    public static void register() {
        DENSITIES.register();
        LIMITS.register();
        STRENGTHS.register();
    }

    /** The mass in kilograms of {@code state} filling {@code volume} m³ ({@link #MIN_VOLUME} at least). */
    public static double mass(BlockState state, double volume) {
        return DENSITIES.of(state) * Math.max(volume, MIN_VOLUME);
    }

    /** How hot the skin of {@code state}'s block may get, in kelvin. */
    public static double limit(BlockState state) {
        return LIMITS.of(state);
    }

    /** How hard a full block of {@code state} may be pulled at before it tears, in pascals. */
    public static double strength(BlockState state) {
        return 1e6 * STRENGTHS.of(state);
    }

    /** What {@code state} is, filling {@code volume} m³. */
    public static Matter of(BlockState state, double volume) {
        return new Matter(mass(state, volume), limit(state), strength(state));
    }

    /** True if two blocks of the same shape make no difference to a ship. */
    static boolean same(BlockState a, BlockState b) {
        return of(a, 1).equals(of(b, 1));
    }
}
