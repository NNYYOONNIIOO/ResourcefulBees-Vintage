package com.teamresourceful.resourcefulbees.advancement;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HiveTools;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import io.netty.buffer.Unpooled;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementList;
import net.minecraft.advancements.AdvancementRewards;
import net.minecraft.advancements.Criterion;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.advancements.FrameType;
import net.minecraft.advancements.ICriterionInstance;
import net.minecraft.advancements.critereon.InventoryChangeTrigger;
import net.minecraft.block.Block;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.DummyModContainer;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ModMetadata;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.JarURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public final class LegacyAdvancementChecks {
    private static final ResourceLocation ROSE = PortContent.id("gold_rose_bush");
    private static final String[] CHALLENGES = {"crafting_bee_box", "kitten_bee", "oreo_bee"};
    private static AdvancementList tree;
    private static final ResourceLocation HONEYCOMBS = new ResourceLocation("c", "honeycombs");
    private static final ResourceLocation BEEHIVES = PortContent.id("beehives");
    private static RecipeItemTags bundledTags;

    static BundledDefaults registerBaseContent(boolean devAndSupporter) throws Exception {
        Bootstrap.register();
        // FFD's creative tab reflects on an SRG field; install just this mapping in our isolated loader.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        setFfdMapping("classNameBiMap", ImmutableBiMap.of(tabs, tabs));
        setFfdMapping("fieldNameMaps", ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
        setFfdMapping("methodNameMaps", ImmutableMap.of());
        RegistryEvent.Register<Block> blocks = new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS);
        RegistryEvent.Register<Item> items = new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS);
        BundledDefaults defaults = BundledDefaults.load(devAndSupporter, devAndSupporter);
        // Seed the normal mod defaults for the real registration callbacks without starting a game.
        Field bundledDefaults = ResourcefulBees.class.getDeclaredField("bundledDefaults");
        bundledDefaults.setAccessible(true);
        Object oldDefaults = bundledDefaults.get(null);
        bundledDefaults.set(null, defaults);
        try {
            PortContent.registerBlocks(blocks);
            PortContent.registerItems(items);
        } finally {
            bundledDefaults.set(null, oldDefaults);
        }
        WaxContent.registerBlocks(blocks);
        WaxContent.registerItems(items);
        ApiaryContent.blocks(blocks);
        ApiaryContent.items(items);
        BeeBoxContent.registerBlocks(blocks);
        BeeBoxContent.registerItems(items);
        BeeContainers.registerItems(items);
        BeeconContent.blocks(blocks);
        BeeconContent.items(items);
        GeneratorContent.blocks(blocks);
        GeneratorContent.items(items);
        HoneyPotContent.blocks(blocks);
        HoneyPotContent.items(items);
        HiveTools.registerItems(items);
        BeeContent.load(defaults);
        BeeContent.registerEntities(new RegistryEvent.Register<>(GameData.ENTITIES, ForgeRegistries.ENTITIES));
        ForgeRegistries.ENTITIES.register(new EntityEntry(EntityBee.class, "farmers_future_delight.bee").setRegistryName(FFDEntities.BEE_ID));
        ForgeRegistries.ITEMS.registerAll(FFDItems.BEE_NEST, FFDItems.BEEHIVE, FFDItems.HONEYCOMB_BLOCK);
        AdvancementPredicates.register(items);
        return defaults;
    }

    public static void loadForgeAdvancements() throws Exception {
        registerBaseContent(true);
        // Test both integration states. This placeholder exists only in the test JVM.
        assertFalse(ForgeRegistries.ITEMS.containsKey(ROSE));
        assertTrue("No gold rose item means no broken root or orphaned children", loadGameplayBuilders().isEmpty());
        fixtureItem(ROSE.toString());
        Map<ResourceLocation, Advancement.Builder> withoutFfdComb = loadGameplayBuilders();
        assertEquals(21, withoutFfdComb.size());
        assertFalse(withoutFfdComb.containsKey(id("honeycomb")));
        ForgeRegistries.ITEMS.register(FFDItems.HONEYCOMB);

        Map<ResourceLocation, Advancement.Builder> builders = loadGameplayBuilders();
        assertEquals(22, builders.size());
        tree = new AdvancementList();
        tree.loadAdvancements(builders);
        assertTrue("Every original parent resolves", builders.isEmpty());
        bundledTags = prepareItemTags(Collections.emptyMap());
        publishItemTags(bundledTags);
        assertTrue(EntityList.isRegistered(PortContent.id("kitten_bee")));
        assertTrue(EntityList.isRegistered(PortContent.id("oreo_bee")));
    }

    private static void setFfdMapping(String fieldName, Object mapping) throws ReflectiveOperationException {
        Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(FMLDeobfuscatingRemapper.INSTANCE, mapping);
    }

    static RecipeItemTags prepareItemTags(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers) throws Exception {
        Method prepare = RecipeItemTags.class.getDeclaredMethod("prepare", Map.class);
        prepare.setAccessible(true);
        return (RecipeItemTags) prepare.invoke(null, layers);
    }

    static void publishItemTags(RecipeItemTags tags) throws Exception {
        Method publish = RecipeItemTags.class.getDeclaredMethod("publish", RecipeItemTags.class);
        publish.setAccessible(true);
        publish.invoke(null, tags);
    }

    static void replaceTag(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                           ResourceLocation tag, String... values) throws ReflectiveOperationException {
        JsonObject json = new JsonObject();
        json.addProperty("replace", true);
        JsonArray members = new JsonArray();
        for (String value : values) members.add(value);
        json.add("values", members);
        Constructor<LegacyDataPacks.Resource> resource = LegacyDataPacks.Resource.class
                .getDeclaredConstructor(String.class, JsonObject.class);
        resource.setAccessible(true);
        layers.put(tag, Collections.singletonList(resource.newInstance("world #" + tag, json)));
    }

    static Item fixtureItem(String id) {
        Item item = new Item().setRegistryName(new ResourceLocation(id));
        ForgeRegistries.ITEMS.register(item);
        return item;
    }

    static ModContainer testMod() throws Exception {
        URL assets = LegacyAdvancementChecks.class.getResource("/assets/resourcefulbees/advancements/");
        assertNotNull(assets);
        File resources = "jar".equals(assets.getProtocol())
                ? new File(((JarURLConnection) assets.openConnection()).getJarFileURL().toURI())
                : new File(assets.toURI()).getParentFile().getParentFile().getParentFile();
        ModMetadata metadata = new ModMetadata();
        metadata.modId = ResourcefulBees.MOD_ID;
        return new DummyModContainer(metadata) {
            @Override public File getSource() { return resources; }
        };
    }

    // Exercise Forge's per-mod file discovery, conditions and deserializer without a Loader launch.
    static Map<ResourceLocation, Advancement.Builder> loadBuilders() throws Exception {
        ModContainer mod = testMod();
        CraftingHelper.init();
        Method factories = ForgeHooks.class.getDeclaredMethod("loadFactories", ModContainer.class);
        factories.setAccessible(true);
        factories.invoke(null, mod);
        Method load = ForgeHooks.class.getDeclaredMethod("loadAdvancements", Map.class, ModContainer.class);
        load.setAccessible(true);
        Map<ResourceLocation, Advancement.Builder> result = new HashMap<>();
        assertTrue("Forge reported a load error", (Boolean) load.invoke(null, result, mod));
        return result;
    }

    private static Map<ResourceLocation, Advancement.Builder> loadGameplayBuilders() throws Exception {
        Map<ResourceLocation, Advancement.Builder> builders = loadBuilders();
        builders.keySet().removeIf(id -> !id.getResourcePath().startsWith("resourcefulbees/"));
        return builders;
    }

    public static void keepsTheOriginalParentsAndDisplayFlags() throws Exception {
        Advancement root = node("root");
        assertNull(root.getParent());
        assertSame(root, tree.getRoots().iterator().next());
        parent("root", "wax", "honeycomb", "scraper", "bee_jar", "ender_beecon", "honey_generator", "obtain_bee_nest");
        parent("obtain_bee_nest", "t2_hive_upgrade", "honey_dipper");
        parent("t2_hive_upgrade", "t3_hive_upgrade");
        parent("t3_hive_upgrade", "t4_hive_upgrade");
        parent("t4_hive_upgrade", "t1_apiary");
        parent("t1_apiary", "t2_apiary");
        parent("t2_apiary", "t3_apiary");
        parent("t3_apiary", "t4_apiary");
        parent("scraper", "smoker");
        parent("bee_jar", "bee_box", "collect_bee");
        parent("bee_box", "crafting_bee_box");
        parent("collect_bee", "kitten_bee", "oreo_bee");

        Map<String, String> english = new HashMap<>();
        try (InputStream lang = LegacyAdvancementChecks.class.getResourceAsStream("/assets/resourcefulbees/lang/en_us.lang")) {
            assertNotNull(lang);
            assertNull(FMLCommonHandler.instance().loadLanguage(english, lang));
        }
        Set<String> hidden = new HashSet<>(Arrays.asList(CHALLENGES));
        for (Advancement advancement : tree.getAdvancements()) {
            String name = advancement.getId().getResourcePath().substring("resourcefulbees/".length());
            DisplayInfo display = advancement.getDisplay();
            assertEquals(name, hidden.contains(name), display.isHidden());
            assertEquals(name, hidden.contains(name) ? FrameType.CHALLENGE : FrameType.TASK, display.getFrame());
            assertEquals(name, advancement != root, display.shouldShowToast());
            assertEquals(name, advancement != root, display.shouldAnnounceToChat());
            assertSame(name, AdvancementRewards.EMPTY, advancement.getRewards());
            translation(english, name, "title", (TextComponentTranslation) display.getTitle());
            translation(english, name, "description", (TextComponentTranslation) display.getDescription());
            assertEquals(name, 1, advancement.getCriteria().size());
            assertArrayEquals(name, new String[] { criterion(advancement).getKey() }, advancement.getRequirements()[0]);
            assertEquals(name, 1, advancement.getRequirements().length);
            assertTrue(name + " must match its icon stack", matches(advancement, display.getIcon()));
            assertFalse(name, matches(advancement, new ItemStack(Items.STICK)));
        }
        assertEquals(ROSE, root.getDisplay().getIcon().getItem().getRegistryName());
        ResourceLocation background = PortContent.id("textures/gui/advancements/backgrounds/resourcefulbees.png");
        assertEquals(background, root.getDisplay().getBackground());
        assertNotNull(LegacyAdvancementChecks.class.getResource("/assets/" + background.getResourceDomain() + "/" + background.getResourcePath()));
    }

    public static void usesOrdinaryAndGeneratedHoneycombsAndEachMemberOfTheNestTag() {
        assertEquals(20, bundledTags.displayStacks(HONEYCOMBS).size()); // FFD + 17 defaults + 2 dev definitions.
        assertEquals(70, bundledTags.displayStacks(BEEHIVES).size());
        assertTrue(matches("honeycomb", new ItemStack(FFDItems.HONEYCOMB)));
        PortContent.combs().forEach(comb -> assertTrue(matches("honeycomb", new ItemStack(comb.item()))));
        assertFalse(matches("honeycomb", new ItemStack(FFDItems.HONEYCOMB_BLOCK)));
        assertFalse(matches("honeycomb", new ItemStack(PortContent.coalCombBlock())));
        assertFalse(matches("honeycomb", new ItemStack(WaxContent.wax())));
        assertTrue(matches("obtain_bee_nest", new ItemStack(FFDItems.BEE_NEST)));
        ItemStack savedHive = new ItemStack(FFDItems.BEEHIVE);
        savedHive.setTagInfo("BlockEntityTag", new NBTTagCompound());
        assertTrue(matches("obtain_bee_nest", savedHive));
        for (NestMaterial material : NestMaterial.values()) {
            for (HiveTier tier : HiveTier.values()) {
                ResourceLocation name = PortContent.id(material.registryPath(tier));
                assertTrue(name.toString(), matches("obtain_bee_nest", new ItemStack(ForgeRegistries.ITEMS.getValue(name))));
            }
        }
        assertFalse(matches("obtain_bee_nest", node("t1_apiary").getDisplay().getIcon()));
        assertFalse(matches("obtain_bee_nest", node("t2_hive_upgrade").getDisplay().getIcon()));
    }

    public static void gameplayTagsFollowReplacementEmptyAndRestore() throws Exception {
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = new HashMap<>();
        ItemStack coal = new ItemStack(Items.COAL, 1, 0);
        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        ItemStack redstone = new ItemStack(Items.REDSTONE);
        try {
            replaceTag(layers, HONEYCOMBS, "minecraft:charcoal");
            replaceTag(layers, BEEHIVES, "minecraft:redstone");
            publishItemTags(prepareItemTags(layers));
            checkGameplayTag("honeycomb", HONEYCOMBS, charcoal, false, true);
            checkGameplayTag("obtain_bee_nest", BEEHIVES, redstone, false, true);
            assertFalse(matches("honeycomb", redstone));
            assertFalse(matches("honeycomb", coal));
            assertFalse(matches("obtain_bee_nest", charcoal));

            replaceTag(layers, HONEYCOMBS);
            replaceTag(layers, BEEHIVES);
            publishItemTags(prepareItemTags(layers));
            checkGameplayTag("honeycomb", HONEYCOMBS, charcoal, false, false);
            checkGameplayTag("obtain_bee_nest", BEEHIVES, redstone, false, false);
            assertTrue(matches("wax", new ItemStack(WaxContent.wax())));

            publishItemTags(prepareItemTags(Collections.emptyMap()));
            checkGameplayTag("honeycomb", HONEYCOMBS, charcoal, true, false);
            checkGameplayTag("obtain_bee_nest", BEEHIVES, redstone, true, false);
        } finally {
            publishItemTags(bundledTags);
        }
    }

    private static void checkGameplayTag(String node, ResourceLocation tag, ItemStack replacement,
                                         boolean originalsMatch, boolean replacementMatches) {
        for (ItemStack member : bundledTags.displayStacks(tag)) {
            assertEquals(node + " / " + member.getItem().getRegistryName(), originalsMatch, matches(node, member));
        }
        assertEquals(node + " replacement", replacementMatches, matches(node, replacement));
    }

    public static void checksJarSpeciesNotAnOptionalCapturedEntityPayload() {
        ItemBeeJar jar = BeeContainers.jar();
        ResourceLocation kitten = PortContent.id("kitten_bee"), oreo = PortContent.id("oreo_bee");
        ItemStack empty = new ItemStack(jar);
        assertTrue(matches("bee_jar", empty));
        assertFalse(matches("collect_bee", empty));
        empty.setTagInfo("JarBee", new NBTTagCompound());
        assertFalse(matches("collect_bee", empty));
        assertFalse(matches("collect_bee", jar.displayJar(PortContent.id("unregistered_bee"), LegacyColor.solid(0))));

        ItemStack kittenJar = jar.displayJar(kitten, LegacyColor.solid(0));
        ItemStack oreoJar = jar.displayJar(oreo, LegacyColor.solid(0));
        assertFalse(ItemBeeJar.hasCapturedBee(kittenJar));
        assertTrue(matches("collect_bee", kittenJar));
        assertTrue(matches("kitten_bee", kittenJar));
        assertFalse(matches("oreo_bee", kittenJar));
        assertTrue(matches("collect_bee", oreoJar));
        assertFalse(matches("kitten_bee", oreoJar));
        assertTrue(matches("oreo_bee", oreoJar));

        // The source's any-occupant predicate does not require an EntityBee subtype.
        assertTrue(matches("collect_bee", jar.displayJar(new ResourceLocation("minecraft:pig"), LegacyColor.solid(0))));
        ItemStack ordinaryJar = jar.displayJar(FFDEntities.BEE_ID, LegacyColor.solid(0));
        assertTrue(matches("collect_bee", ordinaryJar));
        assertFalse(matches("kitten_bee", ordinaryJar));
        assertFalse(matches("oreo_bee", ordinaryJar));
        NBTTagCompound entityData = new NBTTagCompound();
        entityData.setString("id", kitten.toString());
        kittenJar.getTagCompound().getCompoundTag("JarBee").setTag("EntityData", entityData);
        assertTrue(ItemBeeJar.hasCapturedBee(kittenJar));
        assertTrue(matches("collect_bee", kittenJar));
        assertTrue(matches("kitten_bee", kittenJar));
        ItemStack impostor = new ItemStack(Items.GLASS_BOTTLE);
        impostor.setTagCompound(kittenJar.getTagCompound().copy());
        assertFalse(matches("collect_bee", impostor));
        assertFalse(matches("kitten_bee", impostor));
        iconJar("collect_bee", FFDEntities.BEE_ID, 0xEDC343);
        iconJar("kitten_bee", kitten, 0xEAA939);
        iconJar("oreo_bee", oreo, 0x442920);
    }

    public static void sendsFilledJarIconsInTheAdvancementPacket() throws IOException {
        for (String name : Arrays.asList("collect_bee", "kitten_bee", "oreo_bee")) {
            DisplayInfo original = node(name).getDisplay();
            PacketBuffer packet = new PacketBuffer(Unpooled.buffer());
            try {
                original.write(packet);
                DisplayInfo received = DisplayInfo.read(packet);
                assertSame(name, BeeContainers.jar(), received.getIcon().getItem());
                assertEquals(name, original.getIcon().getTagCompound(), received.getIcon().getTagCompound());
                assertEquals(name, original.getFrame(), received.getFrame());
                assertEquals(name, original.isHidden(), received.isHidden());
            } finally {
                packet.release();
            }
        }
    }

    public static void doesNotConflateLostAndReusableBoxes() {
        ItemStack reusable = node("bee_box").getDisplay().getIcon();
        ItemStack lost = node("crafting_bee_box").getDisplay().getIcon();
        assertFalse(matches("crafting_bee_box", reusable));
        assertFalse(matches("bee_box", lost));
        assertFalse(matches("root", lost));
    }

    private static void parent(String parent, String... nodes) {
        for (String child : nodes) assertSame(child, node(parent), node(child).getParent());
    }

    private static void translation(Map<String, String> lang, String name, String part, TextComponentTranslation text) {
        assertEquals("advancements.resourcefulbees." + name + "." + part, text.getKey());
        assertNotNull(text.getKey(), lang.get(text.getKey()));
    }

    private static void iconJar(String name, ResourceLocation species, int color) {
        ItemStack icon = node(name).getDisplay().getIcon();
        assertEquals(species, ItemBeeJar.species(icon));
        assertEquals(color, ItemBeeJar.tint(icon));
        assertFalse(ItemBeeJar.hasCapturedBee(icon));
        String title = icon.getTagCompound().getCompoundTag("JarBee").getString("DisplayName");
        assertTrue(title, title.contains("entity." + PortContent.translationPath(species) + ".name"));
    }

    private static ResourceLocation id(String name) { return PortContent.id("resourcefulbees/" + name); }

    private static Advancement node(String name) {
        Advancement result = tree.getAdvancement(id(name));
        assertNotNull(name, result);
        return result;
    }

    private static Map.Entry<String, Criterion> criterion(Advancement advancement) {
        return advancement.getCriteria().entrySet().iterator().next();
    }

    private static boolean matches(String name, ItemStack stack) { return matches(node(name), stack); }

    private static boolean matches(Advancement advancement, ItemStack stack) {
        return inventoryMatches(criterion(advancement).getValue().getCriterionInstance(), stack);
    }

    // These resource tests supply one candidate. Delivery (notably an unrelated changed slot)
    // is exercised separately against the Forge container loop.
    static boolean inventoryMatches(ICriterionInstance instance, ItemStack stack) {
        if (instance instanceof ChangedInventoryStackTrigger.Instance) {
            return ((ChangedInventoryStackTrigger.Instance) instance).matches(stack);
        }
        InventoryPlayer inventory = new InventoryPlayer(null);
        inventory.setInventorySlotContents(0, stack);
        return ((InventoryChangeTrigger.Instance) instance).test(inventory);
    }
}
