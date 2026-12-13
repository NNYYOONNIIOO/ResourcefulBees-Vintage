package com.teamresourceful.resourcefulbees.beehouse;

import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Shared occupant lifecycle for the two-block bee houses, independent of the kind of nectar output. */
public abstract class TileBeeHouse extends TileEntity implements ITickable {
    private int ticksSinceBeesFlagged;
    private final List<ApiaryOccupant> bees = new ArrayList<>();
    private final List<ApiaryOccupant> occupants = Collections.unmodifiableList(bees);

    protected abstract int capacity();
    protected abstract int maxSavedOccupants();
    protected abstract int occupationTime(EntityResourcefulBee bee);
    protected abstract void deliverNectar(EntityResourcefulBee bee);

    /** Opt in to the exact FFD native bee, not arbitrary EntityBee subclasses. */
    @Nullable protected NativeBeeSupport nativeBeeSupport() { return null; }

    @Nullable private NativeBeeSupport nativeSupportFor(@Nullable EntityBee bee) {
        return bee != null && bee.getClass() == EntityBee.class ? nativeBeeSupport() : null;
    }

    protected static final class NativeBeeSupport {
        private final int occupationTime;
        private final Consumer<EntityBee> deliverNectar;

        public NativeBeeSupport(int occupationTime, Consumer<EntityBee> deliverNectar) {
            this.occupationTime = occupationTime;
            this.deliverNectar = deliverNectar;
        }
    }

    public List<ApiaryOccupant> bees() { return occupants; }
    public boolean canEnter() { return bees.size() < capacity(); }

    public boolean tryEnter(EntityBee bee) {
        if (!(world instanceof WorldServer) || bee == null || bee.world != world || !bee.isEntityAlive() || !canEnter()) return false;
        NativeBeeSupport nativeBee = nativeSupportFor(bee);
        if ((nativeBee == null && !(bee instanceof EntityResourcefulBee))
                || bees.stream().anyMatch(occupant -> occupant.id().equals(bee.getUniqueID()))) return false;
        bee.dismountRidingEntity();
        bee.removePassengers();
        if (bee.getLeashed()) bee.clearLeashed(true, false);
        int duration = nativeBee != null ? nativeBee.occupationTime : occupationTime((EntityResourcefulBee) bee);
        ApiaryOccupant occupant = ApiaryOccupant.capture(bee, duration);
        if (occupant == null) return false;
        bees.add(occupant);
        world.playSound(null, pos, FFDSounds.BEE_ENTER_HIVE, SoundCategory.BLOCKS, 1F, 1F);
        bee.setDead();
        occupantsChanged();
        return true;
    }

    public boolean toggle(UUID bee) {
        if (world == null || world.isRemote) return false;
        for (ApiaryOccupant occupant : bees) if (occupant.id().equals(bee)) {
            occupant.toggle();
            occupantsChanged();
            return true;
        }
        return false;
    }

    @Override public void update() {
        if (!(world instanceof WorldServer)) return;
        IBlockState state = world.getBlockState(pos);
        if (!(state.getBlock() instanceof BlockBeeHouse)) return;
        tickOccupants(state);
        // Apiaries and Flow Hives flag after release, including bees that just emerged.
        if (ticksSinceBeesFlagged++ == 80) {
            EntityResourcefulBee.flagNearHive(world, pos);
            ticksSinceBeesFlagged = 0;
        }
    }

    private void tickOccupants(IBlockState state) {
        if (bees.isEmpty()) return;
        world.markChunkDirty(pos, this);
        boolean released = false;
        boolean faster = BeekeeperContent.accelerates(world, pos);
        for (Iterator<ApiaryOccupant> iterator = bees.iterator(); iterator.hasNext();) {
            ApiaryOccupant bee = iterator.next();
            if (faster) bee.tick();
            if (bee.tick() && release(bee, state.getValue(BeeHousePart.FACING))) {
                iterator.remove();
                released = true;
            }
        }
        if (released) occupantsChanged();
        if (!bees.isEmpty() && world.rand.nextDouble() < .005) world.playSound(null, pos, FFDSounds.BEEHIVE_WORK, SoundCategory.BLOCKS, 1F, 1F);
    }

    private boolean release(ApiaryOccupant occupant, EnumFacing face) {
        BlockPos exit = pos.offset(face);
        if (!world.isBlockLoaded(exit) || world.getBlockState(exit).getCollisionBoundingBox(world, exit) != Block.NULL_AABB) return false;
        Entity existing = ((WorldServer) world).getEntityFromUuid(occupant.id());
        if (existing != null && !existing.isDead) return false;
        EntityBee bee = occupant.create(world);
        NativeBeeSupport nativeBee = nativeSupportFor(bee);
        if (nativeBee == null && !(bee instanceof EntityResourcefulBee)) return false;
        BeeInContainer.position(bee, pos, face);
        bee.setHivePos(pos);
        if (!world.spawnEntity(bee)) return false;
        if (occupant.nectar()) {
            bee.onHoneyDelivered();
            if (nativeBee != null) nativeBee.deliverNectar.accept(bee);
            else deliverNectar((EntityResourcefulBee) bee);
        }
        world.playSound(null, pos, FFDSounds.BEE_EXIT_HIVE, SoundCategory.BLOCKS, 1F, 1F);
        return true;
    }

    protected void occupantsChanged() {
        markDirty();
        if (world != null && !world.isRemote) {
            IBlockState state = world.getBlockState(pos);
            world.notifyBlockUpdate(pos, state, state, 2);
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        NBTTagList list = new NBTTagList();
        for (ApiaryOccupant bee : bees) list.appendTag(bee.write());
        tag.setTag("Bees", list);
        return tag;
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        bees.clear();
        NBTTagList data = tag.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        int limit = Math.max(0, maxSavedOccupants());
        Set<UUID> seen = new HashSet<>();
        for (int i = 0; i < data.tagCount() && bees.size() < limit; i++) {
            ApiaryOccupant bee = ApiaryOccupant.read(data.getCompoundTagAt(i));
            if (bee != null && seen.add(bee.id())) bees.add(bee);
        }
    }
}
