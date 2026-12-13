package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.ContainerApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.beehouse.ApiaryOccupant;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.resources.IResource;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.Style;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.HoverEvent;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderTooltipEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Separate SRG probe; render and operate the real Apiary on the stock Forge client. */
@Mod(modid = ApiaryGuiProbe.ID, name = "Apiary GUI Probe", version = "1.0", clientSideOnly = true,
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees")
@Mod.EventBusSubscriber(modid = ApiaryGuiProbe.ID, value = Side.CLIENT)
public final class ApiaryGuiProbe {
    static final String ID = "rb_apiary_gui_probe";
    private static final String WORLD = "rb-apiary-gui";
    private static final int ROWS = 9;
    private static final boolean ITEM_HOVER = Boolean.getBoolean("resourcefulbees.smoke.apiaryGui.itemHover");
    private static final boolean ZH_HOVER = Boolean.getBoolean("resourcefulbees.smoke.apiaryGui.zhHover");
    private static final String[] ZH_NAMES = {"煤炭蜜蜂", "蜜蜂", "Coal Bee"};
    private static final String[] ZH_PICTURES = {"01-zh-coal", "02-zh-legacy-ffd", "03-zh-nickname"};
    private static final String ZH_VERDICT = "PASS: zh_cn native Apiary hover (new coal, legacy FFD, nickname, live occupied and remaining ticks)";
    private static final long STARTED = System.nanoTime();
    private static boolean finished;
    private static int step, frames;
    private static BlockPos position;
    private static List<String> hover = Collections.emptyList();
    private static int hoverTicks, hoverRemaining;
    private static final StringBuilder ZH_WITNESS = new StringBuilder("rb-apiary-zh-hover-v1\n");

    @SubscribeEvent public static void guiFrame(GuiScreenEvent.DrawScreenEvent.Pre event) {
        if (ITEM_HOVER) {
            if (!finished) ApiaryItemTooltipProbe.draw(event);
            return;
        }
        if (!enabled() || finished || !(event.getGui() instanceof GuiApiary)) return;
        GuiApiary gui = (GuiApiary) event.getGui();
        // Feed controlled mouse coordinates to the actual screen without moving the desktop cursor.
        int row = ZH_HOVER && step >= 4 && step <= 6 ? step - 4 : -1;
        int x = (row >= 0 || (!ZH_HOVER && (step == 5 || step == 7 || step == 9))) ? 6 : -4;
        event.setCanceled(true);
        if (row >= 0) hover = Collections.emptyList();
        gui.drawScreen(gui.getGuiLeft() + x, gui.getGuiTop() + 36 + Math.max(0, row) * 18,
                Minecraft.getMinecraft().getRenderPartialTicks());
        if (row >= 0) {
            List<ApiaryOccupant> roster = ((ContainerApiary) gui.inventorySlots).tile().bees();
            if (row < roster.size()) {
                hoverTicks = roster.get(row).ticks();
                hoverRemaining = roster.get(row).ticksLeft();
            }
        }
        ++frames;
    }

    @SubscribeEvent public static void tooltip(RenderTooltipEvent.PostText event) {
        if (ITEM_HOVER) {
            if (!finished) ApiaryItemTooltipProbe.tooltip(event);
            return;
        }
        if (enabled() && Minecraft.getMinecraft().currentScreen instanceof GuiApiary) {
            hover = event.getLines().stream().map(TextFormatting::getTextWithoutFormattingCodes).collect(Collectors.toList());
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished || (!ITEM_HOVER && !enabled())) return;
        Minecraft mc = Minecraft.getMinecraft();
        String stage = ITEM_HOVER ? "itemHover/" + ApiaryItemTooltipProbe.stage() : Integer.toString(step);
        try {
            require(System.nanoTime() - STARTED < TimeUnit.SECONDS.toNanos(120), "timed out at step " + stage);
            if (ITEM_HOVER) {
                require(!ZH_HOVER, "the itemHover and zhHover scopes are mutually exclusive");
                if (ApiaryItemTooltipProbe.tick(mc)) finish(mc, ApiaryItemTooltipProbe.VERDICT);
            } else {
                run(mc);
            }
        } catch (Throwable failure) {
            FMLLog.log.error("[apiary GUI] Step " + stage, failure);
            finish(mc, "FAIL step=" + stage + " " + failure);
        }
    }

    private static boolean enabled() { return Boolean.getBoolean("resourcefulbees.smoke.apiaryGui"); }

    private static void run(Minecraft mc) throws Exception {
        if (step == 0 && mc.currentScreen instanceof GuiMainMenu) {
            require(!new File(mc.mcDataDir, "saves/" + WORLD).exists(), "not an isolated test world");
            if (ZH_HOVER) require("zh_cn".equals(mc.getLanguageManager().getCurrentLanguage().getLanguageCode()),
                    "stock client did not load zh_cn");
            mc.gameSettings.pauseOnLostFocus = false;
            mc.gameSettings.renderDistanceChunks = 3;
            next();
            mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.CREATIVE,
                    false, false, WorldType.FLAT).enableCommands());
        } else if (step == 1 && mc.player != null && mc.world != null && mc.currentScreen == null) {
            position = server(mc, () -> {
                EntityPlayerMP player = player(mc);
                BlockPos pos = player.getPosition().east(2);
                BlockApiary block = ApiaryContent.apiary(ApiaryTier.TWO);
                player.world.setBlockState(pos, block.getDefaultState());
                block.onBlockPlacedBy(player.world, pos, block.getDefaultState(), player, new ItemStack(block));
                player.world.setBlockState(pos.offset(block.getDefaultState().getValue(BeeHousePart.FACING)), Blocks.STONE.getDefaultState());
                return pos;
            });
            next();
        } else if (step == 2 && mc.currentScreen == null && mc.world.getTileEntity(position) instanceof TileApiary) {
            mc.playerController.processRightClickBlock(mc.player, mc.world, position, EnumFacing.UP,
                    new Vec3d(position.getX() + .5D, position.getY() + .5D, position.getZ() + .5D), EnumHand.MAIN_HAND);
            next();
        } else if (mc.currentScreen instanceof GuiApiary && frames >= 3) {
            GuiApiary gui = (GuiApiary) mc.currentScreen;
            ContainerApiary menu = (ContainerApiary) gui.inventorySlots;
            TileApiary client = menu.tile();
            if (ZH_HOVER) {
                runZhHover(mc, client);
                return;
            }
            switch (step) {
                case 3:
                    require(client.tier() == ApiaryTier.TWO && client.bees().isEmpty() && menu.inventorySlots.size() == 64,
                            "expected the empty T2 Apiary and all 64 slots");
                    checkThumb(mc, gui, 60, 34, "01-empty");
                    server(mc, () -> { seed(tile(mc)); return null; });
                    next();
                    break;
                case 4:
                    if (client.bees().size() != ROWS) break;
                    BufferedImage frame = capture(mc, "02-populated");
                    if (Boolean.getBoolean("resourcefulbees.smoke.apiaryGui.reference")) {
                        finish(mc, "REFERENCE: empty and nine-occupant screens captured");
                        break;
                    }
                    checkCrops(mc, gui, frame);
                    checkPreviewEntities(gui);
                    next();
                    break;
                case 5:
                    checkHover(0);
                    capture(mc, "03-hover-first");
                    click(gui, 22, 34); // final preview pixel; must never lock this row
                    next();
                    break;
                case 6:
                    require(server(mc, () -> !tile(mc).bees().get(0).locked()), "preview column toggled the lock");
                    gui.scrollBees(-1);
                    next();
                    break;
                case 7:
                    checkHover(1);
                    gui.scrollBees(1);
                    drag(gui, 35, 56); // 23 px of thumb motion, but still row zero after rounding
                    next();
                    break;
                case 8:
                    checkThumb(mc, gui, 54, 57, "04-fractional-drag");
                    require(intField(gui, "offset") == 0, "fractional drag should not advance the first row yet");
                    drag(gui, 58, 149);
                    next();
                    break;
                case 9:
                    checkHover(2);
                    capture(mc, "05-bottom-hover");
                    click(gui, 23, 34); // first lock pixel on the currently visible first row
                    next();
                    break;
                case 10:
                    if (!client.bees().get(2).locked()) break;
                    require(server(mc, () -> tile(mc).bees().get(2).locked() && !tile(mc).bees().get(0).locked()
                            && !tile(mc).bees().get(1).locked()), "lock packet targeted the wrong roster entry");
                    checkThumb(mc, gui, 54, 133, "06-locked-scrolled-row");
                    server(mc, () -> {
                        // Simulate a roster update from a loaded tile with fewer occupants.
                        TileApiary t = tile(mc);
                        NBTTagCompound state = t.writeToNBT(new NBTTagCompound());
                        NBTTagList bees = state.getTagList("Bees", 10);
                        while (bees.tagCount() > 6) bees.removeTag(bees.tagCount() - 1);
                        t.readFromNBT(state);
                        t.markDirty();
                        IBlockState block = t.getWorld().getBlockState(position);
                        t.getWorld().notifyBlockUpdate(position, block, block, 2);
                        return null;
                    });
                    next();
                    break;
                case 11:
                    if (client.bees().size() != 6) break;
                    require(intField(gui, "offset") == 0, "scroll was not reset after the roster shrank");
                    require(!previews(gui).containsKey(uuid(8)), "removed preview remained in the cache");
                    checkThumb(mc, gui, 60, 34, "07-roster-shrank");
                    finish(mc, "PASS: fixed 16x16 snapshots, registered FFD and port bees, three-line hover, fractional thumb/row scrolling, exact lock columns and UUID, roster shrink");
                    break;
                default: break;
            }
        }
    }

    private static void runZhHover(Minecraft mc, TileApiary client) throws Exception {
        if (step == 3) {
            require(client.tier() == ApiaryTier.TWO && client.bees().isEmpty(), "expected the empty T2 menu");
            server(mc, () -> { seedZhRoster(tile(mc)); return null; });
            next();
            return;
        }
        if (client.bees().size() != ZH_NAMES.length || hover.isEmpty()) return;
        int row = step - 4;
        require(row >= 0 && row < ZH_NAMES.length && uuid(row).equals(client.bees().get(row).id()), "unexpected localized roster row");
        if (hoverTicks < 137 + row * 37) return; // Wait for roster and both window properties to arrive.
        require(hoverRemaining > 0 && hoverTicks + hoverRemaining == 12000, "bad tuple from synchronized roster");
        List<String> expected = java.util.Arrays.asList(ZH_NAMES[row], "蜂箱刻数：" + hoverTicks, "剩余刻数：" + hoverRemaining);
        require(hover.equals(expected), "wrong localized tooltip row " + row + ": " + hover + " vs " + expected);
        capture(mc, ZH_PICTURES[row]);
        ZH_WITNESS.append(ZH_PICTURES[row]).append(".png\t").append(String.join("\t", hover)).append('\n');
        if (row + 1 == ZH_NAMES.length) {
            Files.write(new File(mc.mcDataDir, "apiary-zh-hover.tsv").toPath(), ZH_WITNESS.toString().getBytes(StandardCharsets.UTF_8));
            finish(mc, ZH_VERDICT);
        } else {
            next();
        }
    }

    private static void seedZhRoster(TileApiary tile) {
        EntityBee coal = fixtureBee(tile, PortContent.id("coal_bee"), 0);
        EntityBee named = fixtureBee(tile, PortContent.id("coal_bee"), 2);
        named.setCustomNameTag("Coal Bee");
        require(tile.tryEnter(coal) && tile.tryEnter(named), "could not capture actual registered coal bees");
        NBTTagCompound state = tile.writeToNBT(new NBTTagCompound());
        NBTTagList modern = state.getTagList("Bees", 10);
        EntityBee ffd = fixtureBee(tile, new ResourceLocation("farmers_future_delight", "bee"), 1);
        NBTTagCompound nativeBee = BeeInContainer.capture(ffd);
        require(nativeBee != null, "could not serialize native FFD bee");
        // Restore the legacy English name shape; this is a save fixture, not an English remote server.
        NBTTagCompound hover = new NBTTagCompound();
        hover.setString("id", uuid(1).toString());
        hover.setString("type", nativeBee.getString("id"));
        hover.setString("name", "Bee");
        ITextComponent legacyName = new TextComponentString("Bee").setStyle(new Style().setInsertion(uuid(1).toString())
                .setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_ENTITY, new TextComponentString(hover.toString()))));
        NBTTagCompound legacy = new NBTTagCompound();
        legacy.setTag("EntityData", nativeBee);
        legacy.setString("DisplayName", ITextComponent.Serializer.componentToJson(legacyName));
        NBTTagList roster = new NBTTagList();
        roster.appendTag(modern.getCompoundTagAt(0));
        roster.appendTag(legacy);
        roster.appendTag(modern.getCompoundTagAt(1));
        for (int i = 0; i < roster.tagCount(); i++) {
            NBTTagCompound occupant = roster.getCompoundTagAt(i);
            occupant.setInteger("TicksInHive", 137 + i * 37);
            occupant.setInteger("MinOccupationTicks", 12000);
        }
        state.setTag("Bees", roster);
        tile.readFromNBT(state);
        tile.markDirty();
        IBlockState block = tile.getWorld().getBlockState(position);
        tile.getWorld().notifyBlockUpdate(position, block, block, 2);
    }

    private static EntityBee fixtureBee(TileApiary tile, ResourceLocation id, int row) {
        EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(id, tile.getWorld());
        require(bee != null, "missing fixture type: " + id);
        bee.setUniqueId(uuid(row));
        return bee;
    }

    private static void seed(TileApiary tile) {
        // Like the 26.3 reference, load a mixed roster through its saved representation.
        // This isolates screen rendering from policies for naturally admitting each species.
        NBTTagCompound state = tile.writeToNBT(new NBTTagCompound());
        NBTTagList roster = new NBTTagList();
        for (int i = 0; i < ROWS; i++) {
            ResourceLocation id = i % 2 == 0 ? PortContent.id("coal_bee") : new ResourceLocation("farmers_future_delight", "bee");
            EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(id, tile.getWorld());
            require(bee != null, "missing fixture type: " + id);
            bee.setUniqueId(uuid(i));
            bee.setCustomNameTag("apiary-row-" + i);
            NBTTagCompound snapshot = BeeInContainer.capture(bee);
            require(snapshot != null, "could not capture " + id + " #" + i);
            NBTTagCompound occupant = new NBTTagCompound();
            occupant.setTag("EntityData", snapshot);
            occupant.setString("DisplayName", ITextComponent.Serializer.componentToJson(bee.getDisplayName()));
            occupant.setInteger("MinOccupationTicks", 12000);
            roster.appendTag(occupant);
        }
        state.setTag("Bees", roster);
        tile.readFromNBT(state);
        tile.markDirty();
        IBlockState block = tile.getWorld().getBlockState(position);
        tile.getWorld().notifyBlockUpdate(position, block, block, 2);
    }

    private static UUID uuid(int row) { return new UUID(0xA01A44L, row + 1); }

    private static void checkHover(int index) {
        require(hover.size() == 3 && hover.get(0).equals("apiary-row-" + index)
                && hover.get(1).startsWith("Ticks in Hive: ") && hover.get(2).startsWith("Ticks Left: "), "wrong tooltip " + hover);
    }

    private static void checkThumb(Minecraft mc, GuiApiary gui, int spriteX, int y, String name) throws IOException {
        BufferedImage image = capture(mc, name);
        BufferedImage atlas = atlas(mc);
        int scale = new ScaledResolution(mc).getScaleFactor();
        for (int dy = 0; dy < 27; dy++) for (int dx = 0; dx < 6; dx++) {
            int expected = atlas.getRGB(spriteX + dx, 168 + dy);
            if ((expected >>> 24) != 255) continue;
            int pixel = pixel(image, gui.getGuiLeft() + 44 + dx, gui.getGuiTop() + y + dy, scale);
            require(closeColor(expected, pixel), "thumb mismatch at " + dx + "," + dy + " in " + name);
        }
    }

    private static void checkCrops(Minecraft mc, GuiApiary gui, BufferedImage image) throws IOException {
        BufferedImage atlas = atlas(mc);
        int scale = new ScaledResolution(mc).getScaleFactor();
        for (int row = 0; row < 7; row++) {
            int changed = 0;
            for (int y = 0; y < 18; y++) for (int x = 0; x < 18; x++) {
                int expected = atlas.getRGB(x, 168 + y);
                if ((expected >>> 24) != 255 || closeColor(expected, pixel(image,
                        gui.getGuiLeft() + 5 + x, gui.getGuiTop() + 34 + 18 * row + y, scale))) continue;
                require(y >= 2 && x < 16, "bee rendered beyond the upstream aperture: " + row + " " + x + "," + y);
                changed++;
            }
            require(changed > 20, "missing live bee geometry in row " + row);
        }
    }

    private static void checkPreviewEntities(GuiApiary gui) throws ReflectiveOperationException {
        Set<Integer> ids = new HashSet<>();
        Map<UUID, EntityLiving> previews = previews(gui);
        require(previews.get(uuid(0)).getClass() != previews.get(uuid(1)).getClass(), "same renderer type for both species");
        require(previews.size() == 7, "expected one preview per visible row");
        for (EntityLiving bee : previews.values()) {
            require(bee.getEntityId() < 0 && bee.isAIDisabled() && ids.add(bee.getEntityId()), "not an isolated preview entity");
        }
    }

    private static int pixel(BufferedImage image, int x, int y, int scale) {
        return image.getRGB(x * scale + scale / 2, y * scale + scale / 2);
    }

    private static boolean closeColor(int a, int b) {
        for (int shift = 0; shift < 24; shift += 8) if (Math.abs((a >> shift & 255) - (b >> shift & 255)) > 3) return false;
        return true;
    }

    private static BufferedImage atlas(Minecraft mc) throws IOException {
        try (IResource resource = mc.getResourceManager().getResource(PortContent.id("textures/gui/sprites/apiary/background.png"))) {
            return ImageIO.read(resource.getInputStream());
        }
    }

    private static BufferedImage capture(Minecraft mc, String name) throws IOException {
        BufferedImage image = ScreenShotHelper.createScreenshot(mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        File path = new File(mc.mcDataDir, "screenshots/" + name + ".png");
        Files.createDirectories(path.getParentFile().toPath());
        require(ImageIO.write(image, "PNG", path), "could not capture " + name);
        return image;
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, EntityLiving> previews(GuiApiary gui) throws ReflectiveOperationException {
        java.lang.reflect.Field field = GuiApiary.class.getDeclaredField("previews");
        field.setAccessible(true);
        return (Map<UUID, EntityLiving>) field.get(gui);
    }

    private static int intField(GuiApiary gui, String name) throws ReflectiveOperationException {
        java.lang.reflect.Field field = GuiApiary.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(gui);
    }

    private static void click(GuiApiary gui, int x, int y) throws IOException {
        gui.mouseClicked(gui.getGuiLeft() + x, gui.getGuiTop() + y, 0);
        gui.mouseReleased(gui.getGuiLeft() + x, gui.getGuiTop() + y, 0);
    }

    private static void drag(GuiApiary gui, int fromY, int toY) throws IOException {
        gui.mouseClicked(gui.getGuiLeft() + 45, gui.getGuiTop() + fromY, 0);
        gui.mouseClickMove(gui.getGuiLeft() + 45, gui.getGuiTop() + toY, 0, 20L);
        gui.mouseReleased(gui.getGuiLeft() + 45, gui.getGuiTop() + toY, 0);
    }

    static EntityPlayerMP player(Minecraft mc) { return mc.getIntegratedServer().getPlayerList().getPlayers().get(0); }
    private static TileApiary tile(Minecraft mc) { return (TileApiary) player(mc).world.getTileEntity(position); }

    static <T> T server(Minecraft mc, Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        mc.getIntegratedServer().addScheduledTask(task);
        return task.get(4, TimeUnit.SECONDS);
    }

    private static void next() { ++step; frames = 0; hover = Collections.emptyList(); }
    private static void require(boolean ok, String why) { if (!ok) throw new IllegalStateException(why); }

    private static void finish(Minecraft mc, String verdict) {
        finished = true;
        FMLLog.log.info("[apiary GUI] {}", verdict);
        try {
            Files.write(new File(mc.mcDataDir, "apiary-gui-result.txt").toPath(), (verdict + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            FMLLog.log.error("[apiary GUI] Could not write verdict", e);
        }
        mc.shutdown();
    }
}
