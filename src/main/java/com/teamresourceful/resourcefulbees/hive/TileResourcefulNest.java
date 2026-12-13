package com.teamresourceful.resourcefulbees.hive;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.common.util.FakePlayer;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

public final class TileResourcefulNest extends TileEntity implements ITickable {
    private static final String CARRIED_HONEY_LEVEL = "CarriedHoneyLevel";
    private static final String[] TRANSIENT_BEE_TAGS = {"Pos", "Motion", "Rotation", "Passengers", "Leashed", "Leash",
            "FallDistance", "OnGround", "PortalCooldown", "Fire", "TicksInHive", "HivePos", "ResourcefulHivePos",
            "TicksSincePollination", "TicksWithoutNectar"};
    private final List<HiveOccupant> bees = new ArrayList<>();
    private final Deque<ItemStack> combs = new ArrayDeque<>();
    private static final int SMOKE_TIME = 600;
    private int clientHoneyLevel;
    // The dropped item's block state carries a level, not the combs that produced it.
    private int carriedHoneyLevel;
    private boolean scrapeInProgress;
    private boolean smoked;
    private int ticksSmoked = -1;
    private int ticksSinceBeesFlagged;
    private boolean preserveOnBreak;

    private HiveTier tier() { return ((BlockResourcefulNest) getBlockType()).tier(); }

    public boolean isFireNearby() { return world != null && NestEnvironment.isFireNearby(world, pos); }

    public boolean canEnter() {
        return world != null && bees.size() < tier().maxBees() && !isFireNearby();
    }

    public int honeyLevel() {
        if (world != null && world.isRemote) return clientHoneyLevel;
        return honeyLevel(tier());
    }

    private int honeyLevel(HiveTier tier) {
        if (carriedHoneyLevel > 0) return carriedHoneyLevel;
        return scrapeInProgress ? 5 : tier.honeyLevel(combs.size());
    }

    public void smokeHive() {
        if (world == null || world.isRemote) return;
        smoked = true;
        if (ticksSmoked == -1) ticksSmoked = 0;
        markDirty();
    }

    public boolean isSedated() { return smoked || NestEnvironment.isSedated(world, pos); }

    public boolean tryEnter(EntityBee bee) {
        if (world == null || world.isRemote || bee.world != world || !bee.isEntityAlive() || !canEnter()) return false;
        bee.dismountRidingEntity();
        bee.removePassengers();
        if (bee.getLeashed()) bee.clearLeashed(true, false);
        NBTTagCompound data = new NBTTagCompound();
        if (!bee.writeToNBTAtomically(data)) return false;
        for (String tag : TRANSIENT_BEE_TAGS) data.removeTag(tag);
        int speciesTime = bee instanceof EntityResourcefulBee ? ((EntityResourcefulBee) bee).definition().hiveTime() : 1200;
        bees.add(new HiveOccupant(data, tier().minimumOccupation(speciesTime, bee.hasNectar())));
        bee.setDead();
        world.playSound(null, pos, FFDSounds.BEE_ENTER_HIVE, SoundCategory.BLOCKS, 1, 1);
        markDirty();
        return true;
    }

