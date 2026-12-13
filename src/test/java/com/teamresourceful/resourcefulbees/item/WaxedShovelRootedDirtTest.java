package com.teamresourceful.resourcefulbees.item;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.WaxedToolContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.eventhandler.ListenerList;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.FFDGameplayEvents;
import xy177.farmersfuturedelight.common.block.BlockRootedDirt;

import java.lang.reflect.Field;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class WaxedShovelRootedDirtTest {
    private static final ResourceLocation SHOVEL_ID = new ResourceLocation("resourcefulbees", "waxed_shovel");
    private static final BlockPos POS = new BlockPos(4, 64, 7);
    private static IBlockState rootedDirt;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        if (!ForgeRegistries.ITEMS.containsKey(SHOVEL_ID)) {
            WaxedToolContent.register(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        }
        // In the mapped FFD jar, the creative tab still asks the remapper for a literal SRG name.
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
            rootedDirt = new BlockRootedDirt().getDefaultState();
        } finally {
            classes.set(remapper, oldClasses);
            fields.set(remapper, oldFields);
            methods.set(remapper, oldMethods);
        }
        assertEquals(new ResourceLocation("farmers_future_delight", "rooted_dirt"), rootedDirt.getBlock().getRegistryName());
    }

    @Test public void unhandledFfdRootedDirtBecomesOnePathAndWearsTheActualHandOnce() {
        Click click = new Click(rootedDirt, false, EnumHand.OFF_HAND, waxedShovel());
        click.player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.IRON_SHOVEL));
        click.stack.setStackDisplayName("Root path witness");
        assertFalse(ffdShovelEvent(click, true).isCanceled());
        assertUnchanged(click, rootedDirt, 0);

        assertSame("halfway up the side, even in the offhand", EnumActionResult.SUCCESS, click.use(EnumFacing.EAST));
        assertSame(Blocks.GRASS_PATH.getDefaultState(), click.world.state);
        assertEquals(1, click.stack.getItemDamage());
        assertEquals(0, click.player.getHeldItemMainhand().getItemDamage());
        assertEquals("Root path witness", click.stack.getDisplayName());
        assertEquals(11, click.world.commitFlags);
        assertEquals(1, click.world.sounds);
        assertSame(EnumActionResult.PASS, click.use(EnumFacing.EAST));
        assertEquals(1, click.stack.getItemDamage());
        assertEquals(1, click.world.sounds);
        assertNoSnapshots(click);
    }

    @Test public void bottomCoveredAndDeniedClicksLeaveTheRootedDirtAlone() {
        Click click = rooted(false);
        assertSame(EnumActionResult.PASS, click.use(EnumFacing.DOWN));
        click.world.above = Blocks.STONE.getDefaultState();
        assertSame(EnumActionResult.PASS, click.use(EnumFacing.UP));
        click.world.above = Blocks.AIR.getDefaultState();
        click.player.capabilities.allowEdit = false;
        assertSame(EnumActionResult.FAIL, click.use(EnumFacing.UP));
        assertUnchanged(click, rootedDirt, 0);
    }

    @Test public void clientPredictsSuccessWithoutChangingTheBlockOrStack() {
        Click click = rooted(true);
        assertSame(EnumActionResult.SUCCESS, click.use(EnumFacing.UP));
        assertSame(rootedDirt, click.world.state);
        assertEquals(0, click.stack.getItemDamage());
        assertEquals(0, click.world.commitFlags);
        assertEquals(1, click.world.sounds);
        assertNoSnapshots(click);
    }

    @Test public void mainHandYieldsToShieldUnlessSneaking() {
        Click click = rooted(false);
        click.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.SHIELD));
        assertSame(EnumActionResult.PASS, click.use(EnumFacing.UP));
        assertUnchanged(click, rootedDirt, 0);
        click.player.setSneaking(true);
        assertSame(EnumActionResult.SUCCESS, click.use(EnumFacing.UP));
        assertSame(Blocks.GRASS_PATH.getDefaultState(), click.world.state);
        assertEquals(1, click.stack.getItemDamage());
    }

    @Test public void nativeWearStillRespectsCreativeAndUnbreaking() {
        Click creative = rooted(false);
        creative.player.capabilities.isCreativeMode = true;
        assertSame(EnumActionResult.SUCCESS, creative.use(EnumFacing.UP));
        assertSame(Blocks.GRASS_PATH.getDefaultState(), creative.world.state);
        assertEquals(0, creative.stack.getItemDamage());

        Click enchanted = rooted(false);
        enchanted.stack.addEnchantment(Enchantments.UNBREAKING, 1);
        enchanted.player.getRNG().setSeed(0); // The first nextInt(2) is 1, which negates this point.
        assertSame(EnumActionResult.SUCCESS, enchanted.use(EnumFacing.UP));
        assertSame(Blocks.GRASS_PATH.getDefaultState(), enchanted.world.state);
        assertEquals(0, enchanted.stack.getItemDamage());
    }

    @Test public void forgePlacementVetoRestoresTheBlockAndTheOriginalStack() throws Exception {
        Click click = rooted(false);
        click.stack.setItemDamage(37);
        click.stack.setStackDisplayName("Keep through veto");
        BlockSnapshot snapshot = new BlockSnapshot(click.world, POS, rootedDirt, 11);
        ListenerList listeners = new BlockEvent.PlaceEvent(snapshot, Blocks.STONE.getDefaultState(),
                click.player, click.hand).getListenerList();
        int bus = field(EventBus.class, "busID").getInt(MinecraftForge.EVENT_BUS);
        Field canceled = field(Event.class, "isCanceled");
        AtomicInteger seen = new AtomicInteger();
        IEventListener veto = event -> {
            if (!(event instanceof BlockEvent.PlaceEvent)) return;
            BlockEvent.PlaceEvent place = (BlockEvent.PlaceEvent) event;
            if (place.getPlayer() != click.player) return;
            assertSame(click.hand, place.getHand());
            assertSame(rootedDirt, place.getBlockSnapshot().getReplacedBlock());
            assertSame(Blocks.GRASS_PATH.getDefaultState(), place.getPlacedBlock());
            assertEquals(37, place.getItemInHand().getItemDamage());
            seen.incrementAndGet();
            try {
                // Raw JUnit doesn't install Forge's @Cancelable event transformer.
                canceled.setBoolean(place, true);
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        };
        listeners.register(bus, EventPriority.NORMAL, veto);
        try {
            assertSame(EnumActionResult.FAIL, click.use(EnumFacing.UP));
        } finally {
            listeners.unregister(bus, veto);
        }
        assertEquals(1, seen.get());
        assertSame(rootedDirt, click.world.state);
        assertEquals(37, click.stack.getItemDamage());
        assertEquals(1, click.stack.getCount());
        assertEquals("Keep through veto", click.stack.getDisplayName());
        assertEquals(0, click.world.commitFlags);
        assertNoSnapshots(click);
    }

    @Test public void leavesVanillaGrassOrdinaryShovelsAndFfdOwnSoilRulesAlone() {
        Click grass = new Click(Blocks.GRASS.getDefaultState(), false, EnumHand.MAIN_HAND, waxedShovel());
        assertFalse(ffdShovelEvent(grass, true).isCanceled());
        assertSame(EnumActionResult.SUCCESS, grass.use(EnumFacing.UP));
        assertSame(Blocks.GRASS_PATH.getDefaultState(), grass.world.state);
        assertEquals(1, grass.stack.getItemDamage());

        Click ordinary = new Click(rootedDirt, false, EnumHand.MAIN_HAND, new ItemStack(Items.IRON_SHOVEL));
        assertFalse(ffdShovelEvent(ordinary, true).isCanceled());
        assertSame(EnumActionResult.PASS, ordinary.use(EnumFacing.UP));
        assertUnchanged(ordinary, rootedDirt, 0);

        IBlockState dirt = Blocks.DIRT.getDefaultState();
        Click soil = new Click(dirt, false, EnumHand.MAIN_HAND, waxedShovel());
        assertFalse(ffdShovelEvent(soil, false).isCanceled());
        assertSame(EnumActionResult.PASS, soil.use(EnumFacing.UP));
        assertUnchanged(soil, dirt, 0);
        PlayerInteractEvent.RightClickBlock result = ffdShovelEvent(soil, true);
        assertTrue(result.isCanceled());
        assertSame(EnumActionResult.SUCCESS, result.getCancellationResult());
        assertSame(Blocks.GRASS_PATH.getDefaultState(), soil.world.state);
        assertEquals(1, soil.stack.getItemDamage());
        assertEquals(1, soil.world.sounds);
    }

    private static PlayerInteractEvent.RightClickBlock ffdShovelEvent(Click click, boolean enabled) {
        PlayerInteractEvent.RightClickBlock event = new PlayerInteractEvent.RightClickBlock(click.player, click.hand,
                POS, EnumFacing.UP, new Vec3d(POS)) {
            @Override public boolean isCancelable() { return true; }
        };
        boolean old = FFDConfig.shovelCreatesDirtPath;
        FFDConfig.shovelCreatesDirtPath = enabled;
        try {
            FFDGameplayEvents.onShovelCreatesDirtPath(event);
        } finally {
            FFDConfig.shovelCreatesDirtPath = old;
        }
        return event;
    }

    private static ItemStack waxedShovel() {
        Item item = ForgeRegistries.ITEMS.getValue(SHOVEL_ID);
        assertNotNull(item);
        assertEquals(SHOVEL_ID, item.getRegistryName());
        return new ItemStack(item);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Click rooted(boolean remote) { return new Click(rootedDirt, remote, EnumHand.MAIN_HAND, waxedShovel()); }

    private static void assertUnchanged(Click click, IBlockState source, int damage) {
        assertSame(source, click.world.state);
        assertEquals(damage, click.stack.getItemDamage());
        assertEquals(0, click.world.commitFlags);
        assertEquals(0, click.world.sounds);
        assertNoSnapshots(click);
    }

    private static void assertNoSnapshots(Click click) {
        assertTrue(click.world.capturedBlockSnapshots.isEmpty());
        assertFalse(click.world.captureBlockSnapshots);
        assertFalse(click.world.restoringBlockSnapshots);
    }

    private static final class Click {
        final TestWorld world;
        final EntityPlayer player;
        final EnumHand hand;
        final ItemStack stack;

        Click(IBlockState source, boolean remote, EnumHand hand, ItemStack stack) {
            world = new TestWorld(source, remote);
            player = new EntityPlayer(world, new GameProfile(UUID.randomUUID(), "RootPathTest")) {
                @Override public boolean isSpectator() { return false; }
                @Override public boolean isCreative() { return capabilities.isCreativeMode; }
            };
            this.hand = hand;
            this.stack = stack;
            player.setHeldItem(hand, stack);
        }

        EnumActionResult use(EnumFacing face) {
            // Goes through the built-in Forge placement transaction on a server World.
            return stack.onItemUse(player, world, POS, hand, face, 0.5F, 0.5F, 0.5F);
        }
    }

    private static final class TestWorld extends World {
        IBlockState state;
        IBlockState above = Blocks.AIR.getDefaultState();
        int commitFlags, sounds;

        TestWorld(IBlockState state, boolean remote) {
            super(null, null, new WorldProviderSurface(), new Profiler(), remote);
            this.state = state;
        }

        @Override public IBlockState getBlockState(BlockPos pos) {
            return pos.equals(POS) ? state : pos.equals(POS.up()) ? above : Blocks.STONE.getDefaultState();
        }
        @Override public BlockPos getSpawnPoint() { return POS; }
        @Override public TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public boolean setBlockState(BlockPos pos, IBlockState state, int flags) {
            assertEquals(POS, pos);
            if (captureBlockSnapshots) capturedBlockSnapshots.add(new BlockSnapshot(this, pos, this.state, flags));
            else if (!restoringBlockSnapshots) commitFlags = flags;
            this.state = state;
            return true;
        }
        @Override public void markAndNotifyBlock(BlockPos pos, Chunk chunk, IBlockState oldState, IBlockState newState, int flags) {
            assertEquals(POS, pos);
            commitFlags = flags;
        }
        @Override public void playSound(EntityPlayer player, BlockPos pos, SoundEvent sound, SoundCategory category, float volume, float pitch) {
            assertEquals(POS, pos);
            assertSame(SoundEvents.ITEM_SHOVEL_FLATTEN, sound);
            assertSame(SoundCategory.BLOCKS, category);
            assertEquals(1F, volume, 0F);
            assertEquals(1F, pitch, 0F);
            sounds++;
        }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
