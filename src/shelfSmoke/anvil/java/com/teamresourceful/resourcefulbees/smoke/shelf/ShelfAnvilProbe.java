package com.teamresourceful.resourcefulbees.smoke.shelf;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf;
import com.teamresourceful.resourcefulbees.shelf.TileWaxedShelf;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.network.play.server.SPacketOpenWindow;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** True item interactions and a cold Anvil load in two isolated dedicated-side Forge JVMs. */
public final class ShelfAnvilProbe {
    private static final String WORLD = "shelf-wet-anvil-world";
    private static final long SEED = 9963505L;
    private static final BlockPos POS = new BlockPos(8, 96, 8);
    private static final ResourceLocation ID = new ResourceLocation("resourcefulbees", "waxed_shelf");
    private static final EnumHand HAND = EnumHand.MAIN_HAND;
    private static final Path WRITER_JVM = Paths.get("shelf-anvil-writer-jvm.txt");
    private static final Path EULA = Paths.get("eula.txt");

    private ShelfAnvilProbe() {}

    public static void main(String[] args) throws InterruptedException {
        // DedicatedServer normally creates this thread. The LaunchWrapper main thread has effective
        // side CLIENT in 1.12 Forge, which silently skips loading saved registry mappings.
        Thread serverThread = new Thread(SidedThreadGroups.SERVER, ShelfAnvilProbe::runPhase, "Shelf Anvil server");
        serverThread.start();
        serverThread.join();
    }

