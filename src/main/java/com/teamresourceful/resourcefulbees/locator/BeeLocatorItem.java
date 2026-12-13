package com.teamresourceful.resourcefulbees.locator;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.item.LegacyNamedItem;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import javax.annotation.Nullable;
import java.util.List;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeLocatorItem extends LegacyNamedItem {
    public static final ResourceLocation ID = PortContent.id("bee_locator");

    private BeeLocatorItem() {
        setRegistryName(ID);
        setUnlocalizedName(PortContent.translationPath(ID));
        setMaxStackSize(1);
        setCreativeTab(CreativeTabs.TOOLS);
    }

    @SubscribeEvent public static void register(RegistryEvent.Register<Item> event) {
        event.getRegistry().register(new BeeLocatorItem());
    }

    @Override public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack held = player.getHeldItem(hand);
        if (!world.isRemote && player instanceof EntityPlayerMP) {
            // The last legacy inventory slot is the actual offhand (40), not modern BODY/SADDLE.
            int slot = hand == EnumHand.MAIN_HAND ? player.inventory.currentItem : player.inventory.getSizeInventory() - 1;
            BeeLocatorNetwork.open((EntityPlayerMP) player, slot);
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, held);
    }

    public static ItemStack inSlot(EntityPlayer player, int slot) {
        if (slot < 0 || slot >= player.inventory.getSizeInventory()) return ItemStack.EMPTY;
        ItemStack stack = player.inventory.getStackInSlot(slot);
        return stack.getItem() instanceof BeeLocatorItem ? stack : ItemStack.EMPTY;
    }

    public static ItemStack held(EntityPlayer player) {
        ItemStack main = player.getHeldItemMainhand();
        if (main.getItem() instanceof BeeLocatorItem) return main;
        ItemStack off = player.getHeldItemOffhand();
        return off.getItem() instanceof BeeLocatorItem ? off : ItemStack.EMPTY;
    }

    @Override @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> lines, ITooltipFlag flag) {
        if (ResourcefulBees.proxy.isLocatorSearching(stack)) {
            lines.add(TextFormatting.YELLOW + text("searching"));
            return;
        }
        LocatorBinding data = LocatorBinding.read(stack);
        if (data == null) {
            lines.add(TextFormatting.DARK_GRAY + text("not_searching"));
            return;
        }
        lines.add(TextFormatting.GRAY + text("bee", data.bee.toString()));
        lines.add(TextFormatting.GRAY + text("biome", data.biome.toString()));
        lines.add(TextFormatting.GRAY + text("position", data.position.getX(), data.position.getY(), data.position.getZ()));
    }

    @SideOnly(Side.CLIENT)
    private static String text(String key, Object... args) {
        return new TextComponentTranslation("tooltip.resourcefulbees.bee_locator." + key, args).getUnformattedText();
    }

    @Override public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || oldStack.getItem() != newStack.getItem();
    }
}
