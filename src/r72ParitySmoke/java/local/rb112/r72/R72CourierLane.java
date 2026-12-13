package local.rb112.r72;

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
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/** Native courier flight over a range-bounded, cross-chunk route with tagged cargo. */
public final class R72CourierLane {
    private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "courier_bee");
    private static final String MARKER = "r72Courier";
    private static final int FLIGHT_BLOCKS = 56, CARGO_COUNT = 16, END = 400;

    private final WorldServer world;
    private final long startTick;
    private final BlockPos home;
    private final BlockPos hover;
    private final TileColonyController controller;
    private final TileEntityChest source;
    private final TileEntityChest destination;
    private final CourierRoute route;
    private final EntityResourcefulBee bee;
    private final CourierTrip trip;
    private final UUID worker;
    private final float searchRange;
    private final double routeDistance;
    private final Set<Integer> visitedChunkXs = new LinkedHashSet<>();
    private final JsonObject result = new JsonObject();
    private int lastOffset;
    private double maxDistanceFromSource;
    private boolean complete;

    public R72CourierLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        this.world = world;
        startTick = world.getTotalWorldTime();
        require(!world.isRemote && player.world == world, "expected the integrated server player");
        hover = site.up(4);
        home = hover.north(3);
        Endpoint from = new Endpoint(hover.west(), EnumFacing.EAST);
        Endpoint to = new Endpoint(hover.east(FLIGHT_BLOCKS - 1), EnumFacing.WEST);
        routeDistance = Math.sqrt(from.pos.distanceSqToCenter(to.pos.getX() + .5D, to.pos.getY() + .5D, to.pos.getZ() + .5D));

        for (int step = -1; step <= FLIGHT_BLOCKS + 2; ++step) {
            BlockPos at = hover.add(step, 0, 0);
            require(!world.isOutsideBuildHeight(at) && world.isBlockLoaded(at, false), "flight corridor chunk is not loaded at " + at);
            if (step != -1 && step != FLIGHT_BLOCKS && step != FLIGHT_BLOCKS - 1) {
                require(world.isAirBlock(at), "expected unobstructed courier flight corridor at " + at);
            }
        }
        for (BlockPos at : new BlockPos[]{home, from.pos, to.pos, hover}) {
            require(!world.isOutsideBuildHeight(at) && world.isBlockLoaded(at, false) && world.isAirBlock(at)
                    && !new AxisAlignedBB(at).intersects(player.getEntityBoundingBox()), "expected loaded clear fixture cell at " + at);
        }

        controller = place(home, ColonyContent.CONTROLLER.getDefaultState(), TileColonyController.class);
        NBTTagCompound config = controller.writeToNBT(new NBTTagCompound());
        config.getCompoundTag("Couriers").setInteger("RecruitmentInterval", Integer.MAX_VALUE);
        controller.readFromNBT(config);
        int radiusSlot = TileColonyController.RADIUS_SLOT;
        controller.upgrades().setStackInSlot(radiusSlot,
                new ItemStack(ColonyContent.upgrade(radiusSlot), TileColonyController.MAX_UPGRADES));
        require(controller.radius() == 64, "courier fixture radius upgrade failed");
        source = place(from.pos, Blocks.CHEST.getDefaultState(), TileEntityChest.class);
        destination = place(to.pos, Blocks.CHEST.getDefaultState(), TileEntityChest.class);
        source.setInventorySlotContents(0, cargo(CARGO_COUNT));
        route = new CourierRoute(UUID.randomUUID(), Resource.ITEM, from, to, true, 0, Execution.COURIER,
                new Filter(FilterMode.WHITELIST, Collections.singletonList(new ResourceLocation("minecraft", "coal"))));
        require(controller.addRoute(route), "could not add the long ITEM courier route");
        require(CourierPorts.hasPendingWork(world, route), "tagged source cargo was not dispatchable");

        Entity entity = EntityList.createEntityByIDFromName(SPECIES, world);
        require(entity instanceof EntityResourcefulBee && SPECIES.equals(EntityList.getKey(entity)), "registered courier species missing");
        bee = (EntityResourcefulBee) entity;
        bee.setPosition(hover.getX() + .5D, hover.getY() + .5D, hover.getZ() + .5D);
        bee.setNoGravity(true);
        bee.enablePersistence();
        bee.setNoAI(true); // The route controller assigns before the native AI flight begins.
        bee.getEntityAttribute(SharedMonsterAttributes.FOLLOW_RANGE).setBaseValue(32.0D);
        searchRange = bee.getNavigator().getPathSearchRange();
        worker = bee.getUniqueID();
        trip = bee.courier().trip();
        require(bee.hasCourierAbility() && controller.couriers().recruitOrTransfer(bee) && world.spawnEntity(bee),
                "could not recruit and spawn the eligible courier");
        require(!trip.hasCargo() && trip.state() == State.IDLE && trip.routeId() == null,
                "expected an empty courier before native assignment");
        visitedChunkXs.add(bee.chunkCoordX);

        result.addProperty("schema", "r72-courier-lane/v1");
        result.addProperty("dispatchMode", "native_controller_tick");
        result.addProperty("flightMode", "native_courier_ai_and_bee_path_navigation");
        result.addProperty("courierType", SPECIES.toString());
        result.addProperty("courierUuid", worker.toString());
        result.addProperty("routeId", route.id.toString());
        result.addProperty("startWorldTick", startTick);
        result.addProperty("sourceX", from.pos.getX());
        result.addProperty("destinationX", to.pos.getX());
        result.addProperty("sourceChunkX", from.pos.getX() >> 4);
        result.addProperty("destinationChunkX", to.pos.getX() >> 4);
        result.addProperty("routeDistance", routeDistance);
        result.addProperty("searchRange", searchRange);
        result.addProperty("controllerRadius", controller.radius());
        result.addProperty("cargoId", Items.COAL.getRegistryName().toString());
        result.addProperty("cargoCount", CARGO_COUNT);
        result.addProperty("cargoMarker", MARKER);
    }

    public void tick(int offset) throws Exception {
        require(offset == lastOffset + 1 && offset <= END && world.getTotalWorldTime() == startTick + offset,
                "expected consecutive native WorldTickEvent.END offsets 1..400");
        lastOffset = offset;
        if (complete) return;
        verifyFixture();
        visitedChunkXs.add(bee.chunkCoordX);
        double fromDistance = Math.sqrt(bee.getDistanceSqToCenter(route.source.pos));
        maxDistanceFromSource = Math.max(maxDistanceFromSource, fromDistance);

        if (!result.has("assigned")) {
            if (controller.couriers().assignment(worker) == null && trip.routeId() == null) {
                require(bee.isAIDisabled() && !trip.hasCargo(), "courier advanced before route assignment");
                return;
            }
            require(route.id.equals(controller.couriers().assignment(worker)) && route.id.equals(trip.routeId())
                    && trip.state() == State.TRAVELING_TO_SOURCE && !trip.hasCargo(), "wrong native route assignment");
            result.add("assigned", phase(offset));
            bee.setNoAI(false);
            return;
        }

        require(route.id.equals(controller.couriers().assignment(worker)) && route.id.equals(trip.routeId()),
                "native courier assignment was lost at +" + offset);
        if (!result.has("pickup")) {
            if (!trip.hasCargo()) {
                require(source.getStackInSlot(0).getCount() == CARGO_COUNT
                        && (trip.state() == State.TRAVELING_TO_SOURCE || trip.state() == State.PICKING_UP),
                        "unexpected state or source contents before pickup");
                return;
            }
            require(source.getStackInSlot(0).isEmpty() && tagged(trip.cargo().items(), CARGO_COUNT)
                    && trip.state() == State.TRAVELING_TO_DESTINATION, "native pickup lost tagged cargo");
            JsonObject pickup = phase(offset);
            pickup.addProperty("sourceCount", source.getStackInSlot(0).getCount());
            pickup.add("cargo", stackRow(trip.cargo().items()));
            pickup.addProperty("distanceFromSource", fromDistance);
            result.add("pickup", pickup);
            return;
        }

        if (trip.hasCargo()) {
            require(tagged(trip.cargo().items(), CARGO_COUNT) && source.getStackInSlot(0).isEmpty(),
                    "tagged cargo changed during native transit");
            recordLongLegPath(offset);
            if (!result.has("transit") && fromDistance >= routeDistance * .5D) {
                JsonObject transit = phase(offset);
                transit.add("cargo", stackRow(trip.cargo().items()));
                transit.addProperty("distanceFromSource", fromDistance);
                result.add("transit", transit);
            }
            return;
        }

        ItemStack delivered = destination.getStackInSlot(0);
        require(tagged(delivered, CARGO_COUNT) && source.getStackInSlot(0).isEmpty()
                && trip.state() == State.RETURNING && bee.getDistanceSqToCenter(route.destination.pos) <= 4D,
                "native delivery did not preserve the tagged batch at the far endpoint");
        JsonObject delivery = phase(offset);
        delivery.add("destinationCargo", stackRow(delivered));
        delivery.addProperty("distanceFromSource", fromDistance);
        delivery.addProperty("distanceToDestination", Math.sqrt(bee.getDistanceSqToCenter(route.destination.pos)));
        result.add("delivery", delivery);
        bee.setNoAI(true);
        complete = true;
    }

    public JsonObject evidence() {
        require(complete && lastOffset == END && world.getTotalWorldTime() == startTick + END
                && result.has("assigned") && result.has("pickup") && result.has("longLegPath")
                && result.has("transit") && result.has("delivery"),
                "did not observe cross-chunk native pickup, transit and delivery by +400; state=" + trip.state());
        result.addProperty("endWorldTick", world.getTotalWorldTime());
        result.addProperty("maxDistanceFromSource", maxDistanceFromSource);
        JsonArray chunks = new JsonArray();
        for (Integer chunkX : visitedChunkXs) chunks.add(chunkX);
        result.add("visitedChunkXs", chunks);
        return result;
    }

    private void recordLongLegPath(int offset) {
        if (result.has("longLegPath") || trip.state() != State.TRAVELING_TO_DESTINATION) return;
        Path path = bee.getNavigator().getPath();
        if (path == null || path.getCurrentPathLength() == 0) return;
        PathPoint end = path.getFinalPathPoint();
        double dx = end.x + .5D - bee.posX, dy = end.y + .5D - bee.posY, dz = end.z + .5D - bee.posZ;
        double pathDistance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (pathDistance < searchRange * .80D) return;
        JsonObject leg = phase(offset);
        leg.addProperty("pathNodes", path.getCurrentPathLength());
        leg.addProperty("distanceFromBee", pathDistance);
        leg.addProperty("distanceToDestination", Math.sqrt(bee.getDistanceSqToCenter(route.destination.pos)));
        leg.addProperty("finalX", end.x);
        leg.addProperty("finalY", end.y);
        leg.addProperty("finalZ", end.z);
        result.add("longLegPath", leg);
    }

    private JsonObject phase(int offset) {
        JsonObject phase = new JsonObject();
        phase.addProperty("offset", offset);
        phase.addProperty("worldTick", world.getTotalWorldTime());
        phase.addProperty("state", trip.state().name());
        phase.addProperty("x", bee.posX);
        phase.addProperty("z", bee.posZ);
        return phase;
    }

    private <T extends TileEntity> T place(BlockPos at, IBlockState state, Class<T> type) {
        require(world.setBlockState(at, state), "could not place " + state + " at " + at);
        TileEntity tile = world.getTileEntity(at);
        require(type.isInstance(tile), "missing native " + type.getSimpleName() + " at " + at);
        return type.cast(tile);
    }

    private void verifyFixture() {
        require(world.getEntityFromUuid(worker) == bee && bee.isEntityAlive() && bee.hasCourierAbility()
                && bee.courier().belongsTo(controller) && controller.couriers().contains(worker)
                && controller.couriers().memberCount() == 1 && controller.couriers().storedCount() == 0
                && world.getTileEntity(home) == controller && world.getTileEntity(route.source.pos) == source
                && world.getTileEntity(route.destination.pos) == destination && route.equals(controller.routes().get(route.id)),
                "native courier, controller or route changed during the witness");
    }

    private static ItemStack cargo(int count) {
        ItemStack stack = new ItemStack(Items.COAL, count);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString(MARKER, "cross-chunk-trip");
        stack.setTagCompound(tag);
        return stack;
    }

    private static boolean tagged(ItemStack stack, int count) {
        return !stack.isEmpty() && stack.getItem() == Items.COAL && stack.getCount() == count
                && stack.hasTagCompound() && "cross-chunk-trip".equals(stack.getTagCompound().getString(MARKER));
    }

    private static JsonObject stackRow(ItemStack stack) {
        JsonObject row = new JsonObject();
        row.addProperty("id", stack.isEmpty() ? "" : stack.getItem().getRegistryName().toString());
        row.addProperty("count", stack.getCount());
        row.addProperty("marker", stack.hasTagCompound() ? stack.getTagCompound().getString(MARKER) : "");
        return row;
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new IllegalStateException("R72 courier: " + why);
    }
}