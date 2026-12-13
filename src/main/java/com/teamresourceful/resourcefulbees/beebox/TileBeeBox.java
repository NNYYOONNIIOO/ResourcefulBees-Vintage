package com.teamresourceful.resourcefulbees.beebox;

import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.Set;

public final class TileBeeBox extends TileEntity {
    private NBTTagList occupants = new NBTTagList();

    public int beeCount() { return occupants.tagCount(); }

    public boolean storeBee(EntityBee bee) {
        if (beeCount() >= BeeBoxOccupants.CAPACITY) return false;
        NBTTagCompound entry = BeeBoxOccupants.capture(bee);
        if (entry == null) return false;
        occupants.appendTag(entry);
        markDirty();
        return true;
    }

    void takeFrom(ItemStack stack) {
        NBTTagList carried = BeeBoxOccupants.read(stack);
        // ItemBlock has already applied any accepted BlockEntityTag. A portable box
        // only writes a list when filled, so an empty result is not a clear command.
        if (carried.hasNoTags()) return;
        occupants = carried;
        markDirty();
    }

    ItemStack portableDrop(BlockBeeBox block) {
        ItemStack stack = new ItemStack(block);
        if (beeCount() > 0) {
            NBTTagCompound tag = new NBTTagCompound();
            BeeBoxOccupants.write(tag, occupants);
            stack.setTagCompound(tag);
        }
        return stack;
    }

    void summon() {
        if (!(world instanceof WorldServer)) return;
        WorldServer server = (WorldServer) world;
        Set<ResourceLocation> inhabitants = BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS);
        NBTTagList remaining = new NBTTagList();
        for (int i = 0; i < occupants.tagCount(); i++) {
            NBTTagCompound entry = occupants.getCompoundTagAt(i);
            ResourceLocation type = new ResourceLocation(entry.getString("EntityType"));
            EntityBee bee = inhabitants.contains(type)
                    ? BeeInContainer.release(type, entry.getCompoundTag("EntityData"), entry.getLong("InsertionTime"), server)
                    : null;
            if (bee == null || server.getEntityFromUuid(bee.getUniqueID()) != null) {
                remaining.appendTag(entry);
                continue;
            }
            bee.setLocationAndAngles(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D, bee.rotationYaw, bee.rotationPitch);
            if (!world.spawnEntity(bee)) remaining.appendTag(entry);
        }
        occupants = remaining;
        markDirty();
    }

    @Override public void readFromNBT(NBTTagCompound tag) {
        super.readFromNBT(tag);
        occupants = BeeBoxOccupants.read(tag);
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        super.writeToNBT(tag);
        BeeBoxOccupants.write(tag, occupants);
        return tag;
    }
}
