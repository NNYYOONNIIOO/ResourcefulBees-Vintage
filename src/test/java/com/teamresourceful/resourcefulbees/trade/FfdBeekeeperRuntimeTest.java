package com.teamresourceful.resourcefulbees.trade;

import com.google.common.io.ByteStreams;
import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.core.FfdBeekeeperMerchantTransformer;
import com.teamresourceful.resourcefulbees.core.FfdBeekeeperSaleTransformer;
import com.teamresourceful.resourcefulbees.core.FfdBeekeeperWorkstationTransformer;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.goldrose.GoldRoseContent;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerCareer;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.network.PacketMerchantState;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;
import xy177.farmersfuturedelight.common.registry.FFDModernVillagerTrades;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations.WorkstationMapping;
import xy177.farmersfuturedelight.common.registry.FFDVillagerProfessionRetention;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDVillagerWork;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.*;

/** Runs the pinned FFD hooks on a real Forge villager without starting Minecraft or saving a world. */
public class FfdBeekeeperRuntimeTest {
    @ClassRule public static final TemporaryFolder TEMP = new TemporaryFolder();
    private static final String FFD_REGISTRY = "xy177.farmersfuturedelight.common.registry.";
    private static final String FFD_CLASS = FFD_REGISTRY + "FFDProfessionWorkstations";
    private static final String FFD_WORK = FFD_REGISTRY + "FFDVillagerWork";
    private static final String FFD_RESTOCKING = FFD_REGISTRY + "FFDVillagerRestocking";
    private static final String FFD_LIFECYCLE = FFD_REGISTRY + "FFDWorkstationLifecycle";
    private static final String FFD_MERCHANT_PACKET = "xy177.farmersfuturedelight.common.network.PacketMerchantState";
    private static final String FFD_RESOURCE = FFD_CLASS.replace('.', '/') + ".class";
    private static URLClassLoader isolated;

    @BeforeClass public static void setUp() throws Throwable {
        isolated = isolatedLoader();
        run(isolated, "setupDefault", new Class<?>[]{File.class}, TEMP.newFolder("workstations"));
    }

    private static URLClassLoader isolatedLoader() {
        return isolatedLoader(true);
    }

