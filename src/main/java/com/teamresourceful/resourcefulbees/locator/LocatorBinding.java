package com.teamresourceful.resourcefulbees.locator;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants.NBT;

import javax.annotation.Nullable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only the completed binding is saved and copied with the item. */
public final class LocatorBinding {
    private static final String KEY = "resourcefulbees:bee_locator_data";
    private static final Pattern ID = Pattern.compile("([a-z0-9_.-]+):([a-z0-9_./-]+)");
    public final BlockPos position;
    public final ResourceLocation biome, bee;
    public final int dimension;
    public final String dimensionName;

    LocatorBinding(BlockPos position, ResourceLocation biome, ResourceLocation bee, World world) {
        this(position, biome, bee, world.provider.getDimension(), name(world.provider.getDimensionType()));
    }

    private LocatorBinding(BlockPos position, ResourceLocation biome, ResourceLocation bee, int dimension, String dimensionName) {
        this.position = position.toImmutable();
        this.biome = biome;
        this.bee = bee;
        this.dimension = dimension;
        this.dimensionName = dimensionName;
    }

    private static String name(DimensionType type) {
        if (type == DimensionType.OVERWORLD) return "minecraft:overworld";
        if (type == DimensionType.NETHER) return "minecraft:the_nether";
        if (type == DimensionType.THE_END) return "minecraft:the_end";
        return type.getName(); // Forge dimension types do not necessarily have registry IDs in 1.12.
    }

    @Nullable public static LocatorBinding read(ItemStack stack) {
        NBTTagCompound root = stack.getTagCompound();
        if (root == null || !root.hasKey(KEY, NBT.TAG_COMPOUND)) return null;
        NBTTagCompound data = root.getCompoundTag(KEY);
        ResourceLocation biome = id(data.getString("biome")), bee = id(data.getString("bee"));
        if (biome == null || bee == null || !data.hasKey("x", NBT.TAG_INT) || !data.hasKey("y", NBT.TAG_INT)
                || !data.hasKey("z", NBT.TAG_INT) || !data.hasKey("dimension", NBT.TAG_INT)
                || !data.hasKey("dimension_name", NBT.TAG_STRING)) return null;
        return new LocatorBinding(new BlockPos(data.getInteger("x"), data.getInteger("y"), data.getInteger("z")),
                biome, bee, data.getInteger("dimension"), data.getString("dimension_name"));
    }

    static void write(ItemStack stack, @Nullable LocatorBinding binding) {
        if (binding == null) {
            if (stack.hasTagCompound()) stack.getTagCompound().removeTag(KEY);
            return;
        }
        NBTTagCompound data = new NBTTagCompound();
        data.setInteger("x", binding.position.getX());
        data.setInteger("y", binding.position.getY());
        data.setInteger("z", binding.position.getZ());
        data.setString("biome", binding.biome.toString());
        data.setString("bee", binding.bee.toString());
        data.setInteger("dimension", binding.dimension);
        data.setString("dimension_name", binding.dimensionName);
        stack.setTagInfo(KEY, data);
    }

    @Nullable static ResourceLocation id(String value) {
        Matcher match = ID.matcher(value);
        // The one-argument 1.12 constructor misparses one-character namespaces.
        return match.matches() ? new ResourceLocation(match.group(1), match.group(2)) : null;
    }

    public long distance(BlockPos from) {
        return Math.abs((long) position.getX() - from.getX()) + Math.abs((long) position.getZ() - from.getZ());
    }
}
