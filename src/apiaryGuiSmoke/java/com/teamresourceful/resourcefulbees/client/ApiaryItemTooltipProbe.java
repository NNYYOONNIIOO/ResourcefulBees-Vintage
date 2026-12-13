package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** The release client's backpack path, independent of the R35 Apiary menu/occupant probe. */
final class ApiaryItemTooltipProbe {
    static final String VERDICT = "PASS: zh_cn Apiary item tooltips (four empty tiers and one harvested occupied stack)";
    private static final String WORLD = "rb-apiary-item-hover";
    private static final UUID BEE = new UUID(0x41A61BEE, 1L);
    private static final int EMPTY_FIRST = 1; // Slot 0 is the harvest tool; reserve the rest for vanilla pickup.
    private static final int[] CAPACITIES = {8, 12, 16, 20};
    private static final int[] MODIFIERS = {-20, -30, -40, -50};
    private static final String[] IMAGE_NAMES = {"01-item-empty.png", "02-item-picked.png"};

    private enum Phase { TITLE, WORLD, PICKUP, PICTURES }
    private static Phase phase = Phase.TITLE;
    private static EntityItem harvested; // Inspected/moved relative to it only on the integrated server thread.
    private static int nextApproach, pickedSlot;

    private static GuiInventory inventoryScreen;
    private static long pictureDeadline;
    private static final BufferedImage[] pictures = new BufferedImage[2];
    private static int picture;
    private static ItemStack drawingStack = ItemStack.EMPTY;
    private static boolean sawTooltip, pictureFailed;

    private ApiaryItemTooltipProbe() {}

    static String stage() { return phase.name(); }

