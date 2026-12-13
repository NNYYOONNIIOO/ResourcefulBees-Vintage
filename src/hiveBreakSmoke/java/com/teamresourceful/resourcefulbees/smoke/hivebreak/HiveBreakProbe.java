package com.teamresourceful.resourcefulbees.smoke.hivebreak;

import com.teamresourceful.resourcefulbees.enchantment.HiveBreakEnchantment;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.BlockHugeMushroom;
import net.minecraft.block.BlockPrismarine;
import net.minecraft.block.BlockRotatedPillar;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentData;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.ContainerRepair;
import net.minecraft.item.Item;
import net.minecraft.item.ItemEnchantedBook;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

@Mod(modid = "rb112_hive_break_probe", name = "Hive Break Release Probe", version = "1.0", acceptableRemoteVersions = "*")
public final class HiveBreakProbe {
    private static final Logger LOG = LogManager.getLogger("RB112 Hive Break Probe");
    private static final String WORLD_NAME = "rb112-hive-break";
    private static final String SENTINEL = "PASS RB112 HIVE BREAK RELEASE";
    private static final ResourceLocation ID = new ResourceLocation("resourcefulbees", "hive_break");
    private final List<String> report = new ArrayList<>();
    private boolean launched;
    private boolean started;
    private volatile boolean finished;
    private Path profile;
    private Enchantment enchantment;
    private Trial active;

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        if (Boolean.getBoolean("rb.hiveBreakSmoke")) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        if (finished) {
            client.shutdown();
            return;
        }
        if (!launched && client.currentScreen instanceof GuiMainMenu) {
            launched = true;
            profile = client.mcDataDir.toPath().toAbsolutePath().normalize();
            if (!Files.isRegularFile(profile.resolve(".rb112-hive-break-probe"))) return;
            try {
                verifyRuntime();
                verifyJar("resourcefulbees", "resourcefulbees-port.jar");
                verifyJar("farmers_future_delight", "farmers-future-delight-9983436.jar");
                enchantment = ForgeRegistries.ENCHANTMENTS.getValue(ID);
                require(enchantment instanceof HiveBreakEnchantment && ID.equals(enchantment.getRegistryName()), "not registered");
                String text = I18n.format("enchantment.resourcefulbees.hive_break");
                List<String> tip = HiveBreakEnchantment.book(10).getTooltip(null, ITooltipFlag.TooltipFlags.NORMAL);
                require("A-Pick-O".equals(text) && tip.contains("A-Pick-O X"), "unexpected en_us book tooltip: " + tip);
                record("registered " + enchantment.getRegistryName() + "; en_us book X tooltip=" + tip);
                WorldSettings settings = new WorldSettings(7262026L, GameType.SURVIVAL, false, false, WorldType.FLAT);
                client.launchIntegratedServer(WORLD_NAME, WORLD_NAME, settings);
            } catch (Exception | AssertionError | LinkageError ex) {
                fail(ex);
            }
        }
    }

    @SubscribeEvent
    public void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || started) return;
        MinecraftServer server = net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null || server.getPlayerList().getPlayers().size() != 1) return;
        started = true;
        try {
            require(server instanceof IntegratedServer && !((IntegratedServer) server).getPublic(), "expected a private integrated server");
            EntityPlayerMP player = server.getPlayerList().getPlayers().get(0);
            require("RBHiveBreak".equals(player.getName()) && !player.isCreative(), "not the fixture survival player");
            verify(player);
            record(SENTINEL);
            Files.write(profile.resolve("hive-break-result.txt"), report, StandardCharsets.UTF_8);
            finished = true;
        } catch (Exception | AssertionError | LinkageError ex) {
            fail(ex);
        }
    }

    private void verify(EntityPlayerMP player) throws IOException, ReflectiveOperationException {
        WorldServer world = player.getServerWorld();
        BlockPos pos = player.getPosition().add(5, 4, 0);
        BlockPos anvil = pos.add(4, 0, 0);
        world.setBlockState(anvil, Blocks.ANVIL.getDefaultState(), 3);
        require(enchantment.getMinLevel() == 1 && enchantment.getMaxLevel() == 10 && enchantment.getRarity().getWeight() == 2,
                "wrong level bounds/weight");
        Item ffdPick = ForgeRegistries.ITEMS.getValue(new ResourceLocation("farmers_future_delight", "netherite_pickaxe"));
        require(ffdPick != null && ffdPick != Items.AIR, "missing FFD netherite pickaxe");
        List<Item> tools = Arrays.asList(Items.DIAMOND_AXE, Items.DIAMOND_PICKAXE, Items.DIAMOND_SHOVEL,
                Items.DIAMOND_HOE, Items.SHEARS, Items.WOODEN_PICKAXE, ffdPick);
        for (Item item : tools) {
            require(enchantment.canApply(new ItemStack(item)), "eligible item rejected: " + item);
        }
        for (Item item : Arrays.asList(Items.DIAMOND_SWORD, Items.DIAMOND_HELMET, Items.FISHING_ROD, Items.BOW,
                Items.BOOK, Items.ENCHANTED_BOOK)) {
            require(!enchantment.canApply(new ItemStack(item)), "ineligible item accepted: " + item);
        }
        for (Enchantment other : Arrays.asList(Enchantments.FORTUNE, Enchantments.SILK_TOUCH)) {
            require(!other.isCompatibleWith(enchantment) && !enchantment.isCompatibleWith(other), "missing conflict: " + other.getName());
        }
        require(enchantment.isCompatibleWith(Enchantments.EFFICIENCY), "unexpected Efficiency conflict");
        for (int power = 1; power <= 155; power++) {
            for (boolean treasure : new boolean[]{false, true}) {
                require(noHiveBreakCandidates(power, new ItemStack(Items.DIAMOND_PICKAXE), treasure)
                        && noHiveBreakCandidates(power, new ItemStack(Items.BOOK), treasure), "enchanting table can offer Hive Break");
            }
        }
        require(ForgeRegistries.RECIPES.getValuesCollection().stream().noneMatch(r -> stored(r.getRecipeOutput()) > 0),
                "unexpected registered recipe output");
        record("eligible axe/pickaxe/shovel/hoe/shears incl. FFD netherite; rejects sword/armor/rod/bow;"
                + " excludes Fortune/Silk Touch; table candidates and direct book crafting recipes absent");

        for (int n = 1; n <= 10; n++) {
            require(enchantment.getMinEnchantability(n) == 15 + 10 * (n - 1)
                    && enchantment.getMaxEnchantability(n) == 65 + 10 * (n - 1), "bad cost for level " + n);
            ItemStack book = HiveBreakEnchantment.book(n);
            require(book.getItem() == Items.ENCHANTED_BOOK && book.getCount() == 1 && stored(book) == n
                    && book.getEnchantmentTagList().tagCount() == 0, "not a stored book at " + n);
            ItemStack serialized = new ItemStack(book.writeToNBT(new NBTTagCompound()));
            ContainerRepair menu = anvil(player, anvil, new ItemStack(Items.DIAMOND_PICKAXE), serialized);
            require(enchantmentLevel(menu.getSlot(2).getStack()) == n && menu.maximumCost == 2 * n, "wrong anvil result/cost at " + n);
        }
        ItemStack bookX = HiveBreakEnchantment.book(10);
        for (Item item : tools) {
            require(enchantmentLevel(anvil(player, anvil, new ItemStack(item), bookX).getSlot(2).getStack()) == 10,
                    "anvil rejected " + item);
        }
        require(anvil(player, anvil, new ItemStack(Items.DIAMOND_SWORD), bookX).getSlot(2).getStack().isEmpty(), "anvil accepted sword");
        for (Enchantment other : Arrays.asList(Enchantments.FORTUNE, Enchantments.SILK_TOUCH)) {
            ItemStack conflicted = new ItemStack(Items.DIAMOND_PICKAXE);
            conflicted.addEnchantment(other, 1);
            require(anvil(player, anvil, conflicted, bookX).getSlot(2).getStack().isEmpty(), "anvil accepted " + other.getName());
        }
        player.addExperienceLevel(30);
        int before = player.experienceLevel;
        ContainerRepair transaction = anvil(player, anvil, new ItemStack(Items.DIAMOND_PICKAXE), bookX);
        transaction.slotClick(2, 0, ClickType.PICKUP, player);
        ItemStack pickX = player.inventory.getItemStack().copy();
        player.inventory.setItemStack(ItemStack.EMPTY);
        require(enchantmentLevel(pickX) == 10 && player.experienceLevel == before - 20
                && transaction.getSlot(0).getStack().isEmpty() && transaction.getSlot(1).getStack().isEmpty(),
                "survival anvil take did not apply/consume/charge");
        require(enchantmentLevel(anvil(player, anvil, pickX, bookX).getSlot(2).getStack()) == 10, "anvil exceeded X");
        record("stored books I-X, NBT roundtrip, anvil 2*level; actual X pickup consumes book and pickaxe, deducts 20 levels, caps at X");
        new HiveBreakPoolChecks(player, enchantment, this::record).run(profile);

        world.setBlockState(pos.down(), Blocks.END_STONE.getDefaultState(), 3);
        ItemStack axe = enchanted(Items.DIAMOND_AXE, 10);
        for (String wood : Arrays.asList("acacia", "birch", "dark_oak", "jungle", "oak", "spruce")) {
            Block log = ffd("stripped_" + wood + "_log");
            checkBreak(player, pos, log.getDefaultState().withProperty(BlockRotatedPillar.AXIS, EnumFacing.Axis.X), wood,
                    axe, 9, new ItemStack(log), true);
        }
        for (String part : Arrays.asList("crimson", "warped")) {
            Block stem = ffd(part + "_stem");
            checkBreak(player, pos, stem.getDefaultState(), part, axe, 9, new ItemStack(stem), true);
            checkBreak(player, pos, ffd(part + "_nylium").getDefaultState(), part + "_nylium", pickX, 9, new ItemStack(Blocks.NETHERRACK), true);
        }
        checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), "netherrack", pickX, 9, new ItemStack(Blocks.NETHERRACK), true);
        checkBreak(player, pos, Blocks.GRASS.getDefaultState(), "grass", enchanted(Items.DIAMOND_SHOVEL, 10), 9, new ItemStack(Blocks.DIRT), true);
        checkBreak(player, pos, Blocks.PRISMARINE.getDefaultState(), "prismarine", pickX, 9, new ItemStack(Blocks.PRISMARINE), true);
        checkBreak(player, pos, Blocks.CHORUS_FLOWER.getStateFromMeta(5), "chorus", pickX, 9, new ItemStack(Blocks.CHORUS_FLOWER), true);
        checkBreak(player, pos, Blocks.RED_MUSHROOM_BLOCK.getDefaultState(), "red_mushroom", axe, 9, ItemStack.EMPTY, true);
        checkBreak(player, pos, Blocks.BROWN_MUSHROOM_BLOCK.getDefaultState(), "brown_mushroom", axe, 9, ItemStack.EMPTY, true);
        for (EnumFacing direction : EnumFacing.Plane.HORIZONTAL) {
            checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), "netherrack", pickX, 9, new ItemStack(Blocks.NETHERRACK), true, direction);
        }
        checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), "netherrack", enchanted(Items.DIAMOND_PICKAXE, 1), 0,
                new ItemStack(Blocks.NETHERRACK), true);
        checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), null, enchanted(Items.DIAMOND_PICKAXE, 1), 1,
                new ItemStack(Blocks.NETHERRACK), true);
        checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), null, pickX, 10, new ItemStack(Blocks.NETHERRACK), true);
        checkBreak(player, pos, Blocks.STONE.getDefaultState(), null, pickX, 0, new ItemStack(Blocks.COBBLESTONE), true);
        checkBreak(player, pos, Blocks.LOG.getDefaultState(), null, axe, 0, new ItemStack(Blocks.LOG), true);
        checkBreak(player, pos, ffd("stripped_oak_wood").getDefaultState(), null, axe, 0, new ItemStack(ffd("stripped_oak_wood")), true);
        checkBreak(player, pos, ffd("stripped_crimson_stem").getDefaultState(), null, axe, 0,
                new ItemStack(ffd("stripped_crimson_stem")), true);
        for (BlockPrismarine.EnumType variant : Arrays.asList(BlockPrismarine.EnumType.BRICKS, BlockPrismarine.EnumType.DARK)) {
            checkBreak(player, pos, Blocks.PRISMARINE.getDefaultState().withProperty(BlockPrismarine.VARIANT, variant), null, pickX,
                    0, new ItemStack(Blocks.PRISMARINE, 1, variant.getMetadata()), true);
        }
        for (Block mushroom : Arrays.asList(Blocks.BROWN_MUSHROOM_BLOCK, Blocks.RED_MUSHROOM_BLOCK)) {
            for (BlockHugeMushroom.EnumType stem : Arrays.asList(BlockHugeMushroom.EnumType.STEM, BlockHugeMushroom.EnumType.ALL_STEM)) {
                checkBreak(player, pos, mushroom.getDefaultState().withProperty(BlockHugeMushroom.VARIANT, stem), null, axe,
                        0, ItemStack.EMPTY, true);
            }
        }
        checkBreak(player, pos, Blocks.GRASS.getDefaultState(), null, HiveBreakEnchantment.book(10), 0, new ItemStack(Blocks.DIRT), true);
        player.setHeldItem(EnumHand.OFF_HAND, pickX.copy());
        checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), null, new ItemStack(Items.DIAMOND_PICKAXE), 0,
                new ItemStack(Blocks.NETHERRACK), true);
        player.setHeldItem(EnumHand.OFF_HAND, ItemStack.EMPTY);
        ItemStack worn = pickX.copy();
        // In 1.12 the next use breaks the tool at damage > max, not >= max.
        worn.setItemDamage(worn.getMaxDamage());
        checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), "netherrack", worn, 0, new ItemStack(Blocks.NETHERRACK), true);
        require(player.getHeldItemMainhand().isEmpty(), "last-use pick did not break");
        record("last-durability applied enchant still replaced; enchanted offhand alone did not trigger");
        checkBreak(player, pos, Blocks.PRISMARINE.getDefaultState(), null, enchanted(Items.SHEARS, 10), 0, ItemStack.EMPTY, false);
        player.setGameType(GameType.CREATIVE);
        checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), null, pickX, 0, ItemStack.EMPTY, false);
        player.setGameType(GameType.SURVIVAL);
        checkCanceled(player, pos, pickX);
        record("unharvestable, creative and canceled breaks did not replace or add loot");
        boolean oldDrops = world.getGameRules().getBoolean("doTileDrops");
        world.getGameRules().setOrCreateGameRule("doTileDrops", "false");
        try {
            checkBreak(player, pos, Blocks.NETHERRACK.getDefaultState(), "netherrack", pickX, 0, ItemStack.EMPTY, true);
        } finally {
            world.getGameRules().setOrCreateGameRule("doTileDrops", Boolean.toString(oldDrops));
        }
        record("doTileDrops=false still permits a nest and does not spawn items");
        new HiveBreakNonPlayerChecks(world, pos, this::record).run(pickX);
    }

    private boolean noHiveBreakCandidates(int power, ItemStack item, boolean treasure) {
        for (EnchantmentData entry : EnchantmentHelper.getEnchantmentDatas(power, item, treasure)) {
            if (entry.enchantment == enchantment) return false;
        }
        return true;
    }

    private void checkCanceled(EntityPlayerMP player, BlockPos pos, ItemStack tool) {
        WorldServer world = player.getServerWorld();
        IBlockState state = Blocks.NETHERRACK.getDefaultState();
        world.setBlockState(pos, state, 3);
        player.setHeldItem(EnumHand.MAIN_HAND, tool.copy());
        Trial trial = new Trial(world, player, pos, state, 0, null);
        trial.cancel = true;
        active = trial;
        try {
            require(!player.interactionManager.tryHarvestBlock(pos) && trial.cancelCalled && trial.drops == null
                    && world.getBlockState(pos) == state, "canceled break mutated world");
        } finally {
            active = null;
        }
    }

    private void checkBreak(EntityPlayerMP player, BlockPos pos, IBlockState source, String target, ItemStack tool,
                            int roll, ItemStack expectedDrop, boolean harvest) {
        checkBreak(player, pos, source, target, tool, roll, expectedDrop, harvest, null);
    }

    private void checkBreak(EntityPlayerMP player, BlockPos pos, IBlockState source, String target, ItemStack tool,
                            int roll, ItemStack expectedDrop, boolean harvest, EnumFacing direction) {
        WorldServer world = player.getServerWorld();
        AxisAlignedBB box = new AxisAlignedBB(pos).grow(2);
        world.getEntitiesWithinAABB(EntityItem.class, box).forEach(EntityItem::setDead);
        require(world.setBlockState(pos, source, 3) || world.getBlockState(pos).equals(source), "fixture could not set block at " + pos);
        world.rand.setSeed(82); // Reproducible vanilla loot before the drop event.
        player.setHeldItem(EnumHand.MAIN_HAND, tool.copy());
        Trial trial = new Trial(world, player, pos, source, roll, direction);
        active = trial;
        try {
            require(player.interactionManager.tryHarvestBlock(pos) && !trial.cancelCalled, "fixture did not really break: " + source);
        } finally {
            active = null;
        }
        require((trial.drops != null) == harvest, "unexpected HarvestDropsEvent presence for " + source);
        List<String> actual = world.getEntitiesWithinAABB(EntityItem.class, box, entity -> !entity.isDead).stream()
                .map(entity -> describe(entity.getItem())).sorted().collect(Collectors.toList());
        List<String> vanilla = trial.drops == null ? new ArrayList<>() : new ArrayList<>(trial.drops);
        // Legacy chorus flower harvest emits its normal item after the generic drop event.
        if (source.getBlock() == Blocks.CHORUS_FLOWER && harvest) vanilla.add(describe(new ItemStack(Blocks.CHORUS_FLOWER)));
        Collections.sort(vanilla);
        if (!world.getGameRules().getBoolean("doTileDrops")) vanilla.clear();
        require(vanilla.equals(actual), "ordinary loot changed: " + vanilla + " != " + actual + " for " + source);
        require(expectedDrop.isEmpty() || actual.contains(describe(expectedDrop)), "missing ordinary drop from " + source + ": " + actual);
        String result = "air";
        if (target == null) {
            require(world.isAirBlock(pos), "unexpected replacement: " + world.getBlockState(pos));
        } else {
            IBlockState state = world.getBlockState(pos);
            String expected = "resourcefulbees:nest/" + target + "/1";
            require(state.getBlock() instanceof BlockResourcefulNest && expected.equals(String.valueOf(state.getBlock().getRegistryName())), "wrong replacement: " + state);
            Random rng = new Random(trial.seed);
            require(rng.nextInt(100) == roll && state.getValue(BlockHorizontal.FACING) == EnumFacing.Plane.HORIZONTAL.random(rng),
                    "unexpected facing: " + state);
            // Bind the vanilla method owner so the standalone probe can reobfuscate this call.
            TileEntity tile = world.getTileEntity(pos);
            require(tile instanceof TileResourcefulNest && tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", 10).tagCount() == 0
                    && ((TileResourcefulNest) tile).honeyLevel() == 0, "new nest tile missing or not empty");
            result = expected + " facing=" + state.getValue(BlockHorizontal.FACING);
        }
        record(source + " level=" + enchantmentLevel(tool) + " roll=" + (harvest ? Integer.toString(roll) : "none")
                + " -> " + result + " drops=" + actual);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void atBreak(BlockEvent.BreakEvent event) {
        Trial trial = active;
        if (trial != null && trial.cancel && event.getWorld() == trial.world && event.getPos().equals(trial.pos)
                && event.getPlayer() == trial.player) {
            trial.cancelCalled = true;
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void atDrops(BlockEvent.HarvestDropsEvent event) {
        Trial trial = active;
        if (trial == null || event.getWorld() != trial.world || !event.getPos().equals(trial.pos)) return;
        require(event.getState() == trial.source && event.getHarvester() == trial.player && trial.world.isAirBlock(trial.pos)
                && trial.drops == null && event.getDropChance() == 1.0F, "unexpected drop ordering, state or harvester");
        trial.drops = event.getDrops().stream().map(HiveBreakProbe::describe).sorted().collect(Collectors.toList());
        trial.world.rand.setSeed(trial.seed);
    }

    private static final class Trial {
        final WorldServer world;
        final EntityPlayerMP player;
        final BlockPos pos;
        final IBlockState source;
        final long seed;
        List<String> drops;
        boolean cancel;
        boolean cancelCalled;

        Trial(WorldServer world, EntityPlayerMP player, BlockPos pos, IBlockState source, int roll, EnumFacing direction) {
            this.world = world;
            this.player = player;
            this.pos = pos;
            this.source = source;
            long s = 0;
            Random random = new Random();
            do {
                random.setSeed(s++);
            } while (random.nextInt(100) != roll || direction != null && EnumFacing.Plane.HORIZONTAL.random(random) != direction);
            this.seed = s - 1;
        }
    }

    private int enchantmentLevel(ItemStack stack) {
        return EnchantmentHelper.getEnchantmentLevel(enchantment, stack);
    }

    private int stored(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem() != Items.ENCHANTED_BOOK) return 0;
        NBTTagList list = ItemEnchantedBook.getEnchantments(stack);
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound data = list.getCompoundTagAt(i);
            if (Enchantment.getEnchantmentByID(data.getShort("id")) == enchantment) return data.getShort("lvl");
        }
        return 0;
    }

    private ItemStack enchanted(Item item, int level) {
        ItemStack stack = new ItemStack(item);
        stack.addEnchantment(enchantment, level);
        return stack;
    }

    private static ContainerRepair anvil(EntityPlayerMP player, BlockPos pos, ItemStack left, ItemStack right) {
        ContainerRepair menu = new ContainerRepair(player.inventory, player.world, pos, player);
        menu.getSlot(0).putStack(left.copy());
        menu.getSlot(1).putStack(right.copy());
        return menu;
    }

    private static Block ffd(String name) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", name);
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block != null && id.equals(block.getRegistryName()), "missing FFD block " + id);
        return block;
    }

    private static String describe(ItemStack stack) {
        return stack.getItem().getRegistryName() + "@" + stack.getMetadata() + " x" + stack.getCount();
    }

    private void verifyRuntime() {
        String java = System.getProperty("java.version");
        String forge = loaded("forge").getVersion();
        if (Boolean.getBoolean("rb.hiveBreakCleanroom065")) {
            String cleanroom = loaded("cleanroom").getVersion();
            require("0.6.5-alpha".equals(cleanroom) && "14.23.5.2864".equals(forge) && "25.0.3".equals(java),
                    "expected Cleanroom 0.6.5-alpha, Forge compatibility 2864 and Java 25.0.3");
            record("runtime cleanroom=" + cleanroom + ", forge=" + forge + ", java=" + java);
        } else {
            require("1.8".equals(System.getProperty("java.specification.version")) && "14.23.5.2859".equals(forge)
                    && !Loader.isModLoaded("cleanroom"), "expected stock Forge 2859 and Java 8");
            record("runtime forge=" + forge + ", java=" + java);
        }
    }

    private void verifyJar(String id, String name) throws IOException {
        ModContainer mod = loaded(id);
        Path jar = mod.getSource().toPath().toRealPath();
        require(jar.equals(profile.resolve("mods").resolve(name).toRealPath()), "not the staged JAR for " + id);
        record("loaded " + id + " " + mod.getVersion() + "=" + jar);
    }

    private static ModContainer loaded(String id) {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null, "missing mod " + id);
        return mod;
    }

    private void record(String line) {
        report.add(line);
        LOG.info(line);
    }

    private void fail(Throwable error) {
        LOG.error("FAIL RB112 HIVE BREAK RELEASE", error);
        finished = true;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
