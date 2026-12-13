package com.teamresourceful.resourcefulbees.item;

import com.google.gson.JsonParseException;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import javax.annotation.Nullable;

public final class ItemBeeJar extends Item {
    private static final String OCCUPANT = "JarBee";
    private static final LegacyColor VANILLA_BEE = LegacyColor.solid(15582019);

    public ItemBeeJar() {
        setMaxStackSize(16);
        // The original item model already has the matching vanilla predicate.
        addPropertyOverride(new ResourceLocation("filled"), (stack, world, entity) -> isFilled(stack) ? 1F : 0F);
    }

    @Override
    public boolean itemInteractionForEntity(ItemStack stack, EntityPlayer player, EntityLivingBase target, EnumHand hand) {
        if (!(target instanceof EntityBee) || !target.isEntityAlive() || isFilled(stack) || stack.isEmpty()) return false;
        if (target.world.isRemote) return true;
        EntityBee bee = (EntityBee) target;
        NBTTagCompound data = BeeInContainer.capture(bee);
        if (data == null) return false;
        ResourceLocation id = EntityList.getKey(bee);
        LegacyColor color = bee instanceof EntityResourcefulBee ? ((EntityResourcefulBee) bee).definition().jarColor() : VANILLA_BEE;
        ITextComponent name = bee.hasCustomName() ? new TextComponentString(bee.getCustomNameTag()) : speciesName(id);
        NBTTagCompound occupant = occupant(id, name, color, bee.world.getTotalWorldTime());
        occupant.setTag("EntityData", data);
        if (stack.getCount() > 1) {
            ItemStack single = new ItemStack(this);
            single.setTagInfo(OCCUPANT, occupant);
            stack.shrink(1);
            giveOrDrop(player, single);
        } else stack.setTagInfo(OCCUPANT, occupant);
        player.setHeldItem(hand, stack);
        bee.world.playSound(null, bee.posX, bee.posY, bee.posZ, FFDSounds.BEE_ENTER_HIVE, SoundCategory.BLOCKS, 1F, 1F);
        player.swingArm(hand);
        bee.setDead();
        return true;
    }

    @Override
    public EnumActionResult onItemUse(EntityPlayer player, World world, BlockPos pos, EnumHand hand, EnumFacing facing,
                                      float x, float y, float z) {
        ItemStack stack = player.getHeldItem(hand);
        NBTTagCompound occupant = data(stack);
        if (occupant == null) return EnumActionResult.FAIL;
        if (world.isRemote) return EnumActionResult.SUCCESS;
        BlockPos target = pos.offset(facing);
        if (!world.isBlockLoaded(target) || !player.canPlayerEdit(target, facing, stack)) return EnumActionResult.FAIL;
        NBTTagCompound snapshot = occupant.hasKey("EntityData", Constants.NBT.TAG_COMPOUND) ? occupant.getCompoundTag("EntityData") : null;
        if (snapshot != null && snapshot.hasKey("Dimension")) {
            // Forge reads this into the entity; the release world, not its old snapshot, owns the dimension.
            snapshot = snapshot.copy();
            snapshot.removeTag("Dimension");
        }
        ResourceLocation id = snapshot != null && snapshot.hasKey("id", Constants.NBT.TAG_STRING)
                ? readId(snapshot.getString("id")) : readSpecies(occupant);
        Entity entity = BeeInContainer.releaseJar(id, snapshot, occupant.getLong("InsertionTime"), world);
        if (entity != null) {
            if (entity instanceof EntityLiving) ((EntityLiving) entity).enablePersistence();
            BeeInContainer.position(entity, target, facing);
            world.playSound(null, pos, FFDSounds.BEE_EXIT_HIVE, SoundCategory.BLOCKS, 1F, 1F);
            world.spawnEntity(entity);
        }
        if (!player.capabilities.isCreativeMode) {
            stack.shrink(1);
            giveOrDrop(player, new ItemStack(this));
        }
        return EnumActionResult.SUCCESS;
    }