    private static URLClassLoader isolatedLoader(boolean patchSale) {
        // Apply the production transformers to the real mapped FFD classes, not to substitute classes.
        URLClassLoader testLoader = (URLClassLoader) FfdBeekeeperRuntimeTest.class.getClassLoader();
        return new URLClassLoader(testLoader.getURLs(), null) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (!FFD_CLASS.equals(name) && !FFD_WORK.equals(name) && !FFD_LIFECYCLE.equals(name)
                        && !FFD_MERCHANT_PACKET.equals(name) && !(patchSale && FFD_RESTOCKING.equals(name))) {
                    return super.findClass(name);
                }
                URL source = findResource(name.replace('.', '/') + ".class");
                if (source == null) throw new ClassNotFoundException(name);
                try (InputStream input = source.openStream()) {
                    byte[] raw = ByteStreams.toByteArray(input);
                    byte[] patched;
                    if (FFD_MERCHANT_PACKET.equals(name)) {
                        FfdBeekeeperMerchantTransformer transformer = new FfdBeekeeperMerchantTransformer();
                        patched = transformer.transform(name, name, raw);
                        assertSame("The same packet must not be transformed twice", patched, transformer.transform(name, name, patched));
                    } else if (FFD_RESTOCKING.equals(name)) {
                        FfdBeekeeperSaleTransformer transformer = new FfdBeekeeperSaleTransformer();
                        patched = transformer.transform(name, name, raw);
                        assertSame("The same sale must not be transformed twice", patched, transformer.transform(name, name, patched));
                    } else {
                        patched = new FfdBeekeeperWorkstationTransformer().transform(name, name, raw);
                    }
                    assertNotSame("Pinned mapped FFD must accept the production transformer for " + name, raw, patched);
                    return defineClass(name, patched, 0, patched.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        };
    }

    @AfterClass public static void close() throws IOException {
        if (isolated != null) isolated.close();
    }

    @Test public void defaultFfdWorkstationMappingMatchesTheSourceBlockSetWithoutConfigRewrite() throws Throwable {
        run(isolated, "checkWorkstations", new Class<?>[0]);
    }

    @Test public void persistedDefaultsAndExplicitOverridesRemainByteIdentical() throws Throwable {
        for (String scenario : new String[]{"generated", "custom", "wildcard-off", "empty", "edited-chest"}) {
            try (URLClassLoader fixture = isolatedLoader()) {
                run(fixture, "checkOverride", new Class<?>[]{File.class, String.class}, TEMP.newFolder(scenario), scenario);
            }
        }
    }

    @Test public void stillGeneratesThirdPartyFallbackWithoutWritingBeekeeperDefaults() throws Throwable {
        try (URLClassLoader fixture = isolatedLoader()) {
            run(fixture, "checkThirdPartyGeneration", new Class<?>[]{File.class}, TEMP.newFolder("control-fallback"));
        }
    }

    @Test public void rejectsUnrecognizedGeneratorWithoutPatchingTheReaderAlone() throws IOException {
        try (InputStream source = getClass().getClassLoader().getResourceAsStream(FFD_RESOURCE)) {
            assertNotNull(source);
            ClassReader reader = new ClassReader(ByteStreams.toByteArray(source));
            ClassNode changed = new ClassNode();
            reader.accept(changed, 0);
            int count = 0;
            for (MethodNode method : changed.methods) {
                if (!method.name.equals("addGeneratedModProfessionDefaults")) continue;
                for (AbstractInsnNode node : method.instructions.toArray()) {
                    if (node instanceof MethodInsnNode && ((MethodInsnNode) node).name.equals("getValuesCollection")) {
                        method.instructions.insert(node, new InsnNode(Opcodes.NOP));
                        count++;
                    }
                }
            }
            assertEquals(1, count);
            ClassWriter writer = new ClassWriter(reader, 0);
            changed.accept(writer);
            byte[] unrecognized = writer.toByteArray();
            assertSame(unrecognized, new FfdBeekeeperWorkstationTransformer().transform(FFD_CLASS, FFD_CLASS, unrecognized));
        }
    }

    @Test public void rejectsUnrecognizedSaleBranchWithoutAddingEitherHook() throws IOException {
        String path = FFD_RESTOCKING.replace('.', '/') + ".class";
        try (InputStream source = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(source);
            ClassReader reader = new ClassReader(ByteStreams.toByteArray(source));
            ClassNode changed = new ClassNode();
            reader.accept(changed, 0);
            int count = 0;
            for (MethodNode method : changed.methods) {
                if (!method.name.equals("useRecipe")) continue;
                for (AbstractInsnNode node : method.instructions.toArray()) {
                    if (!(node instanceof MethodInsnNode) || !((MethodInsnNode) node).name.equals("getRewardsExp")) continue;
                    AbstractInsnNode following = node.getNext();
                    while (following != null && following.getOpcode() < 0) following = following.getNext();
                    assertTrue(following instanceof JumpInsnNode && following.getOpcode() == Opcodes.IFEQ);
                    ((JumpInsnNode) following).setOpcode(Opcodes.IFNE);
                    count++;
                }
            }
            assertEquals(1, count);
            ClassWriter writer = new ClassWriter(reader, 0);
            changed.accept(writer);
            byte[] unrecognized = writer.toByteArray();
            assertSame(unrecognized, new FfdBeekeeperSaleTransformer().transform(FFD_RESTOCKING, FFD_RESTOCKING, unrecognized));
        }
    }

    @Test public void realFfdUsePlaysBottleFillAndLeavesNativeWorkAudioAlone() throws Throwable {
        run(isolated, "checkWorkSound", new Class<?>[0]);
    }

    @Test public void beekeeperPathAndApproachRulesDoNotApplyToNativeCareers() throws Throwable {
        run(isolated, "checkWorkstationGates", new Class<?>[0]);
    }

    @Test public void actualFfdPacketShowsProgressWithoutTakingOwnershipOfBeekeeperTrades() throws Throwable {
        run(isolated, "checkMerchantProgress", new Class<?>[0]);
    }

    @Test public void restockBelowThresholdDoesNotUnlockOffersAndNextSaleDoes() throws Throwable {
        run(isolated, "checkRestockThenPromotion", new Class<?>[0]);
    }

    @Test public void noRewardOfferStillPromotesAndConsumesTheSameRewardRoll() throws Throwable {
        run(isolated, "checkSuppressedReward", new Class<?>[0]);
    }

    @Test public void largePaidXpGrantUnlocksOneRankPerSaleEvenAfterReloadAndRefill() throws Throwable {
        run(isolated, "checkOneRankPerSale", new Class<?>[0]);
    }

    @Test public void nativeFfdCareerRewardIsUnchanged() throws Throwable {
        int[] patched = (int[]) run(isolated, "nativeSaleTrace", new Class<?>[0]);
        try (URLClassLoader baseline = isolatedLoader(false)) {
            run(baseline, "setupDefault", new Class<?>[]{File.class}, TEMP.newFolder("native-baseline"));
            assertArrayEquals((int[]) run(baseline, "nativeSaleTrace", new Class<?>[0]), patched);
        }
    }

    @Test public void masterRestockAfterNbtReloadDoesNotAdvanceOrReroll() throws Throwable {
        run(isolated, "checkMasterRestockAfterReload", new Class<?>[0]);
    }

    @Test public void oldWorkCheckDoesNotDelayBeekeeperAfterReload() throws Throwable {
        run(isolated, "checkWorkCooldownAfterReload", new Class<?>[]{File.class}, TEMP.newFolder("work-cooldown"));
    }

    @Test public void legacyForgeCareerCanStillGenerateItsNextTier() throws Throwable {
        run(isolated, "checkLegacyCareer", new Class<?>[0]);
    }

    private static Object run(URLClassLoader fixture, String name, Class<?>[] signature, Object... arguments) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(fixture);
        try {
            return fixture.loadClass(Checks.class.getName()).getMethod(name, signature).invoke(null, arguments);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final String MODERN_TRADES = "farmers_future_delight:modern_trades";
        private static final ResourceLocation OAK_NEST = PortContent.id("nest/oak/1");
        private static final List<ResourceLocation> STATIONS = sourceWorkstations();

        private static final String CONFIG = "profession_workstations.json";
        private static final ResourceLocation THIRD_PARTY = new ResourceLocation("workstation_control:artisan");
        private static final ResourceLocation NATIVE = new ResourceLocation("minecraft:librarian");
        private static final String NATIVE_ROW = "{\"profession\":\"minecraft:librarian\",\"career\":\"librarian\","
                + "\"workstations\":[{\"block\":\"minecraft:bookshelf\"}]}";
        private static final String THIRD_PARTY_ROW = "{\"profession\":\"workstation_control:artisan\","
                + "\"career\":\"artisan\",\"workstations\":[{\"block\":\"minecraft:crafting_table\"}]}";
        private static final String STOCK_CHEST = "{\"profession\":\"resourcefulbees:beekeeper\",\"career\":\"beekeeper\","
                + "\"enabled\":true,\"generatedFallback\":true,\"workstations\":[{\"block\":\"minecraft:chest\"}]}";

        private static void register() throws Exception {
            Bootstrap.register();
            installTestMappings();
            Field defaults = ResourcefulBees.class.getDeclaredField("bundledDefaults");
            defaults.setAccessible(true);
            defaults.set(null, BundledDefaults.load());
            FFDConfig.modernVillagerSystem = true;
            RegistryEvent.Register<Block> blocks = new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS);
            GoldRoseContent.registerBlock(blocks);
            PortContent.registerBlocks(blocks);
            ApiaryContent.blocks(blocks);
            ColonyContent.blocks(blocks);
            FlowHiveContent.blocks(blocks);
            RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
            GoldRoseContent.registerItem(items);
            PortContent.registerItems(items);
            BeeContainers.registerItems(items);
            HiveTools.registerItems(items);
            WaxTestRegistries.register();
            BeekeeperProfession.register(new RegistryEvent.Register<>(GameData.PROFESSIONS, ForgeRegistries.VILLAGER_PROFESSIONS));
            assertNotNull(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BeekeeperProfession.ID));

        }

