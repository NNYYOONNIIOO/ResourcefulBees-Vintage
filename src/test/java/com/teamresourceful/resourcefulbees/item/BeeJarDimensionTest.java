package com.teamresourceful.resourcefulbees.item;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.data.MachineRecipeRuntime;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerList;
import net.minecraft.stats.StatBase;
import net.minecraft.stats.StatisticsManagerServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.LoadController;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.Proxy;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.Assert.*;

public class BeeJarDimensionTest {
    private static LaunchClassLoader isolated;
    private static Class<?> checks;
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void bootstrap() throws Throwable {
        // Use Forge's per-event listener lists without starting FML or sharing registry state with other suites.
        isolated = new LaunchClassLoader(((URLClassLoader) BeeJarDimensionTest.class.getClassLoader()).getURLs());
        isolated.registerTransformer("net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer");
        checks = isolated.loadClass(Checks.class.getName());
        run("register", new Class<?>[0]);
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void nativeBeeRoundTripsIntoTheNetherInSurvival() throws Throwable { run("intoNether"); }
    @Test public void coalBeeRoundTripsOutOfTheNetherInCreative() throws Throwable { run("outOfNether"); }
    @Test public void sameDimensionCaptureAndReleaseStillWorks() throws Throwable { run("withinOverworld"); }
    @Test public void typeOnlyJarAndCancelledUseKeepTheirBehavior() throws Throwable { run("typeOnlyAndCancelled"); }

    private void run(String scenario) throws Throwable { run(scenario, new Class<?>[]{File.class}, temp.getRoot()); }

    private static void run(String method, Class<?>[] types, Object... args) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(method, types).invoke(null, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
        private static final BlockPos CLICKED = new BlockPos(8, 64, 8);
        private static final long INSERTED = 100;
        private static final int ELAPSED = 12;
        private static final UUID BEE_ID = new UUID(86, 1);

        public static void register() throws ReflectiveOperationException, IOException {
            Bootstrap.register();
            CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
            CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
            DimensionManager.init();
            BundledDefaults defaults = BundledDefaults.load(false, false);
            BeeContent.load(defaults);
            BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
            ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee")
                    .setRegistryName(FFDEntities.BEE_ID));
            BeeContainers.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            // Plain JUnit does not install the remapper used for FFD's literal SRG tab field.
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            setMapping("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
            setMapping("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            setMapping("methodNameMaps", ImmutableMap.of());
            // The bundled entity tag is initialized together with the default recipes.
            HoneyContent.load(defaults);
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ForgeRegistries.BLOCKS.register(FFDBlocks.HONEYCOMB_BLOCK);
            ForgeRegistries.ITEMS.registerAll(FFDItems.HONEYCOMB, FFDItems.HONEYCOMB_BLOCK);
            MachineRecipeRuntime.initialize();
            assertTrue(BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS).contains(FFDEntities.BEE_ID));
            assertTrue(BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS).contains(COAL));
            // Event subscriptions need an owner even though the FML lifecycle did not run.
            Loader loader = Loader.instance();
            setField(Loader.class, loader, "modController", new LoadController(loader));
        }

        private static void setMapping(String name, Object mapping) throws ReflectiveOperationException {
            setField(FMLDeobfuscatingRemapper.class, FMLDeobfuscatingRemapper.INSTANCE, name, mapping);
        }

        private static void setField(Class<?> type, Object target, String name, Object value)
                throws ReflectiveOperationException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        }

        public static void intoNether(File root) throws IOException { roundTrip(root, FFDEntities.BEE_ID, 0, -1, GameType.SURVIVAL); }
        public static void outOfNether(File root) throws IOException { roundTrip(root, COAL, -1, 0, GameType.CREATIVE); }
        public static void withinOverworld(File root) throws IOException { roundTrip(root, FFDEntities.BEE_ID, 0, 0, GameType.SURVIVAL); }

