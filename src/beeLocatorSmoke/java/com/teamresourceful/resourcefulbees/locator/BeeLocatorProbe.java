package com.teamresourceful.resourcefulbees.locator;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.worldgen.LocatorHabitats;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.EnumConnectionState;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketCooldown;
import net.minecraft.network.play.server.SPacketCustomPayload;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;
import net.minecraftforge.fml.common.network.internal.FMLProxyPacket;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.world.FFDWorldTypes;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiome;
import xy177.farmersfuturedelight.common.world.biome.FFDVerticalBiomeManager;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Real Forge registry, worlds and registered play payloads; no sockets, login or dedicated init. */
public final class BeeLocatorProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final ResourceLocation EMERALD = PortContent.id("emerald_bee"), ZOMBEE = PortContent.id("zombee_bee"),
            ENDER = PortContent.id("ender_bee"), CRIMSON = PortContent.id("crimson_fungus_bee"),
            WARPED = PortContent.id("warped_fungus_bee");
    private static final int HOTBAR = 0, OFFHAND = 40;
    private static final boolean SAVED_NETHER = Boolean.getBoolean("resourcefulbees.locatorSmoke.savedNether");
    private final List<String> rows = new ArrayList<>();
    private final WorldServer world, nether;
    private final EntityPlayerMP player;
    private final EmbeddedChannel channel;
    private final NetworkDispatcher dispatcher;
    private final Item locator;

    private BeeLocatorProbe(DedicatedServer server, WorldServer world, WorldServer nether) {
        this.world = world;
        this.nether = nether;
        locator = ForgeRegistries.ITEMS.getValue(BeeLocatorItem.ID);
        require(locator instanceof BeeLocatorItem && new ItemStack(locator).getMaxStackSize() == 1, "Original unstackable item ID");
        NetworkManager net = new NetworkManager(EnumPacketDirection.SERVERBOUND);
        channel = new EmbeddedChannel(net);
        net.setConnectionState(EnumConnectionState.PLAY);
        dispatcher = NetworkDispatcher.allocAndSet(net, server.getPlayerList());
        channel.pipeline().addBefore(channel.pipeline().context(net).name(), "forge:packet_handler", dispatcher);
        player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0, 9963505), "RBLocatorProbe"), new PlayerInteractionManager(world));
        new NetHandlerPlayServer(server, net, player);
        player.inventory.currentItem = HOTBAR;
    }

    public static void main(String[] args) {
        int exit = 1;
        try {
            noBoot();
            List<String> results = run();
            noBoot();
            results.add(SAVED_NETHER ? "PASS RB112 BEE LOCATOR SAVED NETHER" : "PASS RB112 BEE LOCATOR");
            String result = SAVED_NETHER ? "bee-locator-saved-nether.txt" : "bee-locator-result.txt";
            Files.write(Paths.get(result), results, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            FMLLog.log.info(results.get(results.size() - 1));
            exit = 0;
        } catch (Throwable error) {
            FMLLog.log.error("Bee Locator probe failed", error);
        }
        FML.exitJava(exit, false);
    }

    private static List<String> run() throws Exception {
        Bootstrap.register();
        File cwd = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "rb-locator-smoke");
        DedicatedServer server = new DedicatedServer(cwd, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(cwd, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a dedicated server"); }
        };
        set(DedicatedServer.class, server, "settings", "field_71340_o", new PropertyManager(new File(cwd, "probe-only.properties")));
        set(MinecraftServer.class, server, "serverThread", "field_175590_aa", Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get(ResourcefulBees.FFD_MOD_ID);
        boolean release = Boolean.getBoolean("resourcefulbees.locatorSmoke.release");
        String expected = release ? "farmers-future-delight-9983436.jar" : "farmers-future-delight-9983436-dev.jar";
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && expected.equals(ffd.getSource().getName()), "Wrong FFD input");
        if (release) {
            ModContainer rb = Loader.instance().getIndexedModList().get(ResourcefulBees.MOD_ID);
            require(rb != null && "resourcefulbees-port.jar".equals(rb.getSource().getName()), "Not loading the reobfuscated release");
            FMLLog.log.info("[locator] Release RB input: {}", rb.getSource().getAbsolutePath());
        }
        FMLLog.log.info("[locator] FFD 1.7.1 input: {}", ffd.getSource().getAbsolutePath());
        require(FML.handleServerAboutToStart(server), "Forge rejected setup");
        List<String> domains = SAVED_NETHER ? null : candidateDomains(server, cwd);
        String name = "locator-world";
        AnvilSaveHandler save = new AnvilSaveHandler(cwd, name, false, server.getDataFixer());
        WorldSettings settings = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = load(server, save, settings, name, 0);
        WorldServer nether = load(server, save, settings, name, -1);
        WorldServer end = SAVED_NETHER ? null : load(server, save, settings, name, 1);
        require(FML.handleServerStarting(server), "Forge rejected startup");
        FML.handleServerStarted();
        BeeLocatorProbe probe = new BeeLocatorProbe(server, world, nether);
        try {
            if (SAVED_NETHER) {
                probe.savedNetherBiome();
                return probe.rows;
            }
            candidateRow(domains, "flat", "minecraft:overworld", world);
            candidateRow(domains, "flat", "minecraft:the_nether", nether);
            candidateRow(domains, "flat", "minecraft:the_end", end);
            probe.exercise();
            Files.write(Paths.get("bee-locator-candidates.tsv"), (String.join("\n", domains) + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
            return probe.rows;
        } finally {
            probe.channel.finishAndReleaseAll();
            FML.handleServerStopping();
            if (end != null) unload(server, end);
            unload(server, nether);
            unload(server, world);
            FML.handleServerStopped();
        }
    }

    private static List<String> candidateDomains(DedicatedServer server, File cwd) {
        List<String> domains = new ArrayList<>();
        domains.add("profile\tdimension\tprovider\tgenerator\tlocator_bees");
        checkFreshOverworld(server, cwd, domains, "normal", WorldType.DEFAULT, "");
        checkFreshOverworld(server, cwd, domains, "large_biomes", WorldType.LARGE_BIOMES, "");
        checkFreshOverworld(server, cwd, domains, "amplified", WorldType.AMPLIFIED, "");
        checkFreshOverworld(server, cwd, domains, "debug_all_block_states", WorldType.DEBUG_ALL_BLOCK_STATES, "");
        checkFreshOverworld(server, cwd, domains, "single_biome_surface", WorldType.CUSTOMIZED, "{\"fixedBiome\":1}");
        checkFreshOverworld(server, cwd, domains, "fixed_ocean", WorldType.CUSTOMIZED, "{\"fixedBiome\":0}");
        checkFreshOverworld(server, cwd, domains, "ffd_extended_legacy", FFDWorldTypes.EXTENDED, "{\"ffdGenerator\":\"legacy\"}");
        checkFreshOverworld(server, cwd, domains, "ffd_extended_modern", FFDWorldTypes.EXTENDED,
                "{\"ffdGenerator\":\"modern_v1\",\"ffdGenerationWorkers\":0,\"ffdGenerationLookahead\":0,\"ffdGenerationCapacity\":2}");
        return domains;
    }

    private static void checkFreshOverworld(DedicatedServer server, File directory, List<String> rows,
                                             String profile, WorldType type, String options) {
        require(DimensionManager.getWorld(0) == null, "Overwriting an active probe Overworld");
        String name = "candidates-" + profile;
        WorldSettings settings = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, type).setGeneratorOptions(options);
        WorldServer realm = load(server, new AnvilSaveHandler(directory, name, false, server.getDataFixer()), settings, name, 0);
        try {
            if (profile.equals("single_biome_surface") || profile.equals("fixed_ocean")) {
                Biome fixed = profile.equals("fixed_ocean") ? Biomes.OCEAN : Biomes.PLAINS;
                require(realm.getBiomeProvider().isFixedBiome() && realm.getBiomeProvider().getFixedBiome() == fixed,
                        "Fixture's generator used the wrong fixed biome");
            }
            candidateRow(rows, profile, "minecraft:overworld", realm);
        } finally {
            unload(server, realm);
        }
    }

    private static void candidateRow(List<String> rows, String profile, String dimension, WorldServer realm) {
        int loadedBefore = realm.getChunkProvider().getLoadedChunkCount();
        List<ResourceLocation> candidates = LocatorHabitats.candidates(realm);
        require(realm.getChunkProvider().getLoadedChunkCount() == loadedBefore, "Candidate menu loaded chunks: " + profile);
        rows.add(String.join("\t", profile, dimension, realm.getBiomeProvider().getClass().getSimpleName(),
                realm.getChunkProvider().chunkGenerator.getClass().getSimpleName(), candidates.stream().map(ResourceLocation::toString)
                        .collect(Collectors.joining(","))));
    }

    private static void unload(DedicatedServer server, WorldServer realm) {
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(realm));
        realm.flush();
        DimensionManager.setWorld(realm.provider.getDimension(), null, server);
    }

    private static WorldServer load(DedicatedServer server, AnvilSaveHandler save, WorldSettings settings, String name, int id) {
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(settings, name), id, new Profiler()).init();
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        return world;
    }

    private void exercise() throws Exception {
        recipes();
        final BlockPos origin = new BlockPos(-8, 81, -24);
        final BlockPos northWest = new BlockPos(-24, 100, -40);
        final BlockPos southWest = new BlockPos(-24, 100, -8);
        moveIn(world, origin);
        biome(origin, Biomes.PLAINS);
        biome(northWest, Biomes.EXTREME_HILLS);
        biome(southWest, Biomes.EXTREME_HILLS);
        ItemStack hotbar = new ItemStack(locator), offhand = new ItemStack(locator);
        player.inventory.setInventorySlotContents(HOTBAR, hotbar);
        player.inventory.setInventorySlotContents(OFFHAND, offhand);
        player.capabilities.isCreativeMode = false;
        require(player.getHeldItemOffhand() == offhand && BeeLocatorItem.held(player) == hotbar, "mainhand HUD priority or true offhand slot");
        BeeLocatorNetwork.Open menu = open(world, EnumHand.MAIN_HAND);
        List<ResourceLocation> ordered = new ArrayList<>(menu.candidates);
        Collections.sort(ordered);
        require(menu.dimension == 0 && menu.slot == HOTBAR && menu.candidates.equals(ordered) && menu.candidates.contains(ZOMBEE)
                && menu.candidates.contains(PortContent.COAL_BEE) && !menu.candidates.contains(EMERALD)
                && !menu.candidates.contains(ENDER) && !menu.candidates.contains(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "bee")),
                "Flat Plains choices must be actual RB spawn entries only: " + menu.candidates);
        record("item/use open: mainhand=" + menu.slot + "; actual flat Plains choices=" + menu.candidates);

        request(255, ZOMBEE);
        request(HOTBAR + 1, ZOMBEE);
        request(HOTBAR, PortContent.id("missing_bee"));
        require(drain().isEmpty(), "invalid request acknowledged");
        require(LocatorBinding.read(hotbar) == null, "Locator should have no result before a search");
        hotbar.setTagInfo("OtherData", new NBTTagCompound());
        LocatorBinding prior = new LocatorBinding(new BlockPos(-31, 77, 99), Biomes.HELL.getRegistryName(), ENDER, nether);
        LocatorBinding.write(hotbar, prior);
        NBTTagCompound before = hotbar.writeToNBT(new NBTTagCompound());
        request(HOTBAR, EMERALD);
        request(HOTBAR, ENDER);
        require(statusOnly(drain(), HOTBAR, true) && hotbar.writeToNBT(new NBTTagCompound()).equals(before),
                "One accepted request; searching must not change saved prior binding");
        moveIn(world, southWest);
        player.setPosition(player.posX, southWest.getY() + 0.75, player.posZ);
        require(player.getPosition().getY() == 101, "Fixture must distinguish rounded 1.12.2 Y from floored 26.3 Y");
        step(world);
        require(same(LocatorBinding.read(hotbar), prior) && drain().isEmpty(), "First world tick must sample only the Plains origin");
        step(world);
        checkFinish(drain(), HOTBAR, true, hotbar);
        LocatorBinding found = binding(hotbar, northWest, Biomes.EXTREME_HILLS, EMERALD, 0);
        require(found.distance(new BlockPos(northWest.getX() - 4, 200, northWest.getZ() + 7)) == 11,
                "HUD distance must be horizontal Manhattan");
        request(HOTBAR, ZOMBEE);
        require(drain().isEmpty(), "Survival cooldown did not reject request");
        roundTrip(found, hotbar);
        record("two natural Forge world post-ticks: " + found.bee + " " + found.biome + " " + found.position
                + " dim=" + found.dimension + " (start=" + origin + ", livePlayerY=" + player.posY + "); prior NBT untouched while pending, correct set-slot packet and save, 3000 ticks");

        player.capabilities.isCreativeMode = true;
        require(open(world, EnumHand.OFF_HAND).slot == OFFHAND, "Right-click must send true legacy offhand slot");
        request(OFFHAND, ZOMBEE);
        require(statusOnly(drain(), OFFHAND, true), "Creative offhand must bypass the existing cooldown");
        // removeCooldown is client-only on the Forge physical server; advance the native tracker.
        for (int i = 0; i < 2999; i++) player.getCooldownTracker().tick();
        require(player.getCooldownTracker().hasCooldown(locator), "Cooldown expired one tick early");
        player.getCooldownTracker().tick();
        require(!player.getCooldownTracker().hasCooldown(locator) && drain().equals(Collections.singletonList(0)), "Cooldown did not expire on tick 3000");
        step(world);
        checkFinish(drain(), OFFHAND, false, offhand);
        binding(offhand, southWest, Biomes.EXTREME_HILLS, ZOMBEE, 0);
        require(world.getLightFromNeighbors(southWest) > 7, "Fixture must be brighter than Zombee's spawn predicate");
        record("creative offhand=40: binds at brightness=" + world.getLightFromNeighbors(southWest) + "; ignores light predicate, no new cooldown");

        request(HOTBAR, ENDER);
        require(statusOnly(drain(), HOTBAR, true), "start cancellation sample");
        player.inventory.setInventorySlotContents(HOTBAR, ItemStack.EMPTY);
        step(world);
        require(statusOnly(drain(), HOTBAR, false) && same(LocatorBinding.read(hotbar), found)
                && !player.getCooldownTracker().hasCooldown(locator) && BeeLocatorItem.held(player) == offhand,
                "Slot removal must cancel, retain moved item's binding, and not cool down");
        player.inventory.setInventorySlotContents(HOTBAR, hotbar);
        request(HOTBAR, ENDER);
        require(statusOnly(drain(), HOTBAR, true), "Cancelled slot cannot be reused");
        moveIn(nether, new BlockPos(0, 64, 0));
        step(world);
        require(statusOnly(drain(), HOTBAR, false) && same(LocatorBinding.read(hotbar), found), "World change must cancel");
        record("slot removal and world change cancel without cooldown or changing the prior item binding");

        moveIn(world, origin);
        biome(origin, Biomes.OCEAN);
        player.capabilities.isCreativeMode = false;
        require(BeeLocatorSearch.start(player, HOTBAR, ENDER, 1), "start bounded miss");
        require(statusOnly(drain(), HOTBAR, true), "start miss status");
        step(world);
        require(drain().isEmpty() && same(LocatorBinding.read(hotbar), found), "No-entry ocean must be skipped without throwing");
        step(world);
        checkFinish(drain(), HOTBAR, true, hotbar);
        require(LocatorBinding.read(hotbar) == null && hotbar.getTagCompound().hasKey("OtherData"), "Only the old binding should clear");
        record("miss: real ocean has no matching category entry, range-one exhaustion clears only binding and sends 3000-tick cooldown");
        ffdNether(offhand);
        LocatorBinding.write(offhand, found);
        // With the last known matching X/Y/Z, this would replace the old binding if it ran after disconnect.
        request(OFFHAND, WARPED);
        require(statusOnly(drain(), OFFHAND, true), "start disconnect sample");
        channel.close().syncUninterruptibly();
        FML.onPostWorldTick(nether);
        require(drain().isEmpty() && same(LocatorBinding.read(offhand), found), "Disconnected player must not receive a result");
        record("closed embedded connection: known hit cancelled; prior binding unchanged");
    }

    private void ffdNether(ItemStack stack) throws Exception {
        NetherBiomeSource source = NetherGeneration.source(nether);
        require(source != null, "FFD's fresh modern Nether source is unavailable");
        List<ResourceLocation> ids = LocatorHabitats.candidates(nether);
        require(ids.contains(CRIMSON) && ids.contains(WARPED) && !ids.contains(ZOMBEE), "Modern FFD Nether chooser: " + ids);

        // Seed 9963505, real FFD source. Using the same X/Z isolates the effect of Y.
        BlockPos target = new BlockPos(-104, 32, 232), upper = new BlockPos(-104, 112, 232);
        FFDVerticalBiome low = source.get(target.getX(), target.getY(), target.getZ());
        FFDVerticalBiome high = source.get(upper.getX(), upper.getY(), upper.getZ());
        require(low == FFDVerticalBiome.WARPED_FOREST && high != low, "Expected a real FFD vertical forest transition");
        Biome expected = NetherBiomeSource.legacy(low), other = NetherBiomeSource.legacy(high);
        require(expected != other && LocatorHabitats.sample(nether, target) == expected
                && LocatorHabitats.sample(nether, upper) == other, "Sampler disagreed with direct FFD lookup");
        int loaded = nether.getChunkProvider().getLoadedChunkCount();
        player.capabilities.isCreativeMode = true;
        moveIn(nether, upper);
        require(open(nether, EnumHand.OFF_HAND).candidates.equals(ids), "Modern Nether chooser did not use its dimension");
        LocatorBinding before = LocatorBinding.read(stack);
        request(OFFHAND, WARPED);
        require(statusOnly(drain(), OFFHAND, true), "Upper Nether locator not queued");
        // Only dispatch the normal Forge post-tick event for this level; never generate Nether terrain here.
        FML.onPostWorldTick(nether);
        require(drain().isEmpty() && same(LocatorBinding.read(stack), before), "The upper biome must not match Warped Fungus Bee");
        player.inventory.setInventorySlotContents(OFFHAND, ItemStack.EMPTY);
        FML.onPostWorldTick(nether);
        require(statusOnly(drain(), OFFHAND, false), "Upper search did not cancel before the lower control");
        player.inventory.setInventorySlotContents(OFFHAND, stack);

        moveIn(nether, target);
        request(OFFHAND, WARPED);
        require(statusOnly(drain(), OFFHAND, true), "Lower Nether locator not queued");
        FML.onPostWorldTick(nether);
        checkFinish(drain(), OFFHAND, false, stack);
        LocatorBinding binding = binding(stack, target, expected, WARPED, -1);
        require("minecraft:the_nether".equals(binding.dimensionName) && nether.getChunkProvider().getLoadedChunkCount() == loaded,
                "Wrong Nether identity or search generated chunks");
        record("FFD modern Nether seed=9963505: " + target + " -> " + expected.getRegistryName()
                + " (hit); same X/Z at Y=112 -> " + other.getRegistryName()
                + " (no hit); dim=-1, no loaded chunks added, candidates=" + ids);
    }

    private void savedNetherBiome() throws Exception {
        BlockPos point = new BlockPos(-104, 112, 232);
        int chunkX = point.getX() >> 4, chunkZ = point.getZ() >> 4;
        NetherBiomeSource source = NetherGeneration.source(nether);
        require(source != null && nether.getSeed() == 9963505L, "Expected FFD's modern Nether for seed 9963505");
        FFDVerticalBiome seedBiome = source.get(point.getX(), point.getY(), point.getZ());
        require(seedBiome == FFDVerticalBiome.NETHER_WASTES && !LocatorHabitats.spawns(Biomes.HELL, WARPED),
                "The seed fallback must have no Warped Fungus Bee");
        String coordinates = point.getX() + "," + point.getY() + "," + point.getZ();
        int loadedBefore = nether.getChunkProvider().getLoadedChunkCount();
        require(nether.getChunkProvider().getLoadedChunk(chunkX, chunkZ) == null, "Target chunk already loaded");
        moveIn(nether, point);
        player.capabilities.isCreativeMode = false;
        ItemStack stack = new ItemStack(locator);
        player.inventory.setInventorySlotContents(OFFHAND, stack);
        request(OFFHAND, WARPED);
        require(statusOnly(drain(), OFFHAND, true), "Unloaded comparison request was not queued");
        FML.onPostWorldTick(nether);
        require(drain().isEmpty() && LocatorBinding.read(stack) == null
                && nether.getChunkProvider().getLoadedChunkCount() == loadedBefore, "Unloaded point must miss without loading terrain");
        player.inventory.setInventorySlotContents(OFFHAND, ItemStack.EMPTY);
        FML.onPostWorldTick(nether);
        require(statusOnly(drain(), OFFHAND, false) && !player.getCooldownTracker().hasCooldown(locator),
                "Cancelling the unloaded comparison must clear the marker and leave the next request available");
        record("unloaded_seed\t" + nether.getSeed() + "\t" + coordinates + "\t"
                + NetherBiomeSource.legacy(seedBiome).getRegistryName() + "\tpending");

        // Transplant one real FFD seed-21 vertical palette and keep the legacy column as Nether Wastes.
        long donorSeed = 21L;
        Chunk donor = new Chunk(nether, chunkX, chunkZ);
        Arrays.fill(donor.getBiomeArray(), (byte) Biome.getIdForBiome(Biomes.HELL));
        FFDVerticalBiomeManager.put(nether, chunkX, chunkZ, new NetherBiomeSource(donorSeed).sampleChunk(chunkX, chunkZ));
        IChunkLoader writer = nether.getSaveHandler().getChunkLoader(nether.provider);
        writer.saveChunk(nether, donor);
        nether.flush();
        FFDVerticalBiomeManager.unloadChunk(new ChunkEvent.Unload(donor));
        require(FFDVerticalBiomeManager.getBiome(nether, point) == seedBiome, "Donor palette still cached before Anvil reload");
        Chunk restored = nether.getChunkProvider().loadChunk(chunkX, chunkZ);
        require(restored != null && restored != donor && nether.getChunkProvider().getLoadedChunkCount() == loadedBefore + 1,
                "Anvil did not restore exactly the staged chunk");
        Biome column = nether.getBiome(point);
        FFDVerticalBiome savedBiome = FFDVerticalBiomeManager.getBiome(nether, point);
        Biome expected = NetherBiomeSource.legacy(savedBiome);
        require(column == Biomes.HELL && savedBiome == FFDVerticalBiome.WARPED_FOREST && LocatorHabitats.spawns(expected, WARPED),
                "Restored palette must be a Warped Fungus Bee habitat even though the column and seed are Nether Wastes");
        record("loaded_palette\t" + donorSeed + "\t" + coordinates + "\t" + column.getRegistryName()
                + "\t" + expected.getRegistryName());

        player.inventory.setInventorySlotContents(OFFHAND, stack);
        request(OFFHAND, WARPED);
        require(statusOnly(drain(), OFFHAND, true), "Restored comparison request was not queued");
        FML.onPostWorldTick(nether);
        LocatorBinding found = binding(stack, point, expected, WARPED, -1);
        require("minecraft:the_nether".equals(found.dimensionName) && player.getCooldownTracker().hasCooldown(locator)
                && nether.getChunkProvider().getLoadedChunkCount() == loadedBefore + 1,
                "Wrong dimension or cooldown, or the search loaded more terrain");
        List<Object> finish = drain();
        checkFinish(finish, OFFHAND, true, stack);
        record("bound_first_sample\t" + found.bee + "\t" + coordinates + "\t" + found.biome
                + "\t" + found.dimensionName + "\t" + OFFHAND + "\t" + finish.get(1));
    }

    private void roundTrip(LocatorBinding found, ItemStack stack) throws IOException {
        NBTTagCompound nbt = new NBTTagCompound();
        nbt.setTag("Inventory", player.inventory.writeToNBT(new net.minecraft.nbt.NBTTagList()));
        try (FileOutputStream out = new FileOutputStream("locator-inventory.nbt")) { CompressedStreamTools.writeCompressed(nbt, out); }
        InventoryPlayer restored = new InventoryPlayer(player);
        try (FileInputStream in = new FileInputStream("locator-inventory.nbt")) {
            restored.readFromNBT(CompressedStreamTools.readCompressed(in).getTagList("Inventory", NBT.TAG_COMPOUND));
        }
        require(same(found, LocatorBinding.read(restored.getStackInSlot(HOTBAR)))
                && restored.getStackInSlot(HOTBAR).getTagCompound().equals(stack.getTagCompound()), "Binding inventory NBT roundtrip");
    }

    private void recipes() {
        ItemStack i = new ItemStack(Items.IRON_INGOT), c = new ItemStack(Items.COMPASS), e = ItemStack.EMPTY;
        InventoryCrafting grid = grid(e, new ItemStack(Blocks.END_ROD), e, i, c, i, i, new ItemStack(Items.COMPARATOR), i);
        require(ForgeRegistries.RECIPES.getValue(BeeLocatorItem.ID) == CraftingManager.findMatchingRecipe(grid, world)
                && CraftingManager.findMatchingResult(grid, world).getItem() == locator, "End rod recipe did not craft");
        ItemStack wax = new ItemStack(ForgeRegistries.ITEMS.getValue(PortContent.id("wax"))), jar = new ItemStack(BeeContainers.jar());
        Entity bee = EntityList.createEntityByIDFromName(ZOMBEE, world);
        require(bee instanceof EntityLivingBase && BeeContainers.jar().itemInteractionForEntity(jar, player, (EntityLivingBase) bee, EnumHand.MAIN_HAND), "Real jar capture failed");
        ItemStack ordinary = new ItemStack(BeeContainers.jar());
        Entity ffdBee = EntityList.createEntityByIDFromName(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "bee"), world);
        require(ffdBee instanceof EntityLivingBase && BeeContainers.jar().itemInteractionForEntity(ordinary, player,
                (EntityLivingBase) ffdBee, EnumHand.MAIN_HAND), "Real FFD bee capture failed");
        grid = grid(ordinary, wax, jar, wax, c, wax, jar, wax, jar);
        require(ForgeRegistries.RECIPES.getValue(PortContent.id("crafting/bee_locator")) == CraftingManager.findMatchingRecipe(grid, world)
                && CraftingManager.findMatchingResult(grid, world).getItem() == locator, "Captured jar and wax recipe did not craft");
        grid.setInventorySlotContents(0, new ItemStack(BeeContainers.jar()));
        require(CraftingManager.findMatchingResult(grid, world).isEmpty(), "Empty jar must not craft the locator");
        grid.setInventorySlotContents(0, BeeContainers.jar().displayJar(ZOMBEE, LegacyColor.solid(0xFFE33F)));
        require(CraftingManager.findMatchingResult(grid, world).isEmpty(), "Display-only jar must not craft the locator");
        record("both live crafting IDs produce the unstackable resourcefulbees:bee_locator; real RB + FFD captures accepted; empty/display-only jar rejected");
    }

    private BeeLocatorNetwork.Open open(WorldServer level, EnumHand hand) throws Exception {
        require(locator.onItemRightClick(level, player, hand).getType() == EnumActionResult.SUCCESS, "right-click failed");
        List<Object> packets = drain();
        require(packets.size() == 1 && packets.get(0) instanceof BeeLocatorNetwork.Open, "Expected one chooser payload: " + packets);
        return (BeeLocatorNetwork.Open) packets.get(0);
    }

    private void request(int slot, ResourceLocation bee) {
        PacketBuffer data = new PacketBuffer(Unpooled.buffer());
        try {
            data.writeByte(1);
            new BeeLocatorNetwork.Request(slot, bee).toBytes(data);
            FMLProxyPacket packet = new FMLProxyPacket(data, BeeLocatorNetwork.NAME);
            packet.setTarget(Side.SERVER);
            packet.setDispatcher(dispatcher);
            packet.processPacket(player.connection);
        } finally {
            if (data.refCnt() > 0) data.release();
        }
    }

    private List<Object> drain() throws Exception {
        channel.runPendingTasks();
        channel.checkException();
        List<Object> packets = new ArrayList<>();
        for (Object value; (value = channel.readOutbound()) != null;) {
            PacketBuffer bytes = new PacketBuffer(Unpooled.buffer());
            try {
                if (value instanceof SPacketCustomPayload) {
                    SPacketCustomPayload packet = (SPacketCustomPayload) value;
                    try {
                        packet.writePacketData(bytes);
                        if (!BeeLocatorNetwork.NAME.equals(bytes.readString(20))) continue;
                        int discriminator = bytes.readUnsignedByte();
                        if (discriminator == 0) {
                            BeeLocatorNetwork.Open decoded = new BeeLocatorNetwork.Open();
                            decoded.fromBytes(bytes);
                            require(decoded.candidates != null, "Malformed chooser from real channel");
                            packets.add(decoded);
                        } else if (discriminator == 2) {
                            BeeLocatorNetwork.Status decoded = new BeeLocatorNetwork.Status();
                            decoded.fromBytes(bytes);
                            packets.add(decoded);
                        } else throw new AssertionError("Unexpected discriminator: " + discriminator);
                    } finally {
                        // The public payload getter is client-only in the production server JAR.
                        ((PacketBuffer) field(SPacketCustomPayload.class, "data", "field_149171_b").get(packet)).release();
                    }
                } else if (value instanceof SPacketSetSlot) {
                    ((SPacketSetSlot) value).writePacketData(bytes);
                    require(bytes.readByte() == -2, "Set-slot packet did not address raw player inventory");
                    packets.add(new Slot(bytes.readShort(), bytes.readItemStack()));
                } else if (value instanceof SPacketCooldown) {
                    ((SPacketCooldown) value).writePacketData(bytes);
                    require(Item.getItemById(bytes.readVarInt()) == locator, "Wrong cooldown item");
                    packets.add(bytes.readVarInt());
                }
            } finally { bytes.release(); }
        }
        return packets;
    }

    private static void checkFinish(List<Object> packets, int slot, boolean cooldown, ItemStack expected) {
        require(packets.size() == (cooldown ? 3 : 2) && packets.get(0) instanceof Slot, "Expected inventory, cooldown (if survival), and clear: " + packets);
        Slot update = (Slot) packets.get(0);
        require(update.index == slot && ItemStack.areItemStacksEqual(expected, update.stack), "Stack update did not serialize the same binding");
        require(!cooldown || packets.get(1).equals(3000), "Wrong cooldown duration: " + packets);
        require(statusOnly(Collections.singletonList(packets.get(packets.size() - 1)), slot, false), "Missing final search clear");
    }

    private static boolean statusOnly(List<Object> packets, int slot, boolean active) {
        if (packets.size() != 1 || !(packets.get(0) instanceof BeeLocatorNetwork.Status)) return false;
        BeeLocatorNetwork.Status state = (BeeLocatorNetwork.Status) packets.get(0);
        return state.slot == slot && state.active == active;
    }

    private static LocatorBinding binding(ItemStack item, BlockPos pos, Biome biome, ResourceLocation bee, int dim) {
        LocatorBinding data = LocatorBinding.read(item);
        require(data != null && pos.equals(data.position) && biome.getRegistryName().equals(data.biome) && bee.equals(data.bee)
                && data.dimension == dim, "Wrong result for " + pos + "/" + bee + ": " + item.getTagCompound());
        return data;
    }

    private static boolean same(LocatorBinding a, LocatorBinding b) {
        return a != null && a.position.equals(b.position) && a.biome.equals(b.biome) && a.bee.equals(b.bee)
                && a.dimension == b.dimension && a.dimensionName.equals(b.dimensionName);
    }

    private void biome(BlockPos pos, Biome biome) {
        Arrays.fill(world.getChunkProvider().provideChunk(pos.getX() >> 4, pos.getZ() >> 4).getBiomeArray(), (byte) Biome.getIdForBiome(biome));
        require(world.getBiome(pos) == biome, "Cannot stage " + biome.getRegistryName() + " at " + pos);
    }

    private void moveIn(WorldServer level, BlockPos pos) {
        player.world = level;
        player.dimension = level.provider.getDimension();
        player.setPosition(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
    }

    private static void step(WorldServer level) {
        FML.onPreWorldTick(level);
        level.tick();
        level.updateEntities();
        FML.onPostWorldTick(level);
    }

    private void record(String row) {
        rows.add(row);
        FMLLog.log.info("[locator] {}", row);
    }

    private static InventoryCrafting grid(ItemStack... stacks) {
        InventoryCrafting grid = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return true; }
        }, 3, 3);
        for (int i = 0; i < stacks.length; i++) grid.setInventorySlotContents(i, stacks[i]);
        return grid;
    }

    private static void noBoot() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")), "Unexpected dedicated boot");
    }

    private static void set(Class<?> type, Object receiver, String name, String srg, Object value) throws ReflectiveOperationException {
        field(type, name, srg).set(receiver, value);
    }

    private static Field field(Class<?> type, String name, String srg) throws NoSuchFieldException {
        Field field;
        try { field = type.getDeclaredField(name); }
        catch (NoSuchFieldException notInDev) { field = type.getDeclaredField(srg); }
        field.setAccessible(true);
        return field;
    }

    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private static final class Slot {
        final int index;
        final ItemStack stack;
        Slot(int index, ItemStack stack) { this.index = index; this.stack = stack; }
    }
}
