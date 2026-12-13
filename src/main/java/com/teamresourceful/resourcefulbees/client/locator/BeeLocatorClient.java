package com.teamresourceful.resourcefulbees.client.locator;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.client.GuiEntityPreview;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.locator.LocatorBinding;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.BitSet;
import java.util.List;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class BeeLocatorClient {
    private static final String TEXT = "gui.resourcefulbees.bee_locator.";
    private static final BitSet SEARCHING = new BitSet();
    private static WeakReference<EntityPlayer> owner = new WeakReference<>(null);
    private static WeakReference<EntityLivingBase> hudPreview = new WeakReference<>(null);
    private static ResourceLocation hudBee;

    private BeeLocatorClient() {}

    @SubscribeEvent public static void models(ModelRegistryEvent event) {
        Item locator = ForgeRegistries.ITEMS.getValue(BeeLocatorItem.ID);
        if (locator instanceof BeeLocatorItem) {
            ModelLoader.setCustomModelResourceLocation(locator, 0, new ModelResourceLocation(BeeLocatorItem.ID, "inventory"));
        }
    }

    public static void open(int dimension, int slot, List<ResourceLocation> choices) {
        Minecraft mc = Minecraft.getMinecraft();
        mc.addScheduledTask(() -> {
            EntityPlayer player = mc.player;
            if (player != null && player.dimension == dimension && !BeeLocatorItem.inSlot(player, slot).isEmpty()) {
                mc.displayGuiScreen(new GuiBeeLocator(slot, choices));
            }
        });
    }

    public static void status(int slot, boolean active) {
        Minecraft mc = Minecraft.getMinecraft();
        mc.addScheduledTask(() -> {
            EntityPlayer player = mc.player;
            setOwner(player);
            if (player != null && slot < player.inventory.getSizeInventory()) SEARCHING.set(slot, active);
        });
    }

    public static boolean isSearching(ItemStack stack) {
        EntityPlayer player = Minecraft.getMinecraft().player;
        setOwner(player);
        if (player != null) {
            for (int slot = SEARCHING.nextSetBit(0); slot >= 0; slot = SEARCHING.nextSetBit(slot + 1)) {
                if (BeeLocatorItem.inSlot(player, slot) == stack) return true;
            }
        }
        return false;
    }

    private static void setOwner(@Nullable EntityPlayer player) {
        if (owner.get() == player) return;
        owner = new WeakReference<>(player);
        SEARCHING.clear();
    }

    @SubscribeEvent public static void overlay(RenderGameOverlayEvent.Post event) {
        if (event.getType() != RenderGameOverlayEvent.ElementType.ALL) return;
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayer player = mc.player;
        if (player == null || mc.world == null || mc.gameSettings.hideGUI) return;
        LocatorBinding binding = LocatorBinding.read(BeeLocatorItem.held(player));
        if (binding == null || !BeeContent.isDefined(binding.bee)) return;

        EntityLivingBase preview = hudPreview.get();
        if (preview == null || preview.world != mc.world || !binding.bee.equals(hudBee)) {
            hudBee = binding.bee;
            preview = preview(hudBee);
            hudPreview = new WeakReference<>(preview);
        }
        if (preview == null) return;

        Gui.drawRect(0, 0, 150, 50, 0x4F000000);
        GuiEntityPreview.drawLocatorHud(mc, preview);
        FontRenderer font = mc.fontRenderer;
        // The fixed overlay does not clip text to its nominal backdrop width.
        font.drawString(name(binding.bee), 45, 5, 0xFF1DB954);
        small(font, I18n.format(TEXT + "location", binding.position.getX(), binding.position.getZ()), 45, 20);
        // The legacy client player rounds X/Z with +0.5 in getPosition(); upstream blockPosition floors.
        BlockPos playerBlock = new BlockPos(player.posX, player.posY, player.posZ);
        String middle = binding.dimension == player.dimension
                ? I18n.format(TEXT + "distance", binding.distance(playerBlock))
                : I18n.format(TEXT + "dimension", dimensionName(binding.dimensionName));
        small(font, middle, 45, 30);
        small(font, I18n.format(TEXT + "biome", biomeName(binding.biome)), 45, 40);
    }

    static String name(ResourceLocation id) {
        String key = "entity." + PortContent.translationPath(id) + ".name";
        return I18n.hasKey(key) ? I18n.format(key) : id.toString();
    }

    private static String biomeName(ResourceLocation id) {
        String key = "biome." + PortContent.translationPath(id);
        if (I18n.hasKey(key)) return I18n.format(key);
        // The legacy base Nether biome is minecraft:hell, even for FFD's Nether Wastes.
        if ("biome.minecraft.hell".equals(key)) {
            String modern = "biome.minecraft.nether_wastes";
            String ffd = "biome.farmers_future_delight.nether_wastes";
            if (I18n.hasKey(modern)) return I18n.format(modern);
            if (I18n.hasKey(ffd)) return I18n.format(ffd);
        }
        Biome biome = ForgeRegistries.BIOMES.getValue(id);
        return biome == null || !id.equals(biome.getRegistryName()) ? id.toString() : biome.getBiomeName();
    }

    private static String dimensionName(String name) {
        String key = "dimension." + name.replace(':', '.');
        if (I18n.hasKey(key)) return I18n.format(key);
        key = TEXT + key;
        if (I18n.hasKey(key)) return I18n.format(key);
        return name;
    }

    private static void small(FontRenderer font, String text, int x, int y) {
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(x, y, 0);
            GlStateManager.scale(.75F, .75F, 1F);
            font.drawString(text, 0, 0, 0xFFFFFFFF);
        } finally {
            GlStateManager.popMatrix();
        }
    }

    @Nullable static EntityLivingBase preview(ResourceLocation id) {
        Minecraft mc = Minecraft.getMinecraft();
        Entity entity = mc.world == null ? null : EntityList.createEntityByIDFromName(id, mc.world);
        if (!(entity instanceof EntityLivingBase)) return null;
        EntityLivingBase preview = (EntityLivingBase) entity;
        GuiEntityPreview.prepare(preview);
        return preview;
    }
}
