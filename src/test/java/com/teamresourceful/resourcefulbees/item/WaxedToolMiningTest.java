package com.teamresourceful.resourcefulbees.item;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.registry.WaxedToolContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.eventhandler.ListenerList;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.block.BlockBamboo;
import xy177.farmersfuturedelight.common.block.BlockSculkCatalyst;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static com.teamresourceful.resourcefulbees.item.WaxInteractionFixture.POS;
import static org.junit.Assert.*;

public class WaxedToolMiningTest {
    private static final IBlockState[] VEINS = new IBlockState[4];
    private static IBlockState bamboo, catalyst;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        if (!ForgeRegistries.ITEMS.containsKey(new ResourceLocation("resourcefulbees:waxed_axe"))) {
            WaxedToolContent.register(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        }
        // The mapped FFD jar still looks up the literal SRG CreativeTabs field without a Forge tweaker.
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        Field classes = remapperField("classNameBiMap");
        Field fields = remapperField("fieldNameMaps");
        Field methods = remapperField("methodNameMaps");
        Object oldClasses = classes.get(remapper), oldFields = fields.get(remapper), oldMethods = methods.get(remapper);
        try {
            classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            methods.set(remapper, ImmutableMap.of());
            for (int i = 0; i < VEINS.length; i++) VEINS[i] = new BlockSculkVein(i).getStateFromMeta(1);
            bamboo = new BlockBamboo().getDefaultState();
            catalyst = new BlockSculkCatalyst().getDefaultState();
        } finally {
            classes.set(remapper, oldClasses);
            fields.set(remapper, oldFields);
            methods.set(remapper, oldMethods);
        }
    }

    @Test public void onlyHoeGetsBaseSpeedOnEveryFfdSculkVeinId() {
        ItemStack axe = waxed("axe"), hoe = waxed("hoe");
        assertEquals(Collections.singleton("axe"), axe.getItem().getToolClasses(axe));
        assertEquals(Collections.singleton("hoe"), hoe.getItem().getToolClasses(hoe));
        for (int i = 0; i < VEINS.length; i++) {
            IBlockState state = VEINS[i];
            ResourceLocation id = new ResourceLocation("farmers_future_delight", "sculk_vein" + (i == 0 ? "" : "_" + i));
            assertEquals(id, state.getBlock().getRegistryName());
            assertEquals("hoe", state.getBlock().getHarvestTool(state));
            assertEquals(id.toString(), 6F, hoe.getDestroySpeed(state), 0F);
            assertEquals(id.toString(), 1F, axe.getDestroySpeed(state), 0F);
        }
    }

    @Test public void normalPlayerDiggingIsSlowerWithAxeAndStillPostsForgeBreakSpeed() throws Exception {
        IBlockState state = VEINS[0];
        WaxInteractionFixture use = new WaxInteractionFixture(state);
        use.player.onGround = true;
        assertEquals(0.2F, state.getBlockHardness(use.world, POS), 0F);
        use.player.inventory.setInventorySlotContents(0, waxed("hoe"));
        assertEquals(1F, ForgeHooks.blockStrength(state, use.player, use.world, POS), 0.00001F);
        use.player.inventory.setInventorySlotContents(0, waxed("axe"));
        // FFD's Material.VINE permits the usual Forge hardness divisor; raw speed is not a drop rule.
        assertEquals(1F / 6F, ForgeHooks.blockStrength(state, use.player, use.world, POS), 0.00001F);

        Field bus = EventBus.class.getDeclaredField("busID");
        bus.setAccessible(true);
        int busId = bus.getInt(MinecraftForge.EVENT_BUS);
        // Access the native listener list directly because raw JUnit does not install the event transformer.
        ListenerList listeners = new PlayerEvent.BreakSpeed(use.player, state, 0F, POS).getListenerList();
        AtomicInteger seen = new AtomicInteger();
        IEventListener modifier = event -> {
            if (!(event instanceof PlayerEvent.BreakSpeed)) return;
            PlayerEvent.BreakSpeed speed = (PlayerEvent.BreakSpeed) event;
            if (speed.getEntityPlayer() != use.player || speed.getState() != state || !POS.equals(speed.getPos())) return;
            assertEquals(1F, speed.getOriginalSpeed(), 0F);
            seen.incrementAndGet();
            speed.setNewSpeed(2F);
        };
        listeners.register(busId, EventPriority.NORMAL, modifier);
        try {
            assertEquals(1F / 3F, ForgeHooks.blockStrength(state, use.player, use.world, POS), 0.00001F);
            assertEquals(1, seen.get());
        } finally {
            listeners.unregister(busId, modifier);
        }
    }

    @Test public void bambooOakCatalystAndExplicitForgeAxeEffectivenessAreUnaffected() {
        ItemStack axe = waxed("axe"), hoe = waxed("hoe"), sword = waxed("sword");
        assertEquals(new ResourceLocation("farmers_future_delight:bamboo"), bamboo.getBlock().getRegistryName());
        assertEquals(6F, axe.getDestroySpeed(bamboo), 0F);
        assertEquals(Float.MAX_VALUE, sword.getDestroySpeed(bamboo), 0F);
        assertEquals(6F, axe.getDestroySpeed(Blocks.LOG.getDefaultState()), 0F);
        assertEquals(6F, hoe.getDestroySpeed(catalyst), 0F);
        assertEquals(1F, axe.getDestroySpeed(catalyst), 0F);

        Block explicitlyEffective = new BlockSculkVein(1);
        IBlockState state = explicitlyEffective.getStateFromMeta(1);
        explicitlyEffective.setHarvestLevel("axe", 0);
        assertTrue(explicitlyEffective.isToolEffective("axe", state));
        assertEquals(6F, axe.getDestroySpeed(state), 0F);
    }

    private static Field remapperField(String name) throws NoSuchFieldException {
        Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static ItemStack waxed(String type) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", "waxed_" + type);
        Item item = ForgeRegistries.ITEMS.getValue(id);
        assertNotNull(id.toString(), item);
        assertEquals(id, item.getRegistryName());
        return new ItemStack(item);
    }
}
