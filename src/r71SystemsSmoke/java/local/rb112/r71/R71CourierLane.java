package local.rb112.r71;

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
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;

import java.nio.file.Path;
import java.util.Collections;
import java.util.UUID;

/** Native dispatch and near-port AI I/O; overlapping reach deliberately excludes a flight test. */
public final class R71CourierLane {
    private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "courier_bee");
    private static final String MARKER = "r71Courier";
    private static final int END = 120, HOLD = 5, FUEL_SLOT = 1;

    private final WorldServer world;
    private final long start;
    private final BlockPos home;
    private final TileColonyController controller;
    private final TileEntityChest source;
    private final TileEntityFurnace receiver;
    private final IItemHandler westFuel, topInput;
    private final CourierRoute route;
    private final EntityResourcefulBee bee;
    private final EntityLiving body;
    private final UUID worker;
    private final CourierTrip trip;
    private final JsonObject result = new JsonObject();
    private int lastOffset, blockedAt;

    public static void writeFixtures(Path pack) throws Exception {
        // All blocks, items and the courier species are already registered.
    }

    public R71CourierLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        this.world = world;
        start = world.getTotalWorldTime();
        require(!world.isRemote && player.world == world, "expected the integrated server player");
        BlockPos hover = site.up(4);
        home = hover.north(3);
        Endpoint from = new Endpoint(hover.west(), EnumFacing.EAST);
        Endpoint to = new Endpoint(hover.east(), EnumFacing.WEST);
        for (BlockPos pos : new BlockPos[]{home, from.pos, to.pos, hover, hover.up()}) {
            require(!world.isOutsideBuildHeight(pos) && world.isBlockLoaded(pos) && world.isAirBlock(pos)
                    && !new AxisAlignedBB(pos).intersects(player.getEntityBoundingBox()), "expected loaded clear air at " + pos);
        }
        controller = place(home, ColonyContent.CONTROLLER.getDefaultState(), TileColonyController.class);
        TileEntity tile = controller;
        NBTTagCompound config = tile.writeToNBT(new NBTTagCompound());
        // This fixture controller must not sweep up another lane's bees.
        config.getCompoundTag("Couriers").setInteger("RecruitmentInterval", Integer.MAX_VALUE);
        tile.readFromNBT(config);
        source = place(from.pos, Blocks.CHEST.getDefaultState(), TileEntityChest.class);
        receiver = place(to.pos, Blocks.FURNACE.getDefaultState(), TileEntityFurnace.class);
        westFuel = receiver.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, to.side);
        topInput = receiver.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.UP);
        require(westFuel != null && topInput != null && westFuel != topInput
                && westFuel.getSlots() == 1 && topInput.getSlots() == 1, "expected distinct furnace fuel and input faces");
        source.setInventorySlotContents(0, new ItemStack(Items.EMERALD, 5)); // filtered out
        source.setInventorySlotContents(1, first(24));
        source.setInventorySlotContents(2, later(24));
        setReceiver(later(60)); // Only the later source variant fits this face before dispatch.
        route = new CourierRoute(UUID.randomUUID(), Resource.ITEM, from, to, true, 0, Execution.COURIER,
                new Filter(FilterMode.WHITELIST, Collections.singletonList(new ResourceLocation("minecraft", "coal"))));
        require(controller.addRoute(route), "could not add the live ITEM route");

        Entity entity = EntityList.createEntityByIDFromName(SPECIES, world);
        require(entity instanceof EntityResourcefulBee && SPECIES.equals(EntityList.getKey(entity)), "registered courier species missing");
        bee = (EntityResourcefulBee) entity;
        body = bee;
        body.setPosition(hover.getX() + .5D, hover.getY() + .5D, hover.getZ() + .5D);
        body.setNoGravity(true);
        body.enablePersistence();
        body.setNoAI(true); // The native tile may assign it, but pickup cannot precede filling the receiver.
        worker = body.getUniqueID();
        trip = bee.courier().trip();
        require(bee.hasCourierAbility() && controller.couriers().recruitOrTransfer(bee) && world.spawnEntity(body),
                "could not recruit and spawn the eligible courier");
        verifyFixture();
        require(trip.routeId() == null && controller.couriers().assignment(worker) == null && trip.state() == State.IDLE
                && !trip.hasCargo(), "expected an empty, unassigned courier at setup");
        require(CourierPorts.hasPendingWork(world, route), "the actual sided route was not dispatchable at setup");
        verifySource(24);
        verifyReceiver(later(60));

        result.addProperty("dispatchMode", "native_controller_tick");
        result.addProperty("transferMode", "native_ai_overlapping_reach");
        result.addProperty("courierType", SPECIES.toString());
        result.addProperty("courierUuid", worker.toString());
        result.addProperty("routeId", route.id.toString());
        result.addProperty("sourceFace", from.side.name());
        result.addProperty("receiverFace", to.side.name());
        result.addProperty("receiverSlot", FUEL_SLOT);
        result.addProperty("holdTicks", HOLD);
    }

    public void tick(int offset) throws Exception {
        require(offset == lastOffset + 1 && offset <= END && world.getTotalWorldTime() == start + offset,
                "expected consecutive WorldTickEvent.END offsets 1..120");
        lastOffset = offset;
        verifyFixture();
        if (!result.has("assigned")) {
            verifySource(24);
            verifyReceiver(later(60));
            require(body.isAIDisabled() && !trip.hasCargo(), "AI or cargo advanced before native assignment");
            UUID rosterRoute = controller.couriers().assignment(worker), beeRoute = trip.routeId();
            if (rosterRoute == null && beeRoute == null) return;
            require(route.id.equals(rosterRoute) && route.id.equals(beeRoute) && trip.state() == State.TRAVELING_TO_SOURCE
                    && CourierPorts.hasPendingWork(world, route), "expected a real controller assignment while the receiver had room");
            JsonObject assigned = record("assigned", offset);
            assigned.addProperty("rosterRouteId", rosterRoute.toString());
            assigned.addProperty("beeRouteId", beeRoute.toString());
            // Change only the fixture's fuel stack at END, before the now-assigned bee's first AI tick.
            // Use matching charcoal this time: the refusal must be capacity, not tag/metadata.
            setReceiver(first(64));
            verifyReceiver(first(64));
            boolean westWork = CourierPorts.hasPendingWork(world, route);
            boolean topWork = CourierPorts.hasPendingWork(world, route.withEndpoints(route.source,
                    new Endpoint(route.destination.pos, EnumFacing.UP)));
            require(!westWork && topWork, "the full west fuel face must block a fresh dispatch despite an open top input");
            JsonObject closed = record("receiverClosed", offset);
            closed.addProperty("probeHasWork", westWork);
            closed.addProperty("topProbeHasWork", topWork);
            body.setNoAI(false);
            return;
        }

        require(route.id.equals(trip.routeId()) && route.id.equals(controller.couriers().assignment(worker)),
                "native assignment was lost at +" + offset);
        require(body.isAIDisabled() == result.has("delivered"), "unexpected AI state at +" + offset);
        if (!result.has("pickup")) {
            verifyReceiver(first(64));
            if (!trip.hasCargo()) {
                verifySource(24);
                require(trip.state() == State.TRAVELING_TO_SOURCE || trip.state() == State.PICKING_UP,
                        "unexpected state before pickup: " + trip.state());
                return;
            }
            verifySource(8);
            verifyCargo();
            require(trip.state() == State.TRAVELING_TO_DESTINATION, "pickup did not enter normal delivery");
            record("pickup", offset);
            return;
        }

        verifySource(8); // No second extraction at any later observation.
        if (!result.has("receiverCleared")) {
            verifyReceiver(first(64));
            verifyCargo();
            if (trip.state() == State.BLOCKED) {
                if (blockedAt == 0) {
                    blockedAt = offset;
                    record("blocked", offset);
                } else if (offset == blockedAt + HOLD) {
                    setReceiver(ItemStack.EMPTY);
                    verifyReceiver(ItemStack.EMPTY);
                    record("receiverCleared", offset);
                }
            } else {
                require(blockedAt == 0 && (trip.state() == State.TRAVELING_TO_DESTINATION || trip.state() == State.DELIVERING),
                        "courier left the full receiver's refusal state");
            }
        } else if (trip.hasCargo()) {
            require(!result.has("delivered") && trip.state() == State.BLOCKED, "unexpected state waiting to retry");
            verifyReceiver(ItemStack.EMPTY);
            verifyCargo();
        } else {
            verifyReceiver(first(16));
            require(trip.state() == State.RETURNING, "native delivery did not complete the trip");
            if (!result.has("delivered")) {
                record("delivered", offset);
                body.setNoAI(true); // End the one-trip fixture, after native completion only.
            }
        }
    }

    public JsonObject evidence() throws Exception {
        require(lastOffset == END && world.getTotalWorldTime() == start + END && result.has("delivered"),
                "did not observe the complete native item trip by +120; last state=" + trip.state() + ", observations=" + result.entrySet());
        record("settled", END);
        return result;
    }

    private <T extends TileEntity> T place(BlockPos at, IBlockState state, Class<T> type) {
        require(world.setBlockState(at, state), "could not place " + state + " at " + at);
        TileEntity tile = world.getTileEntity(at);
        require(type.isInstance(tile), "missing native " + type.getSimpleName() + " at " + at);
        return type.cast(tile);
    }

    private void verifyFixture() {
        require(world.isBlockLoaded(home) && world.isBlockLoaded(route.source.pos) && world.isBlockLoaded(route.destination.pos)
                && world.getTileEntity(home) == controller && world.getTileEntity(route.source.pos) == source
                && world.getTileEntity(route.destination.pos) == receiver && route.equals(controller.routes().get(route.id)),
                "fixture controller, route or endpoint changed");
        require(world.getEntityFromUuid(worker) == body && body.isEntityAlive() && bee.hasCourierAbility() && bee.courier().belongsTo(controller)
                && controller.couriers().contains(worker) && controller.couriers().memberCount() == 1 && controller.couriers().storedCount() == 0
                && body.getDistanceSqToCenter(route.source.pos) <= 4D && body.getDistanceSqToCenter(route.destination.pos) <= 4D,
                "the same live assigned candidate must stay in reach of both ports");
        require(!trip.isRecovery(), "courier entered handler recovery instead of normal delivery");
    }

    private void verifySource(int firstCount) {
        require(same(new ItemStack(Items.EMERALD, 5), source.getStackInSlot(0)) && same(first(firstCount), source.getStackInSlot(1))
                && same(later(24), source.getStackInSlot(2)), "wrong source slot, quantity or identity at +" + lastOffset);
    }

    private void setReceiver(ItemStack stack) {
        receiver.setInventorySlotContents(FUEL_SLOT, stack);
        receiver.markDirty();
    }

    private void verifyReceiver(ItemStack stack) {
        require(same(stack, westFuel.getStackInSlot(0)) && same(stack, receiver.getStackInSlot(FUEL_SLOT))
                && topInput.getStackInSlot(0).isEmpty() && receiver.getStackInSlot(2).isEmpty() && !receiver.isBurning(),
                "wrong west fuel stack or unexpected smelting at +" + lastOffset);
    }

    private void verifyCargo() {
        require(trip.cargo().resource() == Resource.ITEM && same(first(16), trip.cargo().items()),
                "expected exact tagged 16-item source batch at +" + lastOffset);
    }

    private JsonObject record(String phase, int offset) {
        JsonObject row = new JsonObject();
        JsonArray counts = new JsonArray();
        for (int slot = 0; slot < 3; slot++) counts.add(source.getStackInSlot(slot).getCount());
        row.addProperty("offset", offset);
        row.addProperty("state", trip.state().name());
        row.addProperty("aiEnabled", !body.isAIDisabled());
        row.add("sourceCounts", counts);
        row.add("receiver", stackRow(westFuel.getStackInSlot(0)));
        row.add("cargo", stackRow(trip.cargo().items()));
        result.add(phase, row);
        return row;
    }

    private static JsonObject stackRow(ItemStack stack) {
        JsonObject row = new JsonObject();
        row.addProperty("count", stack.getCount());
        if (!stack.isEmpty()) {
            row.addProperty("id", stack.getItem().getRegistryName().toString());
            row.addProperty("metadata", stack.getMetadata());
            row.addProperty("marker", stack.getTagCompound().getString(MARKER));
        }
        return row;
    }

    private static ItemStack first(int count) { return coal(count, 1, "first-slot"); }
    private static ItemStack later(int count) { return coal(count, 0, "probe-slot"); }

    private static ItemStack coal(int count, int metadata, String marker) {
        ItemStack stack = new ItemStack(Items.COAL, count, metadata);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString(MARKER, marker);
        stack.setTagCompound(tag);
        return stack;
    }

    private static boolean same(ItemStack expected, ItemStack actual) {
        return ItemStack.areItemStacksEqual(expected, actual);
    }

    private static void require(boolean condition, String why) {
        if (!condition) throw new IllegalStateException("R71 courier: " + why);
    }
}
