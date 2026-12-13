package com.teamresourceful.resourcefulbees.data;

import net.minecraft.block.BlockBed;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;

import static org.junit.Assert.*;

public class DevSupporterBeeDefinitionTest {
    @Test
    public void decodesEachOriginalDefinitionWithoutChangingItsDefaults() throws Exception {
        BundledDefaults defaults = BundledDefaults.load(true, true);
        BeeDefinition kitten = check(defaults, "kitten", "beds", "catnip", 600, 0.75F, 0xEAA939, "kitten");
        assertEquals(0D, kitten.combat().attributes.get(mc("attack_damage")), 0D);
        assertEquals(2, kitten.traits().stingEffects.iterator().next().strength);
        assertEquals(mc("speed"), kitten.traits().stingEffects.iterator().next().id);
        assertEquals(1, kitten.layers().size());
        assertTrue(kitten.layers().get(0).pollen());
        assertEquals(0xFFDCC4, kitten.layers().get(0).color().rgb());
        assertEquals("custom_nectar", kitten.layers().get(0).texture());

        BeeDefinition oreo = check(defaults, "oreo", "flowers", "oreo", 6000, 1.25F, 0x442920, "oreo");
        assertEquals(1D, oreo.combat().attributes.get(mc("attack_damage")), 0D);
        assertEquals(2D, oreo.combat().attributes.get(mc("max_health")), 0D);
        assertEquals(5D, oreo.combat().attributes.get(mc("armor")), 0D);
        assertEquals(10D, oreo.combat().attributes.get(mc("armor_toughness")), 0D);
        assertEquals(3D, oreo.combat().attributes.get(mc("attack_knockback")), 0D);
        assertEquals(mc("instant_health"), oreo.traits().stingEffects.iterator().next().id);

        BeeDefinition yeti = check(defaults, "yeti", "flowers", null, 4000, 1.25F, 0xE9F4F6, "oreo");
        assertEquals(id("mutations/yeti"), yeti.mutation().get());
        // The source writes mutationCount: 1, but MutationData's codec reads count with default 10.
        assertEquals(10, yeti.mutationLimit());
        assertEquals(0D, yeti.combat().attributes.get(mc("attack_damage")), 0D);
        assertEquals(2D, yeti.combat().attributes.get(mc("max_health")), 0D);

        BeeDefinition abbee = check(defaults, "abbee", "beds", "abbee", 600, 0.75F, 0xE5DED5, "clingy");
        assertTrue(abbee.combat().passive);
        assertEquals(20D, abbee.combat().attributes.get(mc("max_health")), 0D);
        assertEquals(Collections.singleton(id("clingy")), abbee.traits().abilities);
    }

    @Test
    public void bedsMatchBothHalvesButNotFlowersOrWool() throws Exception {
        Bootstrap.register();
        BundledDefaults defaults = BundledDefaults.load(true, true);
        assertTrue(LegacyBeeIngredients.canResolveTag(mc("beds")));
        for (String bee : new String[] {"kitten_bee", "abbee_bee"}) {
            BeeSelector beds = BeeDefinition.load(defaults, id(bee)).flowers();
            for (BlockBed.EnumPartType part : BlockBed.EnumPartType.values()) {
                assertTrue(matches(beds, Blocks.BED.getDefaultState().withProperty(BlockBed.PART, part)));
            }
            assertFalse(matches(beds, Blocks.WOOL.getDefaultState()));
            assertFalse(matches(beds, Blocks.YELLOW_FLOWER.getDefaultState()));
        }
        for (String bee : new String[] {"oreo_bee", "yeti_bee"}) {
            BeeSelector flowers = BeeDefinition.load(defaults, id(bee)).flowers();
            assertTrue(matches(flowers, Blocks.YELLOW_FLOWER.getDefaultState()));
            assertFalse(matches(flowers, Blocks.BED.getDefaultState()));
        }
    }

