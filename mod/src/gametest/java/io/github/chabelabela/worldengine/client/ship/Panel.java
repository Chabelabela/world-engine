package io.github.chabelabela.worldengine.client.ship;

import io.github.chabelabela.worldengine.content.ParachuteBlock.Canopy;
import io.github.chabelabela.worldengine.ship.fly.StagePlan;
import io.github.chabelabela.worldengine.ship.sync.ShipPayloads;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * What the pilot reads from the panel, as numbers, for tests that fly by them: {@code height} is that of the ship's lowest
 * point above the ground below its middle, or NaN if that isn't loaded; {@code hottest} its hottest skin, in kelvin, and
 * {@code strain} how near the worst-placed block is to burning, 1 being that; {@code push} what the engines that are lit
 * push with in a vacuum, in newtons; {@code begins} when to begin the planned burn, in seconds, and {@code left} what
 * there is still to do of it, in m/s, both NaN if there is none.
 */
public record Panel(double throttle, List<StagePlan.Stage> stages, int drops, double mass, double push, double height,
        Vec3 velocity, double hottest, double strain, int open, double begins, double left) {
    /** Null if the player flies no ship. */
    public static Panel read() {
        ClientShip ship = PilotSeat.ship();
        if (ship == null) {
            return null;
        }
        double push = ship.parts.lit().stream().mapToDouble(t -> t.engine().push).sum();
        ShipPayloads.Slipstream air = ship.air.told();
        PlannedBurn.State burn = PlannedBurn.state();
        return new Panel(ship.throttle(), ship.stages(), ship.parts.stages().left(), ship.mass(), push, height(ship),
                ship.velocity(), air == null ? 0 : 10 * air.hottest(), air == null ? 0 : air.strain() / 100.0,
                ship.parts.parachutes(Canopy.OPEN), burn == null ? Double.NaN : burn.begins(),
                burn == null ? Double.NaN : burn.left());
    }

    private static double height(ClientShip ship) {
        var level = Minecraft.getInstance().level;
        double[] box = ship.worldBox(ship.track.at(1));
        int x = Mth.floor((box[0] + box[3]) / 2);
        int z = Mth.floor((box[2] + box[5]) / 2);
        return !level.getChunkSource().hasChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                ? Double.NaN : box[1] - level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
    }
}
