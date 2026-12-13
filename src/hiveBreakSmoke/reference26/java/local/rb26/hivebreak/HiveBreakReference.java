package local.rb26.hivebreak;

import com.teamresourceful.resourcefulbees.common.blockentities.TieredBeehiveBlockEntity;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(HiveBreakReference.ID)
public final class HiveBreakReference {
    static final String ID = "rb26_hive_break_probe";
    private static final String TEST = "hive_break";
    private static final Identifier TEST_ID = Identifier.fromNamespaceAndPath(ID, TEST);
    private static final Identifier ENCHANTMENT = rb("hive_break");
    private static final List<String> lines = new ArrayList<>();
    private static Path profile;
    private static Trial active;
    private static CommandDrops commandDrops;

    public HiveBreakReference(IEventBus modBus) {
        var functions = DeferredRegister.create(Registries.TEST_FUNCTION, ID);
        functions.register(TEST, () -> HiveBreakReference::test);
        functions.register(modBus);
        modBus.addListener(this::registerTest);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, HiveBreakReference::atDrops);
    }

    private void registerTest(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(Identifier.fromNamespaceAndPath(ID, "empty"),
                new TestEnvironmentDefinition.AllOf(List.of()));
        event.registerTest(TEST_ID, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, TEST_ID),
                new TestData<>(environment, Identifier.withDefaultNamespace("empty"), 100, 0, true)));
    }

    public static void run(Path game) throws Exception {
        profile = game;
        var storage = LevelStorageSource.createDefault(game.resolve("test-worlds")).createAccess("hive-break-reference");
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(TEST_ID.toString()), false, 1))
                .getRunningThread().join();
    }

    private static void test(GameTestHelper helper) {
        var world = helper.getLevel();
        require(!world.getServer().isDedicatedServer() && !world.getServer().isPublished(), "not isolated");
        var registry = world.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var holder = registry.getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, ENCHANTMENT));
        var enchantment = holder.value();
        require(enchantment.getMinLevel() == 1 && enchantment.getMaxLevel() == 10 && enchantment.getWeight() == 2
                && enchantment.getAnvilCost() == 4 && enchantment.matchingSlot(EquipmentSlot.MAINHAND)
                && !enchantment.matchingSlot(EquipmentSlot.OFFHAND)
                && enchantment.description().getContents().toString().contains("enchantment.resourcefulbees.hive_break"),
                "registered enchantment definition mismatch");
        for (int n = 1; n <= 10; n++) {
            require(enchantment.getMinCost(n) == 15 + 10 * (n - 1) && enchantment.getMaxCost(n) == 65 + 10 * (n - 1),
                    "wrong cost at level " + n);
        }
        for (Item item : List.of(Items.DIAMOND_AXE, Items.DIAMOND_PICKAXE, Items.DIAMOND_SHOVEL, Items.DIAMOND_HOE, Items.SHEARS,
                Items.WOODEN_PICKAXE, Items.NETHERITE_PICKAXE)) {
            var stack = new ItemStack(item);
            require(enchantment.canEnchant(stack) && enchantment.isPrimaryItem(stack), "eligible item rejected: " + item);
        }
        for (Item item : List.of(Items.DIAMOND_SWORD, Items.DIAMOND_HELMET, Items.FISHING_ROD, Items.BOW, Items.BOOK, Items.ENCHANTED_BOOK)) {
            var stack = new ItemStack(item);
            require(!enchantment.canEnchant(stack) && !enchantment.isPrimaryItem(stack), "ineligible item accepted: " + item);
        }
        for (var key : List.of(Enchantments.SILK_TOUCH, Enchantments.FORTUNE)) {
            var other = registry.getOrThrow(key);
            require(!Enchantment.areCompatible(holder, other) && !Enchantment.areCompatible(other, holder), "missing conflict: " + key);
        }
        require(Enchantment.areCompatible(holder, registry.getOrThrow(Enchantments.EFFICIENCY)), "Efficiency should be compatible");
        for (var tag : List.of(EnchantmentTags.IN_ENCHANTING_TABLE, EnchantmentTags.TRADEABLE,
                EnchantmentTags.ON_RANDOM_LOOT, EnchantmentTags.ON_TRADED_EQUIPMENT)) {
            require(!holder.is(tag), "unexpected acquisition tag: " + tag);
        }
        require(EnchantmentHelper.getAvailableEnchantmentResults(30, new ItemStack(Items.DIAMOND_PICKAXE),
                registry.getOrThrow(EnchantmentTags.IN_ENCHANTING_TABLE).stream()).stream().noneMatch(e -> e.enchantment().is(holder)),
                "table can offer Hive Break");
        var displayContext = SlotDisplayContext.fromLevel(world);
        long bookRecipes = world.getServer().getRecipeManager().getRecipes().stream().flatMap(h -> h.value().display().stream())
                .map(display -> display.result().resolveForFirstStack(displayContext)).filter(s -> stored(s, holder) > 0).count();
        require(bookRecipes == 0, "unexpected recipe producing Hive Break books");
        record("registry I-X, weight=2, costs=15/65+10 per level, anvil=4, mainhand; mining tools including hoes/shears;"
                + " rejects sword/armor/rod/bow; excludes Fortune/Silk Touch; absent from default table, trade and loot tags; explicit book recipe displays=0");

        var player = FakePlayerFactory.getMinecraft(world);
        player.setGameMode(GameType.SURVIVAL);
        var mainTab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(rb("main_tab"));
        require(mainTab != null, "missing original creative tab");
        mainTab.buildContents(new CreativeModeTab.ItemDisplayParameters(world.enabledFeatures(), true, world.registryAccess()));
        var books = mainTab.getDisplayItems().stream().filter(s -> stored(s, holder) > 0).toList();
        require(books.stream().mapToInt(s -> stored(s, holder)).boxed().toList().equals(IntStream.rangeClosed(1, 10).boxed().toList()),
                "expected ten book stacks in level order, got " + books);
        for (var book : books) {
            int n = stored(book, holder);
            require(book.is(Items.ENCHANTED_BOOK) && book.getCount() == 1 && book.getEnchantments().isEmpty(), "not a stored book");
            var menu = anvil(player, new ItemStack(Items.DIAMOND_PICKAXE), book);
            require(menu.getSlot(2).getItem().getEnchantmentLevel(holder) == n && menu.getCost() == 2 * n,
                    "anvil did not apply the original level and cost: " + n);
        }
        var tenth = books.getLast();
        for (Item item : List.of(Items.SHEARS, Items.DIAMOND_HOE, Items.DIAMOND_AXE, Items.DIAMOND_SHOVEL)) {
            require(anvil(player, new ItemStack(item), tenth).getSlot(2).getItem().getEnchantmentLevel(holder) == 10,
                    "anvil rejected supported item: " + item);
        }
        require(anvil(player, new ItemStack(Items.DIAMOND_SWORD), tenth).getSlot(2).getItem().isEmpty(), "book applied to sword");
        for (var key : List.of(Enchantments.SILK_TOUCH, Enchantments.FORTUNE)) {
            var incompatible = new ItemStack(Items.DIAMOND_PICKAXE);
            incompatible.enchant(registry.getOrThrow(key), 1);
            require(anvil(player, incompatible, tenth).getSlot(2).getItem().isEmpty(), "book bypassed conflict: " + key);
        }
        BlockPos pos = helper.absolutePos(new BlockPos(2, 2, 2));
        var anvilPos = pos.offset(2, 0, 0);
        world.setBlockAndUpdate(anvilPos, Blocks.ANVIL.defaultBlockState());
        var transaction = new AnvilMenu(0, player.getInventory(), ContainerLevelAccess.create(world, anvilPos));
        transaction.getSlot(0).set(new ItemStack(Items.DIAMOND_PICKAXE));
        transaction.getSlot(1).set(tenth.copy());
        player.giveExperienceLevels(30);
        int before = player.experienceLevel;
        transaction.clicked(2, 0, ContainerInput.PICKUP, player);
        var tenthTool = transaction.getCarried().copy();
        require(tenthTool.getEnchantmentLevel(holder) == 10 && player.experienceLevel == before - 20
                && transaction.getSlot(0).getItem().isEmpty() && transaction.getSlot(1).getItem().isEmpty(), "survival anvil transaction mismatch");
        require(anvil(player, tenthTool, tenth).getSlot(2).getItem().getEnchantmentLevel(holder) == 10, "anvil exceeded X");
        record("original main_tab actual display: ten distinct stored enchanted books I-X; anvil applies each at 2*level;"
                + " accepts axe/shovel/hoe/shears, rejects sword/Fortune/Silk Touch, X pickup consumes inputs and deducts 20 levels, caps at X");

        world.setBlockAndUpdate(pos.below(), Blocks.END_STONE.defaultBlockState());
        var axe = enchanted(Items.DIAMOND_AXE, holder, 10);
        var shovel = enchanted(Items.DIAMOND_SHOVEL, holder, 10);
        // 16 exact modern source blocks; no ordinary logs/planks, prismarine variants or chorus plants.
        for (var part : List.of("acacia", "birch", "dark_oak", "jungle", "oak", "spruce")) {
            Block log = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace("stripped_" + part + "_log"));
            checkBreak(world, player, pos, log, part, axe, 10, 9, log.asItem());
        }
        checkBreak(world, player, pos, Blocks.CRIMSON_STEM, "crimson", axe, 10, 9, Items.CRIMSON_STEM);
        checkBreak(world, player, pos, Blocks.WARPED_STEM, "warped", axe, 10, 9, Items.WARPED_STEM);
        checkBreak(world, player, pos, Blocks.CRIMSON_NYLIUM, "crimson_nylium", tenthTool, 10, 9, Items.NETHERRACK);
        checkBreak(world, player, pos, Blocks.WARPED_NYLIUM, "warped_nylium", tenthTool, 10, 9, Items.NETHERRACK);
        checkBreak(world, player, pos, Blocks.NETHERRACK, "netherrack", tenthTool, 10, 9, Items.NETHERRACK);
        checkBreak(world, player, pos, Blocks.GRASS_BLOCK, "grass", shovel, 10, 9, Items.DIRT);
        checkBreak(world, player, pos, Blocks.PRISMARINE, "prismarine", tenthTool, 10, 9, Items.PRISMARINE);
        checkBreak(world, player, pos, Blocks.CHORUS_FLOWER, "chorus", tenthTool, 10, 9, Items.CHORUS_FLOWER);
        checkBreak(world, player, pos, Blocks.RED_MUSHROOM_BLOCK, "red_mushroom", axe, 10, 9, null);
        checkBreak(world, player, pos, Blocks.BROWN_MUSHROOM_BLOCK, "brown_mushroom", axe, 10, 9, null);
        checkBreak(world, player, pos, Blocks.NETHERRACK, "netherrack", enchanted(Items.DIAMOND_PICKAXE, holder, 1), 1, 0, Items.NETHERRACK);
        checkBreak(world, player, pos, Blocks.NETHERRACK, null, enchanted(Items.DIAMOND_PICKAXE, holder, 1), 1, 1, Items.NETHERRACK);
        checkBreak(world, player, pos, Blocks.NETHERRACK, null, tenthTool, 10, 10, Items.NETHERRACK);
        checkBreak(world, player, pos, Blocks.NETHERRACK, null, new ItemStack(Items.DIAMOND_PICKAXE), 0, 0, Items.NETHERRACK);
        checkBreak(world, player, pos, Blocks.STONE, null, tenthTool, 10, 0, Items.COBBLESTONE);
        checkBreak(world, player, pos, Blocks.OAK_LOG, null, axe, 10, 0, Items.OAK_LOG);
        checkBreak(world, player, pos, Blocks.PRISMARINE_BRICKS, null, tenthTool, 10, 0, Items.PRISMARINE_BRICKS);
        checkBreak(world, player, pos, Blocks.DARK_PRISMARINE, null, tenthTool, 10, 0, Items.DARK_PRISMARINE);
        checkBreak(world, player, pos, Blocks.STRIPPED_OAK_WOOD, null, axe, 10, 0, Items.STRIPPED_OAK_WOOD);
        checkBreak(world, player, pos, Blocks.STRIPPED_CRIMSON_STEM, null, axe, 10, 0, Items.STRIPPED_CRIMSON_STEM);
        checkBreak(world, player, pos, Blocks.MUSHROOM_STEM, null, axe, 10, 0, null);
        var worn = tenthTool.copy();
        worn.setDamageValue(worn.getMaxDamage() - 1);
        checkBreak(world, player, pos, Blocks.NETHERRACK, "netherrack", worn, 10, 0, Items.NETHERRACK);
        require(player.getMainHandItem().isEmpty(), "last-use tool did not break");
        player.setItemInHand(InteractionHand.OFF_HAND, tenthTool.copy());
        checkBreak(world, player, pos, Blocks.NETHERRACK, null, new ItemStack(Items.DIAMOND_PICKAXE), 0, 0, Items.NETHERRACK);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        record("last-durability mainhand pick produces a nest and breaks; enchanted offhand alone cannot trigger");
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            checkBreak(world, player, pos, Blocks.NETHERRACK, "netherrack", tenthTool, 10, 9, Items.NETHERRACK, direction);
        }
        player.setGameMode(GameType.CREATIVE);
        checkWithoutHarvest(world, player, pos, Blocks.NETHERRACK, tenthTool);
        player.setGameMode(GameType.SURVIVAL);
        checkWithoutHarvest(world, player, pos, Blocks.PRISMARINE, enchanted(Items.SHEARS, holder, 10));
        record("creative and incorrect-tool breaks remove the block without drops or a replacement");
        var rule = world.getGameRules().get(GameRules.BLOCK_DROPS);
        world.getGameRules().set(GameRules.BLOCK_DROPS, false, world.getServer());
        try {
            checkBreak(world, player, pos, Blocks.NETHERRACK, "netherrack", tenthTool, 10, 0, Items.AIR);
        } finally {
            world.getGameRules().set(GameRules.BLOCK_DROPS, rule, world.getServer());
        }
        record("disabled block drops still permits the nest, without an item entity");
        checkNonPlayerCommands(world, pos);
        checkExplicitDropApi(world, pos, tenthTool);
        record("PASS RB26 HIVE BREAK NON-PLAYER BOUNDARY");
        record("PASS RB26 HIVE BREAK");
        try {
            Files.write(profile.resolve("hive-break-result.txt"), lines);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        helper.succeed();
    }

    private static void checkBreak(ServerLevel level, ServerPlayer player, BlockPos pos, Block source, String target,
                                   ItemStack tool, int enchantmentLevel, int roll, Item expectedDrop) {
        checkBreak(level, player, pos, source, target, tool, enchantmentLevel, roll, expectedDrop, null);
    }

    private static void checkBreak(ServerLevel level, ServerPlayer player, BlockPos pos, Block source, String target,
                                   ItemStack tool, int enchantmentLevel, int roll, Item expectedDrop, Direction direction) {
        var box = new AABB(pos).inflate(2);
        level.getEntitiesOfClass(ItemEntity.class, box).forEach(ItemEntity::discard);
        BlockState state = source.defaultBlockState();
        level.setBlockAndUpdate(pos, state);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool.copy());
        var trial = new Trial(level, player, pos, state, enchantmentLevel, roll, direction);
        active = trial;
        try {
            require(player.gameMode.destroyBlock(pos), "survival break failed: " + source);
        } finally {
            active = null;
        }
        checkResult(level, pos, source, target, enchantmentLevel, roll, expectedDrop, trial);
    }

    private static void checkWithoutHarvest(ServerLevel level, ServerPlayer player, BlockPos pos, Block source, ItemStack tool) {
        var box = new AABB(pos).inflate(2);
        level.getEntitiesOfClass(ItemEntity.class, box).forEach(ItemEntity::discard);
        var state = source.defaultBlockState();
        level.setBlockAndUpdate(pos, state);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool.copy());
        var trial = new Trial(level, player, pos, state, 10, 0, null);
        active = trial;
        try {
            require(player.gameMode.destroyBlock(pos), "no-harvest case failed to break: " + source);
        } finally {
            active = null;
        }
        require(trial.drops == null && level.isEmptyBlock(pos) && level.getEntitiesOfClass(ItemEntity.class, box).isEmpty(),
                "unexpected harvest: " + source);
    }

    private static void checkNonPlayerCommands(ServerLevel level, BlockPos pos) {
        var server = level.getServer();
        var sender = server.createCommandSourceStack().withLevel(level);
        require(sender.getEntity() == null, "expected an entityless command source");
        String source = coordinates(pos);
        String mine = "loot spawn " + coordinates(pos.above()) + " mine " + source + " minecraft:diamond_pickaxe";
        var box = new AABB(pos).inflate(2);
        var netherrack = Blocks.NETHERRACK.defaultBlockState();
        var watch = new CommandDrops(level, pos);
        commandDrops = watch;
        try {
            level.getEntitiesOfClass(ItemEntity.class, box).forEach(ItemEntity::discard);
            level.setBlockAndUpdate(pos, netherrack);
            server.getCommands().performPrefixedCommand(sender, mine + "[minecraft:enchantments={\"resourcefulbees:hive_break\":10}]");
            require(watch.count == 0 && level.getBlockState(pos) == netherrack
                            && spawned(level, box).equals(List.of("minecraft:netherrack x1")),
                    "entityless /loot mine was not a plain netherrack loot query");
            record("entityless /loot spawn ... mine ... Hive Break X: netherrack x1, source intact, 0 BlockDropsEvents");

            var stone = Blocks.STONE.defaultBlockState();
            level.setBlockAndUpdate(pos, stone);
            level.getEntitiesOfClass(ItemEntity.class, box).forEach(ItemEntity::discard);
            server.getCommands().performPrefixedCommand(sender, mine);
            require(spawned(level, box).equals(List.of("minecraft:cobblestone x1")), "plain pick /loot control");
            level.getEntitiesOfClass(ItemEntity.class, box).forEach(ItemEntity::discard);
            server.getCommands().performPrefixedCommand(sender, mine + "[minecraft:enchantments={\"minecraft:silk_touch\":1}]");
            require(watch.count == 0 && level.getBlockState(pos) == stone
                            && spawned(level, box).equals(List.of("minecraft:stone x1")), "Silk Touch /loot control");
            record("entityless /loot tool control: plain pick gives cobblestone; Silk Touch gives stone");

            level.getEntitiesOfClass(ItemEntity.class, box).forEach(ItemEntity::discard);
            level.setBlockAndUpdate(pos, netherrack);
            server.getCommands().performPrefixedCommand(sender, "setblock " + source + " minecraft:air destroy");
            require(watch.count == 1 && watch.stateAtDrops == netherrack && watch.event.getState() == netherrack
                            && watch.event.getBreaker() == null && watch.event.getTool().isEmpty()
                            && level.isEmptyBlock(pos) && spawned(level, box).equals(List.of("minecraft:netherrack x1")),
                    "entityless /setblock destroy did not dispatch one empty-tool drop before removal");
            record("entityless /setblock ... air destroy: netherrack x1, air, 1 BlockDropsEvent before removal, breaker=null tool=empty");
        } finally {
            commandDrops = null;
        }
    }

    private static List<String> spawned(ServerLevel level, AABB box) {
        return level.getEntitiesOfClass(ItemEntity.class, box).stream().map(e -> describe(e.getItem())).sorted().toList();
    }

    private static String coordinates(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private static final class CommandDrops {
        final ServerLevel level;
        final BlockPos pos;
        int count;
        BlockDropsEvent event;
        BlockState stateAtDrops;

        CommandDrops(ServerLevel level, BlockPos pos) {
            this.level = level;
            this.pos = pos;
        }
    }

    private static void checkExplicitDropApi(ServerLevel level, BlockPos pos, ItemStack tool) {
        var source = Blocks.NETHERRACK;
        var state = source.defaultBlockState();
        level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(2)).forEach(ItemEntity::discard);
        level.setBlockAndUpdate(pos, state);
        require(level.removeBlock(pos, false), "could not remove scripted source");
        var trial = new Trial(level, null, pos, state, 10, 0, null);
        active = trial;
        try {
            Block.dropResources(state, level, pos, null, null, tool.copy());
        } finally {
            active = null;
        }
        checkResult(level, pos, source, "netherrack", 10, 0, Items.NETHERRACK, trial);
        record("API-only control: fixture removes source, then Block.dropResources with null breaker and Hive Break X makes a nest at roll 0");
    }

    private static void checkResult(ServerLevel level, BlockPos pos, Block source, String target, int enchantmentLevel,
                                    int roll, Item expectedDrop, Trial trial) {
        require(trial.drops != null, "did not observe actual BlockDropsEvent: " + source);
        var box = new AABB(pos).inflate(2);
        var spawned = spawned(level, box);
        require(spawned.equals(trial.drops), "original loot changed: expected " + trial.drops + " got " + spawned);
        if (expectedDrop == Items.AIR) require(spawned.isEmpty(), "found a drop while the gamerule was off");
        else if (expectedDrop != null) require(spawned.contains(describe(new ItemStack(expectedDrop))), "missing ordinary drop: " + expectedDrop);
        BlockState result = level.getBlockState(pos);
        String facing = "none";
        if (target == null) {
            require(result.isAir(), "unexpected replacement: " + result);
        } else {
            require(BuiltInRegistries.BLOCK.getKey(result.getBlock()).equals(rb("nest/" + target + "/1")), "wrong replacement: " + result);
            var rng = RandomSource.create(trial.seed);
            require(rng.nextInt(100) == roll, "invalid roll seed");
            require(result.getValue(HorizontalDirectionalBlock.FACING) == Direction.Plane.HORIZONTAL.getRandomDirection(rng),
                    "unexpected horizontal direction: " + result);
            facing = result.getValue(HorizontalDirectionalBlock.FACING).toString();
            require(level.getBlockEntity(pos) instanceof TieredBeehiveBlockEntity nest && !nest.hasBees(), "new nest is not empty");
        }
        record(BuiltInRegistries.BLOCK.getKey(source) + " level=" + enchantmentLevel + " roll=" + roll + " -> "
                + (target == null ? "air" : "nest/" + target + "/1 facing=" + facing) + " drops=" + spawned);
    }

    private static void atDrops(BlockDropsEvent event) {
        var watch = commandDrops;
        if (watch != null && event.getLevel() == watch.level && event.getPos().equals(watch.pos)) {
            watch.count++;
            watch.event = event;
            watch.stateAtDrops = watch.level.getBlockState(watch.pos);
        }
        Trial trial = active;
        if (trial == null || event.getLevel() != trial.level || !event.getPos().equals(trial.pos)) return;
        var holder = trial.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(ResourceKey.create(Registries.ENCHANTMENT, ENCHANTMENT));
        require(event.getState() == trial.state && trial.level.isEmptyBlock(trial.pos) && trial.drops == null
                && event.getBreaker() == trial.breaker
                && event.getTool().getEnchantmentLevel(holder) == trial.enchantmentLevel, "unexpected drop event tool/state/order");
        trial.drops = event.getDrops().stream().map(e -> describe(e.getItem())).sorted().toList();
        // Test only: the upstream listener draws from the actual world's RandomSource.
        trial.level.getRandom().setSeed(trial.seed);
    }

    private static final class Trial {
        final ServerLevel level;
        final Entity breaker;
        final BlockPos pos;
        final BlockState state;
        final int enchantmentLevel;
        final long seed;
        List<String> drops;

        Trial(ServerLevel level, Entity breaker, BlockPos pos, BlockState state, int enchantmentLevel, int roll, Direction direction) {
            this.level = level;
            this.breaker = breaker;
            this.pos = pos;
            this.state = state;
            this.enchantmentLevel = enchantmentLevel;
            long s = 0;
            RandomSource rng = RandomSource.create();
            do {
                rng.setSeed(s++);
            } while (rng.nextInt(100) != roll || direction != null && Direction.Plane.HORIZONTAL.getRandomDirection(rng) != direction);
            this.seed = s - 1;
        }
    }

    private static AnvilMenu anvil(ServerPlayer player, ItemStack item, ItemStack book) {
        var menu = new AnvilMenu(0, player.getInventory());
        menu.getSlot(0).set(item.copy());
        menu.getSlot(1).set(book.copy());
        return menu;
    }

    private static ItemStack enchanted(Item item, Holder<Enchantment> enchantment, int n) {
        var stack = new ItemStack(item);
        stack.enchant(enchantment, n);
        return stack;
    }

    private static int stored(ItemStack stack, Holder<Enchantment> enchantment) {
        return stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY).getLevel(enchantment);
    }

    private static String describe(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()) + " x" + stack.getCount();
    }

    private static Identifier rb(String path) {
        return Identifier.fromNamespaceAndPath("resourcefulbees", path);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException(reason);
    }

    private static void record(String line) {
        lines.add(line);
        System.out.println("[RB26 HIVE BREAK] " + line);
    }
}
