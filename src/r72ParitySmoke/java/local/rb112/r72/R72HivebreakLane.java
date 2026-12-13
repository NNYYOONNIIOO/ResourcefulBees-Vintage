package local.rb112.r72;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.enchantment.HiveBreakEnchantment;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/** Native Forge witness for FFD source selection, failed-roll ordering and last-use tool capture. */
public final class R72HivebreakLane {
    private static final int ENCHANTMENT_LEVEL = 1;
    private static final int CONTROL_ROLL = 0;
    private static final int FAILED_ROLL = 99;
    private static final Field RANDOM_SEED;
    private static final Field RANDOM_HAVE_GAUSSIAN;
    private static final Field RANDOM_NEXT_GAUSSIAN;

    static {
        try {
            RANDOM_SEED = Random.class.getDeclaredField("seed");
            RANDOM_HAVE_GAUSSIAN = Random.class.getDeclaredField("haveNextNextGaussian");
            RANDOM_NEXT_GAUSSIAN = Random.class.getDeclaredField("nextNextGaussian");
            RANDOM_SEED.setAccessible(true);
            RANDOM_HAVE_GAUSSIAN.setAccessible(true);
            RANDOM_NEXT_GAUSSIAN.setAccessible(true);
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private final WorldServer world;
    private final BlockPos site;
    private final FakePlayer actor;
    private final Enchantment enchantment;
    private final Block stem;
    private final Block hyphae;
    private final List<Trial> trials = new ArrayList<>();
    private final JsonObject proof = new JsonObject();
    private Trial active;
    private boolean listening;
    private boolean complete;
    private int startTick;
    private int endTick;

    public R72HivebreakLane(WorldServer world, EntityPlayerMP player, BlockPos site) {
        require(world != null && !world.isRemote && world.isCallingFromMinecraftThread()
                        && player != null && player.world == world,
                "Expected the coordinator's live server world and player");
        this.world = world;
        require(site != null, "Expected the prepared native Hive Break site");
        this.site = site.toImmutable();
        for (int dx = -6; dx <= 6; dx++) for (int dz = -6; dz <= 6; dz++) {
            BlockPos floor = site.add(dx, -1, dz);
            require(world.isBlockLoaded(floor) && world.getBlockState(floor).getBlock() == Blocks.STONE,
                    "Hive Break lane requires the supplied +/-6 stone platform: " + floor);
        }
        actor = createActor(world);
        enchantment = ForgeRegistries.ENCHANTMENTS.getValue(HiveBreakEnchantment.ID);
        stem = block("warped_stem");
        hyphae = block("warped_hyphae");
        require(enchantment instanceof HiveBreakEnchantment && enchantment.getMaxLevel() == 10,
                "Hive Break registry entry is missing or has the wrong maximum level");
        register();
    }

    private static FakePlayer createActor(WorldServer world) {
        RandomState before = RandomState.capture(world.rand);
        try {
            // EntityPlayerMP spawn placement can draw from the shared world RNG.
            FakePlayer actor = new FakePlayer(world, new GameProfile(new UUID(0L, 72008L), "[R72HiveBreak]"));
            new NetHandlerPlayServer(world.getMinecraftServer(), new NetworkManager(EnumPacketDirection.SERVERBOUND), actor) {
                @Override public void sendPacket(Packet<?> packet) {} // Native Forge break hooks need a connection, not a real client.
            };
            actor.interactionManager.initializeGameType(GameType.SURVIVAL);
            return actor;
        } finally {
            before.restore(world.rand);
        }
    }

    private static Block block(String path) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", path);
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block != null && id.equals(block.getRegistryName()), "Missing pinned FFD block " + id);
        return block;
    }

    private void register() {
        ModContainer previous = Loader.instance().activeModContainer();
        ModContainer owner = Loader.instance().getIndexedModList().get(R72Probe.ID);
        require(owner != null, "R72 probe mod container is not registered");
        try {
            Loader.instance().setActiveModContainer(owner);
            MinecraftForge.EVENT_BUS.register(this);
            listening = true;
        } finally {
            Loader.instance().setActiveModContainer(previous);
        }
    }