        public static void setupDefault(File configDir) throws Exception {
            register();
            FFDProfessionWorkstations.configure(configDir);
            FFDProfessionWorkstations.load();
            assertArrayEquals("Fresh FFD defaults must be FFD's original example bytes",
                    Files.readAllBytes(new File(configDir, "_example_" + CONFIG).toPath()),
                    Files.readAllBytes(new File(configDir, CONFIG).toPath()));
        }

        public static void checkOverride(File configDir, String scenario) throws Exception {
            register();
            registerThirdParty();
            String override;
            Block expected = null;
            switch (scenario) {
                case "generated":
                    override = STOCK_CHEST;
                    break;
                case "custom":
                    override = STOCK_CHEST + "," + row("\"career\":\"beekeeper\",\"workstations\":[{\"block\":\"minecraft:log\"}]");
                    expected = Blocks.LOG;
                    break;
                case "wildcard-off":
                    override = row("\"enabled\":false,\"workstations\":[{\"block\":\"minecraft:log\"}]") + "," + STOCK_CHEST;
                    break;
                case "empty":
                    override = row("\"career\":\"beekeeper\",\"workstations\":[]");
                    break;
                case "edited-chest":
                    // A player's explicitly configured chest must not be mistaken for the stock generated row.
                    override = STOCK_CHEST.replace("\"generatedFallback\":true", "\"generatedFallback\":false");
                    expected = Blocks.CHEST;
                    break;
                default: throw new AssertionError(scenario);
            }
            File file = new File(configDir, CONFIG);
            byte[] before = config(NATIVE_ROW, THIRD_PARTY_ROW, override);
            Files.write(file.toPath(), before);
            FFDProfessionWorkstations.configure(configDir);
            FFDProfessionWorkstations.load();
            assertArrayEquals("Runtime mappings must not rewrite " + scenario, before, Files.readAllBytes(file.toPath()));
            assertMapping(NATIVE, "librarian", Blocks.BOOKSHELF);
            assertMapping(THIRD_PARTY, "artisan", Blocks.CRAFTING_TABLE);
            if (scenario.equals("generated")) checkWorkstations();
            else if (expected != null) assertMapping(BeekeeperProfession.ID, "beekeeper", expected);
            else assertTrue(FFDProfessionWorkstations.getMappings(BeekeeperProfession.ID, "beekeeper").isEmpty());
        }

