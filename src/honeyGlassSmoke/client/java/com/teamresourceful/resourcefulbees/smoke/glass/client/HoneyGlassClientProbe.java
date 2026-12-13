package com.teamresourceful.resourcefulbees.smoke.glass.client;

import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbhoneyglassclient", name = "RB Honey Glass Release Probe", version = "1",
        dependencies = "required-after:resourcefulbees", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = "rbhoneyglassclient", value = Side.CLIENT)
public final class HoneyGlassClientProbe {
    private static final String WORLD = "HoneyGlassProbe";
    private static final ResourceLocation HONEYCOMB = id("resourcefulbees", "resourcefulbees/honeycomb");
    private static final String SPRITE = "farmers_future_delight:block/honey_block_bottom";
    private static final String[] GLASS = {"honey_glass", "honey_glass_player"};
    private static final String[] RECIPES = {"honey_glass", "honey_glass_player", "honey_glass_inverse"};
    private static final List<String> EVIDENCE = new ArrayList<>();
    private static final String LANGUAGE = System.getProperty("rb.honeyGlassClient.language", "");
    private static int stage;
    private static int frames;
    private static long deadline;
    private static Future<Boolean> inventory;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || LANGUAGE.isEmpty() || stage >= 3) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (stage == 0 && client.currentScreen instanceof GuiMainMenu) {
                Path dir = client.mcDataDir.toPath();
                require(Files.isRegularFile(dir.resolve(".rb-honey-glass-client")) && !Files.exists(dir.resolve("saves").resolve(WORLD)),
                        "Must use a staged, unused client profile");
                require(LANGUAGE.equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode()), "Wrong locale");
                modelChecks(client);
                verifyAdditionalNames();
                WaxedToolChecks.client(client, LANGUAGE, EVIDENCE);
                if ("zh_cn".equals(LANGUAGE)) verifyChineseMessages();
                stage = 1;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
                client.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT));
            } else if (stage == 1 && client.world != null && client.player != null && client.getIntegratedServer() != null) {
                IntegratedServer server = client.getIntegratedServer();
                UUID player = client.player.getUniqueID();
                inventory = server.callFromMainThread(() -> verifyUnlocks(server, player));
                stage = 2;
            } else if (stage == 2 && inventory.isDone()) {
                require(inventory.get(), "Inventory recipe rewards failed");
                Advancement honeycomb = client.getConnection().getAdvancementManager().getAdvancementList().getAdvancement(HONEYCOMB);
                if (honeycomb != null && Arrays.stream(RECIPES).map(HoneyGlassClientProbe::recipe).allMatch(client.player.getRecipeBook()::isUnlocked)) {
                    verifyAdvancementName(honeycomb.getDisplay());
                    EVIDENCE.add("six real anvil inputs use #waxed_tool_materials: wax, not FFD honeycomb; a world pack switches to iron and restores on reload");
                    EVIDENCE.add("hidden unlocks: rainbow=no, player-only glass=no, FFD honey=craft, bee glass=both conversions; all synced to client");
                    client.displayGuiScreen(new GlassWitness());
                    stage = 3;
                }
            }
            if ((stage == 1 || stage == 2) && System.nanoTime() > deadline) throw new AssertionError("Timed out waiting for a connected player and recipe sync");
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private static void modelChecks(Minecraft client) {
        boolean chinese = "zh_cn".equals(LANGUAGE);
        require(chinese || "en_us".equals(LANGUAGE), "Unsupported probe locale");
        String[] names = chinese ? new String[]{"\u00a76蜂蜜玻璃（蜜蜂）", "\u00a76蜂蜜玻璃（玩家）"}
                : new String[]{"\u00a76Honey Glass (Bee)", "\u00a76Honey Glass (Player)"};
        BlockRendererDispatcher blocks = client.getBlockRendererDispatcher();
        IBakedModel missing = blocks.getBlockModelShapes().getModelManager().getMissingModel();
        TextureAtlasSprite sprite = client.getTextureMapBlocks().getAtlasSprite(SPRITE);
        require(SPRITE.equals(sprite.getIconName()) && sprite.getFrameCount() > 0
                && Arrays.stream(sprite.getFrameTextureData(0)[0]).allMatch(pixel -> (pixel >>> 24) == 129), "Lost the original texture's alpha");
        for (int index = 0; index < GLASS.length; index++) {
            String name = GLASS[index];
            ItemStack stack = stack("resourcefulbees", name);
            Block block = Block.getBlockFromItem(stack.getItem());
            CreativeTabs tab = stack.getItem().getCreativeTab();
            require(Item.getItemFromBlock(block) == stack.getItem() && tab != null && "resourcefulbees".equals(tab.getTabLabel()),
                    "Missing Resourceful Bees main tab entry for " + name);
            require(names[index].equals(stack.getDisplayName()), "Unexpected display name: " + stack.getDisplayName());
            require(names[index].equals(block.getLocalizedName()), "Unexpected block name: " + block.getLocalizedName());
            IBlockState state = block.getDefaultState();
            require(block.canRenderInLayer(state, BlockRenderLayer.TRANSLUCENT)
                    && Arrays.stream(BlockRenderLayer.values()).filter(layer -> layer != BlockRenderLayer.TRANSLUCENT)
                    .noneMatch(layer -> block.canRenderInLayer(state, layer)), "Wrong world render layer: " + name);
            quads(blocks.getModelForState(state), missing, state, sprite, name + " block");
            quads(client.getRenderItem().getItemModelMesher().getItemModel(stack), missing, null, sprite, name + " item");
            EVIDENCE.add(name + " " + LANGUAGE + " name=" + names[index] + "; block and item each bake six original-texture faces; translucent world layer, alpha=129/255");
        }
    }

    private static void verifyAdditionalNames() {
        String[] ids = {"apiary_pollen_upgrade", "bee_pottery_sherd", "honeycomb_pottery_sherd", "courier_bee_spawn_egg", "honey_pot"};
        String[] names = "zh_cn".equals(LANGUAGE)
                ? new String[]{"蜂场花粉升级", "蜜蜂纹样陶片", "蜜脾纹样陶片", "信使蜂刷怪蛋", "蜂蜜壶"}
                : new String[]{"Apiary Pollen Upgrade", "Bee Pottery Sherd", "Honeycomb Pottery Sherd", "Courier Bee Spawn Egg", "Honey Pot"};
        for (int i = 0; i < ids.length; i++) {
            String actual = stack("resourcefulbees", ids[i]).getDisplayName();
            require(names[i].equals(actual), "Incorrect localized display for " + ids[i] + ": " + actual);
            EVIDENCE.add(ids[i] + " " + LANGUAGE + " name=" + actual);
        }
    }

    private static void verifyChineseMessages() {
        List<String> scraper = stack("resourcefulbees", "scraper").getTooltip(null, ITooltipFlag.TooltipFlags.NORMAL);
        require(scraper.contains(TextFormatting.GOLD + "对有等级的蜂箱使用，每次采收一个蜜脾。")
                        && scraper.contains(TextFormatting.GOLD + "采收所有蜜脾后，蜜蜂才会继续生产！"), "The scraper's actual tooltip is not localized");
        List<String> box = stack("resourcefulbees", "bee_box").getTooltip(null, ITooltipFlag.TooltipFlags.NORMAL);
        require(box.contains(TextFormatting.GOLD + "没有蜜蜂。"), "The empty box's actual tooltip is not localized");
        String[] ids = {"gui.resourcefulbees.apiary", "gui.resourcefulbees.apiary_breeder", "gui.resourcefulbees.fluids.empty",
                "gui.resourcefulbees.solidification_chamber", "block.resourcefulbees.beehive.upgrade.invalid"};
        String[] expected = {"蜂场", "蜂场培育器", "空", "凝固室", "不能用这个升级件升级该蜂巢。"};
        for (int i = 0; i < ids.length; i++) require(expected[i].equals(I18n.format(ids[i])), "Mismatch in " + ids[i]);
        require(" - 煤炭蜂".equals(I18n.format("item.resourcefulbees.bee_box.entity_name", "煤炭蜂")), "Missing box entity label format");
        EVIDENCE.add("zh_cn scraper and empty bee box real tooltips; machine titles, empty-fluid label and nest rejection keys resolve");
    }

    private static void quads(IBakedModel model, IBakedModel missing, IBlockState state, TextureAtlasSprite sprite, String type) {
        require(model != null && model != missing && model.getParticleTexture() == sprite, "Missing model or sprite: " + type);
        List<BakedQuad> faces = new ArrayList<>(model.getQuads(state, null, 0));
        for (EnumFacing face : EnumFacing.values()) faces.addAll(model.getQuads(state, face, 0));
        require(faces.size() == 6 && faces.stream().map(BakedQuad::getFace).distinct().count() == 6
                && faces.stream().allMatch(quad -> quad.getSprite() == sprite), "Wrong baked geometry or texture: " + type);
    }

    private static void verifyAdvancementName(DisplayInfo display) {
        require(display != null, "The Honeycomb advancement has no visible display");
        boolean chinese = "zh_cn".equals(LANGUAGE);
        require((chinese ? "蜜脾" : "Honeycomb").equals(display.getTitle().getUnformattedText())
                        && (chinese ? "获得一个蜜脾。" : "Obtain a honeycomb.").equals(display.getDescription().getUnformattedText()),
                "Honeycomb advancement did not localize client-side");
        EVIDENCE.add("synced honeycomb advancement localized: " + display.getTitle().getUnformattedText() + " / " + display.getDescription().getUnformattedText());
    }

    private static boolean verifyUnlocks(IntegratedServer server, UUID id) throws java.io.IOException {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(id);
        require(player != null, "Missing real integrated-server player");
        WaxedToolChecks.anvil(server, player);
        for (String name : RECIPES) {
            Advancement unlock = server.getAdvancementManager().getAdvancement(id("resourcefulbees", "recipes/building_blocks/" + name));
            require(unlock != null && unlock.getDisplay() == null && !player.getAdvancements().getProgress(unlock).isDone(),
                    "Missing, visible, or initially achieved unlock: " + name);
            require(!player.getRecipeBook().isUnlocked(recipe(name)), "Recipe initially unlocked: " + name);
        }
        give(player, 0, stack("resourcefulbees", "rainbow_honey_block"));
        give(player, 1, stack("resourcefulbees", GLASS[1]));
        for (String name : RECIPES) require(!player.getRecipeBook().isUnlocked(recipe(name)), "Wrong ingredient unlocked " + name);
        give(player, 0, stack("farmers_future_delight", "honey_block"));
        require(player.getRecipeBook().isUnlocked(recipe(RECIPES[0]))
                && !player.getRecipeBook().isUnlocked(recipe(RECIPES[1])) && !player.getRecipeBook().isUnlocked(recipe(RECIPES[2])),
                "FFD honey block must unlock only the main recipe");
        give(player, 0, stack("resourcefulbees", GLASS[0]));
        for (String name : RECIPES) require(player.getRecipeBook().isUnlocked(recipe(name)), "Inventory did not unlock " + name);
        give(player, 2, stack("resourcefulbees", "gold_rose_bush"));
        give(player, 3, stack("farmers_future_delight", "honeycomb"));
        Advancement honeycomb = server.getAdvancementManager().getAdvancement(HONEYCOMB);
        require(honeycomb != null && player.getAdvancements().getProgress(honeycomb).isDone(), "Inventory did not unlock the Honeycomb advancement");
        return true;
    }

    private static void give(EntityPlayerMP player, int slot, ItemStack stack) {
        player.inventory.setInventorySlotContents(slot, stack);
        // Uses the actual Forge/vanilla container listener and inventory_changed trigger.
        player.inventoryContainer.detectAndSendChanges();
    }

    private static ItemStack stack(String namespace, String name) {
        Item item = ForgeRegistries.ITEMS.getValue(id(namespace, name));
        require(item != null && id(namespace, name).equals(item.getRegistryName()), "Missing item: " + name);
        return new ItemStack(item);
    }

    private static IRecipe recipe(String name) {
        ResourceLocation id = id("resourcefulbees", name);
        IRecipe recipe = ForgeRegistries.RECIPES.getValue(id);
        require(recipe != null && id.equals(recipe.getRegistryName()), "Missing recipe: " + name);
        return recipe;
    }

    @SubscribeEvent public static void render(TickEvent.RenderTickEvent event) {
        if (stage != 3 || event.phase != TickEvent.Phase.END || ++frames < 5) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            Path dir = client.mcDataDir.toPath();
            String filename = "honey-glass-" + LANGUAGE + ".png";
            require(client.currentScreen instanceof GlassWitness, "Evidence screen did not render");
            ScreenShotHelper.saveScreenshot(client.mcDataDir, filename, client.displayWidth, client.displayHeight, client.getFramebuffer());
            require(Files.size(dir.resolve("screenshots").resolve(filename)) > 1000, "Screenshot was not written");
            String sentinel = "PASS RB112 HONEY GLASS CLIENT " + LANGUAGE;
            EVIDENCE.add(sentinel);
            Files.write(dir.resolve("honey-glass-client-result.txt"), EVIDENCE, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            FMLLog.log.info(sentinel);
            stage = 4;
            client.shutdown();
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private static final class GlassWitness extends GuiScreen {
        @Override public boolean doesGuiPauseGame() { return false; }
        @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
            drawDefaultBackground();
            for (int i = 0; i < GLASS.length; i++) {
                ItemStack stack = stack("resourcefulbees", GLASS[i]);
                int x = width / 2 - 70, y = height / 2 - 24 + 30 * i;
                RenderHelper.enableGUIStandardItemLighting();
                mc.getRenderItem().renderItemAndEffectIntoGUI(stack, x, y);
                RenderHelper.disableStandardItemLighting();
                drawString(fontRenderer, stack.getDisplayName(), x + 25, y + 4, 0xFFFFFF);
            }
        }
    }

    private static ResourceLocation id(String namespace, String path) { return new ResourceLocation(namespace, path); }
    private static void require(boolean pass, String problem) { if (!pass) throw new AssertionError(problem); }
    private static void fail(Throwable failure) {
        stage = 5;
        FMLLog.log.error("Honey Glass client probe failed", failure);
        FMLCommonHandler.instance().exitJava(1, false);
    }
}