    private void unregister() {
        if (listening) {
            MinecraftForge.EVENT_BUS.unregister(this);
            listening = false;
        }
    }

    public void tick(int offset) {
        require(offset >= 1 && offset <= 400, "Unexpected native lane offset " + offset);
        if (offset == 1) {
            // The shared coordinator starts its clock before the first lane tick.
            startTick = (int) world.getTotalWorldTime() - 1;
            try {
                runCase("mapped_stem_success", stem, true, CONTROL_ROLL, site.add(-2, 0, 0));
                runCase("unmapped_hyphae_success", hyphae, false, CONTROL_ROLL, site);
                runCase("mapped_stem_failed_roll", stem, true, FAILED_ROLL, site.add(2, 0, 0));
            } finally {
                unregister();
            }
        }
        if (offset == 400) {
            endTick = (int) world.getTotalWorldTime();
            require(startTick > 0 && endTick - startTick == 400, "Hive Break lane did not span 400 native world ticks");
            JsonArray rows = new JsonArray();
            for (Trial trial : trials) {
                finishAt400(trial);
                rows.add(trial.row);
            }
            proof.addProperty("schema", "r72-hivebreak-lane/v1");
            proof.addProperty("startWorldTick", startTick);
            proof.addProperty("endWorldTick", endTick);
            proof.addProperty("probeWorldTick", (int) world.getTotalWorldTime());
            proof.addProperty("siteX", site.getX());
            proof.addProperty("siteY", site.getY());
            proof.addProperty("siteZ", site.getZ());
            proof.add("trials", rows);
            complete = true;
        }
    }