    @Test
    public void starryUsesTheBeaconQueenAndActualTraitCodecDefaults() throws Exception {
        BundledDefaults defaults = BundledDefaults.load(true, false);
        BeeDefinition bee = BeeDefinition.load(defaults, id("starry_bee"));
        assertEquals(Collections.singleton(mc("beacon")), bee.flowers().ids());
        assertEquals(mc("starry"), bee.honeycomb().get());
        assertEquals(id("mutations/starry"), bee.mutation().get());
        assertEquals(1, bee.mutationLimit());
        assertEquals(1200, bee.hiveTime());
        assertEquals(1.25F, bee.sizeModifier(), 0F);
        assertEquals(id("queen"), bee.model());
        assertEquals("starry/starry_bee", bee.texture());
        assertEquals(0xFFA500, bee.eggColor());
        assertEquals(0xFFA500, bee.jarColor().rgb());
        assertEquals(1, bee.layers().size());
        assertEquals(BeeDefinition.Layer.Effect.GLOW, bee.layers().get(0).effect());
        assertEquals(0xFFA500, bee.layers().get(0).color().rgb());
        assertEquals("starry/starry_bee_emissive", bee.layers().get(0).texture());
        assertTrue(bee.combat().invulnerable);
        assertFalse(bee.combat().removeStingerOnAttack);
        assertFalse(bee.combat().inflictsPoison);
        assertEquals(0D, bee.combat().attributes.get(mc("attack_damage")), 0D);
        assertEquals(20D, bee.combat().attributes.get(mc("max_health")), 0D);
        BeeTraits traits = bee.traits();
        assertEquals(Collections.singleton(id("starry")), traits.ids);
        assertEquals(Collections.singleton(id("spider")), traits.abilities);
        assertTrue("The legacy particles key does not belong to the upstream codec", traits.particles.isEmpty());
        assertEquals(7, traits.potionImmunities.size());
        assertEquals(3, traits.auras.size());
        BeeTraits.Aura damage = traits.auras.stream().filter(aura -> aura.type == BeeTraits.Aura.Type.DAMAGING).findFirst().get();
        assertEquals(mc("generic"), damage.damageSource);
        assertEquals(5, damage.damageStrength);
        BeeTraits.Aura potion = traits.auras.stream().filter(aura -> aura.type == BeeTraits.Aura.Type.POTION).findFirst().get();
        assertEquals(mc("wither"), potion.potion.id);
        assertEquals(1, traits.damageTypes.size());
        assertEquals("OUT_OF_WORLD", traits.damageTypes.iterator().next().type);
    }

    private static BeeDefinition check(BundledDefaults defaults, String path, String flowerTag, String output,
                                       int time, float size, int color, String trait) {
        ResourceLocation id = id(path + "_bee");
        BeeDefinition bee = BeeDefinition.load(defaults, id);
        assertEquals(mc(flowerTag), bee.flowers().tag().get());
        assertEquals(output == null ? null : mc(output), bee.honeycomb().orElse(null));
        assertEquals(time, bee.hiveTime());
        assertEquals(size, bee.sizeModifier(), 0F);
        assertEquals(color, bee.eggColor());
        assertEquals(color, bee.jarColor().rgb());
        assertFalse(bee.combat().removeStingerOnAttack);
        assertFalse(bee.combat().inflictsPoison);
        assertEquals(Collections.singleton(id(trait)), bee.traits().ids);
        assertTrue(defaults.definition(BundledDefaults.Kind.BEE, id).get().has("resourcefulbees:core/v1"));
        return bee;
    }

    private static boolean matches(BeeSelector selector, IBlockState state) {
        IBlockAccess access = (IBlockAccess) Proxy.newProxyInstance(IBlockAccess.class.getClassLoader(),
                new Class<?>[]{IBlockAccess.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getBlockState")) return state;
                    if (method.getName().equals("getTileEntity")) return null;
                    throw new UnsupportedOperationException(method.getName());
                });
        return LegacyBeeIngredients.isFlower(selector, access, BlockPos.ORIGIN);
    }

    private static ResourceLocation mc(String path) { return new ResourceLocation("minecraft", path); }
    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
}
