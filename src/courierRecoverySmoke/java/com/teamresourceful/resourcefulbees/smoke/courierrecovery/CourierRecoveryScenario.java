package com.teamresourceful.resourcefulbees.smoke.courierrecovery;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts.Cargo;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fluids.FluidStack;

import java.util.Arrays;
import java.util.UUID;

/** The live routed worker from WorldPersistenceChecks, with a real post-pickup checkpoint and no restocking. */
final class CourierRecoveryScenario {
    enum Mode { IN_FLIGHT, PARTIAL }

    static final BlockPos HOME = new BlockPos(8, 100, 8);
    static final Endpoint SOURCE = new Endpoint(HOME.east(4).south(4), EnumFacing.WEST);
    static final Endpoint OLD = new Endpoint(HOME.east(14).south(4), EnumFacing.WEST);
    static final Endpoint EDITED = new Endpoint(HOME.east(14).north(4), EnumFacing.WEST);
    static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "courier_bee");
    static final UUID WORKER = UUID.fromString("67d24dea-3cb6-436e-89f1-64c5b93a662f");
    static final UUID ROUTE = UUID.fromString("cde0d075-166f-456c-8a54-7637186d50ef");
    static final int HOLD_TICKS = 32, QUIET_TICKS = 64;
    private static final double INTERACTION_SQUARE = 4D;

    final Resource resource;
    final Mode mode;
    final int dose, preAccepted;
    final CourierRoute original, replacement;
    Snapshot pickup;
    long openedTick = -1;

    CourierRecoveryScenario(Resource typedResource, Mode scenario) {
        resource = typedResource;
        mode = scenario;
        switch (resource) {
            case ITEM: dose = 13; preAccepted = mode == Mode.PARTIAL ? 4 : 0; break;
            case FLUID: dose = 731; preAccepted = mode == Mode.PARTIAL ? 211 : 0; break;
            case ENERGY: dose = 661; preAccepted = mode == Mode.PARTIAL ? 193 : 0; break;
            default: throw new AssertionError(resource);
        }
        original = new CourierRoute(ROUTE, resource, SOURCE, OLD, true, 0, Execution.COURIER, Filter.NONE);
        replacement = original.withEndpoints(SOURCE, EDITED);
    }

    void setUp(WorldServer world, EntityPlayerMP player) {
        prepareWorld(world, player);
        require(world.setBlockState(HOME, ColonyContent.CONTROLLER.getDefaultState()), "Could not place the controller");
        placePort(world, SOURCE.pos, CourierRecoveryPort.Role.SOURCE);
        placePort(world, OLD.pos, CourierRecoveryPort.Role.OLD);
        placePort(world, EDITED.pos, CourierRecoveryPort.Role.EDITED);
        TileColonyController controller = colony(world);
        require(controller.addRoute(original), "Could not install the enabled COURIER route");
        spawnWorker(world, controller, HOME, WORKER);
    }

    static void prepareWorld(WorldServer world, EntityPlayerMP player) {
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.setWorldTime(6000);
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        // Accesses beside each capability are loaded; the flight actually crosses an X-chunk boundary.
        for (int x = -1; x <= 2; ++x) for (int z = -1; z <= 1; ++z) world.getChunkProvider().provideChunk(x, z);
        BlockPos stand = HOME.north(4).west(2);
        world.setBlockState(stand.down(), Blocks.STONE.getDefaultState());
        player.connection.setPlayerLocation(stand.getX() + .5, stand.getY(), stand.getZ() + .5, 0F, 0F);
    }

    static void spawnWorker(WorldServer world, TileColonyController controller, BlockPos home, UUID worker) {
        Entity entity = EntityList.createEntityByIDFromName(SPECIES, world);
        require(entity instanceof EntityResourcefulBee, "The stock courier species is missing");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        entity.setUniqueId(worker);
        entity.setPosition(home.getX() + 1.5D, home.getY() + .5D, home.getZ() + 2.5D);
        entity.setNoGravity(true); // Same initial hovering placement as CourierFlightChecks; not a movement command.
        require(!((EntityLiving) entity).isAIDisabled() && world.spawnEntity(entity) && controller.couriers().recruitOrTransfer(bee),
                "Could not recruit a live AI-enabled courier");
    }

    private void placePort(WorldServer world, BlockPos pos, CourierRecoveryPort.Role role) {
        require(world.setBlockState(pos, CourierRecoveryProbe.fixtureBlock().getDefaultState()), "Could not place " + role);
        port(world, pos).initialize(resource, role, dose);
    }

    Snapshot writerTick(WorldServer world) {
        TileColonyController controller = colony(world);
        Snapshot seen = live(world);
        if (pickup == null) {
            if (seen.bee == null || seen.bee.cargo == 0) return null;
            require(seen.source.amount == 0 && seen.source.extracts == 1 && seen.oldPort.amount == 0
                    && seen.oldPort.inserts == 0 && seen.bee.cargo == dose && seen.bee.inside(SOURCE.pos)
                    && ROUTE.toString().equals(seen.bee.route) && ROUTE.toString().equals(seen.colony.assignment)
                    && seen.colony.original && !seen.colony.pending && seen.colony.occupants == 0,
                    "First live cargo did not come from a single actual source extraction in range");
            pickup = seen;
            require(controller.queueEndpoint(ROUTE, EDITED, false), "Could not queue an endpoint edit while assigned and loaded");
            port(world, OLD.pos).setAllowance(preAccepted);
            return null;
        }
        expectPending(seen, seen.bee == null ? "missing" : seen.bee.colony, "writer before flush");
        require(seen.oldPort.amount + seen.bee.cargo == dose && seen.oldPort.amount <= preAccepted,
                "Writer did not conserve cargo while the old destination was gated");
        boolean atCheckpoint = mode == Mode.IN_FLIGHT
                ? seen.bee.state.equals(State.TRAVELING_TO_DESTINATION.name()) && !seen.bee.inside(SOURCE.pos)
                    && !seen.bee.inside(OLD.pos) && seen.bee.position[0] > SOURCE.pos.getX() + 2.5D
                    && seen.bee.position[0] < OLD.pos.getX() - 1.5D
                : seen.bee.state.equals(State.BLOCKED.name()) && seen.bee.inside(OLD.pos);
        if (!atCheckpoint) return null;
        expectHeld(seen, seen.bee.colony, "writer checkpoint");
        return seen;
    }

    void expectPending(Snapshot snap, String colonyId, String where) {
        require(snap.bee != null && WORKER.toString().equals(snap.bee.uuid) && snap.bee.cargo > 0
                && ROUTE.toString().equals(snap.bee.route) && snap.bee.colony.equals(colonyId)
                && snap.bee.controller == HOME.toLong() && snap.bee.dimension == 0
                && snap.colony.id.equals(colonyId) && snap.colony.original && snap.colony.pending
                && ROUTE.toString().equals(snap.colony.assignment) && !snap.colony.ready && snap.colony.occupants == 0,
                where + ": no unique active courier with matching controller membership and queued edit");
        expectPorts(snap, where);
    }

    void expectHeld(Snapshot snap, String colonyId, String where) {
        expectPending(snap, colonyId, where);
        require(snap.oldPort.amount == preAccepted && snap.oldPort.allowance == 0
                && snap.oldPort.inserts == (preAccepted == 0 ? 0 : 1) && snap.bee.cargo == dose - preAccepted,
                where + ": expected exactly the saved, undeliverable remainder");
    }

    void expectDelivered(Snapshot snap, String colonyId, String where) {
        expectPorts(snap, where);
        require(snap.colony.id.equals(colonyId) && (snap.bee == null || snap.bee.cargo == 0)
                && snap.oldPort.amount == dose && snap.oldPort.allowance == dose + preAccepted
                && snap.oldPort.inserts == (preAccepted == 0 ? 1 : 2),
                where + ": wrong final delivery, positive-commit count, or remaining capacity");
    }

    private void expectPorts(Snapshot snap, String where) {
        require(snap.source.amount == 0 && snap.source.extracts == 1 && snap.source.inserts == 0 && snap.source.allowance == 0
                && snap.edited.amount == 0 && snap.edited.extracts == 0 && snap.edited.inserts == 0 && snap.edited.allowance == dose
                && snap.oldPort.extracts == 0, where + ": source was reused or the queued endpoint was touched");
    }

    void allowDelivery(WorldServer world, long now) {
        require(openedTick == -1, "Reopen attempted to open the receiver twice");
        // Leave at least another whole dose of spare allowance after delivery: a duplicate must not be hidden by fullness.
        port(world, OLD.pos).setAllowance(2 * dose);
        openedTick = now;
    }

    Snapshot live(WorldServer world) {
        TileColonyController controller = colony(world);
        Entity tracked = world.getEntityFromUuid(WORKER);
        long matching = world.loadedEntityList.stream().filter(entity -> SPECIES.equals(EntityList.getKey(entity))).count();
        require(matching == (tracked == null ? 0 : 1), "Unexpected loaded courier or duplicate species/UUID");
        Bee bee = null;
        if (tracked != null) {
            require(tracked instanceof EntityResourcefulBee && tracked.isEntityAlive(), "Courier UUID is not a live bee");
            EntityResourcefulBee live = (EntityResourcefulBee) tracked;
            require(live.courier().belongsTo(controller) && !((EntityLiving) tracked).isAIDisabled(), "Courier lost its binding or its AI");
            bee = liveBee(live);
            if (bee.cargo > 0 && controller.isPending(ROUTE)) {
                require(original.equals(live.courier().assignedRoute(world, WORKER)), "Live bee cannot resolve the original active route");
            }
        }
        Colony state = readController(writeTile(controller));
        require(bee != null || state.occupants == 1, "Courier vanished without the original occupant being recorded");
        return new Snapshot(world.getTotalWorldTime(), bee, state,
                readPort(writeTile(port(world, SOURCE.pos)), CourierRecoveryPort.Role.SOURCE, SOURCE.pos),
                readPort(writeTile(port(world, OLD.pos)), CourierRecoveryPort.Role.OLD, OLD.pos),
                readPort(writeTile(port(world, EDITED.pos)), CourierRecoveryPort.Role.EDITED, EDITED.pos));
    }

    // Use the Minecraft static owner for Minecraft methods inherited by production/fixture classes.
    private static NBTTagCompound writeTile(TileEntity tile) { return tile.writeToNBT(new NBTTagCompound()); }

    Bee liveBee(EntityResourcefulBee live) {
        require(SPECIES.equals(EntityList.getKey(live)), "The resumed UUID belongs to the wrong species");
        NBTTagCompound tag = new NBTTagCompound();
        live.courier().write(tag);
        Entity physical = live;
        return readBee(physical.getUniqueID(), new double[]{physical.posX, physical.posY, physical.posZ}, tag.getCompoundTag("Courier"));
    }

    Bee readBee(UUID uuid, double[] position, NBTTagCompound tag) {
        require(tag.hasUniqueId("ColonyId") && tag.hasKey("ControllerPos", NBT.TAG_LONG)
                && tag.hasKey("Dimension", NBT.TAG_INT), "Courier has no saved colony membership");
        int amount = 0;
        if (tag.hasKey("Cargo", NBT.TAG_COMPOUND)) {
            require(resource.name().equals(tag.getString("CargoType")) && !tag.getBoolean("RecoveryOnly"),
                    "Not a normal typed courier shipment");
            Cargo payload = Cargo.read(tag.getCompoundTag("Cargo"), resource);
            amount = payload.amount();
            require(amount > 0 && payload.resource() == resource, "Cargo tag has no typed amount");
            switch (resource) {
                case ITEM:
                    require(ItemStack.areItemStacksEqual(payload.items(), CourierRecoveryPort.items(amount)), "Saved item identity/tag changed");
                    break;
                case FLUID:
                    FluidStack stack = payload.fluid();
                    require(stack != null && stack.isFluidStackIdentical(CourierRecoveryPort.fluid(amount)), "Saved fluid identity/tag changed");
                    break;
                case ENERGY:
                    require(payload.energy() == amount, "Saved FE amount changed");
                    break;
                default: throw new AssertionError(resource);
            }
        }
        return new Bee(uuid.toString(), position, tag.getUniqueId("ColonyId").toString(), tag.getLong("ControllerPos"),
                tag.getInteger("Dimension"), tag.hasUniqueId("RouteId") ? tag.getUniqueId("RouteId").toString() : null,
                tag.getString("State"), amount);
    }

    Colony readController(NBTTagCompound tag) {
        require(HOME.equals(tilePosition(tag)) && tag.hasUniqueId("ColonyId"), "Wrong controller position or missing UUID");
        NBTTagList routes = tag.getTagList("Routes", NBT.TAG_COMPOUND);
        NBTTagList pending = tag.getTagList("PendingRouteUpdates", NBT.TAG_COMPOUND);
        require(routes.tagCount() == 1 && pending.tagCount() <= 1, "Wrong number of controller routes/updates");
        CourierRoute route = CourierRoute.read(routes.getCompoundTagAt(0));
        require(original.equals(route) || replacement.equals(route), "Original route ID, mode, resource or endpoints changed");
        require(pending.tagCount() == 0 || (original.equals(route) && replacement.equals(CourierRoute.read(pending.getCompoundTagAt(0)))),
                "Pending edit was changed or applied early");
        NBTTagCompound roster = tag.getCompoundTag("Couriers");
        NBTTagList members = roster.getTagList("Members", NBT.TAG_COMPOUND);
        NBTTagList occupants = roster.getTagList("Occupants", NBT.TAG_COMPOUND);
        require(members.tagCount() == 1 && occupants.tagCount() <= 1, "Controller roster count changed");
        NBTTagCompound member = members.getCompoundTagAt(0);
        require(member.hasUniqueId("Bee") && WORKER.equals(member.getUniqueId("Bee")) && !member.getBoolean("Manual"),
                "Controller lost or replaced the automatically scheduled member");
        if (occupants.tagCount() == 1) {
            NBTTagCompound stored = occupants.getCompoundTagAt(0).getCompoundTag("EntityData");
            require(stored.hasUniqueId("UUID") && WORKER.equals(stored.getUniqueId("UUID")), "Controller stored a different courier");
        }
        return new Colony(tag.getUniqueId("ColonyId").toString(), original.equals(route), pending.tagCount() == 1,
                member.hasUniqueId("Assignment") ? member.getUniqueId("Assignment").toString() : null,
                member.getBoolean("ReadyForEdit"), occupants.tagCount());
    }

    Port readPort(NBTTagCompound tag, CourierRecoveryPort.Role role, BlockPos pos) {
        require(pos.equals(tilePosition(tag)) && resource.name().equals(tag.getString("Resource"))
                && role.name().equals(tag.getString("Role")) && tag.hasKey("Amount", NBT.TAG_INT)
                && tag.hasKey("Allowance", NBT.TAG_INT) && tag.hasKey("Inserts", NBT.TAG_INT)
                && tag.hasKey("Extracts", NBT.TAG_INT), "Missing or different persisted " + role + " port");
        return new Port(tag.getInteger("Amount"), tag.getInteger("Allowance"), tag.getInteger("Inserts"), tag.getInteger("Extracts"));
    }

    static BlockPos tilePosition(NBTTagCompound tag) {
        return new BlockPos(tag.getInteger("x"), tag.getInteger("y"), tag.getInteger("z"));
    }

    private static TileColonyController colony(WorldServer world) {
        TileEntity tile = world.getTileEntity(HOME);
        require(tile instanceof TileColonyController, "Missing real controller at " + HOME);
        return (TileColonyController) tile;
    }

    private static CourierRecoveryPort port(WorldServer world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof CourierRecoveryPort, "Missing persisted test port at " + pos);
        return (CourierRecoveryPort) tile;
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    static final class Snapshot {
        final long worldTick;
        final Bee bee;
        final Colony colony;
        final Port source, oldPort, edited;
        Snapshot(long tick, Bee bee, Colony colony, Port source, Port oldPort, Port edited) {
            worldTick = tick;
            this.bee = bee;
            this.colony = colony;
            this.source = source;
            this.oldPort = oldPort;
            this.edited = edited;
        }
    }

    static final class Bee {
        final String uuid, colony, route, state;
        final double[] position;
        final long controller;
        final int dimension, cargo;
        Bee(String uuid, double[] position, String colony, long controller, int dimension, String route, String state, int cargo) {
            this.uuid = uuid;
            this.position = position;
            this.colony = colony;
            this.controller = controller;
            this.dimension = dimension;
            this.route = route;
            this.state = state;
            this.cargo = cargo;
        }
        boolean sameSavedBee(Bee before) {
            return before != null && uuid.equals(before.uuid) && colony.equals(before.colony) && controller == before.controller
                    && dimension == before.dimension && java.util.Objects.equals(route, before.route) && cargo == before.cargo
                    && Arrays.equals(position, before.position);
        }
        boolean inside(BlockPos pos) {
            double dx = position[0] - (pos.getX() + .5), dy = position[1] - (pos.getY() + .5), dz = position[2] - (pos.getZ() + .5);
            return dx * dx + dy * dy + dz * dz <= INTERACTION_SQUARE;
        }
    }

    static final class Colony {
        final String id, assignment;
        final boolean original, pending, ready;
        final int occupants;
        Colony(String id, boolean original, boolean pending, String assignment, boolean ready, int occupants) {
            this.id = id;
            this.original = original;
            this.pending = pending;
            this.assignment = assignment;
            this.ready = ready;
            this.occupants = occupants;
        }
    }

    static final class Port {
        final int amount, allowance, inserts, extracts;
        Port(int amount, int allowance, int inserts, int extracts) {
            this.amount = amount;
            this.allowance = allowance;
            this.inserts = inserts;
            this.extracts = extracts;
        }
    }
}
