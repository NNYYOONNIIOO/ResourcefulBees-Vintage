package com.teamresourceful.resourcefulbees.beebox;

import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import net.minecraft.entity.EntityList;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.util.Constants;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;

public final class BeeBoxOccupants {
    private static final String KEY = "occupants";
    public static final int CAPACITY = 10;

    private BeeBoxOccupants() {}

    public static NBTTagList read(ItemStack stack) { return read(stack.getTagCompound()); }

    static NBTTagList read(@Nullable NBTTagCompound tag) {
        NBTTagList result = new NBTTagList();
        if (tag == null) return result;
        NBTTagList list = tag.getTagList(KEY, Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound entry = list.getCompoundTagAt(i);
            if (entry.hasKey("EntityType", Constants.NBT.TAG_STRING) && entry.hasKey("EntityData", Constants.NBT.TAG_COMPOUND)) result.appendTag(entry.copy());
        }
        return result;
    }

    static void write(NBTTagCompound tag, NBTTagList occupants) {
        if (occupants.hasNoTags()) tag.removeTag(KEY);
        else tag.setTag(KEY, occupants.copy());
    }

    public static boolean capture(ItemStack stack, EntityBee bee) {
        NBTTagList occupants = read(stack);
        if (occupants.tagCount() >= CAPACITY) return false;
        NBTTagCompound entry = capture(bee);
        if (entry == null) return false;
        occupants.appendTag(entry);
        NBTTagCompound tag = stack.hasTagCompound() ? stack.getTagCompound() : new NBTTagCompound();
        write(tag, occupants);
        stack.setTagCompound(tag);
        return true;
    }

    @Nullable static NBTTagCompound capture(EntityBee bee) {
        ResourceLocation type = EntityList.getKey(bee);
        NBTTagCompound contents = BeeInContainer.capture(bee);
        if (type == null || contents == null) return null;
        NBTTagCompound entry = new NBTTagCompound();
        entry.setString("EntityType", type.toString());
        entry.setTag("EntityData", contents);
        entry.setLong("InsertionTime", bee.world.getTotalWorldTime());
        return entry;
    }
}