    @Override
    public void update() {
        if (world == null || world.isRemote) return;
        if (smoked) {
            if (ticksSmoked >= 0 && ticksSmoked <= SMOKE_TIME) ticksSmoked++;
            else {
                smoked = false;
                ticksSmoked = -1;
                markDirty();
            }
        }
        IBlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockResourcefulNest)) return;
        if (++ticksSinceBeesFlagged == 80) {
            ticksSinceBeesFlagged = 0;
            EntityResourcefulBee.flagNearHive(world, pos);
        }
        if (bees.isEmpty()) return;
        // Mark the chunk even when no bee has come out; a save must retain the occupation counter.
        world.markChunkDirty(pos, this);
        tickOccupants(state);
        if (!bees.isEmpty() && BeekeeperContent.accelerates(world, pos)) tickOccupants(state);
        if (!bees.isEmpty() && world.rand.nextDouble() < 0.005D) {
            world.playSound(null, pos, FFDSounds.BEEHIVE_WORK, SoundCategory.BLOCKS, 1, 1);
        }
    }

    private void tickOccupants(IBlockState state) {
        for (Iterator<HiveOccupant> it = bees.iterator(); it.hasNext();) {
            HiveOccupant bee = it.next();
            if (bee.startTick() && release(bee, state, false, null)) it.remove();
            bee.advanceTick();
        }
    }

    private boolean release(HiveOccupant stored, IBlockState state, boolean emergency, @Nullable EntityPlayer player) {
        EnumFacing face = state.getValue(BlockResourcefulNest.FACING);
        BlockPos exit = pos.offset(face);
        if (!world.isBlockLoaded(exit)) return false;
        boolean blocked = world.getBlockState(exit).getCollisionBoundingBox(world, exit) != Block.NULL_AABB;
        if (!emergency && (blocked || NestEnvironment.keepsBeeInside(world))) return false;
        Class<? extends Entity> type = EntityList.getClass(stored.type());
        // Retain unknown occupants instead of deleting saved bees.
        if (type == null || !EntityBee.class.isAssignableFrom(type)) return false;
        Entity entity = EntityList.createEntityFromNBT(stored.releaseData(EntityResourcefulBee.class.isAssignableFrom(type)), world);
        if (!(entity instanceof EntityBee)) return false;
        EntityBee bee = (EntityBee) entity;
        double offset = 0.65 + bee.width / 2.0;
        bee.setPosition(pos.getX() + 0.5 + face.getFrontOffsetX() * offset,
                pos.getY() + Math.max(0.5 - bee.height / 2.0, 0), pos.getZ() + 0.5 + face.getFrontOffsetZ() * offset);
        bee.setHivePos(pos);
        bee.setNoGravity(true);
        boolean delivered = !emergency && stored.hasNectar();
        if (delivered) bee.onHoneyDelivered();
        if (player != null && bee.getDistanceSq(player) <= 16.0D) {
            if (isSedated()) bee.setCannotEnterHiveTicks(400);
            else bee.setBeeAttacker(player, 400 + world.rand.nextInt(380));
        }
        if (!world.spawnEntity(bee)) return false;
        if (delivered && honeyLevel() < 5) {
            ItemStack output = HiveRecipes.hiveOutput(tier(), bee);
            if (!output.isEmpty()) combs.addLast(output);
            if (!output.isEmpty() || carriedHoneyLevel > 0) {
                // 26.3 recalculates from the live queue on nectar delivery even without a recipe.
                carriedHoneyLevel = 0;
                contentsChanged(state);
            }
        }
        world.playSound(null, pos, FFDSounds.BEE_EXIT_HIVE, SoundCategory.BLOCKS, 1, 1);
        return true;
    }

    /** Returns whether the harvest emptied the nest, not whether it dropped a comb. */
    boolean harvest(@Nullable EntityPlayer player, IBlockState state, boolean scrape) {
        boolean resolve = player != null && player.isPotionActive(BeekeeperContent.RESOLVE);
        HiveHarvest.dropCombs(combs, scrape, resolve, world.rand::nextDouble,
                stack -> BlockResourcefulNest.dropHarvestComb(world, pos, stack), stack -> {
                    ItemStack extra = stack.copy();
                    extra.setCount(1);
                    return extra;
                });
        // In 26.3 the block state remains full after scraping, including across saves. Neither
        // the comparator nor nectar deliveries see a partial fill until the last comb is taken.
        carriedHoneyLevel = 0;
        scrapeInProgress = scrape && !combs.isEmpty();
        if (!scrapeInProgress && player != null && !isSedated()) {
            if (!bees.isEmpty() && player instanceof EntityPlayerMP && !(player instanceof FakePlayer)) {
                angerNearbyAfterHarvest();
            }
            // The donor's EMERGENCY release does not add residents to the list of new targets to assign.
            releaseEmergency(state, null);
        }
        contentsChanged(state);
        return !scrapeInProgress;
    }

    private void angerNearbyAfterHarvest() {
        AxisAlignedBB area = new AxisAlignedBB(pos).grow(8, 6, 8);
        List<EntityBee> nearbyBees = world.getEntitiesWithinAABB(EntityBee.class, area);
        if (nearbyBees.isEmpty()) return;
        List<EntityPlayer> nearbyPlayers = world.getEntitiesWithinAABB(EntityPlayer.class, area);
        if (nearbyPlayers.isEmpty()) return;
        for (EntityBee bee : nearbyBees) {
            if (bee.getAttackTarget() != null) continue;
            EntityPlayer target = nearbyPlayers.get(world.rand.nextInt(nearbyPlayers.size()));
            // Draw before checking for fake players, as in 26.3. Use the bee's RNG for the legacy anger clock.
            if (!(target instanceof FakePlayer)) bee.setBeeAttacker(target, 400 + bee.getRNG().nextInt(380));
        }
    }

    void angerNearby(EntityPlayer player) {
        AxisAlignedBB area = new AxisAlignedBB(pos).grow(8, 6, 8);
        for (EntityBee bee : world.getEntitiesWithinAABB(EntityBee.class, area)) {
            if (bee.getAttackTarget() == null) bee.setBeeAttacker(player, 400 + world.rand.nextInt(380));
        }
    }

    void releaseEmergency(IBlockState state, @Nullable EntityPlayer player) {
        bees.removeIf(occupant -> release(occupant, state, true, player));
        markDirty();
    }

    boolean replaceWith(IBlockState replacement) {
        // Upstream replaces the block entity, retaining the queued stacks and the original
        // occupancy thresholds; only newly entering bees use the faster tier's threshold.
        TileResourcefulNest upgraded = new TileResourcefulNest();
        upgraded.readFromNBT(writeToNBT(new NBTTagCompound()));
        // Replacing the hive recalculates its honey level and does not copy temporary smoke.
        upgraded.carriedHoneyLevel = 0;
        upgraded.scrapeInProgress = false;
        upgraded.smoked = false;
        boolean previouslyPreserved = preserveOnBreak;
        preserveOnBreak = true;
        if (!world.setBlockState(pos, replacement, 3)) {
            preserveOnBreak = previouslyPreserved;
            return false;
        }
        world.setTileEntity(pos, upgraded);
        upgraded.contentsChanged(replacement);
        return true;
    }

    void preserveOnBreak() { preserveOnBreak = true; }
    boolean isPreserved() { return preserveOnBreak; }

    NBTTagCompound writeItemContents(HiveTier tier) {
        // The tier comes from the harvested block: its tile may already be detached.
        NBTTagCompound contents = new NBTTagCompound();
        if (!bees.isEmpty()) contents.setTag("Bees", writeOccupants());
        int level = honeyLevel(tier);
        if (level > 0) contents.setInteger(CARRIED_HONEY_LEVEL, level);
        return contents;
    }

    private void contentsChanged(IBlockState state) {
        markDirty();
        world.notifyBlockUpdate(pos, state, state, 2);
        world.updateComparatorOutputLevel(pos, state.getBlock());
    }

    @Override
    public boolean shouldRefresh(World world, BlockPos pos, IBlockState previous, IBlockState next) {
        return previous.getBlock() != next.getBlock();
    }

    private NBTTagList writeOccupants() {
        NBTTagList occupants = new NBTTagList();
        for (HiveOccupant bee : bees) occupants.appendTag(bee.write());
        return occupants;
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        tag.setTag("Bees", writeOccupants());
        NBTTagList output = new NBTTagList();
        for (ItemStack comb : combs) output.appendTag(comb.writeToNBT(new NBTTagCompound()));
        tag.setTag("Honeycombs", output);
        if (scrapeInProgress) tag.setBoolean("ScrapeInProgress", true);
        if (carriedHoneyLevel > 0) tag.setInteger(CARRIED_HONEY_LEVEL, carriedHoneyLevel);
        else tag.removeTag(CARRIED_HONEY_LEVEL);
        // Only the flag is saved upstream; a reloaded smoke timer expires on the first tick.
        if (smoked) tag.setBoolean("smoked", true);
        else tag.removeTag("smoked");
        return tag;
    }

    @Override
    public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        bees.clear();
        NBTTagList occupants = tag.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < occupants.tagCount(); i++) bees.add(HiveOccupant.read(occupants.getCompoundTagAt(i)));
        combs.clear();
        NBTTagList output = tag.getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < output.tagCount(); i++) {
            ItemStack stack = new ItemStack(output.getCompoundTagAt(i));
            if (!stack.isEmpty()) combs.addLast(stack);
        }
        scrapeInProgress = !combs.isEmpty() && tag.getBoolean("ScrapeInProgress");
        carriedHoneyLevel = combs.isEmpty() ? MathHelper.clamp(tag.getInteger(CARRIED_HONEY_LEVEL), 0, 5) : 0;
        smoked = tag.getBoolean("smoked");
        ticksSmoked = -1;
    }

    @Override
    public NBTTagCompound getUpdateTag() {
        NBTTagCompound tag = super.writeToNBT(new NBTTagCompound());
        tag.setInteger("HoneyLevel", honeyLevel());
        return tag;
    }

    @Override
    public void handleUpdateTag(NBTTagCompound tag) {
        clientHoneyLevel = Math.max(0, Math.min(5, tag.getInteger("HoneyLevel")));
        if (world != null && world.isRemote) world.markBlockRangeForRenderUpdate(pos, pos);
    }

    @Override
    public SPacketUpdateTileEntity getUpdatePacket() { return new SPacketUpdateTileEntity(pos, 0, getUpdateTag()); }

    @Override
    public void onDataPacket(NetworkManager network, SPacketUpdateTileEntity packet) { handleUpdateTag(packet.getNbtCompound()); }
}
