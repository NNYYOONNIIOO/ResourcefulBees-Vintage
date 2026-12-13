package local.rb112.r68data.r69;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.CourierPorts;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Execution;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierRouteScheduler;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.UUID;

/** Native assignment only; no courier flight, I/O, or world reopen. */
public final class R69CourierLane {
    private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "courier_bee");
    private static final ResourceLocation DYE = new ResourceLocation("minecraft", "dye");
    private static final Filter BLACKLIST = new Filter(FilterMode.BLACKLIST, Collections.singletonList(new ResourceLocation("minecraft", "coal")));
    private static final Filter WHITELIST = new Filter(FilterMode.WHITELIST, Collections.singletonList(DYE));
    private static final String MARKER = "r69Courier";
    private static final int CADENCE = 5, NONE_END = 20, BLACKLIST_END = 40, END = 60;

    private final WorldServer world;
    private final long start;
    private final BlockPos home, hover;
    private final UUID worker;
    private final TileColonyController controller;
    private final TileEntityChest source, sink;
    private final EntityResourcefulBee bee;
    private final ItemStack expected;
    private final NBTTagCompound savedPayload;
    private final JsonObject before;
    private final CourierRouteScheduler scheduler;
    private final Field nextExecution;
    private final JsonArray nonePasses = new JsonArray(), blacklistPasses = new JsonArray();
    private CourierRoute route;
    private long lastNext;
    private int lastOffset;
    private JsonObject assignment, atAssignment;

    public R69CourierLane(WorldServer world, EntityPlayerMP player, BlockPos base) throws Exception {
        this.world = world;
        start = world.getTotalWorldTime();
        require(!world.isRemote && player.world == world, "expected the integrated server player");
        home = base.up(3);
        hover = home.south(2);
        Endpoint from = new Endpoint(home.west(4), EnumFacing.EAST), to = new Endpoint(home.east(4), EnumFacing.WEST);
        for (BlockPos pos : new BlockPos[]{home, hover, from.pos, to.pos}) {
            require(!world.isOutsideBuildHeight(pos) && world.isBlockLoaded(pos) && world.isAirBlock(pos)
                    && !new AxisAlignedBB(pos).intersects(player.getEntityBoundingBox()), "fixture needs loaded clear air at " + pos);
        }
        require(world.setBlockState(home, ColonyContent.CONTROLLER.getDefaultState()), "could not place the registered controller");
        TileEntity tile = world.getTileEntity(home);
        require(tile instanceof TileColonyController, "registered controller tile missing");
        controller = (TileColonyController) tile;
        NBTTagCompound config = tile.writeToNBT(new NBTTagCompound());
        config.setInteger("TransferInterval", CADENCE);
        tile.readFromNBT(config);
        // Observe the real dispatch scheduler's deadline. Neither reflection nor the harness writes it.
        scheduler = (CourierRouteScheduler) field(TileColonyController.class, "scheduler").get(controller);
        nextExecution = field(CourierRouteScheduler.class, "nextExecution");
        lastNext = nextExecution.getLong(scheduler);
        source = chest(from.pos);
        sink = chest(to.pos);
        route = new CourierRoute(UUID.randomUUID(), Resource.ITEM, from, to, true, 0, Execution.COURIER, Filter.NONE);
        require(controller.addRoute(route), "could not add the single enabled ITEM route");

        Entity seed = EntityList.createEntityByIDFromName(SPECIES, world);
        require(seed instanceof EntityResourcefulBee, "registered courier species missing");
        worker = seed.getUniqueID();
        seed.setPosition(hover.getX() + .5D, hover.getY() + .25D, hover.getZ() + .5D);
        seed.setNoGravity(true);
        ((EntityLiving) seed).setNoAI(true); // Fix movement/roosting, not colony eligibility or assignment.
        ((EntityLiving) seed).enablePersistence();
        require(controller.couriers().recruitOrTransfer((EntityResourcefulBee) seed), "could not recruit the fixture UUID");
        NBTTagCompound entity = save(seed);
        NBTTagCompound courier = entity.getCompoundTag("Courier");
        require(courier.hasUniqueId("ColonyId") && !courier.hasUniqueId("RouteId"), "seed was not an unassigned member");
        expected = new ItemStack(Items.DYE, 7, 4);
        NBTTagCompound marker = new NBTTagCompound();
        marker.setString(MARKER, "saved-whitelist-witness");
        expected.setTagCompound(marker);
        ItemStack identity = expected.copy();
        identity.setCount(1); // CourierCargo's native item identity has byte Count=1 plus the int Amount.
        savedPayload = new NBTTagCompound();
        savedPayload.setTag("Item", identity.writeToNBT(new NBTTagCompound()));
        savedPayload.setInteger("Amount", expected.getCount());
        courier.setString("CargoType", Resource.ITEM.name());
        courier.setTag("Cargo", savedPayload.copy());
        courier.setString("State", State.IDLE.name());

        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(entity, compressed);
        Entity loaded = EntityList.createEntityFromNBT(CompressedStreamTools.readCompressed(
                new ByteArrayInputStream(compressed.toByteArray())), world);
        require(loaded instanceof EntityResourcefulBee && SPECIES.equals(EntityList.getKey(loaded))
                && worker.equals(loaded.getUniqueID()) && world.spawnEntity(loaded), "could not spawn the NBT-restored registered bee");
        bee = (EntityResourcefulBee) loaded;
        verifyFixture();
        requireIdle(0);
        require(savedPayload.equals(save(bee).getCompoundTag("Courier").getCompoundTag("Cargo")), "entity load did not preserve native cargo NBT");
        before = cargoRow(bee.courier().trip().cargo().items());
    }

    public void tick(int offset) throws Exception {
        long now = world.getTotalWorldTime();
        require(offset == lastOffset + 1 && offset <= END && now == start + offset, "expected consecutive WorldTickEvent.END offsets 1..60");
        lastOffset = offset;
        verifyFixture();
        long next = nextExecution.getLong(scheduler);
        boolean passed = next != lastNext;
        if (passed) require(next == now + CADENCE, "scheduler deadline did not advance by its saved cadence");
        lastNext = next;
        if (offset <= BLACKLIST_END) {
            requireIdle(offset);
            if (passed) (offset <= NONE_END ? nonePasses : blacklistPasses).add(offset);
            if (offset == NONE_END) setFilter(BLACKLIST, nonePasses);
            if (offset == BLACKLIST_END) setFilter(WHITELIST, blacklistPasses);
            return;
        }
        if (assignment == null && !passed) {
            requireIdle(offset);
            return;
        }
        CourierTrip trip = bee.courier().trip();
        require(route.id.equals(controller.couriers().assignment(worker)) && route.id.equals(trip.routeId())
                && trip.state() == State.TRAVELING_TO_DESTINATION, "matching whitelist did not assign loaded cargo on a native pass at +" + offset);
        if (assignment == null) {
            NBTTagCompound courier = save(bee).getCompoundTag("Courier");
            require(courier.hasUniqueId("RouteId") && route.id.equals(courier.getUniqueId("RouteId"))
                    && savedPayload.equals(courier.getCompoundTag("Cargo")), "assigned entity NBT did not preserve the route and cargo");
            atAssignment = cargoRow(trip.cargo().items());
            require(before.equals(atAssignment), "assignment altered the carried item");
            assignment = new JsonObject();
            assignment.addProperty("offset", offset);
            assignment.addProperty("worldTick", now);
            assignment.addProperty("state", trip.state().name());
            assignment.addProperty("filterId", DYE.toString());
            assignment.addProperty("rosterRouteId", controller.couriers().assignment(worker).toString());
            assignment.addProperty("beeRouteId", trip.routeId().toString());
        }
    }

    public JsonObject evidence() throws Exception {
        require(lastOffset == END && world.getTotalWorldTime() == start + END && nonePasses.size() >= 3
                && blacklistPasses.size() >= 3 && assignment != null, "missing native rejection or assignment witness at +60");
        JsonObject row = new JsonObject(), cargo = new JsonObject();
        row.addProperty("dispatchMode", "native_controller_tick");
        row.addProperty("schedulerInterval", CADENCE);
        row.addProperty("courierUuid", worker.toString());
        row.addProperty("controllerPos", home.toString());
        row.addProperty("routeId", route.id.toString());
        row.addProperty("beeAiDisabled", ((EntityLiving) bee).isAIDisabled());
        row.add("noneRejected", nonePasses);
        row.add("blacklistRejected", blacklistPasses);
        row.add("whitelistAssigned", assignment);
        cargo.addProperty("source", "compressed_entity_nbt_fixture");
        cargo.add("before", before);
        cargo.add("atAssignment", atAssignment);
        cargo.addProperty("savedNbtUnchanged", true);
        row.add("cargo", cargo);
        // No post-witness recruitment or wandering into the other lanes.
        world.removeEntity(bee);
        require(world.setBlockToAir(home) && world.setBlockToAir(route.source.pos)
                && world.setBlockToAir(route.destination.pos), "could not remove the completed fixture");
        return row;
    }

    private TileEntityChest chest(BlockPos pos) {
        require(world.setBlockState(pos, Blocks.CHEST.getDefaultState())
                && world.getTileEntity(pos) instanceof TileEntityChest, "could not place native chest " + pos);
        return (TileEntityChest) world.getTileEntity(pos);
    }

    private void verifyFixture() {
        require(world.isBlockLoaded(home) && world.getTileEntity(home) == controller
                && controller.routes().size() == 1 && route.equals(controller.routes().get(route.id))
                && !controller.isPending(route.id) && controller.withinRange(route), "native route/controller changed");
        EntityLiving body = bee;
        require(world.getEntityFromUuid(worker) == bee && body.isEntityAlive() && body.isAIDisabled() && bee.hasCourierAbility()
                && hover.equals(body.getPosition()) && bee.courier().belongsTo(controller) && controller.withinRange(hover)
                && controller.couriers().contains(worker) && controller.couriers().memberCount() == 1
                && controller.couriers().storedCount() == 0, "expected the same eligible live courier member");
        CourierTrip trip = bee.courier().trip();
        require(trip.cargo().resource() == Resource.ITEM && !trip.isRecovery()
                && ItemStack.areItemStacksEqual(expected, trip.cargo().items()), "live carried stack changed");
        require(CourierPorts.isEndpointAvailable(world, route.source, Resource.ITEM)
                && CourierPorts.isEndpointAvailable(world, route.destination, Resource.ITEM)
                && world.getTileEntity(route.source.pos) == source && world.getTileEntity(route.destination.pos) == sink
                && source.isEmpty() && sink.isEmpty(), "expected both native sided inventories present and empty");
    }

    private void requireIdle(int offset) {
        CourierTrip trip = bee.courier().trip();
        require(trip.state() == State.IDLE && trip.routeId() == null && controller.couriers().assignment(worker) == null,
                route.filter.mode + " unexpectedly assigned saved cargo at +" + offset);
    }

    private void setFilter(Filter filter, JsonArray rejectedPasses) {
        require(rejectedPasses.size() >= 3, "fewer than three native scheduler passes for " + route.filter.mode);
        CourierRoute next = route.withSettings(Resource.ITEM, true, route.priority, Execution.COURIER, filter);
        require(controller.updateRoute(next), "could not change only the route filter to " + filter.mode);
        route = next;
    }

    private static NBTTagCompound save(Entity bee) {
        NBTTagCompound entity = new NBTTagCompound();
        require(bee.writeToNBTAtomically(entity), "could not save registered bee NBT");
        return entity;
    }

    private static JsonObject cargoRow(ItemStack stack) {
        JsonObject row = new JsonObject(), tag = new JsonObject();
        row.addProperty("id", stack.getItem().getRegistryName().toString());
        row.addProperty("metadata", stack.getMetadata());
        row.addProperty("count", stack.getCount());
        tag.addProperty(MARKER, stack.getTagCompound().getString(MARKER));
        row.add("tag", tag);
        return row;
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new IllegalStateException("R69 courier: " + why);
    }
}
