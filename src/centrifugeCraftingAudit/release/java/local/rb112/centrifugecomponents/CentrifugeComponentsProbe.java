package local.rb112.centrifugecomponents;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.centrifuge.BlockCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifugeCrank;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.storage.loot.LootTable;
import net.minecraft.world.storage.loot.LootTableList;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;

@Mod(modid = CentrifugeComponentsProbe.MOD, name = "RB R76 Centrifuge Components Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = CentrifugeComponentsProbe.MOD, value = Side.CLIENT)
public final class CentrifugeComponentsProbe {
    static final String MOD = "rbcentrifugecomponentssmoke";
    private static final String KEY = "rb.centrifugeComponents.", RUN = System.getProperty(KEY + "run", "");
    private static final String SCHEMA = "rb-centrifuge-components-r76-v1", WORLD = "rb112-centrifuge-components-r76";
    private static final String RECIPE = "rb_r76:centrifuge/components";
    private static final String NAME = "R76 Tempered Charcoal";
    private static final String WIDTHS = "{\"ForgeData\":{\"b\":1.0,\"s\":128,\"i\":32768,\"l\":2147483648,\"f\":0.25,\"d\":0.1}}";
    private static final String ITEM = "{\"items\":{\"Items\":[{\"id\":\"minecraft:coal\",\"Count\":2.0%s}]}}";
    private static final StringBuilder TRACE = new StringBuilder();
    private enum Phase { MENU, JOIN, MEASURE, STOP, DONE }
    private static Phase phase = Phase.MENU;
    private static long deadline;
    private static Path profile;
    private static volatile IntegratedServer server;
    private static volatile Throwable failure;
    private static volatile boolean measured, stopArmed;
    private static volatile int saves;
    // Assigned and used on the integrated server thread only.
    private static Lane lane;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean(KEY + "probe") || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase == Phase.STOP) {
                if (server != null && !server.isServerStopped()) return;
                if (mc.world != null || mc.getIntegratedServer() != null) mc.loadWorld(null);
                mc.displayGuiScreen(new GuiMainMenu());
                require(mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning(), "client did not detach");
                row("close", saves, 1, 1);
                finish(mc);
                return;
            }
            if (phase == Phase.MENU) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                profile = checkLease(mc);
                require("14.23.5.2859".equals(ForgeVersion.getVersion()) && "1.7.1".equals(Loader.instance()
                        .getIndexedModList().get("farmers_future_delight").getVersion()), "wrong Forge / FFD version");
                row(SCHEMA, RUN);
                mc.gameSettings.pauseOnLostFocus = false;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
                phase = Phase.JOIN;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(76011202L, GameType.SURVIVAL,
                        false, false, WorldType.FLAT));
                return;
            }
            require(System.nanoTime() < deadline, "timeout in " + phase);
            if (failure != null) { stop(mc); return; }
            if (phase == Phase.JOIN) {
                if (mc.player == null || mc.world == null || mc.player.ticksExisted <= 20) return;
                server = mc.getIntegratedServer();
                require(server != null && mc.getConnection().getNetworkManager().isLocalChannel()
                        && !mc.player.isCreative() && !mc.player.isSpectator(), "not an integrated survival client");
                row("runtime", "srg", "integrated-local", "survival", "server_right_click");
                UUID owner = mc.player.getUniqueID();
                phase = Phase.MEASURE;
                server.addScheduledTask(() -> {
                    try { lane = new Lane(server.getPlayerList().getPlayerByUUID(owner)); }
                    catch (Throwable error) { failure = error; }
                });
            } else if (measured) stop(mc);
        } catch (Throwable error) {
            failure = error;
            FMLLog.log.error("R76 centrifuge components: " + phase, error);
            if (profile == null) phase = Phase.DONE;  // Never touch an unowned client.
            else if (phase != Phase.STOP) stop(mc);
            else if (server == null || server.isServerStopped()) finish(mc);
        }
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || lane == null || event.world != lane.world || failure != null || measured) return;
        try { measured = lane.measureTick(); }
        catch (Throwable error) { failure = error; }
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (stopArmed && server != null && event.getWorld() == server.getWorld(0)) saves++;
    }

    private static void stop(Minecraft mc) {
        phase = Phase.STOP;
        if (server == null) server = mc.getIntegratedServer();
        if (server == null) { finish(mc); return; }
        mc.displayGuiScreen(null);
        server.addScheduledTask(() -> { stopArmed = true; server.initiateShutdown(); });
    }

    private static void finish(Minecraft mc) {
        phase = Phase.DONE;
        try {
            Files.write(profile.resolve("centrifuge-components-r76-actions.tsv"), trace(), StandardOpenOption.CREATE_NEW);
            String result = failure == null && measured && saves > 0 ? "COMPLETE\t" + RUN : "FAIL\t" + RUN + "\t" + failure;
            Files.write(profile.resolve("centrifuge-components-r76-result.txt"), (result + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception error) { FMLLog.log.error("Could not preserve R76 centrifuge evidence", error); }
        mc.shutdown();
    }

    private static Path checkLease(Minecraft mc) throws Exception {
        Path path = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty(KEY + "game", "");
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && RUN.matches("[0-9a-f]{32}") && !expected.isEmpty()
                && path.equals(Paths.get(expected).toRealPath()) && "client".equals(path.getFileName().toString())
                && "rb-active-instance".equals(path.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(path.resolve(".rb-centrifuge-components-r76")), StandardCharsets.US_ASCII))
                && !Files.exists(path.resolve("saves").resolve(WORLD)), "not a fresh owned stock SRG slot");
        return path;
    }

    private static final class Lane {
        final EntityPlayerMP player;
        final WorldServer world;
        final BlockPos base;
        final TileCentrifuge tile;
        final ContainerCentrifuge slots;
        final CentrifugeRecipes.Prepared published;
        final long start;
        int steps;

        Lane(EntityPlayerMP player) throws Exception {
            require(player != null && player.interactionManager.getGameType() == GameType.SURVIVAL && player.inventory.isEmpty(),
                    "expected a fresh native survival owner");
            this.player = player;
            world = player.getServerWorld();
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
            ItemStack input = new ItemStack(Items.STICK);
            ResourceLocation id = new ResourceLocation(RECIPE);
            CentrifugeRecipes.Prepared previous = CentrifugeRecipes.current();
            require(!previous.ids().contains(id) && CentrifugeRecipes.forManualInput(input) == null, "fixture already selected before reload");
            Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/rb-r76-components");
            Path recipe = pack.resolve("data/rb_r76/recipe/centrifuge/components.json");
            Files.createDirectories(recipe.getParent());
            Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1,\"description\":\"R76 centrifuge components\"}}\n"
                    .getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
            try (InputStream fixture = CentrifugeComponentsProbe.class.getResourceAsStream("fixture.json")) {
                require(fixture != null, "missing frozen recipe fixture");
                Files.copy(fixture, recipe);
            }
            LootTable loot = world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
            int reloaded = server.getCommandManager().executeCommand(server, "/reload");
            boolean refreshed = loot != world.getLootTableManager().getLootTableFromLocation(LootTableList.CHESTS_SIMPLE_DUNGEON);
            published = CentrifugeRecipes.current();
            require(reloaded == 1 && refreshed && oldPlusOne(previous, published, id)
                    && CentrifugeRecipes.forManualInput(input) != null, "native reload did not publish exactly the new recipe");
            start = world.getTotalWorldTime();
            row("reload", start, reloaded, bit(refreshed), id, bit(previous.ids().contains(id)), bit(published.ids().contains(id)));

            base = new BlockPos(player).east(2);
            require(world.isBlockLoaded(base) && world.isAirBlock(base) && world.isAirBlock(base.up())
                    && world.setBlockState(base, CentrifugeContent.CENTRIFUGE.getDefaultState())
                    && world.setBlockState(base.up(), CentrifugeContent.CRANK.getDefaultState()), "could not place native centrifuge / crank");
            require(world.getTileEntity(base) instanceof TileCentrifuge && world.getTileEntity(base.up()) instanceof TileCentrifugeCrank,
                    "missing native machine tiles");
            tile = (TileCentrifuge) world.getTileEntity(base);
            slots = new ContainerCentrifuge(player.inventory, tile);  // A view of native slots, not an opened GUI.
            require(slots.getSlot(0).getStack().isEmpty() && slots.getSlot(0).isItemValid(input) && outputCount() == 0, "machine was not empty");
            slots.getSlot(0).putStack(input); // Only the ingredient; the production machine supplies all output.
            IBlockState state = world.getBlockState(base);
            require(state.getValue(BlockCentrifuge.USABLE) && state.getValue(BlockCentrifuge.ROTATION) == 1, "input not active");
            row("machine", base.getX(), base.getY(), base.getZ(), state.getBlock().getRegistryName(),
                    world.getBlockState(base.up()).getBlock().getRegistryName(), slots.getSlot(0).getStack().getCount(), outputCount());
        }

        boolean measureTick() throws Exception {
            long now = world.getTotalWorldTime();
            if (now == start && steps == 0) return false; // setup can already be in this server tick
            require(now == start + ++steps && CentrifugeRecipes.current() == published && player.world == world
                    && player.getHeldItemMainhand().isEmpty() && player.getDistanceSqToCenter(base.up()) < 25D
                    && world.getTileEntity(base) == tile && !tile.isInvalid(), "lost world, consecutive clock, owner, or live machine");
            EnumActionResult action = player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(),
                    EnumHand.MAIN_HAND, base.up(), EnumFacing.UP, .5F, .25F, .5F);
            int rotate = world.getBlockState(base).getValue(BlockCentrifuge.ROTATION);
            ItemStack remaining = slots.getSlot(0).getStack();
            int count = outputCount();
            boolean done = steps == 8;
            // Forge 2859 activates the block first, then returns PASS for an empty held stack.
            require(action == EnumActionResult.PASS && rotate == 1 + steps % 8 && count == (done ? 6 : 0)
                    && (done ? remaining.isEmpty() : remaining.getItem() == Items.STICK && remaining.getCount() == 1),
                    "unexpected actual processing at step " + steps + ": " + action + ", rotation=" + rotate + ", output=" + count);
            row("step", steps, now, action, rotate, remaining.getCount(), count);
            if (!done) return false;
            recordStack(1, Items.COAL.getRegistryName(), 1, NAME, 5, 3);
            recordStack(2, Items.COAL.getRegistryName(), 1, NAME, 2, 3);
            recordStack(3, Items.IRON_INGOT.getRegistryName(), 0, "-", 0, 0);
            recordPredicates();
            return true;
        }

        private int outputCount() {
            int count = 0;
            for (int i = 1; i < 13; i++) count += slots.getSlot(i).getStack().getCount();
            return count;
        }

        private void recordStack(int slot, ResourceLocation id, int meta, String name, int cost, int costType) {
            ItemStack stack = slots.getSlot(slot).getStack();
            NBTTagCompound nbt = stack.getTagCompound();
            NBTTagCompound display = nbt == null ? new NBTTagCompound() : nbt.getCompoundTag("display");
            String actualName = stack.hasDisplayName() ? stack.getDisplayName() : "-";
            int actualType = nbt == null ? 0 : nbt.getTagId("RepairCost");
            int actualCost = stack.getRepairCost();
            int nameType = display.getTagId("Name");
            row("stack", slot, stack.getItem().getRegistryName(), stack.getMetadata(), stack.getCount(), actualName,
                    nameType, actualCost, actualType, bit(nbt != null));
            require(stack.getCount() == 2 && id.equals(stack.getItem().getRegistryName()) && meta == stack.getMetadata()
                    && name.equals(actualName) && (costType == 0 ? nbt == null : name.equals(display.getString("Name")) && nameType == 8)
                    && actualType == costType && actualCost == cost, "wrong native product or tag in slot " + slot);
        }

        private void recordPredicates() throws Exception {
            NBTTagCompound tags = tile.getTileData();  // Only test width controls; never write item/output NBT.
            tags.setByte("b", (byte) 1);
            tags.setShort("s", (short) 128);
            tags.setInteger("i", 32768);
            tags.setLong("l", 2147483648L);
            tags.setFloat("f", 0.25F);
            tags.setDouble("d", 0.1D);
            NBTTagCompound stored = tile.writeToNBT(new NBTTagCompound()).getCompoundTag("ForgeData");
            row("width_types", stored.getTagId("b"), stored.getTagId("s"), stored.getTagId("i"), stored.getTagId("l"),
                    stored.getTagId("f"), stored.getTagId("d"));
            // This package-private production matcher needs a loaded tile, not a fake spawn or a solid-cell collision check.
            Method parse = Class.forName("com.teamresourceful.resourcefulbees.worldgen.BeeSpawnBlockPredicate")
                    .getDeclaredMethod("parse", JsonElement.class, java.util.Map.class);
            parse.setAccessible(true);
            predicate(parse, "width_json", WIDTHS, base, true);
            predicate(parse, "width_snbt_wrong_byte", "\"{ForgeData:{b:1,s:128s,i:32768,l:2147483648L,f:0.25f,d:0.1d}}\"", base, false);
            predicate(parse, "product_count_json", String.format(ITEM, ""), base, true);
            predicate(parse, "product_cost_snbt", new JsonPrimitive("{items:{Items:[{id:\"minecraft:coal\",Count:2b,tag:{RepairCost:5}}]}}"), base, true);
            predicate(parse, "product_cost_json_same_value", String.format(ITEM, ",\"tag\":{\"RepairCost\":5.0}"), base, false);
            require(world.isBlockLoaded(base.east()) && world.isAirBlock(base.east()), "no loaded empty control tile");
            predicate(parse, "empty_site", String.format(ITEM, ""), base.east(), false);
        }

        private void predicate(Method parse, String label, String json, BlockPos site, boolean expected) throws Exception {
            predicate(parse, label, new JsonParser().parse(json), site, expected);
        }

        @SuppressWarnings("unchecked")
        private void predicate(Method parse, String label, JsonElement value, BlockPos site, boolean expected) throws Exception {
            JsonObject block = new JsonObject();
            block.add("nbt", value);
            BiPredicate<World, BlockPos> predicate = (BiPredicate<World, BlockPos>) parse.invoke(null, block, Collections.emptyMap());
            boolean actual = predicate.test(world, site);
            row("predicate", label, bit(actual));
            require(actual == expected, "wrong production block predicate match: " + label);
        }
    }

    private static boolean oldPlusOne(CentrifugeRecipes.Prepared before, CentrifugeRecipes.Prepared after, ResourceLocation id) {
        return before != after && after.ids().size() == before.ids().size() + 1
                && after.ids().containsAll(before.ids()) && after.ids().contains(id);
    }
    private static synchronized byte[] trace() { return TRACE.toString().getBytes(StandardCharsets.US_ASCII); }
    private static synchronized void row(Object... fields) {
        StringJoiner line = new StringJoiner("\t");
        for (Object field : fields) line.add(String.valueOf(field));
        TRACE.append(line).append('\n');
    }
    private static int bit(boolean value) { return value ? 1 : 0; }
    private static void require(boolean ok, String detail) { if (!ok) throw new IllegalStateException(detail); }
}