    static boolean tick(Minecraft mc) throws Exception {
        switch (phase) {
            case TITLE:
                if (!(mc.currentScreen instanceof GuiMainMenu)) return false;
                require("zh_cn".equals(mc.getLanguageManager().getCurrentLanguage().getLanguageCode()), "stock client did not load zh_cn");
                require(!Files.exists(mc.mcDataDir.toPath().resolve("saves").resolve(WORLD)), "not an isolated test world");
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.gameSettings.advancedItemTooltips = false;
                phase = Phase.WORLD;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(648214L, GameType.SURVIVAL,
                        false, false, WorldType.FLAT));
                return false;
            case WORLD:
                if (mc.getIntegratedServer() == null || mc.world == null || mc.player == null
                        || mc.currentScreen != null || mc.player.ticksExisted < 20) return false;
                harvested = ApiaryGuiProbe.server(mc, () -> harvest(ApiaryGuiProbe.player(mc)));
                phase = Phase.PICKUP;
                return false;
            case PICKUP:
                EntityPlayer client = mc.player;
                if (client == null || !emptyItemsArrived(client)) return false;
                pickedSlot = findPicked(client);
                if (pickedSlot < 0) {
                    // Move the real player into reach after the drop's normal pickup delay; let normal ticks transfer it.
                    if (client.ticksExisted >= nextApproach) {
                        nextApproach = client.ticksExisted + 10;
                        ApiaryGuiProbe.server(mc, () -> {
                            EntityPlayerMP player = ApiaryGuiProbe.player(mc);
                            if (!harvested.isDead && !harvested.cannotPickup()) {
                                player.connection.setPlayerLocation(harvested.posX, harvested.posY, harvested.posZ,
                                        player.rotationYaw, player.rotationPitch);
                            }
                            return null;
                        });
                    }
                    return false;
                }
                int serverSlot = ApiaryGuiProbe.server(mc, () -> {
                    require(harvested.isDead, "the witnessed item entity was not consumed by pickup");
                    return findPicked(ApiaryGuiProbe.player(mc));
                });
                require(serverSlot == pickedSlot, "server and client disagree on the occupied pickup slot");
                writeWitness(mc, client);
                // Screenshot evidence is optional and comes after the inventory/tooltip witness.
                phase = Phase.PICTURES;
                pictureDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
                try {
                    inventoryScreen = new GuiInventory(client);
                    mc.displayGuiScreen(inventoryScreen);
                } catch (RuntimeException failure) {
                    FMLLog.log.warn("[apiary item hover] Could not open optional inventory screenshots", failure);
                    return true;
                }
                return false;
            case PICTURES:
                if (picture == pictures.length) {
                    savePictures(mc.mcDataDir.toPath().resolve("screenshots"));
                    return true;
                }
                if (pictureFailed || System.nanoTime() >= pictureDeadline) {
                    FMLLog.log.warn("[apiary item hover] Optional inventory image pair unavailable; TSV verified");
                    return true;
                }
                return false;
            default:
                throw new IllegalStateException(phase.name());
        }
    }

    private static EntityItem harvest(EntityPlayerMP player) {
        require(player.interactionManager.getGameType() == GameType.SURVIVAL, "expected real survival harvest");
        require(findPicked(player) < 0, "player already holds the fixture bee");
        player.inventory.currentItem = 0;
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.IRON_AXE));
        for (ApiaryTier tier : ApiaryTier.values()) {
            player.inventory.setInventorySlotContents(EMPTY_FIRST + tier.ordinal(), new ItemStack(ApiaryContent.apiary(tier)));
        }

        WorldServer world = player.getServerWorld();
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        BlockPos pos = world.getTopSolidOrLiquidBlock(player.getPosition().east(3));
        Block block = ApiaryContent.apiary(ApiaryTier.ONE);
        IBlockState state = block.getDefaultState();
        require(world.isAirBlock(pos) && world.isAirBlock(pos.up()) && world.setBlockState(pos, state), "no clear flat fixture site");
        block.onBlockPlacedBy(world, pos, state, player, new ItemStack(block));
        require(world.getTileEntity(pos) instanceof TileApiary, "missing installed tier-one tile");
        TileApiary tile = (TileApiary) world.getTileEntity(pos);
        Entity bee = EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        require(bee instanceof EntityBee, "coal bee type missing from the released registries");
        bee.setUniqueId(BEE);
        require(tile.tryEnter((EntityBee) bee) && tile.toggle(BEE) && tile.bees().size() == 1, "failed to capture and lock one live bee");

        require(player.interactionManager.tryHarvestBlock(pos) && world.isAirBlock(pos) && world.isAirBlock(pos.up()),
                "normal survival harvest did not remove both halves");
        List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(2),
                item -> !item.isDead && item.getItem().getItem() == Item.getItemFromBlock(block));
        require(drops.size() == 1 && carriesBee(drops.get(0).getItem()), "harvest did not spawn one real drop with the locked bee UUID");
        return drops.get(0);
    }

    private static boolean emptyItemsArrived(EntityPlayer player) {
        for (ApiaryTier tier : ApiaryTier.values()) {
            ItemStack stack = player.inventory.getStackInSlot(EMPTY_FIRST + tier.ordinal());
            if (stack.getItem() != Item.getItemFromBlock(ApiaryContent.apiary(tier))) return false;
            require(stack.getCount() == 1 && !stack.hasTagCompound(), "empty tier " + tier + " must be a fresh stack without NBT");
        }
        return true;
    }

    private static int findPicked(EntityPlayer player) {
        for (int i = 0; i < player.inventory.mainInventory.size(); i++) {
            if (carriesBee(player.inventory.getStackInSlot(i))) return i;
        }
        return -1;
    }

    private static boolean carriesBee(ItemStack stack) {
        if (stack.getCount() != 1 || stack.getItem() != Item.getItemFromBlock(ApiaryContent.apiary(ApiaryTier.ONE))) return false;
        NBTTagCompound payload = stack.getSubCompound("BlockEntityTag");
        if (payload == null) return false;
        NBTTagList bees = payload.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        if (bees.tagCount() != 1) return false;
        NBTTagCompound record = bees.getCompoundTagAt(0);
        NBTTagCompound bee = record.getCompoundTag("EntityData");
        return record.getBoolean("Locked") && bee.hasUniqueId("UUID") && BEE.equals(bee.getUniqueId("UUID"));
    }

    private static void writeWitness(Minecraft mc, EntityPlayer client) throws IOException {
        StringBuilder tsv = new StringBuilder("rb-apiary-item-hover-v1\n");
        for (int tier = 0; tier < CAPACITIES.length; tier++) {
            append(tsv, "tier" + (tier + 1) + "-empty", client, EMPTY_FIRST + tier, tier, 0);
        }
        append(tsv, "tier1-picked", client, pickedSlot, 0, 1);
        Files.write(mc.mcDataDir.toPath().resolve("apiary-item-hover.tsv"), tsv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void append(StringBuilder tsv, String name, EntityPlayer client, int slot, int tier, int bees) {
        ItemStack stack = client.inventory.getStackInSlot(slot);
        List<String> raw = stack.getTooltip(client, ITooltipFlag.TooltipFlags.NORMAL);
        List<String> lines = description(raw);
        List<String> expected = expected(tier, bees);
        require(lines.equals(expected), name + " expected " + expected + ", actual tooltip " + raw);
        tsv.append(name).append('\t').append(String.join("\t", lines)).append('\n');
    }

    private static List<String> description(List<String> tooltip) {
        if (tooltip.size() != 4) return Collections.emptyList(); // The title is not part of the witness.
        return tooltip.subList(1, 4).stream().map(TextFormatting::getTextWithoutFormattingCodes).collect(Collectors.toList());
    }

    private static List<String> expected(int tier, int bees) {
        return Arrays.asList("已住蜂数：" + bees, "最大蜜蜂数：" + CAPACITIES[tier], "蜂巢时间修正：" + MODIFIERS[tier] + "%");
    }

    static void draw(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (phase != Phase.PICTURES || pictureFailed || picture == pictures.length || event.getGui() != inventoryScreen) return;
        Minecraft mc = Minecraft.getMinecraft();
        int target = picture == 0 ? EMPTY_FIRST : pickedSlot;
        for (Slot slot : inventoryScreen.inventorySlots.inventorySlots) {
            if (slot.inventory != mc.player.inventory || slot.getSlotIndex() != target || !slot.getHasStack()) continue;
            // Draw the production inventory at the real slot, without moving the OS pointer.
            drawingStack = slot.getStack();
            sawTooltip = false;
            event.setCanceled(true);
            try {
                inventoryScreen.drawScreen(inventoryScreen.getGuiLeft() + slot.xPos + 8,
                        inventoryScreen.getGuiTop() + slot.yPos + 8, event.getRenderPartialTicks());
                if (sawTooltip) {
                    pictures[picture] = ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
                    picture++;
                }
            } catch (RuntimeException failure) {
                pictureFailed = true;
                FMLLog.log.warn("[apiary item hover] Could not draw optional inventory screenshot", failure);
            } finally {
                drawingStack = ItemStack.EMPTY;
            }
            return;
        }
    }

    static void tooltip(RenderTooltipEvent.PostText event) {
        if (!drawingStack.isEmpty() && ItemStack.areItemStacksEqual(drawingStack, event.getStack())
                && description(event.getLines()).equals(expected(0, picture))) sawTooltip = true;
    }

    private static void savePictures(Path directory) {
        try {
            Files.createDirectories(directory);
            for (int i = 0; i < IMAGE_NAMES.length; i++) {
                if (!ImageIO.write(pictures[i], "PNG", directory.resolve(IMAGE_NAMES[i]).toFile())) {
                    throw new IOException("No PNG writer for " + IMAGE_NAMES[i]);
                }
            }
        } catch (IOException | RuntimeException failure) {
            FMLLog.log.warn("[apiary item hover] Could not save optional inventory image pair", failure);
            for (String name : IMAGE_NAMES) {
                try {
                    Files.deleteIfExists(directory.resolve(name));
                } catch (IOException cleanup) {
                    FMLLog.log.warn("[apiary item hover] Could not remove partial " + name, cleanup);
                }
            }
        }
    }

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException(why);
    }
}