        private static void roundTrip(File root, ResourceLocation species, int from, int to, GameType mode) throws IOException {
            MemoryServer server = new MemoryServer(root);
            MemoryWorld origin = new MemoryWorld(server, root, from);
            origin.setTotalWorldTime(INSERTED);
            EntityPlayerMP carrier = player(server, origin, mode);
            EnumHand hand = mode == GameType.CREATIVE ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND;
            carrier.setHeldItem(hand, new ItemStack(BeeContainers.jar()));
            EntityBee before = (EntityBee) EntityList.createEntityByIDFromName(species, origin);
            assertNotNull(before);
            assertEquals(from, before.dimension);
            before.setUniqueId(BEE_ID);
            before.setPosition(8.5, 65, 8.5);
            before.setGrowingAge(-80);
            before.setHealth(6);
            before.setCustomNameTag("Travelling Bee");
            before.setNoAI(true);
            before.setHasNectar(true);
            before.getEntityData().setBoolean("R86", true); // retained ForgeData marker
            assertTrue(origin.spawnEntity(before));
            assertEquals(EnumActionResult.SUCCESS, carrier.interactOn(before, hand));
            assertTrue(before.isDead);
            ItemStack captured = carrier.getHeldItem(hand);
            assertTrue(ItemBeeJar.hasCapturedBee(captured));
            NBTTagCompound carrierData = new NBTTagCompound();
            carrierData.setTag("Inventory", carrier.inventory.writeToNBT(new NBTTagList()));
            MemoryWorld destination = new MemoryWorld(server, root, to);
            destination.setTotalWorldTime(INSERTED + ELAPSED);
            EntityPlayerMP recipient = player(server, destination, mode);
            recipient.inventory.readFromNBT(roundTripNBT(carrierData).getTagList("Inventory", Constants.NBT.TAG_COMPOUND));
            ItemStack stored = recipient.getHeldItem(hand);
            NBTTagCompound jarData = stored.getSubCompound("JarBee");
            assertNotNull(jarData);
            assertEquals(INSERTED, jarData.getLong("InsertionTime"));
            NBTTagCompound snapshot = jarData.getCompoundTag("EntityData");
            assertTrue(snapshot.hasKey("Dimension", Constants.NBT.TAG_INT));
            assertEquals(from, snapshot.getInteger("Dimension"));
            assertEquals(BEE_ID, snapshot.getUniqueId("UUID"));
            assertFalse(snapshot.hasKey("Pos"));
            assertTrue(ItemStack.areItemStacksEqual(captured, stored));
            NBTTagCompound originalTag = stored.getTagCompound().copy();

            UseEvents events = new UseEvents(destination);
            registerEvents(events);
            try {
                assertEquals(EnumActionResult.SUCCESS, use(recipient, destination, hand));
                assertEquals(1, events.blockUses);
                assertEquals(1, events.beeJoins);
                Entity released = destination.getEntityFromUuid(BEE_ID);
                assertTrue(released instanceof EntityBee);
                assertNotSame(before, released);
                assertEquals(species, EntityList.getKey(released));
                assertSame(destination, released.world);
                assertSame(released, events.joinedBee);
                assertTrue(released.hasNoGravity());
                assertEquals(8.5, released.posX, 0D);
                assertEquals(8.5, released.posZ, 0D);
                assertTrue(released.posY >= 65 && released.posY < 65.5);
                assertEquals("Travelling Bee", released.getCustomNameTag());
                assertEquals(-80 + ELAPSED, ((EntityBee) released).getGrowingAge());
                assertEquals(6F, ((EntityBee) released).getHealth(), 0F);
                assertTrue(((EntityBee) released).hasNectar());
                assertTrue(((EntityBee) released).isAIDisabled());
                NBTTagCompound resaved = new NBTTagCompound();
                assertTrue(released.writeToNBTAtomically(resaved));
                assertTrue(resaved.getBoolean("PersistenceRequired"));
                assertEquals(BEE_ID, resaved.getUniqueId("UUID"));
                assertTrue(resaved.getCompoundTag("ForgeData").getBoolean("R86"));
                assertEquals("Using the jar must not rewrite its carried snapshot", originalTag, stored.getTagCompound());
                if (mode == GameType.CREATIVE) {
                    assertSame(stored, recipient.getHeldItem(hand));
                    assertEquals(1, stored.getCount());
                } else {
                    assertTrue(stored.isEmpty());
                    assertTrue(ItemStack.areItemStacksEqual(new ItemStack(BeeContainers.jar()), recipient.getHeldItem(hand)));
                }
                assertTrue(resaved.hasKey("Dimension", Constants.NBT.TAG_INT));
                assertEquals("Dimension at Forge join / in world / in entity NBT", Arrays.asList(to, to, to),
                        Arrays.asList(events.dimensionAtJoin, released.dimension, resaved.getInteger("Dimension")));
            } finally {
                MinecraftForge.EVENT_BUS.unregister(events);
            }
        }

        public static void typeOnlyAndCancelled(File root) {
            MemoryServer server = new MemoryServer(root);
            MemoryWorld destination = new MemoryWorld(server, root, -1);
            EntityPlayerMP player = player(server, destination, GameType.SURVIVAL);
            ItemStack jar = BeeContainers.jar().displayJar(FFDEntities.BEE_ID,
                    LegacyColor.solid(0xEDC343));
            player.setHeldItem(EnumHand.MAIN_HAND, jar);
            assertFalse(ItemBeeJar.hasCapturedBee(jar));
            UseEvents events = new UseEvents(destination);
            registerEvents(events);
            try {
                events.cancelBlockUse = true;
                assertEquals(EnumActionResult.FAIL, use(player, destination, EnumHand.MAIN_HAND));
                assertEquals(1, events.blockUses);
                assertEquals(0, events.beeJoins);
                assertSame(jar, player.getHeldItemMainhand());
                assertEquals(1, jar.getCount());
                events.cancelBlockUse = false;
                assertEquals(EnumActionResult.SUCCESS, use(player, destination, EnumHand.MAIN_HAND));
                assertEquals(2, events.blockUses);
                assertEquals(1, events.beeJoins);
                assertEquals(-1, events.dimensionAtJoin);
                assertTrue(jar.isEmpty());
                assertEquals(EnumActionResult.FAIL, use(player, destination, EnumHand.MAIN_HAND));
                assertEquals(1, events.beeJoins);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(events);
            }
        }

