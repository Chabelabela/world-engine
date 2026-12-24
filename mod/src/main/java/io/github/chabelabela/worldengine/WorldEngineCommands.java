package io.github.chabelabela.worldengine;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.chabelabela.worldengine.level.LocalSkies;
import io.github.chabelabela.worldengine.level.PlanetTerrain;
import io.github.chabelabela.worldengine.level.UniverseChunkGenerator;
import io.github.chabelabela.worldengine.nativebridge.Body;
import io.github.chabelabela.worldengine.nativebridge.NativeOrbits;
import io.github.chabelabela.worldengine.nativebridge.ShipMass;
import io.github.chabelabela.worldengine.nativebridge.ShipMotion;
import io.github.chabelabela.worldengine.nativebridge.ShipState;
import io.github.chabelabela.worldengine.nativebridge.SpaceState;
import io.github.chabelabela.worldengine.nativebridge.TerrainColumns;
import io.github.chabelabela.worldengine.planet.FaceCell;
import io.github.chabelabela.worldengine.planet.LocalTime;
import io.github.chabelabela.worldengine.planet.PlanetFace;
import io.github.chabelabela.worldengine.planet.PlanetHit;
import io.github.chabelabela.worldengine.planet.PlanetSpec;
import io.github.chabelabela.worldengine.planet.Planets;
import io.github.chabelabela.worldengine.planet.SeamBand;
import io.github.chabelabela.worldengine.ship.ShipAssembly;
import io.github.chabelabela.worldengine.ship.ShipHost;
import io.github.chabelabela.worldengine.ship.ShipRecord;
import java.util.Locale;
import java.util.Set;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** The {@code /worldengine} debug commands. Game masters (operator level 2) only. */
final class WorldEngineCommands {
    private static final int HOME_CELLS = Planets.HOME.cells();