        public static void checkThirdPartyGeneration(File configDir) throws Exception {
            register();
            registerThirdParty();
            File file = new File(configDir, CONFIG);
            Files.write(file.toPath(), config(NATIVE_ROW));
            FFDProfessionWorkstations.configure(configDir);
            FFDProfessionWorkstations.load();
            JsonArray stored = new JsonParser().parse(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("mappings");
            // The fixture does not register FFD's masonry profession, so only the test mod's row is generated.
            assertEquals(2, stored.size());
            assertEquals(new JsonParser().parse(NATIVE_ROW), stored.get(0));
            assertEquals(THIRD_PARTY.toString(), stored.get(1).getAsJsonObject().get("profession").getAsString());
            assertTrue(stored.get(1).getAsJsonObject().get("generatedFallback").getAsBoolean());
            assertMapping(NATIVE, "librarian", Blocks.BOOKSHELF);
            assertMapping(THIRD_PARTY, "artisan", Blocks.CHEST);
            assertTrue(FFDProfessionWorkstations.getMappings(THIRD_PARTY, "artisan").get(0).usesOrdinaryChestFallback());
            checkDefaultStates();
            assertFalse(FFDProfessionWorkstations.findMappings(Blocks.CHEST.getDefaultState()).stream()
                    .anyMatch(mapping -> BeekeeperProfession.ID.equals(mapping.getProfession())));
        }

        private static byte[] config(String... rows) {
            return ("{\n  \"existingProfessionMode\": 2, \"mappings\": [\n  " + String.join(",\n  ", rows)
                    + "\n  ]\n}\n").getBytes(StandardCharsets.UTF_8);
        }

        private static String row(String fields) {
            return "{\"profession\":\"resourcefulbees:beekeeper\"," + fields + "}";
        }

        private static void registerThirdParty() {
            VillagerProfession profession = new VillagerProfession(THIRD_PARTY.toString(),
                    "minecraft:textures/entity/villager/villager.png", "minecraft:textures/entity/zombie_villager/zombie_villager.png");
            new VillagerCareer(profession, "artisan");
            ForgeRegistries.VILLAGER_PROFESSIONS.register(profession);
        }

        private static void assertMapping(ResourceLocation profession, String career, Block block) {
            List<WorkstationMapping> mapped = FFDProfessionWorkstations.getMappings(profession, career);
            assertEquals(1, mapped.size());
            assertEquals(new HashSet<>(block.getBlockState().getValidStates()), new HashSet<>(mapped.get(0).getMatchingStates()));
        }

        public static void checkWorkstations() {
            WorkstationMapping mapping = checkDefaultStates();
            EntityVillager villager = assignedBeekeeper();
            BlockPos position = new BlockPos(3, 64, -2);
            IBlockState oak = ForgeRegistries.BLOCKS.getValue(OAK_NEST).getDefaultState();
            assertSame(mapping, FFDProfessionWorkstations.getOrChooseBinding(villager, position, oak, villager.getRNG()));
            assertEquals(BeekeeperProfession.ID.toString(), villager.getEntityData()
                    .getCompoundTag("farmers_future_delight:workstation_binding").getString("profession"));
            assertNull(FFDProfessionWorkstations.getOrChooseBinding(villager, position, Blocks.CHEST.getDefaultState(),
                    villager.getRNG()));
        }

        private static WorkstationMapping checkDefaultStates() {
            EntityVillager villager = assignedBeekeeper();
            List<WorkstationMapping> mappings = FFDProfessionWorkstations.getMappings(villager);
            assertEquals(1, mappings.size());
            WorkstationMapping mapping = mappings.get(0);
            assertFalse(mapping.usesOrdinaryChestFallback());
            assertEquals("beekeeper", mapping.getCareer());
            assertEquals(74, STATIONS.size());
            Set<IBlockState> expected = new HashSet<>();
            for (ResourceLocation id : STATIONS) {
                Block block = ForgeRegistries.BLOCKS.getValue(id);
                assertNotNull(id.toString(), block);
                for (IBlockState state : block.getBlockState().getValidStates()) {
                    assertTrue(expected.add(state));
                    assertSame(state.toString(), mapping, FFDProfessionWorkstations.findMapping(villager, state));
                }
            }
            assertEquals(expected, new HashSet<>(mapping.getMatchingStates()));
            for (Block excluded : new Block[]{Blocks.CHEST, FFDBlocks.BEEHIVE, FFDBlocks.BEE_NEST}) {
                assertNull(FFDProfessionWorkstations.findMapping(villager, excluded.getDefaultState()));
            }
            return mapping;
        }

        public static void checkWorkSound() {
            SoundVillager beekeeper = new SoundVillager(BeekeeperProfession.ID);
            ResourceLocation workId = new ResourceLocation("farmers_future_delight", "entity.villager.work_librarian");
            // FML subscribers are not run by the isolated loader. Supply the actual native key to the lookup.
            SoundEvent librarianSound = new SoundEvent(workId).setRegistryName(workId);
            ForgeRegistries.SOUND_EVENTS.register(librarianSound);
            SoundVillager librarian = new SoundVillager(NATIVE);
            Random pitchRandom = new Random(87L);
            beekeeper.getRNG().setSeed(87L);
            BlockPos site = new BlockPos(4, 64, 0);
            FFDVillagerWork.use(beekeeper, site);
            assertSame(SoundEvents.ITEM_BOTTLE_FILL, beekeeper.sound);
            assertEquals(1.0F, beekeeper.volume, 0.0F);
            assertEquals((pitchRandom.nextFloat() - pitchRandom.nextFloat()) * 0.2F + 1.0F, beekeeper.pitch, 0.0F);
            assertEquals(pitchRandom.nextLong(), beekeeper.getRNG().nextLong());
            assertEquals(1, beekeeper.sounds);
            FFDVillagerWork.use(librarian, site);
            assertSame(librarianSound, librarian.sound);
            assertEquals(1.0F, librarian.pitch, 0.0F);
            assertEquals(1, librarian.sounds);
            FFDConfig.modernVillagerSystem = false;
            try {
                FFDVillagerWork.use(beekeeper, site);
                FFDVillagerWork.use(librarian, site);
                assertEquals(1, beekeeper.sounds);
                assertEquals(1, librarian.sounds);
            } finally {
                FFDConfig.modernVillagerSystem = true;
            }
        }

        public static void checkWorkstationGates() throws Exception {
            EntityVillager beekeeper = assignedBeekeeper();
            WorkstationMapping mapping = FFDProfessionWorkstations.getMappings(BeekeeperProfession.ID, "beekeeper").get(0);
            BlockPos adjacent = new BlockPos(0, 64, 0);
            BlockPos far = adjacent.east(8);
            beekeeper.setPosition(0.5D, 64D, 0.5D);
            assertSame(mapping, FfdBeekeeperWork.reachableMapping(mapping, beekeeper, adjacent));
            assertNull("No navigation through unloaded chunks", FfdBeekeeperWork.reachableMapping(mapping, beekeeper, far));
            assertTrue("Assigned beekeeper still has to approach", FfdBeekeeperWork.mustApproach(beekeeper));
            FFDProfessionWorkstations.markProfessionUnassigned(beekeeper);
            FFDProfessionWorkstations.rememberBinding(beekeeper, far, mapping);
            assertNull(FfdBeekeeperWork.reachableMapping(mapping, beekeeper, far));
            assertFalse(beekeeper.getEntityData().hasKey("farmers_future_delight:workstation_binding"));
            SoundVillager librarian = new SoundVillager(NATIVE);
            FFDVillagerProfessionRetention.release(librarian);
            assertFalse(FfdBeekeeperWork.mustApproach(librarian));
            // Load the real transformed class (also exercises VM frame verification).
            assertNotNull(Class.forName(FFD_LIFECYCLE, true, Checks.class.getClassLoader()));
        }

        public static void checkMerchantProgress() {
            registerThirdParty();
            EntityVillager beekeeper = assignedBeekeeper();
            MerchantRecipeList recipes = liveOffers(beekeeper);
            assertPacket(new PacketMerchantState(11, beekeeper, recipes), 1, 0, 2);
            for (int i = 0; i < 3; i++) completeSale(beekeeper, recipes.get(0));
            assertPacket(new PacketMerchantState(11, beekeeper, recipes), 1, 9, 2);
            completeSale(beekeeper, recipes.get(0));
            assertPacket(new PacketMerchantState(11, beekeeper, recipes), 2, 12, 4);
            assertFalse("FFD's own trade generator must continue to bypass our career", FFDModernVillagerTrades.canManage(beekeeper));

            EntityVillager librarian = new EntityVillager(new TestWorld());
            librarian.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(NATIVE));
            assertTrue(FFDModernVillagerTrades.canManage(librarian));
            assertPacket(new PacketMerchantState(11, librarian, new MerchantRecipeList()), 1, 0, 0);
            EntityVillager other = new EntityVillager(new TestWorld());
            other.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(THIRD_PARTY));
            assertNoProgress(new PacketMerchantState(11, other, new MerchantRecipeList()));