        private static void registerEvents(UseEvents events) {
            Loader loader = Loader.instance();
            ModContainer previous = loader.activeModContainer();
            loader.setActiveModContainer(loader.getMinecraftModContainer());
            try {
                MinecraftForge.EVENT_BUS.register(events);
            } finally {
                loader.setActiveModContainer(previous);
            }
        }

        private static NBTTagCompound roundTripNBT(NBTTagCompound data) throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            CompressedStreamTools.writeCompressed(data, bytes);
            return CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        }

        private static EnumActionResult use(EntityPlayerMP player, World world, EnumHand hand) {
            return player.interactionManager.processRightClickBlock(player, world, player.getHeldItem(hand), hand,
                    CLICKED, EnumFacing.UP, 0.5F, 1F, 0.5F);
        }

        private static EntityPlayerMP player(MemoryServer server, MemoryWorld world, GameType mode) {
            EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(86, 2), "JarCarrier"),
                    new PlayerInteractionManager(world)) {
                @Override public void addStat(StatBase stat, int amount) {}
            };
            new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player) {
                @Override public void sendPacket(Packet<?> packet) {} // No connection or packets in this fixture.
            };
            player.interactionManager.initializeGameType(mode);
            player.setPosition(8.5, 65, 7.5);
            return player;
        }

        public static final class UseEvents {
            private final World destination;
            int blockUses, beeJoins, dimensionAtJoin;
            boolean cancelBlockUse;
            Entity joinedBee;

            UseEvents(World destination) { this.destination = destination; }

            @SubscribeEvent public void onBlockUse(PlayerInteractEvent.RightClickBlock event) {
                if (event.getWorld() != destination) return;
                blockUses++;
                if (cancelBlockUse) {
                    event.setCancellationResult(EnumActionResult.FAIL);
                    event.setCanceled(true);
                }
            }

            @SubscribeEvent public void onJoin(EntityJoinWorldEvent event) {
                if (event.getWorld() != destination || !(event.getEntity() instanceof EntityBee)) return;
                joinedBee = event.getEntity();
                dimensionAtJoin = joinedBee.dimension;
                beeJoins++;
            }
        }

        private static final class MemoryWorld extends WorldServer {
            MemoryWorld(MemoryServer server, File root, int dimension) {
                super(server, new SaveHandlerMP() {
                    @Override public File getWorldDirectory() { return root; }
                }, new WorldInfo(new WorldSettings(86L, GameType.SURVIVAL, false, false, WorldType.FLAT), "jar-memory"),
                        dimension, new Profiler());
                getGameRules().setOrCreateGameRule("spawnRadius", "0");
                setSpawnPoint(CLICKED.up());
                getChunkFromBlockCoords(CLICKED).setBlockState(CLICKED, Blocks.STONE.getDefaultState());
            }

            @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
            @Override protected IChunkProvider createChunkProvider() {
                ChunkProviderServer chunks = new ChunkProviderServer(this, null, null);
                chunks.id2ChunkMap.put(ChunkPos.asLong(0, 0), new Chunk(this, 0, 0));
                return chunks;
            }
        }

        private static final class MemoryServer extends MinecraftServer {
            MemoryServer(File root) {
                super(root, Proxy.NO_PROXY, new DataFixer(0), null, null, null, null);
                setPlayerList(new PlayerList(this) {
                    @Override public StatisticsManagerServer getPlayerStatsFile(EntityPlayer p) { return null; }
                    @Override public PlayerAdvancements getPlayerAdvancements(EntityPlayerMP p) { return null; }
                });
            }

            @Override public boolean init() { throw new AssertionError("No server startup"); }
            @Override public boolean canStructuresSpawn() { return false; }
            @Override public GameType getGameType() { return GameType.SURVIVAL; }
            @Override public EnumDifficulty getDifficulty() { return EnumDifficulty.NORMAL; }
            @Override public boolean isHardcore() { return false; }
            @Override public int getOpPermissionLevel() { return 0; }
            @Override public boolean shouldBroadcastRconToOps() { return false; }
            @Override public boolean shouldBroadcastConsoleToOps() { return false; }
            @Override public boolean isDedicatedServer() { return false; }
            @Override public boolean shouldUseNativeTransport() { return false; }
            @Override public boolean isCommandBlockEnabled() { return false; }
            @Override public String shareToLAN(GameType mode, boolean commands) { throw new AssertionError("No LAN"); }
        }
    }
}
