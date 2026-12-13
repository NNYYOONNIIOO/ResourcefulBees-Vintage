package com.teamresourceful.resourcefulbees.smoke.glass.client;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ContainerRepair;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

final class WaxedToolChecks {
    private static final String RB = "resourcefulbees", FFD = "farmers_future_delight";
    private static final String[] TOOLS = {"pickaxe", "axe", "hoe", "shovel", "sword"};
    private static final String[] EN = {"Waxed Pickaxe", "Waxed Axe", "Waxed Hoe", "Waxed Shovel", "Waxed Sword"};
    private static final String[] ZH = {"蜡制镐", "蜡制斧", "蜡制锄", "蜡制锹", "蜡制剑"};
    private static final double[] DAMAGE = {1, 6, 0, 1.5, 3}, SPEED = {-2.8, -3.1, -1, -3, -2.4};

    private WaxedToolChecks() {}

    static void client(Minecraft mc, String language, List<String> evidence) {
        String[] names = "zh_cn".equals(language) ? ZH : EN;
        IBakedModel missing = mc.getBlockRendererDispatcher().getBlockModelShapes().getModelManager().getMissingModel();
        for (int i = 0; i < TOOLS.length; i++) {
            String id = "waxed_" + TOOLS[i];
            ItemStack tool = stack(RB, id);
            check(names[i].equals(tool.getDisplayName()), "Incorrect locale: " + tool.getDisplayName());
            check(tool.getMaxDamage() == 128 && tool.getMaxStackSize() == 1 && tool.getItem().getItemEnchantability(tool) == 32,
                    "Incorrect base durability, stacking or enchantability for " + id);
            check("resourcefulbees".equals(tool.getItem().getCreativeTab().getTabLabel()), "Wrong creative group for " + id);
            IBakedModel model = mc.getRenderItem().getItemModelMesher().getItemModel(tool);
            check(model != missing && ("minecraft:items/wood_" + TOOLS[i]).equals(model.getParticleTexture().getIconName()),
                    "Missing explicit legacy visual fallback for " + id + ": found " + model.getParticleTexture().getIconName());
            check(attribute(tool, SharedMonsterAttributes.ATTACK_DAMAGE.getName()) == DAMAGE[i]
                            && Math.abs(attribute(tool, SharedMonsterAttributes.ATTACK_SPEED.getName()) - SPEED[i]) < .00001,
                    "Wrong actual main-hand attack modifiers for " + id);
            check(tool.getAttributeModifiers(EntityEquipmentSlot.OFFHAND).isEmpty(), "Offhand leaked an attack modifier");
            check(!ForgeRegistries.RECIPES.containsKey(new ResourceLocation(RB, id)), "An unavailable upstream recipe was fabricated");
            evidence.add(tool.getDisplayName() + ": model, main tab, 128 durability and attack modifiers passed");
        }
        ItemStack pickaxe = stack(RB, "waxed_pickaxe"), axe = stack(RB, "waxed_axe"), hoe = stack(RB, "waxed_hoe");
        ItemStack shovel = stack(RB, "waxed_shovel"), sword = stack(RB, "waxed_sword");
        check(pickaxe.getDestroySpeed(Blocks.STONE.getDefaultState()) == 6F && pickaxe.canHarvestBlock(Blocks.DIAMOND_ORE.getDefaultState())
                && !pickaxe.canHarvestBlock(Blocks.OBSIDIAN.getDefaultState()), "Wrong iron-tier pickaxe behavior");
        check(axe.getDestroySpeed(Blocks.LOG.getDefaultState()) == 6F && shovel.getDestroySpeed(Blocks.DIRT.getDefaultState()) == 6F,
                "Wrong axe or shovel mining speed");
        check(hoe.getDestroySpeed(Blocks.LEAVES.getDefaultState()) == 6F && hoe.getDestroySpeed(Blocks.SPONGE.getDefaultState()) == 6F
                && hoe.getDestroySpeed(ffdBlock("sculk_catalyst")) == 6F && hoe.getDestroySpeed(Blocks.DIRT.getDefaultState()) == 1F,
                "Wrong fixed hoe mining speed");
        check(sword.getDestroySpeed(Blocks.WEB.getDefaultState()) == 15F && sword.canHarvestBlock(Blocks.WEB.getDefaultState())
                && sword.getDestroySpeed(Blocks.LEAVES.getDefaultState()) == 1.5F && sword.getDestroySpeed(Blocks.WHEAT.getDefaultState()) == 1F,
                "Wrong fixed sword mining speed");
        evidence.add("iron-tier pickaxe, wood, dirt, leaves, sponge, FFD sculk catalyst and sword/cobweb mining controls passed");
    }

    private static double attribute(ItemStack stack, String name) {
        return stack.getAttributeModifiers(EntityEquipmentSlot.MAINHAND).get(name).stream().mapToDouble(AttributeModifier::getAmount).sum();
    }

    static void anvil(IntegratedServer server, EntityPlayerMP player) throws IOException {
        ItemStack wax = stack(RB, "wax"), ffdHoneycomb = stack(FFD, "honeycomb"), iron = new ItemStack(Items.IRON_INGOT);
        List<String> paths = new ArrayList<>();
        for (String tool : TOOLS) paths.add("waxed_" + tool);
        paths.add("beekeeper_chestplate");
        for (String path : paths) {
            check(repairs(player, path, wax) && !repairs(player, path, ffdHoneycomb) && !repairs(player, path, iron), "Wrong default repair tag for " + path);
        }
        Path pack = player.getServerWorld().getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/rb-wax-repair-witness");
        Path tag = pack.resolve("data/c/tags/item/wax.json");
        Files.createDirectories(tag.getParent());
        Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1,\"description\":\"Wax repair witness\"}}".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW);
        Files.write(tag, "{\"replace\":true,\"values\":[\"minecraft:iron_ingot\"]}".getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        server.getCommandManager().executeCommand(server, "reload");
        for (String path : paths) {
            check(!repairs(player, path, wax) && repairs(player, path, iron) && !repairs(player, path, ffdHoneycomb), "Reloaded nested tag not used for " + path);
        }
        Files.delete(tag);
        server.getCommandManager().executeCommand(server, "reload");
        for (String path : paths) {
            check(repairs(player, path, wax) && !repairs(player, path, iron), "Default tag not restored for " + path);
        }
    }

    private static boolean repairs(EntityPlayerMP player, String path, ItemStack material) {
        ItemStack damaged = stack(RB, path);
        int quarter = damaged.getMaxDamage() / 4;
        damaged.setItemDamage(quarter + 1);
        ContainerRepair anvil = new ContainerRepair(player.inventory, player.getServerWorld(), player.getPosition(), player);
        anvil.getSlot(0).putStack(damaged);
        anvil.getSlot(1).putStack(material.copy());
        ItemStack output = anvil.getSlot(2).getStack();
        if (output.isEmpty()) return false;
        check(output.getItem() == damaged.getItem() && output.getItemDamage() == 1, "Unexpected anvil output for " + path);
        return true;
    }

    private static ItemStack stack(String mod, String path) {
        ResourceLocation id = new ResourceLocation(mod, path);
        Item item = ForgeRegistries.ITEMS.getValue(id);
        check(item != null && id.equals(item.getRegistryName()), "Missing item: " + id);
        return new ItemStack(item);
    }

    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private static IBlockState ffdBlock(String name) {
        ResourceLocation id = new ResourceLocation(FFD, name);
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        check(block != null && id.equals(block.getRegistryName()), "Unregistered FFD block: " + id);
        return block.getDefaultState();
    }
}