    private static void runPhase() {
        String phase = System.getProperty("resourcefulbees.shelfAnvilSmoke");
        int exit = 1;
        try {
            require("write".equals(phase) || "read".equals(phase), "Expected write or read phase");
            require(Boolean.getBoolean("java.awt.headless") && Files.notExists(EULA), "Requires headless run without eula.txt");
            require(FMLCommonHandler.instance().getEffectiveSide() == Side.SERVER, "Forge must restore level.dat on the server side");
            run("write".equals(phase));
            require(Files.notExists(EULA), "Unexpected eula.txt");
            writeNew(Paths.get("shelf-anvil-" + phase + "-result.txt"), "PASS\n");
            FMLLog.log.info("[shelf anvil] {} PASS (JVM {})", phase, jvm());
            exit = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[shelf anvil] " + phase + " failed", failure);
        }
        // Anvil starts a background IO thread. Only exit after the world has been flushed.
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static void run(boolean write) throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "shelf-anvil-probe");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "shelf-anvil-usercache.json")));
        // As in the Sculk probe, enter FML's server lifecycle without DedicatedServer.init(), a socket or an EULA write.
        setField(DedicatedServer.class, server, "settings", new PropertyManager(new File(dir, "shelf-anvil-server.properties")));
        setField(MinecraftServer.class, server, "serverThread", Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ffd != null && "1.7.1".equals(ffd.getVersion())
                && "farmers-future-delight-9983436-dev.jar".equals(ffd.getSource().getName()), "Wrong FFD input");
        FMLLog.log.info("[shelf anvil] Using FFD 1.7.1 from {}", ffd.getSource().getAbsolutePath());
        require(fml.handleServerAboutToStart(server), "Forge rejected server setup");

        AnvilSaveHandler save = new AnvilSaveHandler(dir, WORLD, false, server.getDataFixer());
        WorldInfo info;
        if (write) {
            info = new WorldInfo(new WorldSettings(SEED, GameType.SURVIVAL, false, false, WorldType.FLAT), WORLD);
        } else {
            requireSave(save.getWorldDirectory());
            info = save.loadWorldInfo();
            require(info != null && info.getSeed() == SEED && WORLD.equals(info.getWorldName()), "Wrong saved level.dat");
        }
        WorldServer world = (WorldServer) new WorldServer(server, save, info, 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected server start");
        fml.handleServerStarted();
        try {
            if (write) placeAndSave(server, world);
            else reopenAndVerify(server, world);
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
        if (write) requireSave(save.getWorldDirectory());
    }

    private static void placeAndSave(DedicatedServer server, WorldServer world) throws Exception {
        world.setSpawnPoint(POS.up(2));
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        loadTickArea(world);
        require(world.isAirBlock(POS), "Shelf cell is not fresh");
        require(world.setBlockState(POS.down(), Blocks.STONE.getDefaultState()), "Cannot place shelf foundation");
        EntityPlayerMP player = player(server, world);
        Item item = shelfItem();
        place(world, player, item);
        TileWaxedShelf tile = verifyShelf(world, null, false, false, false);

        // Fill the left and right slots by the actual front interactions, leaving the center empty.
        putStack(world, player, .85, firstStack());
        putStack(world, player, .15, lastStack());
        verifyShelf(world, tile, false, false, true);
        // A basin around the cell keeps the returned source stable once the shelf is broken.
        for (EnumFacing side : EnumFacing.Plane.HORIZONTAL) {
            require(world.setBlockState(POS.offset(side), Blocks.STONE.getDefaultState()), "Cannot contain water: " + side);
        }
        player.setHeldItem(HAND, new ItemStack(Items.WATER_BUCKET));
        addWater(world, player);
        verifyShelf(world, tile, true, false, true);
        require(world.setBlockState(POS.down(), Blocks.REDSTONE_BLOCK.getDefaultState()), "Cannot power the wet shelf");
        tick(world);
        verifyShelf(world, tile, true, true, true);
        world.saveAllChunks(true, null);
        world.flushToDisk();
        writeNew(WRITER_JVM, jvm() + "\n");
        FMLLog.log.info("[shelf anvil] Survival placement, two tagged stacks, source water and redstone saved at {}", POS);
    }

    private static void reopenAndVerify(DedicatedServer server, WorldServer world) throws Exception {
        String writer = new String(Files.readAllBytes(WRITER_JVM), StandardCharsets.UTF_8).trim();
        require(!writer.isEmpty() && !writer.equals(jvm()), "Expected a separate writer JVM");
        require(world.getChunkProvider().loadChunk(POS.getX() >> 4, POS.getZ() >> 4) != null,
                "Could not load the saved shelf chunk without generation");
        // Check the real world and tile before any ticks or interaction; the writer sidecar is not world input.
        TileWaxedShelf restored = verifyShelf(world, null, true, true, true);
        require(world.getBlockState(POS.down()).getBlock() == Blocks.REDSTONE_BLOCK, "Lost the power source");
        FMLLog.log.info("[shelf anvil] Cold load from JVM {} restored the north-facing powered wet shelf and both stacks", writer);
        loadTickArea(world);
        EntityPlayerMP player = player(server, world);

        drainWater(world, player);
        verifyShelf(world, restored, false, true, true);
        addWater(world, player); // Reuse the water actually returned by the empty bucket.
        tick(world);
        verifyShelf(world, restored, true, true, true);

        player.setHeldItem(HAND, new ItemStack(Items.IRON_AXE));
        require(player.interactionManager.tryHarvestBlock(POS), "Real survival harvest failed");
        require(world.getTileEntity(POS) == null, "Harvest left the shelf tile in the source cell");
        verifyPlainSource(world);
        checkDrops(world);
        tick(world);
        verifyPlainSource(world);
        FMLLog.log.info("[shelf anvil] Bucket drain/refill preserved the tile; wet harvest returned level-0 water and separate drops");

        // Vanilla block aiming ignores the source and hits the foundation. The ItemBlock replaces
        // the water in the adjacent cell; FFD must retain it as contained, not put water elsewhere.
        place(world, player, shelfItem());
        require(verifyShelf(world, null, true, true, false) != restored, "New placement reused the removed tile");
        FMLLog.log.info("[shelf anvil] Placing the same shelf item in the restored source retained water and made a new empty tile");
    }

    private static EntityPlayerMP player(DedicatedServer server, WorldServer world) {
        EntityPlayerMP player = new EntityPlayerMP(server, world,
                new GameProfile(UUID.fromString("772cf4df-6d14-4696-8b72-9240e4d2de6d"), "ShelfSmoke"),
                new PlayerInteractionManager(world));
        player.connection = new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player) {
            @Override public void sendPacket(Packet<?> packet) {
                require(!(packet instanceof SPacketOpenWindow), "Shelf unexpectedly opened a menu");
                // No client or network channel. Only the outbound transport is stubbed.
            }
        };
        player.interactionManager.setGameType(GameType.SURVIVAL);
        return player;
    }

    private static void place(WorldServer world, EntityPlayerMP player, Item item) {
        aimTop(player);
        player.setHeldItem(HAND, new ItemStack(item));
        require(click(world, player, POS.down(), EnumFacing.UP) == EnumActionResult.SUCCESS
                && player.getHeldItemMainhand().isEmpty(), "Survival ItemBlock placement did not consume one shelf");
    }

    private static void putStack(WorldServer world, EntityPlayerMP player, double x, ItemStack stack) {
        aim(player, x, .5, -2, 0F);
        player.setHeldItem(HAND, stack);
        require(click(world, player, POS, EnumFacing.NORTH) == EnumActionResult.SUCCESS
                && player.getHeldItemMainhand().isEmpty() && player.openContainer == player.inventoryContainer,
                "Front click did not store the entire stack without a menu");
    }

    private static void addWater(WorldServer world, EntityPlayerMP player) {
        expectBucket(player, Items.WATER_BUCKET);
        aimTop(player);
        require(click(world, player, POS, EnumFacing.UP) == EnumActionResult.SUCCESS,
                "FFD did not handle the real filled bucket RightClickBlock");
        expectBucket(player, Items.BUCKET);
    }

    private static void drainWater(WorldServer world, EntityPlayerMP player) {
        player.setHeldItem(HAND, new ItemStack(Items.BUCKET));
        aimTop(player);
        // From the top, the shelf doesn't claim the bucket as a front-slot swap. This is the
        // normal block-then-item input path; ItemBucket's own ray trace fires Forge FillBucketEvent.
        require(click(world, player, POS, EnumFacing.UP) == EnumActionResult.PASS,
                "Non-front bucket click did not fall through to the item");
        require(player.interactionManager.processRightClick(player, world, player.getHeldItemMainhand(), HAND)
                == EnumActionResult.SUCCESS, "Real empty bucket did not collect contained water");
        expectBucket(player, Items.WATER_BUCKET);
    }

    private static void expectBucket(EntityPlayerMP player, Item item) {
        ItemStack hand = player.getHeldItemMainhand();
        require(hand.getItem() == item && hand.getCount() == 1 && player.openContainer == player.inventoryContainer,
                "Wrong bucket or container after use: " + hand);
    }

    private static void aimTop(EntityPlayerMP player) {
        // North-facing shelf's solid top lip spans z=11..16 in sixteen-pixel coordinates.
        aim(player, .5, 2.75, .9, 90F);
    }

    private static void aim(EntityPlayerMP player, double x, double eyeY, double z, float pitch) {
        player.setPositionAndRotation(POS.getX() + x, POS.getY() + eyeY - player.getEyeHeight(), POS.getZ() + z, 0F, pitch);
        // This detached player isn't ticked, so keep the entity ray and ItemBucket's body yaw in sync.
        player.setRotationYawHead(0F);
        player.prevRotationYawHead = 0F;
    }

    private static EnumActionResult click(WorldServer world, EntityPlayerMP player, BlockPos pos, EnumFacing face) {
        Vec3d eyes = player.getPositionEyes(1F);
        Vec3d end = eyes.add(player.getLook(1F).scale(4.5D));
        RayTraceResult hit = world.rayTraceBlocks(eyes, end, false, false, false);
        require(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && pos.equals(hit.getBlockPos()) && face == hit.sideHit,
                "Fixture ray missed " + pos + "/" + face + " from " + eyes + " to " + end + ": " + hit);
        Vec3d rel = hit.hitVec.subtract(pos.getX(), pos.getY(), pos.getZ());
        return player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(), HAND, pos,
                face, (float) rel.x, (float) rel.y, (float) rel.z);
    }

    private static TileWaxedShelf verifyShelf(WorldServer world, TileWaxedShelf same, boolean wet, boolean powered, boolean stocked) {
        IBlockState state = world.getBlockState(POS);
        Block block = state.getBlock();
        require(block instanceof BlockWaxedShelf && block == ForgeRegistries.BLOCKS.getValue(ID) && ID.equals(block.getRegistryName())
                && state.getValue(BlockWaxedShelf.FACING) == EnumFacing.NORTH
                && state.getValue(BlockWaxedShelf.POWERED) == powered && world.isBlockPowered(POS) == powered
                && state.getValue(BlockWaxedShelf.WATERLOGGED) == wet && WaterloggedBlockApi.isWaterlogged(world, POS) == wet,
                "Wrong registered shelf, facing, power or water state: " + state);
        require(WaterloggedBlockApi.getSourceFluid(world, POS) == (wet ? FluidRegistry.WATER : null), "Wrong contained source: " + state);
        TileEntity tile = world.getTileEntity(POS);
        require(tile instanceof TileWaxedShelf && (same == null || tile == same), "Missing or replaced shelf tile: " + tile);
        IItemHandler items = tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        require(items != null && items.getSlots() == 3 && items.getStackInSlot(1).isEmpty()
                && ItemStack.areItemStacksEqual(items.getStackInSlot(0), stocked ? firstStack() : ItemStack.EMPTY)
                && ItemStack.areItemStacksEqual(items.getStackInSlot(2), stocked ? lastStack() : ItemStack.EMPTY),
                "Wrong shelf stacks after placement, fluid change or Anvil reopen");
        require(block.getComparatorInputOverride(state, world, POS) == (stocked ? 5 : 0), "Wrong occupancy signal");
        return (TileWaxedShelf) tile;
    }

    private static Item shelfItem() {
        Item item = ForgeRegistries.ITEMS.getValue(ID);
        require(item instanceof ItemBlock && ((ItemBlock) item).getBlock() == ForgeRegistries.BLOCKS.getValue(ID),
                "No ItemBlock for the Resourceful Bees shelf");
        return item;
    }

    private static ItemStack firstStack() {
        ItemStack stack = new ItemStack(Items.REDSTONE, 37);
        stack.setStackDisplayName("Shelf Anvil left");
        stack.setTagInfo("ShelfSmoke", new NBTTagString("retained across water and a cold JVM"));
        return stack;
    }

    private static ItemStack lastStack() {
        ItemStack stack = new ItemStack(Items.DIAMOND_SWORD, 1, 19);
        stack.setStackDisplayName("Shelf Anvil right");
        return stack;
    }

    private static void checkDrops(WorldServer world) {
        int shelves = 0, left = 0, right = 0;
        Item item = shelfItem();
        for (EntityItem entity : world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(POS).grow(1))) {
            ItemStack drop = entity.getItem();
            if (drop.getItem() == item && !drop.hasTagCompound()) shelves += drop.getCount();
            else if (sameItemData(drop, firstStack())) left += drop.getCount();
            else if (sameItemData(drop, lastStack())) right += drop.getCount();
            else throw new AssertionError("Unexpected harvest drop " + drop);
        }
        require(shelves == 1 && left == 37 && right == 1, "Missing or duplicated shelf/content drops: " + shelves + "/" + left + "/" + right);
    }

    private static boolean sameItemData(ItemStack drop, ItemStack expected) {
        return drop.getItem() == expected.getItem() && drop.getItemDamage() == expected.getItemDamage()
                && ItemStack.areItemStackTagsEqual(drop, expected);
    }

    private static void verifyPlainSource(WorldServer world) {
        IBlockState state = world.getBlockState(POS);
        require((state.getBlock() == Blocks.WATER || state.getBlock() == Blocks.FLOWING_WATER)
                && state.getValue(BlockLiquid.LEVEL) == 0 && WaterloggedBlockApi.isWaterSource(world, POS),
                "Harvest did not return a real vanilla level-0 water block: " + state);
    }

    private static void loadTickArea(WorldServer world) {
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) world.getChunkFromBlockCoords(POS.add(dx, 0, dz));
        }
    }

    private static void tick(WorldServer world) {
        for (int i = 0; i < 8; i++) world.tick();
    }

    private static void requireSave(File dir) {
        File region = new File(dir, "region/r.0.0.mca");
        require(new File(dir, "level.dat").isFile() && region.isFile() && region.length() > 8192,
                "Missing level.dat or populated Anvil region at " + dir.getAbsolutePath());
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void writeNew(Path path, String text) throws IOException {
        Files.write(path, text.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static String jvm() {
        RuntimeMXBean runtime = ManagementFactory.getRuntimeMXBean();
        return runtime.getName() + "@" + runtime.getStartTime();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
