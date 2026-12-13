package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BeeDefinitionTest {
    private static final String CORE = "resourcefulbees:core/v1";
    private static final ResourceLocation LOCAL_BEE = id("r67_local_bee");
    private static final ResourceLocation POPPY = new ResourceLocation("minecraft", "poppy");

    @Test
    public void omittedCoreDoesNotMakePoppyAFlower() throws Exception {
        BeeDefinition bee = BeeDefinition.decode(BundledDefaults.load(), LOCAL_BEE, new JsonObject());
        assertTrue(bee.flowers().isEmpty());
        assertFalse(bee.matchesFlower(POPPY));
        assertTrue(bee.entityFlowers().isEmpty());
        assertEquals(2400, bee.hiveTime());
        assertFalse(bee.honeycomb().isPresent());
    }

    @Test
    public void presentCoreWithoutFlowerDefaultsToPoppy() throws Exception {
        JsonObject raw = new JsonObject();
        raw.add(CORE, new JsonObject());
        BeeDefinition bee = BeeDefinition.decode(BundledDefaults.load(), LOCAL_BEE, raw);
        assertEquals(Collections.singleton(POPPY), bee.flowers().ids());
        assertTrue(bee.matchesFlower(POPPY));
    }

    @Test
    public void presentCoreWithExplicitEmptyFlowerDoesNotDefaultToPoppy() throws Exception {
        JsonObject raw = new JsonObject();
        JsonObject core = new JsonObject();
        core.add("flower", new JsonArray());
        raw.add(CORE, core);
        BeeDefinition bee = BeeDefinition.decode(BundledDefaults.load(), LOCAL_BEE, raw);
        assertTrue(bee.flowers().isEmpty());
        assertFalse(bee.matchesFlower(POPPY));
    }

    @Test
    public void decodesTheCoalBeeWithoutReplacingItsFlowerOrAssets() throws Exception {
        BeeDefinition bee = BeeDefinition.load(BundledDefaults.load(), new ResourceLocation("resourcefulbees:coal_bee"));
        assertTrue(bee.matchesFlower(new ResourceLocation("minecraft:coal_block")));
        assertFalse(bee.matchesFlower(new ResourceLocation("minecraft:poppy")));
        assertEquals(new ResourceLocation("minecraft:coal"), bee.honeycomb().get());
        assertEquals(600, bee.hiveTime());
        assertEquals(4, bee.feedAmount());
        assertEquals(new ResourceLocation("resourcefulbees:ore"), bee.model());
        assertEquals("ores/coal/coal_bee", bee.texture());
        assertEquals("custom_nectar", bee.layers().get(0).texture());
        assertEquals(0x494b3f, bee.layers().get(0).color().rgb());
        assertEquals(0x8f8f8f, bee.eggColor());
    }

    @Test
    public void decodesEveryDefaultAndRetainsRegistryPredicateForms() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        Set<ResourceLocation> ids = defaults.ids(BundledDefaults.Kind.BEE);
        Set<ResourceLocation> outputs = new HashSet<>();
        for (ResourceLocation definition : defaults.ids(BundledDefaults.Kind.HONEYCOMB)) {
            for (CombVariation output : CombVariation.load(defaults, definition)) outputs.add(output.id());
        }
        assertEquals(25, ids.size());
        for (ResourceLocation id : ids) {
            BeeDefinition bee = BeeDefinition.load(defaults, id);
            assertEquals(id, bee.id());
            assertFalse(bee.flowers().isEmpty());
            assertFalse(bee.feedItems().isEmpty());
            assertEquals(id("bee"), bee.animation());
            bee.honeycomb().ifPresent(comb -> assertTrue(outputs.contains(comb)));
            for (BeeDefinition.Family family : bee.families()) {
                assertTrue(ids.contains(family.first()));
                assertTrue(ids.contains(family.second()));
            }
        }
        BeeDefinition diamond = BeeDefinition.load(defaults, id("diamond_bee"));
        assertEquals(new ResourceLocation("c", "storage_blocks/diamond"), diamond.flowers().tag().get());
        assertEquals(new ResourceLocation("minecraft:lava_bucket"), diamond.feedItems().ids().iterator().next());
        assertEquals(new ResourceLocation("minecraft:bucket"), diamond.feedReturnItem().get().itemId());
        assertEquals(BeeDefinition.Layer.Effect.ENCHANTED, diamond.layers().get(0).effect());
        assertEquals("crystals", diamond.layers().get(0).bone());
        BeeDefinition dragon = BeeDefinition.load(defaults, id("dragon_bee"));
        assertEquals(id("wither_bee"), dragon.families().get(0).first());
        assertEquals(id("ender_bee"), dragon.families().get(0).second());
        assertEquals(0.25D, dragon.families().get(0).chance(), 0.0D);
        BeeDefinition icy = BeeDefinition.load(defaults, id("icy_bee"));
        assertFalse(icy.honeycomb().isPresent());
        assertEquals(0.75F, icy.sizeModifier(), 0.0F);
        BeeDefinition skeleton = BeeDefinition.load(defaults, id("skeleton_bee"));
        assertEquals(id("base"), skeleton.model());
        assertEquals(new ResourceLocation("minecraft:flowers"), skeleton.feedItems().tag().get());
        BeeDefinition rainbow = BeeDefinition.load(defaults, id("rgbee_bee"));
        assertTrue(rainbow.layers().get(0).color().animated());
        assertEquals(BeeDefinition.Layer.Effect.GLOW, rainbow.layers().get(0).effect());
    }

    @Test
    public void mergesBundledTraitProfilesUsingTheSourceFieldsAndCodecFallbacks() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        BeeDefinition coal = BeeDefinition.load(defaults, id("coal_bee"));
        assertFalse(coal.traits().hasTraits());
        assertEquals(Double.valueOf(10), coal.combat().attributes.get(new ResourceLocation("minecraft:max_health")));
        assertEquals(Double.valueOf(1), coal.combat().attributes.get(new ResourceLocation("minecraft:attack_damage")));
        BeeTraits dragon = BeeDefinition.load(defaults, id("dragon_bee")).traits();
        assertTrue(dragon.hasTraits());
        assertTrue(dragon.abilities.contains(id("teleport")));
        assertTrue(dragon.damageImmunities.contains("lava"));
        assertTrue(dragon.damageImmunities.contains("wither"));
        assertTrue(dragon.potionImmunities.contains(new ResourceLocation("minecraft:wither")));
        assertTrue(dragon.particles.contains(new ResourceLocation("minecraft:portal")));
        assertFalse(dragon.canPoison());
        BeeTraits zombie = BeeDefinition.load(defaults, id("zombee_bee")).traits();
        BeeTraits.Effect hunger = zombie.stingEffects.iterator().next();
        assertEquals(new ResourceLocation("minecraft:hunger"), hunger.id);
        assertEquals(1, hunger.strength); // The shipped 20 is outside the source codec's 0-4 range.
        BeeTraits beeper = BeeDefinition.load(defaults, id("beeper_bee")).traits();
        assertEquals(4, beeper.damageTypes.iterator().next().amplifier);
        assertFalse(beeper.canPoison());
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
}
