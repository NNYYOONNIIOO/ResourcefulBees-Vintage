package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraits;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.MobEffects;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public final class R84PotionTraitIdsTest {
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees", "r84_potion_fixture_bee");
    private static final ResourceLocation SCORCH = new ResourceLocation("r84", "scorch");
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void upperCaseStingDoesNotDealNativeInstantDamage() throws IOException {
        Path config = temp.newFolder("config").toPath();
        write(config, "bee_traits/r84_bad_sting.json", "{\"potionDamageEffects\":["
                + "{\"effect\":\"minecraft:INSTANT_DAMAGE\",\"strength\":0}]}");
        write(config, "bee_traits/r84_valid_sting.json", "{\"potionDamageEffects\":["
                + "{\"effect\":\":instant_damage\",\"strength\":0}]}");
        BundledDefaults defaults = BundledDefaults.loadStartup(config, false, false, false);
        BeeDefinition bad = bee(defaults, "\"resourcefulbees:r84_bad_sting\"");
        StingTarget validHit = sting(bee(defaults, "\"resourcefulbees:r84_valid_sting\""));
        assertEquals(4F, validHit.getHealth(), 0F);
        StingTarget badHit = sting(bad);
        assertEquals("malformed ID must not apply instant damage", 10F, badHit.getHealth(), 0F);
        assertEquals(1, bad.traits().stingEffects.size());
        assertTrue(badHit.isPotionActive(MobEffects.LUCK));
        assertEquals(0, badHit.getActivePotionEffect(MobEffects.LUCK).getAmplifier());
        assertFalse(bad.traits().canPoison());
    }

    @Test public void packBadImmunityIdDropsOnlyItsTraitSection() throws IOException {
        Path config = temp.newFolder("config").toPath();
        write(config, "bee_traits/r84_ward.json", "{\"potionImmunities\":[\"poison\"]}");
        write(config, "bee_traits/r84_wither_ward.json", "{\"potionImmunities\":[\":wither\"]}");
        BundledDefaults defaults = BundledDefaults.loadStartup(config, false, false, false);
        BeeDefinition bee = bee(defaults, "\"resourcefulbees:r84_ward\",\"resourcefulbees:r84_wither_ward\"");
        assertEquals(new HashSet<>(Arrays.asList(mc("poison"), mc("wither"))), bee.traits().potionImmunities);
        Path packs = packs();
        write(packs, "high/data/resourcefulbees/resourcefulbees/traits/r84_ward.json",
                "{\"potionImmunities\":[\"poison\",\"minecraft:WITHER\"],\"damageImmunities\":[\"cactus\"],"
                        + "\"specialAbilities\":[\"r84:scorch\"]}");
        write(packs, "high/data/r84/resourcefulbees/abilities/scorch.json",
                "{\"type\":\"resourcefulbees:flammable\",\"displayItem\":\"minecraft:stick\",\"duration\":7,\"cooldown\":20}");

        BeeTraitData snapshot = prepare(config, packs, defaults, bee);
        for (BeeTraitData data : Arrays.asList(snapshot, BeeTraitData.fromPacket(snapshot.packet()))) {
            BeeTraits profile = data.profile(bee);
            assertEquals("only the other trait's potion immunity survives", Collections.singleton(mc("wither")),
                    profile.potionImmunities);
            assertEquals(Collections.singleton("cactus"), profile.damageImmunities);
            assertEquals(Collections.singleton(SCORCH), profile.abilities);
            assertEquals(7, data.ability(SCORCH).duration());
            assertEquals(20, data.ability(SCORCH).cooldown());
            assertEquals(mc("stick"), data.ability(SCORCH).displayItem());
        }
    }

    @Test public void packAuraFallbackCoalescesWithOnlyTheEqualAura() throws IOException {
        Path config = temp.newFolder("config").toPath();
        write(config, "bee_traits/r84_luck.json", "{\"auras\":["
                + "{\"aura\":\"POTION\",\"potionEffect\":{\"effect\":\":luck\",\"strength\":2}},"
                + "{\"aura\":\"POTION\",\"potionEffect\":{\"effect\":\"luck\",\"strength\":3}}]}");
        BundledDefaults defaults = BundledDefaults.loadStartup(config, false, false, false);
        BeeDefinition bee = bee(defaults, "\"resourcefulbees:r84_luck\",\"r84:aura\"");
        Path packs = packs();
        write(packs, "high/data/r84/resourcefulbees/traits/aura.json", "{\"auras\":["
                + "{\"aura\":\"POTION\",\"potionEffect\":{\"effect\":\"minecraft:INSTANT_DAMAGE\",\"strength\":2}}]}");
        BeeTraitData snapshot = prepare(config, packs, defaults, bee);
        for (BeeTraitData data : Arrays.asList(snapshot, BeeTraitData.fromPacket(snapshot.packet()))) {
            BeeTraits profile = data.profile(bee);
            assertEquals("equal fallback aura must not stack", 2, profile.auras.size());
            assertTrue(profile.auras.stream().allMatch(aura -> mc("luck").equals(aura.potion.id)));
            assertEquals(new HashSet<>(Arrays.asList(2, 3)),
                    profile.auras.stream().map(aura -> aura.potion.strength).collect(Collectors.toSet()));

            BeeTraits.TraitDetail authored = new BeeTraits.TraitDetail(data.trait(new ResourceLocation("r84", "aura")));
            assertEquals(1, authored.auras.size());
            BeeTraits.Aura fallback = authored.auras.iterator().next();
            assertEquals(BeeTraits.Aura.Type.POTION, fallback.type);
            assertEquals(mc("luck"), fallback.potion.id);
            assertEquals(2, fallback.potion.strength);
        }
    }

    @Test public void legalSpellingsCoalesceAndModEffectsStayLateBound() {
        BeeTraits.TraitDetail detail = new BeeTraits.TraitDetail(json("{\"potionImmunities\":["
                + "\"poison\",\":poison\",\"minecraft:poison\",\"r84:late_effect\"],\"potionDamageEffects\":["
                + "{\"effect\":\"r84:late_effect\"},{\"effect\":\":minecraft:instant_damage\",\"strength\":2}]}"));
        ResourceLocation late = new ResourceLocation("r84", "late_effect");
        assertEquals(new HashSet<>(Arrays.asList(mc("poison"), late)), detail.potionImmunities);
        assertTrue(detail.stingEffects.stream().anyMatch(effect -> late.equals(effect.id) && effect.strength == 1));
        assertTrue("a double separator falls back without dropping strength", detail.stingEffects.stream()
                .anyMatch(effect -> mc("luck").equals(effect.id) && effect.strength == 2));
    }

    private Path packs() throws IOException {
        Path packs = temp.newFolder("packs").toPath();
        write(packs, "high/pack.mcmeta", "{\"pack\":{}}");
        return packs;
    }

    private static BeeTraitData prepare(Path config, Path packs, BundledDefaults defaults, BeeDefinition bee) throws IOException {
        return BeeTraitData.prepare(config, packs, Collections.emptyList(), defaults, Collections.singletonList(bee));
    }

    private static BeeDefinition bee(BundledDefaults defaults, String traitIds) {
        return BeeDefinition.decode(defaults, BEE, json("{\"resourcefulbees:trait/v1\":{\"traits\":[" + traitIds + "]}}"));
    }

    private static JsonObject json(String value) { return new JsonParser().parse(value).getAsJsonObject(); }
    private static ResourceLocation mc(String path) { return new ResourceLocation("minecraft", path); }

    private static void write(Path root, String relative, String value) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, value.getBytes(StandardCharsets.UTF_8));
    }

    private static StingTarget sting(BeeDefinition definition) {
        World world = new StingWorld();
        EntityResourcefulBee bee = new EntityResourcefulBee(world, definition) {};
        StingTarget victim = new StingTarget(world);
        BeeTraitBehavior.sting(bee, victim);
        victim.tickEffects();
        return victim;
    }

    private static final class StingTarget extends EntityPig {
        StingTarget(World world) { super(world); }
        void tickEffects() { updatePotionEffects(); }
    }

    /** No save, chunks or ticking server; only the production sting and the native target's effects tick. */
    private static final class StingWorld extends World {
        StingWorld() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "r84-sting"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
            worldInfo.setDifficulty(EnumDifficulty.NORMAL);
        }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