    private WorldEngineCommands() {
    }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("worldengine")
                .requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER))
                .then(Commands.literal("bodies").executes(context -> bodies(context.getSource())))
                .then(Commands.literal("where").executes(context -> where(context.getSource())))
                .then(Commands.literal("goto")
                        .then(Commands.argument("planet", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                        Planets.ALL.stream().map(PlanetSpec::name), builder))
                                .executes(context -> goTo(
                                        context.getSource(), StringArgumentType.getString(context, "planet")))))
                .then(Commands.literal("terrain")
                        .then(Commands.argument("face", IntegerArgumentType.integer(0, 5))
                                .then(Commands.argument("x", IntegerArgumentType.integer(0, HOME_CELLS - 1))
                                        .then(Commands.argument("z", IntegerArgumentType.integer(0, HOME_CELLS - 1))
                                                .executes(context -> terrain(
                                                        context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "face"),
                                                        IntegerArgumentType.getInteger(context, "x"),
                                                        IntegerArgumentType.getInteger(context, "z")))))))
                .then(Commands.literal("ship")
                        .then(Commands.literal("assemble")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(WorldEngineCommands::shipAssemble)))
                        .then(Commands.literal("list").executes(context -> shipList(context.getSource())))
                        .then(Commands.literal("info")
                                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                        .executes(context -> shipInfo(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "id")))))
                        .then(Commands.literal("velocity")
                                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                        .then(Commands.argument("vx", DoubleArgumentType.doubleArg(-150, 150))
                                                .then(Commands.argument("vy", DoubleArgumentType.doubleArg(-150, 150))
                                                        .then(Commands.argument("vz",
                                                                DoubleArgumentType.doubleArg(-150, 150))
                                                                .executes(context -> shipVelocity(context.getSource(),
                                                                        IntegerArgumentType.getInteger(context, "id"),
                                                                        DoubleArgumentType.getDouble(context, "vx"),
                                                                        DoubleArgumentType.getDouble(context, "vy"),
                                                                        DoubleArgumentType.getDouble(context,
                                                                                "vz"))))))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", IntegerArgumentType.integer(1))
                                        .executes(context -> shipRemove(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "id")))))));
    }

    /** The universe level's ship host, or null after telling the source why there is none. */
    private static ShipHost shipHost(CommandSourceStack source) {
        ShipHost host = ShipHost.of(source.getServer().overworld());
        if (host == null) {
            source.sendFailure(Component.literal("Ships need a World Engine world, with its native core loaded"));
        }
        return host;
    }

    /** Assembles the structure at {@code pos} into a ship, as using a Ship Core there would. */
    private static int shipAssemble(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        BlockPos pos = BlockPosArgument.getLoadedBlockPos(context, host.level(), "pos");
        ShipAssembly.Result result = ShipAssembly.assemble(host, pos);
        if (!result.ok()) {
            source.sendFailure(Component.literal(result.error()));
            return 0;
        }
        reply(source, String.format(Locale.ROOT, "Ship %d assembled: %,d blocks", result.ship().id(),
                result.ship().blockCount()));
        return result.ship().id();
    }

    /** One line per ship: where it is, and how fast it goes. */
    private static int shipList(CommandSourceStack source) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        if (host.ships().all().isEmpty()) {
            reply(source, "No ships");
        }
        for (ShipRecord ship : host.ships().all()) {
            ShipMotion m = ship.motion();
            ShipState state = host.latest(ship.id());
            reply(source, String.format(Locale.ROOT, "Ship %d: %,d blocks at (%.1f, %.1f, %.1f), %.1f m/s%s",
                    ship.id(), ship.blockCount(), m.x(), m.y(), m.z(), Math.sqrt(m.vx() * m.vx() + m.vy() * m.vy()
                            + m.vz() * m.vz()), state != null && state.sleeping() ? ", at rest" : ""));
        }
        return host.ships().all().size();
    }

    /** Ship {@code id}'s mass, centre of mass, motion and plot. */
    private static int shipInfo(CommandSourceStack source, int id) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        ShipRecord ship = host.ships().get(id);
        if (ship == null) {
            source.sendFailure(Component.literal("No ship " + id));
            return 0;
        }
        ShipMotion m = ship.motion();
        ShipMass mass = ship.mass();
        double angle = Math.toDegrees(2 * Math.acos(Math.min(1, Math.abs(m.qw()))));
        reply(source, String.format(Locale.ROOT, "Ship %d: %,d blocks in plot %d; %s", id, ship.blockCount(),
                ship.plot(), mass == null ? "mass not known yet"
                        : String.format(Locale.ROOT, "%,.0f kg, centre of mass (%.2f, %.2f, %.2f) in its frame",
                                mass.mass(), mass.cx(), mass.cy(), mass.cz())));
        double spin = Math.sqrt(m.wx() * m.wx() + m.wy() * m.wy() + m.wz() * m.wz());
        reply(source, String.format(Locale.ROOT, "At (%.2f, %.2f, %.2f), turned %.1f°, moving (%.2f, %.2f, %.2f) m/s, "
                + "spinning %.3f rad/s; gravity %.2f m/s²", m.x(), m.y(), m.z(), angle, m.vx(), m.vy(), m.vz(), spin,
                ShipHost.gravityAt(m.x(), m.y(), m.z())));
        return id;
    }

    /** Gives ship {@code id} a velocity, where it is. */
    private static int shipVelocity(CommandSourceStack source, int id, double vx, double vy, double vz) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        if (!host.setVelocity(id, vx, vy, vz)) {
            source.sendFailure(Component.literal("No ship " + id));
            return 0;
        }
        reply(source, String.format(Locale.ROOT, "Ship %d now moves at (%.1f, %.1f, %.1f) m/s", id, vx, vy, vz));
        return id;
    }

    /** Removes ship {@code id}: its blocks are gone. */
    private static int shipRemove(CommandSourceStack source, int id) {
        ShipHost host = shipHost(source);
        if (host == null) {
            return 0;
        }
        if (!host.remove(id)) {
            source.sendFailure(Component.literal("No ship " + id));
            return 0;
        }
        reply(source, "Ship " + id + " removed");
        return id;
    }

    /** Which planet, face and cell the executor stands on, and that column's terrain. */
    private static int where(CommandSourceStack source) {
        Vec3 position = source.getPosition();
        int x = Mth.floor(position.x());
        int z = Mth.floor(position.z());
        PlanetHit hit = Planets.at(x, z);
        if (hit == null) {
            SeamBand band = WorldEngineMod.core() == null ? null : PlanetTerrain.bands().at(x, z);
            if (band == null) {
                reply(source, String.format(Locale.ROOT, "(%d, %d): empty space", x, z));
            } else {
                int[] twin = band.twinBlock(x, z);
                reply(source, String.format(Locale.ROOT,
                        "(%d, %d): %s, the band beyond %s's %s edge, %.0f blocks deep, copying %s at (%d, %d)%s",
                        x, z, band.planet().name(), band.face(), band.side().name().toLowerCase(Locale.ROOT),
                        Math.floor(band.depth(x + 0.5, z + 0.5)), band.twinFace(), twin[0], twin[1],
                        localTime(source, position)));
            }
            return Command.SINGLE_SUCCESS;
        }
        if (!coreLoaded(source)) {
            return 0;
        }
        TerrainColumns column = PlanetTerrain.column(hit, source.getLevel().getSeed());
        FaceCell cell = hit.cell();
        String note = source.getServer().overworld().getChunkSource().getGenerator() instanceof UniverseChunkGenerator
                ? "" : " (layout only: this world isn't a World Engine universe)";
        reply(source, String.format(Locale.ROOT, "(%d, %d): %s, face %s, cell (%d, %d), %d m, %s%s%s",
                x, z, hit.planet().name(), cell.face(), cell.x(), cell.z(), column.height(0, 0), column.biome(0, 0),
                localTime(source, position), note));
        return Command.SINGLE_SUCCESS;
    }

    /**
     * ", local time 14:30 at 12.3° N 45.6° E" for a position on a planet or in a band; "" elsewhere (M1f). In a band,
     * the twin's place.
     */
    private static String localTime(CommandSourceStack source, Vec3 position) {
        LocalSkies.Place place = LocalSkies.at(position.x(), position.z());
        if (place == null) {
            return "";
        }
        long ticks = place.planet().localTicks(source.getLevel().getDefaultClockTime(), place.sky().longitude());
        double latitude = Math.toDegrees(place.sky().latitude());
        double longitude = Math.toDegrees(place.sky().longitude());
        return String.format(Locale.ROOT, ", local time %s at %.1f° %s %.1f° %s", LocalTime.format(ticks),
                Math.abs(latitude), latitude >= 0 ? "N" : "S", Math.abs(longitude), longitude >= 0 ? "E" : "W");
    }

    /** Teleports the player to dry land near {@code name}'s E1 centre. */
    private static int goTo(CommandSourceStack source, String name) throws CommandSyntaxException {
        PlanetSpec planet = Planets.byName(name);
        if (planet == null) {
            source.sendFailure(Component.literal("Unknown planet " + name));
            return 0;
        }
        ServerLevel level = source.getServer().overworld();
        if (!(level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator)) {
            source.sendFailure(Component.literal("This world isn't a World Engine universe"));
            return 0;
        }
        ServerPlayer player = source.getPlayerOrException();
        int[] chunk = PlanetTerrain.landChunk(planet, level.getSeed());
        int x = chunk[0] * 16 + 8;
        int z = chunk[1] * 16 + 8;
        level.getChunk(chunk[0], chunk[1]);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        player.teleportTo(level, x + 0.5, y, z + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
        reply(source, String.format(Locale.ROOT, "Sent to %s at (%d, %d, %d)", planet.name(), x, y, z));
        return Command.SINGLE_SUCCESS;
    }

    /** The home planet's terrain at cell (x, z) of a face, for this world's seed. */
    private static int terrain(CommandSourceStack source, int face, int x, int z) {
        if (!coreLoaded(source)) {
            return 0;
        }
        PlanetHit hit = new PlanetHit(Planets.HOME, new FaceCell(PlanetFace.fromId(face), x, z));
        TerrainColumns column = PlanetTerrain.column(hit, source.getLevel().getSeed());
        reply(source, String.format(Locale.ROOT, "home, face %s, cell (%d, %d): %d m, %s",
                PlanetFace.fromId(face), x, z, column.height(0, 0), column.biome(0, 0)));
        return Command.SINGLE_SUCCESS;
    }

    private static int bodies(CommandSourceStack source) {
        if (!coreLoaded(source)) {
            return 0;
        }
        NativeOrbits orbits = WorldEngineMod.core().orbits();
        double planets = source.getLevel().getDefaultClockTime() / 20.0;
        for (Body body : orbits.bodies()) {
            SpaceState at = orbits.bodyState(body.index(), planets);
            reply(source, body.parent() < 0
                    ? String.format(Locale.ROOT, "%s: radius %.0f m", body.name(), body.radius())
                    : String.format(Locale.ROOT, "%s: radius %.0f m, %.0f m from %s at (%.0f, %.0f, %.0f), %.1f m/s",
                            body.name(), body.radius(), at.distance(), orbits.body(body.parent()).name(), at.x(), at.y(),
                            at.z(), at.speed()));
        }
        return Command.SINGLE_SUCCESS;
    }

    private static boolean coreLoaded(CommandSourceStack source) {
        if (WorldEngineMod.core() == null) {
            source.sendFailure(Component.literal("World Engine core failed to load (see the game log)"));
            return false;
        }
        return true;
    }

    private static void reply(CommandSourceStack source, String line) {
        source.sendSuccess(() -> Component.literal(line), false);
    }
}
