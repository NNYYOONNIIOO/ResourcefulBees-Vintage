package local.rb112.r68data.r69;

import com.google.gson.JsonObject;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Independent witnesses sharing the R68 server, reload path and clock. */
public final class R69Systems {
    private interface Tick { void run(int offset) throws Exception; }
    private interface Finish { JsonObject run() throws Exception; }
    private interface Start { Lane run() throws Exception; }

    private static final class Lane {
        final Tick tick;
        final Finish finish;

        Lane(Tick tick, Finish finish) {
            this.tick = tick;
            this.finish = finish;
        }
    }

    private final Map<String, Lane> live = new LinkedHashMap<>();
    private final JsonObject rows = new JsonObject();

    public static void writeFixtures(Path pack) throws Exception {
        R69CentrifugeLane.writeFixtures(pack);
        R69GeneratorLane.writeFixtures(pack);
        R69MutationLane.writeFixtures(pack);
        R69BeekeeperLane.writeFixtures(pack);
        R69FlowHiveLane.writeFixtures(pack);
    }

    public static BlockPos flowHivePos(BlockPos origin) { return origin.add(23, 0, 23); }

    public R69Systems(WorldServer world, EntityPlayerMP player, BlockPos base, Path pack) {
        // Disjoint sites stay within the one private player's loaded chunks.
        start("centrifuge", () -> {
            R69CentrifugeLane lane = new R69CentrifugeLane(world, player, base.add(-26, 0, -24));
            return new Lane(lane::tick, lane::evidence);
        });
        start("generator", () -> {
            R69GeneratorLane lane = new R69GeneratorLane(world, player, base.add(26, 0, -24));
            return new Lane(lane::tick, lane::evidence);
        });
        start("courier", () -> {
            R69CourierLane lane = new R69CourierLane(world, player, base.add(-28, 0, 0));
            return new Lane(lane::tick, lane::evidence);
        });
        start("trait", () -> {
            R69TraitLane lane = new R69TraitLane(world, player, base.add(28, 0, 0));
            return new Lane(lane::tick, lane::evidence);
        });
        start("mutation", () -> {
            R69MutationLane lane = new R69MutationLane(world, player, base);
            return new Lane(lane::tick, lane::evidence);
        });
        start("beekeeper", () -> {
            R69BeekeeperLane lane = new R69BeekeeperLane(world, player, base.add(-23, 0, 23), pack);
            return new Lane(lane::tick, lane::evidence);
        });
        start("flow_hive", () -> {
            R69FlowHiveLane lane = new R69FlowHiveLane(world, player, flowHivePos(base), pack);
            return new Lane(lane::tick, lane::evidence);
        });
        start("worldgen", () -> {
            R69WorldgenLane lane = new R69WorldgenLane(world, player, base.add(0, 0, -29));
            return new Lane(lane::tick, lane::evidence);
        });
    }

    private void start(String name, Start start) {
        try {
            live.put(name, start.run());
        } catch (Exception | LinkageError | AssertionError error) {
            failed(name, 0, error);
        }
    }

    public void tick(int offset) {
        live.forEach((name, lane) -> {
            if (rows.has(name)) return;
            try {
                lane.tick.run(offset);
            } catch (Exception | LinkageError | AssertionError error) {
                failed(name, offset, error);
            }
        });
    }

    public JsonObject finish(int offset) {
        live.forEach((name, lane) -> {
            if (rows.has(name)) return;
            try {
                JsonObject row = new JsonObject();
                row.addProperty("status", "PASS");
                row.add("evidence", lane.finish.run());
                rows.add(name, row);
            } catch (Exception | LinkageError | AssertionError error) {
                failed(name, offset, error);
            }
        });
        return rows;
    }

    private void failed(String name, int offset, Throwable error) {
        JsonObject row = new JsonObject();
        row.addProperty("status", "FAIL");
        row.addProperty("offset", offset);
        row.addProperty("error", error.toString());
        rows.add(name, row);
    }
}