    /** Type-only jars are also used by original machine outputs and trades. */
    public ItemStack displayJar(ResourceLocation id, LegacyColor color) {
        return filledJar(id, speciesName(id), color, 0L, null);
    }

    /** The displayed entity and the optional captured entity's own typed snapshot are independent. */
    public ItemStack filledJar(ResourceLocation id, ITextComponent name, LegacyColor color, long insertionTime,
                               @Nullable NBTTagCompound snapshot) {
        ItemStack jar = new ItemStack(this);
        NBTTagCompound data = occupant(id, name, color, insertionTime);
        if (snapshot != null) data.setTag("EntityData", snapshot.copy());
        jar.setTagInfo(OCCUPANT, data);
        return jar;
    }

    public static boolean isFilled(ItemStack stack) { return data(stack) != null; }

    public static boolean hasCapturedBee(ItemStack stack) {
        NBTTagCompound occupant = data(stack);
        return occupant != null && occupant.hasKey("EntityData", Constants.NBT.TAG_COMPOUND)
                && !occupant.getCompoundTag("EntityData").hasNoTags();
    }

    @Nullable
    public static ResourceLocation species(ItemStack stack) {
        NBTTagCompound data = data(stack);
        return data == null ? null : readSpecies(data);
    }

    private static ResourceLocation readSpecies(NBTTagCompound data) { return readId(data.getString("EntityType")); }

    private static ResourceLocation readId(String value) {
        int split = value.indexOf(':');
        // The old single-argument constructor treats a one-letter namespace as minecraft.
        return split < 0 ? new ResourceLocation(value) : new ResourceLocation(value.substring(0, split), value.substring(split + 1));
    }

    public static int tint(ItemStack stack) {
        NBTTagCompound data = data(stack);
        return data == null ? -1 : (data.getBoolean("Rainbow") ? LegacyColor.RAINBOW.rgb() : data.getInteger("Color"));
    }

    @Override
    public String getItemStackDisplayName(ItemStack stack) {
        NBTTagCompound data = data(stack);
        if (data == null) return new TextComponentTranslation("item.resourcefulbees.bee_jar_empty").getUnformattedText();
        ITextComponent name = null;
        try { name = ITextComponent.Serializer.jsonToComponent(data.getString("DisplayName")); }
        catch (JsonParseException ignored) { /* Older/custom item data can omit the display name. */ }
        if (name == null) name = speciesName(readSpecies(data));
        return new TextComponentTranslation("item.resourcefulbees.bee_jar_filled")
                .appendSibling(new TextComponentTranslation("item.resourcefulbees.bee_box.entity_name", name)).getUnformattedText();
    }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || oldStack.getItem() != newStack.getItem();
    }

    @Nullable
    private static NBTTagCompound data(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        if (stack.isEmpty() || !(stack.getItem() instanceof ItemBeeJar) || tag == null) return null;
        NBTTagCompound occupant = tag.getCompoundTag(OCCUPANT);
        return occupant.hasKey("EntityType", Constants.NBT.TAG_STRING) ? occupant : null;
    }

    private static NBTTagCompound occupant(ResourceLocation id, ITextComponent name, LegacyColor color, long insertionTime) {
        NBTTagCompound data = new NBTTagCompound();
        data.setString("EntityType", id.toString());
        data.setLong("InsertionTime", insertionTime);
        data.setString("DisplayName", ITextComponent.Serializer.componentToJson(name));
        if (color.animated()) data.setBoolean("Rainbow", true);
        else data.setInteger("Color", color.rgb());
        return data;
    }

    private static ITextComponent speciesName(ResourceLocation id) {
        return new TextComponentTranslation("entity." + PortContent.translationPath(id) + ".name");
    }

    private static void giveOrDrop(EntityPlayer player, ItemStack stack) {
        if (!player.addItemStackToInventory(stack)) player.dropItem(stack, false);
    }
}