            FFDConfig.modernVillagerSystem = false;
            try {
                assertNoProgress(new PacketMerchantState(11, beekeeper, recipes));
            } finally {
                FFDConfig.modernVillagerSystem = true;
            }
            FFDProfessionWorkstations.markProfessionUnassigned(beekeeper);
            assertNoProgress(new PacketMerchantState(11, beekeeper, recipes));
        }

        private static void assertPacket(PacketMerchantState packet, int rank, int xp, int offers) {
            assertTrue(packet.showsProgress());
            assertEquals(11, packet.getWindowId());
            assertEquals(rank, packet.getLevel());
            assertEquals(xp, packet.getExperience());
            assertEquals(offers, packet.getOffers().getTagList("Recipes", 10).tagCount());
        }

        private static void assertNoProgress(PacketMerchantState packet) {
            assertFalse(packet.showsProgress());
            assertEquals(0, packet.getLevel());
            assertEquals(0, packet.getExperience());
        }

        public static void checkRestockThenPromotion() throws Exception {
            TestWorld world = new TestWorld();
            EntityVillager villager = assignedBeekeeper(world);
            villager.setPosition(2.25, 64.0, -5.75);
            MerchantRecipeList recipes = liveOffers(villager);
            assertRank(villager, 1);
            assertEquals(2, recipes.size());
            List<MerchantRecipe> noviceOffers = new ArrayList<>(recipes);
            FFDModernMerchantRecipe wax = (FFDModernMerchantRecipe) recipes.stream()
                    .filter(offer -> PortContent.id("wax").equals(offer.getItemToSell().getItem().getRegistryName()))
                    .findFirst().orElseThrow(() -> new AssertionError("Missing bundled wax offer"));
            assertEquals(LegacyTradeOffers.CURRENCY, wax.getBaseCost().getItem().getRegistryName());
            for (int i = 0; i < 3; i++) {
                seededSale(villager, wax, 3 + i);
                assertSingleOrb(world, villager, 3 + i, i, false);
                assertFalse(villager.isPotionActive(MobEffects.REGENERATION));
            }
            assertEquals(9, FFDVillagerRestocking.getExperience(villager));
            assertEquals(3, wax.getToolUses());
            assertRank(villager, 1);

            int demand = wax.getDemand() + 6 - wax.getMaxTradeUses();
            refill(villager, recipes);
            assertEquals(9, FFDVillagerRestocking.getExperience(villager));
            assertEquals(0, wax.getToolUses());
            assertEquals(demand, wax.getDemand());
            assertEquals("Refill must not generate new offers below 10 XP", 2, recipes.size());
            assertRank(villager, 1);
            assertFalse("Restocking isn't a promotion", villager.isPotionActive(MobEffects.REGENERATION));
            assertEquals("Restocking doesn't spawn an orb", 3, world.orbs.size());

            seededSale(villager, wax, 46);
            assertSingleOrb(world, villager, 46, 3, true);
            assertEquals(12, FFDVillagerRestocking.getExperience(villager));
            assertRank(villager, 2);
            assertEquals(4, recipes.size());
            assertEquals(noviceOffers, recipes.subList(0, 2));
            assertEquals(1, wax.getToolUses());
            PotionEffect regeneration = villager.getActivePotionEffect(MobEffects.REGENERATION);
            assertNotNull("A paid sale that promotes the beekeeper grants regeneration", regeneration);
            assertEquals(200, regeneration.getDuration());
            assertEquals(0, regeneration.getAmplifier());

            villager.removePotionEffect(MobEffects.REGENERATION);
            seededSale(villager, wax, 47);
            assertSingleOrb(world, villager, 47, 4, false);
            assertEquals(15, FFDVillagerRestocking.getExperience(villager));
            assertFalse("Another sale at the same rank grants no effect", villager.isPotionActive(MobEffects.REGENERATION));
            assertRank(villager, 2);
            assertEquals(4, recipes.size());

            // Simulate an older save with already generated offers but an out-of-sync FFD display rank.
            List<MerchantRecipe> existing = new ArrayList<>(recipes);
            villager.getEntityData().getCompoundTag(MODERN_TRADES).setInteger("level", 1);
            advance(villager);
            assertRank(villager, 2);
            assertEquals(existing, recipes);
            assertFalse("Repairing the displayed rank isn't a promotion", villager.isPotionActive(MobEffects.REGENERATION));
        }

        public static void checkSuppressedReward() {
            TestWorld silentWorld = new TestWorld();
            TestWorld normalWorld = new TestWorld();
            EntityVillager silent = assignedBeekeeper(silentWorld);
            EntityVillager normal = assignedBeekeeper(normalWorld);
            silent.getRNG().setSeed(122);
            normal.getRNG().setSeed(122);
            MerchantRecipeList silentOffers = liveOffers(silent);
            MerchantRecipeList normalOffers = liveOffers(normal);
            FFDModernMerchantRecipe noOrb = offerWithXp(silentOffers.get(0), 10, false);
            FFDModernMerchantRecipe withOrb = offerWithXp(normalOffers.get(0), 10, true);
            assertFalse(noOrb.getRewardsExp());
            seededSale(silent, noOrb, 53);
            seededSale(normal, withOrb, 53);
            assertTrue(silentWorld.orbs.isEmpty());
            assertRank(silent, 2);
            assertSingleOrb(normalWorld, normal, 53, 0, true);
            assertEquals(10, FFDVillagerRestocking.getExperience(silent));
            assertEquals(200, silent.getActivePotionEffect(MobEffects.REGENERATION).getDuration());
            assertEquals(normalOffers.getRecipiesAsTags(), silentOffers.getRecipiesAsTags());
            assertEquals(normal.getRNG().nextLong(), silent.getRNG().nextLong());
        }

        public static void checkOneRankPerSale() throws Exception {
            TestWorld firstWorld = new TestWorld();
            EntityVillager villager = assignedBeekeeper(firstWorld);
            MerchantRecipeList offers = liveOffers(villager);
            seededSale(villager, offerWithXp(offers.get(0), 250, true), 57);
            assertRank(villager, 2);
            assertSingleOrb(firstWorld, villager, 57, 0, true);
            assertEquals(250, FFDVillagerRestocking.getExperience(villager));
            assertEquals(4, offers.size());
            advance(villager);
            assertRank(villager, 2);
            NBTTagCompound snapshot = villager.writeToNBT(new NBTTagCompound());
            FFDVillagerRestocking.writeVillager(villager, snapshot);

            TestWorld nextWorld = new TestWorld();
            EntityVillager restored = assignedBeekeeper(nextWorld);
            FFDVillagerRestocking.prepareRead(snapshot);
            restored.readFromNBT(snapshot);
            FFDVillagerRestocking.readVillager(restored, snapshot);
            advance(restored);
            assertRank(restored, 2);
            MerchantRecipeList stock = liveOffers(restored);
            assertEquals(offers.getRecipiesAsTags(), stock.getRecipiesAsTags());
            refill(restored, stock);
            assertRank(restored, 2);
            assertEquals(4, stock.size());
            assertTrue(nextWorld.orbs.isEmpty());
            for (int tier = 3; tier <= 5; tier++) {
                seededSale(restored, stock.get(0), 60 + tier);
                assertSingleOrb(nextWorld, restored, 60 + tier, tier - 3, true);
                assertRank(restored, tier);
                advance(restored);
                assertRank(restored, tier);
            }
            seededSale(restored, stock.get(0), 67);
            assertSingleOrb(nextWorld, restored, 67, 3, false);
            assertRank(restored, 5);
        }

        public static int[] nativeSaleTrace() {
            TestWorld world = new TestWorld();
            EntityVillager librarian = new EntityVillager(world);
            librarian.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(NATIVE));
            assertTrue(FFDModernVillagerTrades.canManage(librarian));
            librarian.getRNG().setSeed(209);
            liveOffers(librarian);
            MerchantRecipe template = new MerchantRecipe(new ItemStack(Items.PAPER), new ItemStack(Items.EMERALD));
            seededSale(librarian, offerWithXp(template, 10, true), 82);
            assertEquals(1, world.orbs.size());
            int xp = world.orbs.get(0).getXpValue();
            assertTrue("The native promotion also adds 5 XP to exactly one orb", xp >= 8 && xp <= 11);
            assertEquals(2, FFDVillagerRestocking.getLevel(librarian));
            return new int[]{xp, FFDVillagerRestocking.getExperience(librarian),
                    librarian.getActivePotionEffect(MobEffects.REGENERATION).getDuration(), liveOffers(librarian).size()};
        }

        private static FFDModernMerchantRecipe offerWithXp(MerchantRecipe source, int xp, boolean rewardOrb) {
            NBTTagCompound offer = source.writeToTags();
            offer.setBoolean("rewardExp", rewardOrb);
            NBTTagCompound metadata = offer.getCompoundTag(FFDModernMerchantRecipe.DATA_TAG);
            metadata.setInteger("experience", xp);
            offer.setTag(FFDModernMerchantRecipe.DATA_TAG, metadata);
            return new FFDModernMerchantRecipe(offer);
        }

        private static void assertSingleOrb(TestWorld world, EntityVillager villager, long seed, int previous, boolean promoted) {
            Random expected = new Random(seed);
            expected.nextFloat(); // FFD's trade sound pitch uses two draws before the reward.
            expected.nextFloat();
            assertEquals("A paid trade spawns exactly one XP orb", previous + 1, world.orbs.size());
            EntityXPOrb orb = world.orbs.get(previous);
            assertEquals(3 + expected.nextInt(4) + (promoted ? 5 : 0), orb.getXpValue());
            assertEquals(villager.posX, orb.posX, 0.0);
            assertEquals(villager.posY + 0.5, orb.posY, 0.0);
            assertEquals(villager.posZ, orb.posZ, 0.0);
        }

        public static void checkMasterRestockAfterReload() throws Exception {
            EntityVillager villager = assignedBeekeeper();
            MerchantRecipeList recipes = liveOffers(villager);
            completeSale(villager, recipes.get(0));
            // Seed the high-XP case instead of executing dozens of sales between refills.
            villager.getEntityData().getCompoundTag(MODERN_TRADES).setInteger("experience", 249);
            advance(villager);
            assertRank(villager, 4);
            completeSale(villager, recipes.get(0));
            assertRank(villager, 5);
            assertTrue(recipes.size() > 8); // the real rank-5 banner resolves even without test bee entities
            NBTTagCompound saved = villager.writeToNBT(new NBTTagCompound());
            FFDVillagerRestocking.writeVillager(villager, saved);

            EntityVillager restored = new EntityVillager(new TestWorld());
            NBTTagCompound snapshot = saved.copy();
            FFDVillagerRestocking.prepareRead(snapshot);
            restored.readFromNBT(snapshot);
            FFDVillagerRestocking.readVillager(restored, snapshot);
            assertEquals(villager.getProfessionForge(), restored.getProfessionForge());
            assertEquals(FFDVillagerRestocking.getExperience(villager), FFDVillagerRestocking.getExperience(restored));
            assertRank(restored, 5);
            MerchantRecipeList stock = liveOffers(restored);
            assertEquals(recipes.getRecipiesAsTags(), stock.getRecipiesAsTags());
            List<MerchantRecipe> before = new ArrayList<>(stock);
            for (int i = 0; i < 2; i++) {
                completeSale(restored, stock.get(0));
                int xp = FFDVillagerRestocking.getExperience(restored);
                refill(restored, stock);
                assertRank(restored, 5);
                assertEquals(0, stock.get(0).getToolUses());
                assertEquals(xp, FFDVillagerRestocking.getExperience(restored));
                assertEquals(before, stock);
            }
        }

        public static void checkWorkCooldownAfterReload(File directory) throws IOException {
            long workedAt = 27000L; // Day 1, within the work period on both sides of the reload.
            UnstartedServer server = new UnstartedServer(directory);
            WorkWorld writer = new WorkWorld(server, directory, workedAt);
            BlockPos site = WorkWorld.SITE;
            EntityVillager villager = assignedBeekeeper(writer);
            villager.setPosition(site.getX() + 1.5D, site.getY() + 0.5D, site.getZ() + 0.5D);
            BeekeeperHarvestGoal.onVillagerJoin(new EntityJoinWorldEvent(villager, writer));
            WorkstationMapping mapping = FFDProfessionWorkstations.findMapping(villager, writer.getBlockState(site));
            assertNotNull(mapping);
            FFDProfessionWorkstations.rememberBinding(villager, site, mapping);
            FFDWorkstationData tickets = FFDWorkstationData.get(writer);
            assertTrue(tickets.claim(site, villager.getUniqueID()));

            FFDVillagerRestocking.enable(villager);
            liveOffers(villager).get(0).incrementToolUses();
            NBTTagCompound tradeState = villager.getEntityData().getCompoundTag(MODERN_TRADES);
            tradeState.setLong("lastRestock", workedAt - 1);
            tradeState.setInteger("restocksToday", 2);
            tradeState.setIntArray("rb_test_unknown", new int[]{4, 8});
            villager.getRNG().setSeed(4096L); // FFD's first nextInt(2) is zero.
            FFDVillagerRestocking.tickWork(villager, site);
            assertEquals(1, writer.bottleFills);
            assertEquals(workedAt, villager.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG));

            // Match FFD's read/write hooks around the real EntityVillager NBT across fresh worlds.
            NBTTagCompound saved = villager.writeToNBT(new NBTTagCompound());
            FFDVillagerRestocking.writeVillager(villager, saved);
            assertEquals(workedAt, saved.getCompoundTag(MODERN_TRADES).getLong("lastWorkCheck"));
            assertEquals(workedAt, saved.getCompoundTag("ForgeData").getCompoundTag(MODERN_TRADES).getLong("lastWorkCheck"));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            CompressedStreamTools.writeCompressed(saved, bytes);
            NBTTagCompound snapshot = CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
            WorkWorld reader = new WorkWorld(server, directory, workedAt + 1);
            FFDWorkstationData.get(reader).readFromNBT(tickets.writeToNBT(new NBTTagCompound()));
            EntityVillager restored = new EntityVillager(reader);
            FFDVillagerRestocking.prepareRead(snapshot);
            restored.readFromNBT(snapshot);
            FFDVillagerRestocking.readVillager(restored, snapshot);
            assertEquals(villager.getUniqueID(), restored.getUniqueID());
            assertEquals(BeekeeperProfession.ID, restored.getProfessionForge().getRegistryName());
            assertEquals(workedAt, restored.getEntityData().getCompoundTag(MODERN_TRADES).getLong("lastWorkCheck"));
            assertFalse(FFDWorkstationData.get(reader).isClaimedByOther(site, restored.getUniqueID()));
            assertTrue(FFDWorkstationData.get(reader).isClaimed(site));

            EntityJoinWorldEvent joined = new EntityJoinWorldEvent(restored, reader);
            BeekeeperHarvestGoal.onVillagerJoin(joined);
            assertEquals(workedAt, restored.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG));
            restored.getRNG().setSeed(4096L);
            FFDVillagerRestocking.tickWork(restored, site);
            assertEquals("A beekeeper can play work audio immediately after the old save reopens", 1, reader.bottleFills);
            assertEquals(workedAt + 1, restored.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG));
            NBTTagCompound stateAfterWork = saved.getCompoundTag(MODERN_TRADES).copy();
            stateAfterWork.setLong("lastWorkCheck", workedAt + 1);
            assertEquals(stateAfterWork, restored.getEntityData().getCompoundTag(MODERN_TRADES));
            assertEquals(saved.getCompoundTag("Offers"), restored.writeToNBT(new NBTTagCompound()).getCompoundTag("Offers"));

            reader.setTick(workedAt + 300);
            BeekeeperHarvestGoal.onVillagerJoin(joined);
            restored.getRNG().setSeed(4096L);
            FFDVillagerRestocking.tickWork(restored, site);
            assertEquals("A duplicate join must leave the new 300-tick interval in place", 1, reader.bottleFills);
            reader.setTick(workedAt + 301);
            FFDVillagerRestocking.tickWork(restored, site);
            assertEquals("The same runtime accepts the exact 300-tick boundary", 2, reader.bottleFills);

            EntityVillager librarian = new EntityVillager(reader);
            librarian.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(NATIVE));
            librarian.getEntityData().setTag(MODERN_TRADES, stateAfterWork.copy());
            BeekeeperHarvestGoal.onVillagerJoin(new EntityJoinWorldEvent(librarian, reader));
            assertEquals(stateAfterWork, librarian.getEntityData().getCompoundTag(MODERN_TRADES));
        }

        public static void checkLegacyCareer() throws Exception {
            FFDConfig.modernVillagerSystem = false;
            try {
                EntityVillager villager = new EntityVillager(new TestWorld());
                villager.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BeekeeperProfession.ID));
                MerchantRecipeList recipes = liveOffers(villager);
                assertEquals(2, recipes.size());
                assertFalse(recipes.get(0) instanceof FFDModernMerchantRecipe);
                ObfuscationReflectionHelper.findMethod(EntityVillager.class, "func_175554_cu", void.class).invoke(villager);
                assertEquals(2, forgeRank(villager));
                assertEquals(4, recipes.size());
            } finally {
                FFDConfig.modernVillagerSystem = true;
            }
        }

        private static EntityVillager assignedBeekeeper() {
            return assignedBeekeeper(new TestWorld());
        }

        private static EntityVillager assignedBeekeeper(World world) {
            EntityVillager villager = new EntityVillager(world);
            WorkstationMapping mapping = FFDProfessionWorkstations.findMappings(ForgeRegistries.BLOCKS.getValue(OAK_NEST)
                    .getDefaultState()).get(0);
            // Use the resolved profession directly; the isolated fixture has no entity tracking or packet channel.
            villager.setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(mapping.getProfession()));
            assertEquals(BeekeeperProfession.ID, villager.getProfessionForge().getRegistryName());
            assertFalse(FFDProfessionWorkstations.isProfessionUnassigned(villager));
            assertFalse(FFDModernVillagerTrades.canManage(villager));
            return villager;
        }

        private static MerchantRecipeList liveOffers(EntityVillager villager) {
            villager.getRecipes(null); // Forge returns a shallow copy to the caller, not the persisted list.
            return ObfuscationReflectionHelper.getPrivateValue(EntityVillager.class, villager, "field_70963_i");
        }

        private static void completeSale(EntityVillager villager, MerchantRecipe recipe) {
            // Call the same pinned hook as transformed EntityVillager.useRecipe, without a GUI customer.
            assertTrue(FFDVillagerRestocking.useRecipe(villager, recipe));
        }

        private static void seededSale(EntityVillager villager, MerchantRecipe recipe, long seed) {
            villager.getRNG().setSeed(seed);
            completeSale(villager, recipe);
        }

        private static void refill(EntityVillager villager, MerchantRecipeList recipes) throws Exception {
            // Call the actual refill body after its work/schedule gates; do not reimplement POPULATE_OFFERS.
            Method restock = FFDVillagerRestocking.class.getDeclaredMethod("restock", EntityVillager.class, MerchantRecipeList.class);
            restock.setAccessible(true);
            restock.invoke(null, villager, recipes);
            advance(villager);
        }

        private static void advance(EntityVillager villager) {
            BeekeeperProfession.advanceFfdCareer(new LivingUpdateEvent(villager));
        }

        private static void assertRank(EntityVillager villager, int rank) {
            assertEquals("Forge CareerLevel", rank, forgeRank(villager));
            assertEquals("FFD displayed level", rank, FFDVillagerRestocking.getLevel(villager));
        }

        private static int forgeRank(EntityVillager villager) {
            return villager.writeToNBT(new NBTTagCompound()).getInteger("CareerLevel");
        }

        private static void installTestMappings() throws ReflectiveOperationException {
            // FG maps bytecode member references, not the SRG strings passed to Forge reflection.
            // Supply just these mappings to the otherwise unlaunched, isolated MCP test loader.
            String type = "net/minecraft/entity/passive/EntityVillager";
            setRemapperField("classNameBiMap", ImmutableBiMap.of(type, type));
            setRemapperField("fieldNameMaps", ImmutableMap.of(
                    "net/minecraft/creativetab/CreativeTabs", ImmutableMap.of("field_78033_n:null", "tabIndex"),
                    type, ImmutableMap.of(
                    "field_70963_i:null", "buyingList", "field_175563_bv:null", "careerId", "field_175562_bw:null", "careerLevel")));
            setRemapperField("methodNameMaps", ImmutableMap.of(type, ImmutableMap.of("func_175554_cu()V", "populateBuyingList")));
        }

        private static void setRemapperField(String name, Object value) throws ReflectiveOperationException {
            Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(FMLDeobfuscatingRemapper.INSTANCE, value);
        }

        private static List<ResourceLocation> sourceWorkstations() {
            // Independent copy of the 26.3 DefaultHiveTypes and ModBlocks inputs to ModPOIs.
            String[] materials = {"acacia", "birch", "brown_mushroom", "chorus", "crimson", "crimson_nylium", "dark_oak",
                    "grass", "jungle", "netherrack", "oak", "prismarine", "red_mushroom", "spruce", "warped", "warped_nylium", "wither"};
            List<ResourceLocation> ids = new ArrayList<>();
            for (int tier = 1; tier <= 4; tier++) {
                for (String material : materials) ids.add(PortContent.id("nest/" + material + "/" + tier));
                ids.add(PortContent.id("apiary/" + tier));
            }
            ids.add(PortContent.id("flow_hive"));
            ids.add(PortContent.id("colony_controller"));
            return ids;
        }
    }

    private static final class SoundVillager extends EntityVillager {
        SoundEvent sound;
        int sounds;
        float volume;
        float pitch;

        SoundVillager(ResourceLocation profession) {
            super(new TestWorld());
            setProfession(ForgeRegistries.VILLAGER_PROFESSIONS.getValue(profession));
            ObfuscationReflectionHelper.setPrivateValue(EntityVillager.class, this, 1, "field_175563_bv");
        }

        @Override public void playSound(SoundEvent event, float volume, float pitch) {
            sound = event;
            sounds++;
            this.volume = volume;
            this.pitch = pitch;
        }
    }

    private static final class WorkWorld extends WorldServer {
        static final BlockPos SITE = new BlockPos(0, 64, 0);
        int bottleFills;

        WorkWorld(MinecraftServer server, File directory, long tick) {
            super(server, new SaveHandlerMP() {
                @Override public File getWorldDirectory() { return directory; }
            }, new WorldInfo(new WorldSettings(7L, GameType.SURVIVAL, false, false, WorldType.FLAT), "work-cooldown"),
                    0, new Profiler());
            setTick(tick);
        }

        void setTick(long tick) {
            getWorldInfo().setWorldTotalTime(tick);
            setWorldTime(tick);
        }

        @Override public File getChunkSaveLocation() { return getSaveHandler().getWorldDirectory(); }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return x == 0 && z == 0; }
        @Override public IBlockState getBlockState(BlockPos pos) {
            return SITE.equals(pos) ? ForgeRegistries.BLOCKS.getValue(Checks.OAK_NEST).getDefaultState() : Blocks.AIR.getDefaultState();
        }
        @Override public void playSound(EntityPlayer player, double x, double y, double z,
                                        SoundEvent sound, SoundCategory category, float volume, float pitch) {
            if (sound == SoundEvents.ITEM_BOTTLE_FILL) bottleFills++;
        }
    }

    private static final class UnstartedServer extends MinecraftServer {
        UnstartedServer(File directory) {
            super(directory, Proxy.NO_PROXY, new DataFixer(1343), null, null, null, null);
            setPlayerList(new PlayerList(this) {});
        }

        @Override public boolean init() { throw new AssertionError("The unit test must not start a server"); }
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
        @Override public String shareToLAN(GameType type, boolean cheats) { throw new UnsupportedOperationException(); }
    }

    private static final class TestWorld extends World {
        final List<EntityXPOrb> orbs = new ArrayList<>();

        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(7L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "beekeeper-test"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override public boolean spawnEntity(Entity entity) {
            assertTrue("Only the FFD reward orb may spawn in the fixture", entity instanceof EntityXPOrb);
            orbs.add((EntityXPOrb) entity);
            return true;
        }
    }
}
