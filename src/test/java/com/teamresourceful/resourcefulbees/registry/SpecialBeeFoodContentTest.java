package com.teamresourceful.resourcefulbees.registry;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumAction;
import net.minecraft.item.EnumRarity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.Assert.*;

public class SpecialBeeFoodContentTest {
    @BeforeClass
    public static void register() throws Exception {
        Bootstrap.register();
        BundledDefaults defaults = BundledDefaults.load(true, true);
        SpecialBeeFoodContent.register(defaults, ForgeRegistries.ITEMS);
        PortContent.loadCombVariations(defaults);
    }

    @Test
    public void exactNestAndApiaryOutputsAreFoodNotCombBlocks() {
        checkOutputs("oreo", "oreo_cookie");
        checkOutputs("abbee", "strawbeerry_milkshake");
        assertTrue(PortContent.nestOutput(id("yeti"), HiveTier.ONE).isEmpty());
        assertTrue(PortContent.apiaryOutput(id("yeti"), ApiaryTier.FOUR).isEmpty());
        for (String variation : new String[] {"oreo", "abbee"}) {
            assertFalse(ForgeRegistries.ITEMS.containsKey(id(variation + "_honeycomb")));
            assertFalse(ForgeRegistries.BLOCKS.containsKey(id(variation + "_honeycomb_block")));
        }
        assertFalse(ForgeRegistries.ITEMS.containsKey(id("strawberry_milkshake")));
    }

    @Test
    public void gatesReadTheOriginalVariationsIndependently() throws Exception {
        assertFalse(BundledDefaults.load().ids(BundledDefaults.Kind.HONEYCOMB).contains(id("oreo")));
        assertFalse(BundledDefaults.load().ids(BundledDefaults.Kind.HONEYCOMB).contains(id("abbee")));
        BundledDefaults dev = BundledDefaults.load(true, false);
        assertTrue(dev.ids(BundledDefaults.Kind.HONEYCOMB).contains(id("oreo")));
        assertFalse(dev.ids(BundledDefaults.Kind.HONEYCOMB).contains(id("abbee")));
        BundledDefaults supporter = BundledDefaults.load(false, true);
        assertTrue(supporter.ids(BundledDefaults.Kind.HONEYCOMB).contains(id("abbee")));
        assertFalse(supporter.ids(BundledDefaults.Kind.HONEYCOMB).contains(id("oreo")));
    }

    @Test
    public void foodsUseTheOriginalHungerSaturationRarityAndEffects() {
        EntityPlayer cookie = consume("oreo_cookie", 8, 2F);
        assertEquals(8, cookie.getActivePotionEffects().size());
        effect(cookie, MobEffects.REGENERATION, 600, 1);
        effect(cookie, MobEffects.ABSORPTION, 2400, 3);
        effect(cookie, MobEffects.SATURATION, 2400, 1);
        effect(cookie, MobEffects.LUCK, 600, 1);
        effect(cookie, MobEffects.FIRE_RESISTANCE, 6000, 1);
        effect(cookie, MobEffects.RESISTANCE, 6000, 1);
        effect(cookie, MobEffects.WATER_BREATHING, 6000, 1);
        effect(cookie, MobEffects.NIGHT_VISION, 1200, 1);

        EntityPlayer milkshake = consume("strawbeerry_milkshake", 6, 1.5F);
        assertEquals(3, milkshake.getActivePotionEffects().size());
        effect(milkshake, MobEffects.REGENERATION, 1200, 1);
        effect(milkshake, MobEffects.LUCK, 1200, 1);
        effect(milkshake, MobEffects.JUMP_BOOST, 1200, 1);
    }

    @Test
    public void originalFoodModelsAndTexturesHaveTheirExactPaths() throws Exception {
        for (String path : new String[] {"oreo_cookie", "strawbeerry_milkshake"}) {
            try (InputStream stream = getClass().getResourceAsStream("/assets/resourcefulbees/models/item/" + path + ".json")) {
                assertNotNull(path, stream);
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    ModelBlock model = ModelBlock.deserialize(reader);
                    assertEquals(new ResourceLocation("minecraft:item/generated"), model.getParentLocation());
                    assertEquals("resourcefulbees:item/" + path, model.resolveTextureName("layer0"));
                }
            }
            assertNotNull(getClass().getResource("/assets/resourcefulbees/textures/item/" + path + ".png"));
        }
    }

    private static void checkOutputs(String variation, String itemName) {
        Item item = ForgeRegistries.ITEMS.getValue(id(itemName));
        assertTrue(item instanceof ItemFood);
        ResourceLocation outputId = new ResourceLocation("minecraft", variation);
        ItemStack nest = PortContent.nestOutput(outputId, HiveTier.ONE);
        assertSame(item, nest.getItem());
        assertEquals(1, nest.getCount());
        nest.shrink(1);
        assertEquals(1, PortContent.nestOutput(outputId, HiveTier.ONE).getCount());
        for (ApiaryTier tier : ApiaryTier.values()) {
            ItemStack apiary = PortContent.apiaryOutput(outputId, tier);
            assertSame(item, apiary.getItem());
            assertEquals(tier.number(), apiary.getCount());
        }
    }

    private static EntityPlayer consume(String name, int hunger, float saturation) {
        World world = new World(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "food-test"),
                new WorldProviderSurface(), new Profiler(), false) {
            { provider.setWorld(this); }
            @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        };
        EntityPlayer player = new EntityPlayer(world, new GameProfile(new UUID(0L, 1L), "Food Test")) {
            @Override public boolean isCreative() { return false; }
            @Override public boolean isSpectator() { return false; }
        };
        ItemFood item = (ItemFood) ForgeRegistries.ITEMS.getValue(id(name));
        ItemStack stack = new ItemStack(item);
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        assertEquals(EnumRarity.EPIC, item.getForgeRarity(stack));
        assertEquals(EnumAction.EAT, item.getItemUseAction(stack));
        assertEquals(32, item.getMaxItemUseDuration(stack));
        assertEquals(EnumActionResult.SUCCESS, item.onItemRightClick(world, player, EnumHand.MAIN_HAND).getType());
        player.getFoodStats().setFoodLevel(5);
        player.getFoodStats().setFoodSaturationLevel(0F);
        assertTrue(item.onItemUseFinish(stack, world, player).isEmpty());
        assertEquals(5 + hunger, player.getFoodStats().getFoodLevel());
        assertEquals(saturation, player.getFoodStats().getSaturationLevel(), 1e-6F);
        return player;
    }

    private static void effect(EntityPlayer player, Potion type, int duration, int level) {
        PotionEffect effect = player.getActivePotionEffect(type);
        assertNotNull(type.getName(), effect);
        assertEquals(duration, effect.getDuration());
        assertEquals(level, effect.getAmplifier());
    }

    private static ResourceLocation id(String path) { return PortContent.id(path); }
}
