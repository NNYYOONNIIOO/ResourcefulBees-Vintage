package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.BlockColonyController;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import xy177.farmersfuturedelight.common.entity.FFDAgeLock;

import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.Bee;
import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Actual in-tile occupation, Anvil save, and timed release of the same courier in a new JVM. */
final class CourierClockWitness {
    private static final String SPECIES = "resourcefulbees:courier_bee";
    private static final EnumFacing EXIT = EnumFacing.NORTH;
    private static final int THRESHOLD = 150, OPEN_AT = THRESHOLD - 2, LOVE = 600, FEED_COUNT = 1;
    private static final int WATCH_AFTER_JOIN = 8;
    private final Stored original;
    private final UUID uuid;
    private final BlockPos pos, exit;
    private long firstLoadedAt = -1, firstObservation = -1;
    private int firstLoadedTicks = -1;
    private EntityResourcefulBee released;
    final Release release = new Release();

    CourierClockWitness(Stored original) {
        this.original = original;
        uuid = UUID.fromString(original.bee.uuid);
        pos = new BlockPos(original.x, original.y, original.z);
        exit = pos.offset(EXIT);
    }

    static CourierClockWitness store(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        require(!BeekeeperContent.inRange(world, pos), "Courier fixture must not accelerate its occupation clock");
        // Leave a private air cell for the released bee; the stone at the inside exit is a separate gate.
        NaturalOffspringPersistenceProbe.controlCell(world, pos.down());
        require(world.setBlockState(pos, ColonyContent.CONTROLLER.getDefaultState().withProperty(BlockColonyController.FACING, EXIT), 3)
                        && world.setBlockState(pos.offset(EXIT), Blocks.STONE.getDefaultState(), 3),
                "Could not place the test controller with a blocked exit");
        TileColonyController tile = tile(world, pos);
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(SPECIES), world);
        require(entity instanceof EntityResourcefulBee, "The registered courier species is missing");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.setLocationAndAngles(pos.getX() + 0.5D, pos.getY() + 1.0D, pos.getZ() + 0.5D, 0F, 0F);
        bee.enablePersistence();
        require(bee.hasCourierAbility() && !bee.hasNectar() && bee.getGrowingAge() == 0
                        && bee.definition().feedAmount() == FEED_COUNT && world.spawnEntity(bee),
                "Could not start one stock adult courier");
        ItemStack held = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            EnumActionResult fed = player.interactOn(bee, EnumHand.MAIN_HAND);
            require(fed == EnumActionResult.SUCCESS && bee.getLoveCause() == player,
                    "Creative host could not feed the courier into courtship: " + fed);
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
        }
        FFDAgeLock.applyState(bee, true, 0);
        Bee live = Bee.live(bee);
        require(tile.couriers().recruitOrTransfer(bee) && tile.couriers().store(bee) && bee.isDead
                        && tile.couriers().entrance(world) == null, "Courier did not enter a controller with a closed exit");
        Stored stored = Stored.read(tile.writeToNBT(new NBTTagCompound()));
        stored.bee.expectAfter(live, 0, "Capture");
        require(stored.ticks == 0 && stored.bee.age == 0 && stored.bee.inLove == LOVE && stored.locked
                        && stored.bee.feedCount == FEED_COUNT, "Incorrect initial courier clock");
        return new CourierClockWitness(stored);
    }

    Stored beforeSave(WorldServer world, long elapsed) {
        TileColonyController tile = tile(world, pos);
        Stored sampled = Stored.read(tile.writeToNBT(new NBTTagCompound()));
        sampled.expectFrom(original, elapsed, "Explicit save courier");
        require(world.getEntityFromUuid(uuid) == null && tile.couriers().entrance(world) == null,
                "Courier was not confined to the closed controller when saved");
        return sampled;
    }

    boolean isCourier(Entity entity) { return uuid.equals(entity.getUniqueID()); }

    void join(EntityJoinWorldEvent event) {
        WorldServer world = (WorldServer) event.getWorld();
        require(++release.joinCount == 1 && release.openedAt == OPEN_AT && release.heldAt == THRESHOLD - 1
                        && event.getEntity() instanceof EntityResourcefulBee && !event.isCanceled(),
                "A courier joined early, was replaced, or joined twice");
        released = (EntityResourcefulBee) event.getEntity();
        TileColonyController tile = tile(world, pos);
        Stored inRelease = Stored.read(tile.writeToNBT(new NBTTagCompound()));
        release.worldTick = world.getTotalWorldTime();
        release.joinedAt = inRelease.ticks;
        release.bee = Bee.live(released);
        release.ageLocked = FFDAgeLock.isLocked(released);
        require(exit.equals(tile.couriers().entrance(world)) && released.courier().belongsTo(tile)
                        && inRelease.ticks == THRESHOLD && release.bee.ticksExisted == 0,
                "Expected the same un-ticked courier in the threshold release event");
    }

    boolean observe(WorldServer world, EntityPlayerMP player) {
        if (release.confirmedLive) return true;
        long now = world.getTotalWorldTime();
        if (firstObservation < 0) firstObservation = now;
        require(now - firstObservation < 190, "Reopen did not reach the courier release window");
        if (!world.isBlockLoaded(pos)) return false;
        require(!BeekeeperContent.inRange(world, pos), "Courier clock was unexpectedly accelerated");
        TileColonyController tile = tile(world, pos);
        if (release.bee == null) {
            Stored sampled = Stored.read(tile.writeToNBT(new NBTTagCompound()));
            if (firstLoadedAt < 0) {
                firstLoadedAt = now;
                firstLoadedTicks = sampled.ticks;
                require(firstLoadedTicks >= original.ticks && firstLoadedTicks < OPEN_AT,
                        "Reopened controller clocks were not restored before the gate window");
            }
            sampled.expectFrom(original, firstLoadedTicks - original.ticks + now - firstLoadedAt, "Reopened courier");
            require(world.getEntityFromUuid(uuid) == null && sampled.ticks < THRESHOLD,
                    "Courier was released before its threshold or did not spawn at it");
            if (sampled.ticks == OPEN_AT) {
                require(tile.couriers().entrance(world) == null && world.setBlockToAir(exit)
                                && exit.equals(tile.couriers().entrance(world)), "Could not open the controller exit at tick 148");
                release.openedAt = sampled.ticks;
            } else if (sampled.ticks == THRESHOLD - 1) {
                require(release.openedAt == OPEN_AT && exit.equals(tile.couriers().entrance(world)),
                        "The exit was not open one tick before release");
                release.heldAt = sampled.ticks;
            }
            return false;
        }
        require(world.getEntityFromUuid(uuid) == released && released.isEntityAlive() && tile.couriers().storedCount() == 0
                        && tile.couriers().contains(uuid) && released.getLoveCause() == player && release.joinCount == 1,
                "Release did not leave exactly one live courier with the same membership and attribution");
        if (now - release.worldTick < WATCH_AFTER_JOIN) return false;
        require(release.ageLocked == original.locked, "Controller release lost the age lock");
        release.bee.expectAfter(original.bee, THRESHOLD, "Controller release at tick 150");
        release.confirmedLive = true;
        return true;
    }

    private static TileColonyController tile(WorldServer world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileColonyController && world.getBlockState(pos).getValue(BlockColonyController.FACING) == EXIT,
                "Missing north-facing test controller at " + pos);
        return (TileColonyController) tile;
    }

    static final class Stored {
        final int x, y, z, ticks, threshold;
        final String colony;
        final Bee bee;
        final boolean locked;

        private Stored(NBTTagCompound tile, NBTTagCompound stored) {
            require(tile.hasUniqueId("ColonyId") && stored.hasKey("Ticks", NBT.TAG_INT)
                            && stored.hasKey("Threshold", NBT.TAG_INT), "Courier save is missing its clocks or colony identity");
            x = tile.getInteger("x");
            y = tile.getInteger("y");
            z = tile.getInteger("z");
            colony = tile.getUniqueId("ColonyId").toString();
            ticks = stored.getInteger("Ticks");
            threshold = stored.getInteger("Threshold");
            NBTTagCompound data = stored.getCompoundTag("EntityData");
            bee = Bee.disk(data);
            locked = data.getCompoundTag("ForgeData").getBoolean("ffdAgeLocked");
            require(SPECIES.equals(bee.species) && ticks >= 0 && threshold == THRESHOLD,
                    "Unexpected stored species or controller timing");
        }

        static Stored read(NBTTagCompound tag) {
            NBTTagCompound roster = tag.getCompoundTag("Couriers");
            NBTTagList occupants = roster.getTagList("Occupants", NBT.TAG_COMPOUND);
            NBTTagList members = roster.getTagList("Members", NBT.TAG_COMPOUND);
            require("resourcefulbees:colony_controller".equals(tag.getString("id")) && occupants.tagCount() == 1
                            && members.tagCount() == 1 && tag.getTagList("Routes", NBT.TAG_COMPOUND).hasNoTags(),
                    "Expected one courier occupant and no routes in the saved controller");
            Stored result = new Stored(tag, occupants.getCompoundTagAt(0));
            NBTTagCompound member = members.getCompoundTagAt(0);
            require(member.hasUniqueId("Bee") && member.getUniqueId("Bee").toString().equals(result.bee.uuid)
                            && !member.hasUniqueId("Assignment"), "Saved occupant is not the controller's unassigned member");
            return result;
        }

        void expectFrom(Stored earlier, long elapsed, String where) {
            require(x == earlier.x && y == earlier.y && z == earlier.z && colony.equals(earlier.colony)
                            && ticks == earlier.ticks + elapsed && threshold == earlier.threshold && locked == earlier.locked,
                    where + ": tile, threshold, clock, or lock changed (ticks=" + ticks
                            + ", expected=" + (earlier.ticks + elapsed) + ")");
            bee.expectAfter(earlier.bee, 0, where);
        }
    }

    static final class Release {
        long worldTick;
        int openedAt, heldAt, joinedAt, joinCount;
        boolean confirmedLive, ageLocked;
        Bee bee;
    }
}
