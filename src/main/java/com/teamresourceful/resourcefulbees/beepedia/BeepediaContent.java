package com.teamresourceful.resourcefulbees.beepedia;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.item.LegacyNamedItem;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeepediaContent {
    public static final ResourceLocation SURVIVAL = PortContent.id("beepedia");
    public static final ResourceLocation CREATIVE = PortContent.id("beepedia_creative");

    private BeepediaContent() {}

    @SubscribeEvent public static void register(RegistryEvent.Register<Item> event) {
        event.getRegistry().registerAll(book(SURVIVAL, false), book(CREATIVE, true));
    }

    private static Item book(ResourceLocation id, boolean creative) {
        return new Book(creative).setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id))
                .setMaxStackSize(1).setCreativeTab(CreativeTabs.TOOLS);
    }

    private static final class Book extends LegacyNamedItem {
        private final boolean creative;
        private Book(boolean creative) { this.creative = creative; }

        @Override public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
            if (world.isRemote) ResourcefulBees.proxy.openBeepedia(creative);
            return new ActionResult<>(EnumActionResult.SUCCESS, player.getHeldItem(hand));
        }

        @Override public boolean itemInteractionForEntity(ItemStack stack, EntityPlayer player, EntityLivingBase target, EnumHand hand) {
            if (!(target instanceof EntityResourcefulBee)) return false;
            if (player instanceof EntityPlayerMP) {
                BeepediaDiscovery.discover((EntityPlayerMP) player, ((EntityResourcefulBee) target).definition().id());
            }
            return true;
        }
    }
}
