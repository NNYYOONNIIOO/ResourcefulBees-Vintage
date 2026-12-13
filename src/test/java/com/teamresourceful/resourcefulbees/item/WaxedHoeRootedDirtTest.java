package com.teamresourceful.resourcefulbees.item;

import com.google.common.collect.BiMap;
import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.WaxedToolContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.stats.StatBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.UseHoeEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.FFDGameplayEvents;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class WaxedHoeRootedDirtTest {
    private static final BlockPos POS = new BlockPos(4, 64, 7);
    private static final String FFD = "farmers_future_delight";
    private static final ResourceLocation ROOTED = new ResourceLocation(FFD, "rooted_dirt");
    private static final ResourceLocation ROOTS = new ResourceLocation(FFD, "hanging_roots");
    private static final ResourceLocation WAXED = new ResourceLocation("resourcefulbees", "waxed_hoe");
    private static int bus;
    private static Field canceled;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        if (!ForgeRegistries.ITEMS.containsKey(WAXED)) {
            WaxedToolContent.register(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        }
        // Raw JUnit does not initialize FML's remapper for FFD's literal SRG CreativeTabs field.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        Field classes = field(FMLDeobfuscatingRemapper.class, "classNameBiMap");
        Field fields = field(FMLDeobfuscatingRemapper.class, "fieldNameMaps");
        Field methods = field(FMLDeobfuscatingRemapper.class, "methodNameMaps");
        Object oldClasses = classes.get(remapper), oldFields = fields.get(remapper), oldMethods = methods.get(remapper);
        try {
            classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            methods.set(remapper, ImmutableMap.of());
            if (!ForgeRegistries.BLOCKS.containsKey(ROOTED)) ForgeRegistries.BLOCKS.register(FFDBlocks.ROOTED_DIRT);
            if (!ForgeRegistries.BLOCKS.containsKey(ROOTS)) ForgeRegistries.BLOCKS.register(FFDBlocks.HANGING_ROOTS);
            if (!ForgeRegistries.ITEMS.containsKey(ROOTED)) ForgeRegistries.ITEMS.register(FFDItems.ROOTED_DIRT);
            if (!ForgeRegistries.ITEMS.containsKey(ROOTS)) ForgeRegistries.ITEMS.register(FFDItems.HANGING_ROOTS);
        } finally {
            classes.set(remapper, oldClasses);
            fields.set(remapper, oldFields);
            methods.set(remapper, oldMethods);
        }
        assertSame(FFDBlocks.ROOTED_DIRT, ForgeRegistries.BLOCKS.getValue(ROOTED));
        assertSame(FFDBlocks.HANGING_ROOTS, ForgeRegistries.BLOCKS.getValue(ROOTS));
        assertSame(FFDItems.ROOTED_DIRT, ForgeRegistries.ITEMS.getValue(ROOTED));
        assertSame(FFDItems.HANGING_ROOTS, ForgeRegistries.ITEMS.getValue(ROOTS));
        assertSame(FFDItems.HANGING_ROOTS, FFDItems.effectiveStack(FFDItems.HANGING_ROOTS).getItem());
        bus = field(EventBus.class, "busID").getInt(MinecraftForge.EVENT_BUS);
        canceled = field(Event.class, "isCanceled");
    }

    @Test public void coveredSideClickInOffhandTillsAndDropsOnce() {
        Click click = new Click(true, false, EnumHand.OFF_HAND, waxed());
        ItemStack main = new ItemStack(Items.IRON_HOE);
        click.player.setHeldItem(EnumHand.MAIN_HAND, main);
        click.stack.setStackDisplayName("Do not replace me");
        assertSame(EnumActionResult.SUCCESS, click.use(EnumFacing.EAST));
        assertSame(Blocks.DIRT.getDefaultState(), click.world.getBlockState(POS));
        assertSame(click.stack, click.player.getHeldItem(EnumHand.OFF_HAND));
        assertEquals("Do not replace me", click.stack.getDisplayName());
        assertEquals(0, click.nativeFfd);
        assertEquals(1, click.stack.getItemDamage());
        assertEquals(0, main.getItemDamage());
        assertDrop(click, EnumFacing.EAST);
        assertEquals(1, click.world.commits);
        assertEquals(1, click.world.sounds);
        assertEquals(1, click.world.stats);
        assertSame(EnumActionResult.PASS, click.use(EnumFacing.EAST));
        assertDrop(click, EnumFacing.EAST);
        assertEquals(1, click.stack.getItemDamage());
        assertClean(click);
    }

    @Test public void bottomFaceTillsWithoutCoverButCannotDropTwice() {
        Click click = new Click(false, false, EnumHand.MAIN_HAND, waxed());
        assertSame(EnumActionResult.SUCCESS, click.use(EnumFacing.DOWN));
        assertSame(Blocks.DIRT.getDefaultState(), click.world.getBlockState(POS));
        assertSame(EnumActionResult.PASS, click.use(EnumFacing.DOWN));
        assertDrop(click, EnumFacing.DOWN);
        assertEquals(1, click.stack.getItemDamage());
        assertClean(click);
    }

    @Test public void ffdStillOwnsNormalClickAndIronHoeIsNotExtended() {
        Click normal = new Click(false, false, EnumHand.MAIN_HAND, waxed());
        assertSame(EnumActionResult.SUCCESS, normal.use(EnumFacing.UP));
        assertEquals(1, normal.nativeFfd);
        assertEquals(1, normal.stack.getItemDamage());
        assertEquals(1, normal.world.sounds);
        assertDrop(normal, EnumFacing.UP);
        Click normalIron = new Click(false, false, EnumHand.MAIN_HAND, new ItemStack(Items.IRON_HOE));
        assertSame(EnumActionResult.SUCCESS, normalIron.use(EnumFacing.UP));
        assertEquals(1, normalIron.nativeFfd);
        assertEquals(1, normalIron.stack.getItemDamage());
        assertDrop(normalIron, EnumFacing.UP);
        Click iron = new Click(true, false, EnumHand.MAIN_HAND, new ItemStack(Items.IRON_HOE));
        assertSame(EnumActionResult.PASS, iron.use(EnumFacing.EAST));
        assertUntouched(iron, 0);
        Click grass = new Click(false, false, EnumHand.MAIN_HAND, waxed());
        grass.world.states.put(POS, Blocks.GRASS.getDefaultState());
        assertSame(EnumActionResult.SUCCESS, grass.use(EnumFacing.UP));
        assertSame(Blocks.FARMLAND.getDefaultState(), grass.world.getBlockState(POS));
        assertEquals(1, grass.stack.getItemDamage());
        assertTrue(grass.world.drops.isEmpty());
    }

    @Test public void protectionDenialsPrecedePlacementAndTheClientOnlyPredicts() {
        Click click = new Click(true, false, EnumHand.MAIN_HAND, waxed());
        Event right = click.event(EnumFacing.EAST);
        try (Hook ignored = new Hook(right, event -> {
            if (event instanceof PlayerInteractEvent.RightClickBlock) {
                ((PlayerInteractEvent.RightClickBlock) event).setUseItem(Event.Result.DENY);
            }
        })) {
            assertSame(EnumActionResult.PASS, click.use(EnumFacing.EAST));
        }
        try (Hook ignored = new Hook(right, event -> {
            if (event instanceof PlayerInteractEvent.RightClickBlock) cancelWithoutFml(event);
        })) {
            assertSame(EnumActionResult.PASS, click.use(EnumFacing.EAST));
        }
        click.world.modifiable = false;
        assertSame(EnumActionResult.FAIL, click.use(EnumFacing.EAST));
        click.world.modifiable = true;
        click.player.capabilities.allowEdit = false;
        assertSame(EnumActionResult.FAIL, click.use(EnumFacing.EAST));
        assertUntouched(click, 0);

        Click remote = new Click(true, true, EnumHand.MAIN_HAND, waxed());
        assertSame(EnumActionResult.PASS, remote.stack.onItemUseFirst(remote.player, remote.world, POS, remote.hand,
                EnumFacing.EAST, 0.5F, 0.5F, 0.5F));
        assertSame(EnumActionResult.SUCCESS, remote.stack.onItemUse(remote.player, remote.world, POS, remote.hand,
                EnumFacing.EAST, 0.5F, 0.5F, 0.5F));
        assertUntouched(remote, 0);
    }

    @Test public void forgePlaceVetoSeesRealHandAndNoIrreversibleEffects() {
        Click click = new Click(true, false, EnumHand.OFF_HAND, waxed());
        click.stack.setItemDamage(37);
        click.stack.setStackDisplayName("Veto witness");
        AtomicInteger seen = new AtomicInteger();
        try (Hook ignored = new Hook(click.placeEvent(), event -> {
            if (!(event instanceof BlockEvent.PlaceEvent)) return;
            BlockEvent.PlaceEvent place = (BlockEvent.PlaceEvent) event;
            assertSame(click.player, place.getPlayer());
            assertSame(click.hand, place.getHand());
            assertSame(FFDBlocks.ROOTED_DIRT.getDefaultState(), place.getBlockSnapshot().getReplacedBlock());
            assertSame(Blocks.DIRT.getDefaultState(), place.getPlacedBlock());
            assertEquals(37, place.getItemInHand().getItemDamage());
            assertTrue(click.world.drops.isEmpty());
            seen.incrementAndGet();
            cancelWithoutFml(place);
        })) {
            assertSame(EnumActionResult.FAIL, click.use(EnumFacing.EAST));
        }
        assertEquals(1, seen.get());
        assertEquals("Veto witness", click.stack.getDisplayName());
        assertUntouched(click, 37);
        assertEquals(0, click.world.stats);
    }

    @Test public void forgeHoeHookStillOwnsAllowedActionsAndCanDeny() {
        Click allowed = new Click(true, false, EnumHand.MAIN_HAND, waxed());
        AtomicInteger seen = new AtomicInteger();
        try (Hook ignored = new Hook(new UseHoeEvent(allowed.player, allowed.stack, allowed.world, POS), event -> {
            if (!(event instanceof UseHoeEvent)) return;
            seen.incrementAndGet();
            allowed.world.setBlockState(POS, Blocks.COBBLESTONE.getDefaultState(), 11);
            event.setResult(Event.Result.ALLOW);
        })) {
            assertSame(EnumActionResult.SUCCESS, allowed.use(EnumFacing.EAST));
        }
        assertEquals(1, seen.get());
        assertSame(Blocks.COBBLESTONE.getDefaultState(), allowed.world.getBlockState(POS));
        assertEquals(1, allowed.stack.getItemDamage());
        assertTrue(allowed.world.drops.isEmpty());
        assertClean(allowed);
        Click deny = new Click(true, false, EnumHand.MAIN_HAND, waxed());
        try (Hook ignored = new Hook(new UseHoeEvent(deny.player, deny.stack, deny.world, POS), event -> {
            if (event instanceof UseHoeEvent) cancelWithoutFml(event);
        })) {
            assertSame(EnumActionResult.FAIL, deny.use(EnumFacing.EAST));
        }
        assertUntouched(deny, 0);
    }

    @Test public void missingFfdItemAndTileDropsFalseDoNotFabricateRoots() throws Exception {
        // Model only the missing registry key; restore the same entry without recycling its raw ID.
        @SuppressWarnings("unchecked") BiMap<ResourceLocation, Item> names = (BiMap<ResourceLocation, Item>)
                field(ForgeRegistries.ITEMS.getClass(), "names").get(ForgeRegistries.ITEMS);
        FFDConfig.FeatureMode old = FFDConfig.hangingRootsMode;
        Item removed = names.remove(ROOTS);
        try {
            assertSame(FFDItems.HANGING_ROOTS, removed);
            FFDConfig.hangingRootsMode = FFDConfig.FeatureMode.DISABLED;
            assertTrue(FFDItems.effectiveStack(FFDItems.HANGING_ROOTS).isEmpty());
            Click absent = new Click(true, false, EnumHand.MAIN_HAND, waxed());
            assertSame(EnumActionResult.SUCCESS, absent.use(EnumFacing.EAST));
            assertSame(Blocks.DIRT.getDefaultState(), absent.world.getBlockState(POS));
            assertEquals(1, absent.stack.getItemDamage());
            assertTrue(absent.world.drops.isEmpty());
        } finally {
            FFDConfig.hangingRootsMode = old;
            if (removed != null) names.put(ROOTS, removed);
        }
        Click noDrops = new Click(true, false, EnumHand.MAIN_HAND, waxed());
        noDrops.world.rules.setOrCreateGameRule("doTileDrops", "false");
        assertSame(EnumActionResult.SUCCESS, noDrops.use(EnumFacing.EAST));
        assertSame(Blocks.DIRT.getDefaultState(), noDrops.world.getBlockState(POS));
        assertEquals(1, noDrops.stack.getItemDamage());
        assertTrue(noDrops.world.drops.isEmpty());
    }

    @Test public void yieldsToShieldAndRespectsCreativeAndUnbreaking() {
        Click click = new Click(true, false, EnumHand.MAIN_HAND, waxed());
        click.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.SHIELD));
        assertSame(EnumActionResult.PASS, click.use(EnumFacing.EAST));
        assertUntouched(click, 0);
        click.player.setSneaking(true);
        click.player.capabilities.isCreativeMode = true;
        assertSame(EnumActionResult.SUCCESS, click.use(EnumFacing.EAST));
        assertEquals(0, click.stack.getItemDamage());
        Click enchanted = new Click(true, false, EnumHand.MAIN_HAND, waxed());
        enchanted.stack.addEnchantment(Enchantments.UNBREAKING, 1);
        enchanted.player.getRNG().setSeed(0);
        assertSame(EnumActionResult.SUCCESS, enchanted.use(EnumFacing.EAST));
        assertEquals(0, enchanted.stack.getItemDamage());
        assertDrop(enchanted, EnumFacing.EAST);
    }

    @Test public void breakingUseNotifiesForgeOnceWithOffhandAndOriginalStack() {
        Click click = new Click(true, false, EnumHand.OFF_HAND, waxed());
        click.stack.setItemDamage(click.stack.getMaxDamage());
        click.stack.setStackDisplayName("Used up");
        AtomicInteger seen = new AtomicInteger();
        try (Hook ignored = new Hook(new PlayerDestroyItemEvent(click.player, click.stack, click.hand), event -> {
            if (!(event instanceof PlayerDestroyItemEvent)) return;
            PlayerDestroyItemEvent destroy = (PlayerDestroyItemEvent) event;
            assertSame(click.hand, destroy.getHand());
            assertEquals("Used up", destroy.getOriginal().getDisplayName());
            seen.incrementAndGet();
        })) {
            assertSame(EnumActionResult.SUCCESS, click.use(EnumFacing.EAST));
        }
        assertTrue(click.player.getHeldItem(click.hand).isEmpty());
        assertEquals(1, seen.get());
        assertDrop(click, EnumFacing.EAST);
    }

    private static ItemStack waxed() { return new ItemStack(ForgeRegistries.ITEMS.getValue(WAXED)); }

    private static void assertDrop(Click click, EnumFacing face) {
        assertEquals(1, click.world.drops.size());
        EntityItem drop = click.world.drops.get(0);
        assertEquals(POS.offset(face), new BlockPos(drop.posX, drop.posY, drop.posZ));
        assertSame(FFDItems.HANGING_ROOTS, drop.getItem().getItem());
        assertEquals(1, drop.getItem().getCount());
    }

    private static void assertClean(Click click) {
        assertTrue(click.world.capturedBlockSnapshots.isEmpty());
        assertFalse(click.world.captureBlockSnapshots);
        assertFalse(click.world.restoringBlockSnapshots);
    }

    private static void assertUntouched(Click click, int damage) {
        assertSame(FFDBlocks.ROOTED_DIRT.getDefaultState(), click.world.getBlockState(POS));
        assertEquals(damage, click.stack.getItemDamage());
        assertTrue(click.world.drops.isEmpty());
        assertEquals(0, click.world.commits);
        assertEquals(0, click.world.sounds);
        assertClean(click);
    }

    private static void cancelWithoutFml(Event event) {
        try {
            canceled.setBoolean(event, true);
        } catch (IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Hook implements AutoCloseable {
        final Event type;
        final IEventListener handler;
        Hook(Event type, IEventListener handler) {
            this.type = type;
            this.handler = handler;
            type.getListenerList().register(bus, EventPriority.NORMAL, handler);
        }
        @Override public void close() { type.getListenerList().unregister(bus, handler); }
    }

    private static final class Click {
        final TestWorld world;
        final EntityPlayer player;
        final EnumHand hand;
        final ItemStack stack;
        final PlayerInteractionManager interaction;
        int nativeFfd;

        Click(boolean covered, boolean remote, EnumHand hand, ItemStack stack) {
            world = new TestWorld(remote);
            world.states.put(POS, FFDBlocks.ROOTED_DIRT.getDefaultState());
            if (covered) world.states.put(POS.up(), Blocks.STONE.getDefaultState());
            player = new EntityPlayer(world, new GameProfile(UUID.randomUUID(), "RootHoeTest")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return capabilities.isCreativeMode; }
                @Override public void addStat(StatBase stat) { Click.this.world.stats++; }
                @Override public void renderBrokenItemStack(ItemStack stack) {}
            };
            this.hand = hand;
            this.stack = stack;
            player.setHeldItem(hand, stack);
            interaction = new PlayerInteractionManager(world);
        }

        EnumActionResult use(EnumFacing face) {
            try (Hook ignored = new Hook(event(face), event -> {
                if (!(event instanceof PlayerInteractEvent.RightClickBlock) || event.isCanceled()) return;
                // Invoke the pinned handler; only mirror its cancel bit back onto the untransformed event.
                PlayerInteractEvent.RightClickBlock copy = event(face);
                FFDGameplayEvents.onRootedDirtTilled(copy);
                if (copy.isCanceled()) {
                    nativeFfd++;
                    ((PlayerInteractEvent.RightClickBlock) event).setCancellationResult(copy.getCancellationResult());
                    cancelWithoutFml(event);
                }
            })) {
                return interaction.processRightClickBlock(player, world, stack, hand, POS, face, 0.5F, 0.5F, 0.5F);
            }
        }

        PlayerInteractEvent.RightClickBlock event(EnumFacing face) {
            return new PlayerInteractEvent.RightClickBlock(player, hand, POS, face, new Vec3d(POS)) {
                // FML's @Cancelable transformer is absent in mapped, headless JUnit.
                @Override public boolean isCancelable() { return true; }
            };
        }

        BlockEvent.PlaceEvent placeEvent() {
            return new BlockEvent.PlaceEvent(new BlockSnapshot(world, POS, world.getBlockState(POS), 11),
                    Blocks.STONE.getDefaultState(), player, hand);
        }
    }

    private static final class TestWorld extends World {
        final Map<BlockPos, IBlockState> states = new HashMap<>();
        final List<EntityItem> drops = new ArrayList<>();
        final GameRules rules = new GameRules();
        boolean modifiable = true;
        int commits, sounds, stats;

        TestWorld(boolean remote) { super(null, null, new WorldProviderSurface(), new Profiler(), remote); }
        @Override public IBlockState getBlockState(BlockPos pos) { return states.getOrDefault(pos, Blocks.AIR.getDefaultState()); }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public boolean isBlockModifiable(EntityPlayer player, BlockPos pos) { return modifiable; }
        @Override public GameRules getGameRules() { return rules; }
        @Override public RayTraceResult rayTraceBlocks(Vec3d a, Vec3d b, boolean stopOnLiquid,
                                                       boolean ignoreNoBox, boolean returnLastMiss) { return null; }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            if (captureBlockSnapshots) capturedBlockSnapshots.add(new BlockSnapshot(this, pos, getBlockState(pos), flags));
            else if (!restoringBlockSnapshots) commits++;
            states.put(pos, state);
            return true;
        }
        @Override public void markAndNotifyBlock(BlockPos pos, Chunk chunk, IBlockState oldState, IBlockState newState, int flags) {
            assertEquals(POS, pos);
            assertEquals(11, flags);
            commits++;
        }
        @Override public boolean spawnEntity(Entity entity) {
            assertFalse(isRemote);
            assertFalse(captureBlockSnapshots);
            assertFalse(restoringBlockSnapshots);
            assertSame(Blocks.DIRT.getDefaultState(), getBlockState(POS));
            drops.add((EntityItem) entity);
            return true;
        }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) {
            assertEquals(POS, pos);
            assertSame(SoundEvents.ITEM_HOE_TILL, sound);
            assertSame(SoundCategory.BLOCKS, category);
            sounds++;
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