    private void runCase(String name, Block source, boolean mapped, int roll, BlockPos pos) {
        Random prior = world.rand;
        RandomState beforeRandom = RandomState.capture(prior);
        Trial trial = new Trial(name, pos, source.getDefaultState(), mapped, roll);
        Set<Entity> beforeEntities = Collections.newSetFromMap(new IdentityHashMap<Entity, Boolean>());
        try {
            require(world.isBlockLoaded(pos) && world.isAirBlock(pos) && world.getBlockState(pos.down()).getBlock() == Blocks.STONE,
                    "Hive Break fixture position must be clear over stone: " + pos);
            require(world.setBlockState(pos, trial.sourceState, 3), "Could not place FFD source " + source.getRegistryName());
            require(world.getTileEntity(pos) == null, "FFD source unexpectedly created a tile entity");
            ItemStack axe = new ItemStack(Items.DIAMOND_AXE);
            axe.addEnchantment(enchantment, ENCHANTMENT_LEVEL);
            // Forge 2859 breaks a tool at damage > maxDamage; one more use depletes this stack.
            axe.setItemDamage(axe.getMaxDamage());
            trial.maxDamage = axe.getMaxDamage();
            actor.setPosition(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 2.5D);
            actor.setHeldItem(EnumHand.MAIN_HAND, axe);
            beforeEntities.addAll(world.loadedEntityList);
            // World.rand is final in stock Forge. Install a fresh seeded state without swapping the field.
            RandomState.capture(new Random(82L)).restore(prior);
            active = trial;
            trial.harvested = actor.interactionManager.tryHarvestBlock(pos);
            trial.toolEmptyAfter = actor.getHeldItemMainhand().isEmpty();
            trial.toolDamageAfter = axe.getItemDamage();
            trial.finalState = world.getBlockState(pos);
            trial.finalBlock = id(trial.finalState.getBlock());
            trial.finalTile = world.getTileEntity(pos);
            for (Entity entity : world.loadedEntityList) {
                if (!beforeEntities.contains(entity)) {
                    require(entity instanceof EntityItem && !entity.isDead, "Unexpected entity spawned by FFD harvest: " + entity);
                    trial.spawnedDrops.add((EntityItem) entity);
                }
            }
            require(trial.breakEvent && trial.captureToolEvent && trial.destroyEvent && trial.harvestEvent && trial.lowestEvent,
                    name + " missed a required native Forge harvest event");
            require(trial.harvested && trial.toolEmptyAfter && trial.toolDamageAfter == 0,
                    name + " did not remove its source with the depleted main-hand axe");
            require(trial.randomStateMatched && trial.randomRestored && trial.observedRandomDraws == trial.expectedRandomDraws,
                    name + " production RNG draws differed from the source/order contract");
            List<String> ordinaryDrop = Collections.singletonList(id(source) + " x1 @0");
            require(ordinaryDrop.equals(trial.eventDrops) && ordinaryDrop.equals(trial.dropsAfterHandler)
                            && ordinaryDrop.equals(entityItems(trial.spawnedDrops)),
                    name + " did not retain exactly one ordinary FFD source drop");
            if (mapped && roll < ENCHANTMENT_LEVEL) {
                require(trial.finalState.getBlock() == PortContent.nest(NestMaterial.WARPED, HiveTier.ONE)
                                && trial.finalTile instanceof TileResourcefulNest,
                        name + " did not convert to the tier-one warped nest with its tile");
                trial.facing = trial.finalState.getValue(BlockHorizontal.FACING).getName();
            } else {
                require(trial.finalState.getBlock() == Blocks.AIR && trial.finalTile == null,
                        name + " unexpectedly converted an unmapped or failed source");
            }
            trial.recordAfterBreak();
        } finally {
            try {
                // The success path records live stacks first; also clean up if a harvest assertion throws.
                if (active == trial) for (Entity entity : world.loadedEntityList) {
                    if (entity instanceof EntityItem && !beforeEntities.contains(entity)) entity.setDead();
                }
            } finally {
                active = null;
                beforeRandom.restore(prior);
            }
        }
        trial.recordCaseRandomRestoration(prior, beforeRandom);
        trial.recordItemCleanup();
        trials.add(trial);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public void onBreak(BlockEvent.BreakEvent event) {
        Trial trial = current(event.getWorld(), event.getPlayer(), event.getPos());
        if (trial == null) return;
        ItemStack tool = event.getPlayer().getHeldItemMainhand();
        require(!event.isCanceled() && event.getState().equals(trial.sourceState)
                        && tool.getItem() == Items.DIAMOND_AXE
                        && EnchantmentHelper.getEnchantmentLevel(enchantment, tool) == ENCHANTMENT_LEVEL
                        && tool.getItemDamage() == trial.maxDamage,
                trial.name + " break event did not capture the enchanted axe at its last durability point");
        trial.breakEvent = true;
        trial.toolLevelAtBreak = EnchantmentHelper.getEnchantmentLevel(enchantment, tool);
        trial.toolDamageAtBreak = tool.getItemDamage();
        trial.breakTool = id(tool.getItem());
        trial.breakWorldTick = (int) world.getTotalWorldTime();
        trial.order.add("break-highest");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void afterBreakCapture(BlockEvent.BreakEvent event) {
        Trial trial = current(event.getWorld(), event.getPlayer(), event.getPos());
        if (trial == null) return;
        require(trial.breakEvent && !trial.captureToolEvent && !event.isCanceled()
                        && event.getState().equals(trial.sourceState),
                trial.name + " did not pass the native BreakEvent tool-capture boundary");
        trial.captureToolEvent = true;
        trial.order.add("break-capture");
    }

    @SubscribeEvent
    public void onDestroyItem(PlayerDestroyItemEvent event) {
        if (event.getEntityPlayer() != actor) return;
        Trial trial = active;
        require(trial != null && trial.breakEvent && !trial.destroyEvent
                        && event.getHand() == EnumHand.MAIN_HAND
                        && event.getOriginal().getItem() == Items.DIAMOND_AXE
                        && event.getOriginal().getItemDamage() == trial.maxDamage
                        && EnchantmentHelper.getEnchantmentLevel(enchantment, event.getOriginal()) == ENCHANTMENT_LEVEL
                        && actor.getHeldItemMainhand().isEmpty()
                        && world.getBlockState(trial.pos).equals(trial.sourceState),
                "PlayerDestroyItemEvent did not occur after capture and before native removal");
        trial.destroyEvent = true;
        trial.destroyBeforeRemoval = true;
        trial.destroyOriginalDamage = event.getOriginal().getItemDamage();
        trial.destroyOriginalLevel = EnchantmentHelper.getEnchantmentLevel(enchantment, event.getOriginal());
        trial.destroyTool = id(event.getOriginal().getItem());
        trial.order.add("destroy-item");
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void beforeHiveBreak(BlockEvent.HarvestDropsEvent event) {
        Trial trial = current(event.getWorld(), event.getHarvester(), event.getPos());
        if (trial == null) return;
        require(trial.destroyEvent && !trial.harvestEvent && event.getState().equals(trial.sourceState)
                        && event.getDropChance() == 1.0F && event.getFortuneLevel() == 0 && !event.isSilkTouching()
                        && world.isAirBlock(trial.pos),
                trial.name + " did not reach ordinary survival drops after tool depletion and block removal");
        trial.harvestEvent = true;
        trial.dropChance = event.getDropChance();
        trial.fortuneLevel = event.getFortuneLevel();
        trial.silkTouching = event.isSilkTouching();
        trial.eventDrops = stacks(event.getDrops());
        trial.beforeHandlerRandom = RandomState.capture(world.rand);
        trial.controlSeed = seedFor(trial.roll);
        RandomState.capture(new Random(trial.controlSeed)).restore(world.rand);
        Random expected = new Random(trial.controlSeed);
        require(expected.nextInt(100) == trial.roll, "Broken Hive Break control seed");
        boolean convertsNow = trial.converts && trial.roll < ENCHANTMENT_LEVEL;
        if (convertsNow) trial.expectedFacing = EnumFacing.Plane.HORIZONTAL.random(expected).getName();
        trial.expectedRandomDraws = convertsNow ? 2 : 1;
        trial.order.add("drops-low");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void afterHiveBreak(BlockEvent.HarvestDropsEvent event) {
        Trial trial = current(event.getWorld(), event.getHarvester(), event.getPos());
        if (trial == null) return;
        require(trial.harvestEvent && !trial.lowestEvent, trial.name + " production drop listener ordering was not observed");
        trial.lowestEvent = true;
        trial.dropsAfterHandler = stacks(event.getDrops());
        RandomState actual = RandomState.capture(world.rand);
        Random expected = new Random(trial.controlSeed);
        expected.nextInt(100);
        if (actual.matches(expected)) trial.observedRandomDraws = 1;
        else {
            expected.nextInt(4);
            trial.observedRandomDraws = actual.matches(expected) ? 2 : -1;
        }
        trial.randomStateMatched = trial.observedRandomDraws == trial.expectedRandomDraws;
        trial.randomStateAfterHandler = actual;

        // Resume this case's loot stream as if the production listener had not been forced.
        Random natural = new Random(0L);
        trial.beforeHandlerRandom.restore(natural);
        trial.naturalRoll = natural.nextInt(100);
        trial.naturalRandomDraws = 1;
        if (trial.converts && trial.naturalRoll < ENCHANTMENT_LEVEL) {
            natural.nextInt(4);
            trial.naturalRandomDraws++;
        }
        trial.beforeHandlerRandom.restore(world.rand);
        world.rand.nextInt(100);
        if (trial.converts && trial.naturalRoll < ENCHANTMENT_LEVEL) world.rand.nextInt(4);
        trial.randomStateAfterRestore = RandomState.capture(world.rand);
        trial.randomRestored = trial.randomStateAfterRestore.matches(natural);
        IBlockState after = world.getBlockState(trial.pos);
        if (trial.converts && trial.roll < ENCHANTMENT_LEVEL) {
            require(after.getBlock() == PortContent.nest(NestMaterial.WARPED, HiveTier.ONE)
                            && after.getValue(BlockHorizontal.FACING).getName().equals(trial.expectedFacing),
                    trial.name + " replacement or facing did not follow the native roll/facing order");
            trial.facing = after.getValue(BlockHorizontal.FACING).getName();
        } else {
            require(after.getBlock() == Blocks.AIR,
                    trial.name + " unexpectedly replaced a failed or unmapped source");
        }
        trial.order.add("drops-lowest");
    }

    private Trial current(net.minecraft.world.World eventWorld, net.minecraft.entity.player.EntityPlayer eventPlayer, BlockPos pos) {
        if (eventWorld != world || eventPlayer != actor) return null;
        return active != null && active.pos.equals(pos) ? active : null;
    }

    private void finishAt400(Trial trial) {
        require(trial.row != null && trial.finalState != null, "Missing break-time measurements for " + trial.name);
        IBlockState current = world.getBlockState(trial.pos);
        TileEntity tile = world.getTileEntity(trial.pos);
        String currentId = id(current.getBlock());
        require(currentId.equals(trial.finalBlock), trial.name + " block changed before +400: " + currentId);
        if (trial.converts && trial.roll < ENCHANTMENT_LEVEL) {
            require(tile == trial.finalTile && tile instanceof TileResourcefulNest,
                    trial.name + " nest tile did not persist through native +400");
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            NBTTagList bees = saved.getTagList("Bees", 10);
            NBTTagList combs = saved.getTagList("Honeycombs", 10);
            require(bees.tagCount() == 0 && combs.tagCount() == 0,
                    trial.name + " empty converted nest accumulated contents before +400");
            trial.endTileClass = tile.getClass().getName();
            trial.endNestEmpty = true;
            trial.endFacing = current.getValue(BlockHorizontal.FACING).getName();
            require(trial.endFacing.equals(trial.facing), trial.name + " nest facing changed before native +400");
        } else {
            require(tile == null, trial.name + " non-nest control unexpectedly gained a tile entity");
            trial.endTileClass = "";
            trial.endNestEmpty = false;
            trial.endFacing = "";
        }
        JsonArray itemDeadAt400 = new JsonArray();
        int itemsStillLoaded = 0;
        for (EntityItem item : trial.spawnedDrops) {
            itemDeadAt400.add(item.isDead);
            require(item.isDead, trial.name + " spawned item entity remained alive at native +400");
            if (world.loadedEntityList.contains(item)) ++itemsStillLoaded;
        }
        require(itemsStillLoaded == 0, trial.name + " spawned item entity is still loaded at native +400");
        trial.row.addProperty("endWorldTick", endTick);
        trial.row.addProperty("endBlock", currentId);
        trial.row.addProperty("endTileClass", trial.endTileClass);
        trial.row.addProperty("endNestEmpty", trial.endNestEmpty);
        trial.row.addProperty("endFacing", trial.endFacing);
        trial.row.add("spawnedItemEntityDeadAt400", itemDeadAt400);
        trial.row.addProperty("spawnedItemEntityLoadedCountAt400", itemsStillLoaded);
    }

    public JsonObject evidence() {
        require(complete && proof.size() > 0, "Hive Break lane has no completed native evidence");
        return proof;
    }

    private static long seedFor(int roll) {
        for (long seed = 0; seed < 1000000L; seed++) if (new Random(seed).nextInt(100) == roll) return seed;
        throw new IllegalStateException("Could not find deterministic Hive Break seed for roll " + roll);
    }

    private static JsonArray strings(List<String> values) {
        JsonArray result = new JsonArray();
        for (String value : values) result.add(value);
        return result;
    }

    private static List<String> stacks(List<ItemStack> values) {
        List<String> result = new ArrayList<>();
        for (ItemStack stack : values) result.add(stack(stack));
        return result;
    }

    private static String stack(ItemStack stack) {
        ResourceLocation item = stack.getItem().getRegistryName();
        require(item != null && !stack.isEmpty(), "Native FFD drop has no registered item");
        return item + " x" + stack.getCount() + " @" + stack.getMetadata()
                + (stack.hasTagCompound() ? " " + stack.getTagCompound().toString() : "");
    }

    private static List<String> entityItems(List<EntityItem> entities) {
        List<String> result = new ArrayList<>();
        for (EntityItem entity : entities) result.add(stack(entity.getItem()));
        Collections.sort(result);
        return result;
    }

    private static String id(Block block) {
        return String.valueOf(block.getRegistryName());
    }

    private static String id(net.minecraft.item.Item item) {
        return String.valueOf(item.getRegistryName());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private final class Trial {
        final String name;
        final BlockPos pos;
        final IBlockState sourceState;
        final boolean converts;
        final int roll;
        final List<String> order = new ArrayList<>();
        final List<EntityItem> spawnedDrops = new ArrayList<>();
        JsonObject row;
        RandomState beforeHandlerRandom;
        int maxDamage;
        int toolLevelAtBreak;
        int toolDamageAtBreak;
        int breakWorldTick;
        int toolDamageAfter;
        int destroyOriginalDamage;
        int destroyOriginalLevel;
        int fortuneLevel;
        float dropChance;
        int expectedRandomDraws;
        int observedRandomDraws;
        int naturalRoll;
        int naturalRandomDraws;
        long controlSeed;
        boolean breakEvent;
        boolean captureToolEvent;
        boolean destroyEvent;
        boolean destroyBeforeRemoval;
        boolean harvestEvent;
        boolean lowestEvent;
        boolean harvested;
        boolean toolEmptyAfter;
        boolean randomStateMatched;
        boolean randomRestored;
        boolean silkTouching;
        boolean endNestEmpty;
        RandomState randomStateAfterHandler;
        RandomState randomStateAfterRestore;
        String expectedFacing;
        String facing;
        String breakTool;
        String destroyTool;
        String endFacing;
        String endTileClass;
        String finalBlock;
        IBlockState finalState;
        TileEntity finalTile;
        List<String> eventDrops = new ArrayList<>();
        List<String> dropsAfterHandler = new ArrayList<>();

        Trial(String name, BlockPos pos, IBlockState sourceState, boolean converts, int roll) {
            this.name = name;
            this.pos = pos.toImmutable();
            this.sourceState = sourceState;
            this.converts = converts;
            this.roll = roll;
        }

        void recordAfterBreak() {
            row = new JsonObject();
            row.addProperty("name", name);
            row.addProperty("source", id(sourceState.getBlock()));
            row.addProperty("expectedNest", converts && roll < ENCHANTMENT_LEVEL
                    ? "resourcefulbees:nest/warped/1" : "minecraft:air");
            row.addProperty("breakEvent", breakEvent);
            row.addProperty("breakLevel", toolLevelAtBreak);
            row.addProperty("breakToolDamage", toolDamageAtBreak);
            row.addProperty("breakTool", breakTool);
            row.addProperty("breakWorldTick", breakWorldTick);
            row.addProperty("toolMaxDamage", maxDamage);
            row.addProperty("destroyItemEvent", destroyEvent);
            row.addProperty("destroyLevel", destroyOriginalLevel);
            row.addProperty("destroyToolDamage", destroyOriginalDamage);
            row.addProperty("destroyTool", destroyTool);
            row.addProperty("destroyBeforeRemoval", destroyBeforeRemoval);
            row.addProperty("harvestDropsEvent", harvestEvent);
            row.addProperty("tryHarvestReturned", harvested);
            row.addProperty("toolEmptyAfter", toolEmptyAfter);
            row.addProperty("toolDamageAfter", toolDamageAfter);
            row.addProperty("roll", roll);
            row.addProperty("expectedRandomDraws", expectedRandomDraws);
            row.addProperty("observedRandomDraws", observedRandomDraws);
            row.addProperty("randomStateMatched", randomStateMatched);
            row.addProperty("randomRestored", randomRestored);
            row.addProperty("expectedFacing", expectedFacing == null ? "" : expectedFacing);
            row.addProperty("facing", facing == null ? "" : facing);
            row.addProperty("x", pos.getX());
            row.addProperty("y", pos.getY());
            row.addProperty("z", pos.getZ());
            row.addProperty("platformBelow", id(world.getBlockState(pos.down()).getBlock()));
            row.addProperty("captureToolEvent", captureToolEvent);
            row.addProperty("lowestPriorityEvent", lowestEvent);
            row.addProperty("dropChance", dropChance);
            row.addProperty("fortuneLevel", fortuneLevel);
            row.addProperty("silkTouching", silkTouching);
            row.addProperty("randomControlSeed", controlSeed);
            row.addProperty("naturalRoll", naturalRoll);
            row.addProperty("naturalRandomDraws", naturalRandomDraws);
            row.add("randomStateBeforeHandler", beforeHandlerRandom.toJson());
            row.add("randomStateAfterHandler", randomStateAfterHandler.toJson());
            row.add("randomStateAfterRestore", randomStateAfterRestore.toJson());
            row.add("eventOrder", strings(order));
            row.add("dropsBeforeHiveBreak", strings(eventDrops));
            row.add("dropsAfterHiveBreak", strings(dropsAfterHandler));
            row.add("spawnedItems", strings(entityItems(spawnedDrops)));
            row.addProperty("spawnedItemEntityCount", spawnedDrops.size());
            row.addProperty("blockAfterBreak", finalBlock);
            row.addProperty("tileClassAfterBreak", finalTile == null ? "" : finalTile.getClass().getName());
            row.addProperty("nestEmptyAfterBreak", emptyNest(finalTile));
        }

        void recordCaseRandomRestoration(Random original, RandomState before) {
            boolean sameReference = world.rand == original;
            RandomState after = RandomState.capture(world.rand);
            require(sameReference && before.matches(world.rand),
                    name + " did not restore the original world RNG state");
            row.addProperty("caseRandomReferenceRestored", sameReference);
            row.add("caseRandomStateBefore", before.toJson());
            row.add("caseRandomStateAfter", after.toJson());
        }

        void recordItemCleanup() {
            int dead = 0;
            for (EntityItem item : spawnedDrops) if (item.isDead) ++dead;
            require(dead == spawnedDrops.size(), name + " item cleanup did not mark every witnessed entity dead");
            row.addProperty("itemCleanupWorldTick", world.getTotalWorldTime());
            row.addProperty("spawnedItemEntityDeadCountAfterCleanup", dead);
        }

        private boolean emptyNest(TileEntity tile) {
            if (!(tile instanceof TileResourcefulNest)) return false;
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            return saved.getTagList("Bees", 10).tagCount() == 0 && saved.getTagList("Honeycombs", 10).tagCount() == 0;
        }
    }

    private static final class RandomState {
        final long seed;
        final boolean haveGaussian;
        final double nextGaussian;

        RandomState(long seed, boolean haveGaussian, double nextGaussian) {
            this.seed = seed;
            this.haveGaussian = haveGaussian;
            this.nextGaussian = nextGaussian;
        }

        static RandomState capture(Random random) {
            try {
                return new RandomState(((AtomicLong) RANDOM_SEED.get(random)).get(), RANDOM_HAVE_GAUSSIAN.getBoolean(random),
                        RANDOM_NEXT_GAUSSIAN.getDouble(random));
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException("Cannot snapshot the stock Java 8 world RNG", failure);
            }
        }

        void restore(Random random) {
            try {
                ((AtomicLong) RANDOM_SEED.get(random)).set(seed);
                RANDOM_HAVE_GAUSSIAN.setBoolean(random, haveGaussian);
                RANDOM_NEXT_GAUSSIAN.setDouble(random, nextGaussian);
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException("Cannot restore the stock Java 8 world RNG", failure);
            }
        }

        JsonObject toJson() {
            JsonObject result = new JsonObject();
            result.addProperty("seed", seed);
            result.addProperty("haveGaussian", haveGaussian);
            result.addProperty("nextGaussian", nextGaussian);
            return result;
        }

        boolean matches(Random random) {
            RandomState actual = capture(random);
            return seed == actual.seed && haveGaussian == actual.haveGaussian
                    && Double.doubleToLongBits(nextGaussian) == Double.doubleToLongBits(actual.nextGaussian);
        }

    }
}
