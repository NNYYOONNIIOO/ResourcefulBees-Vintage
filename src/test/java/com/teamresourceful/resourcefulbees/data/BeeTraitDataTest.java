package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Set;

import static org.junit.Assert.*;

public final class BeeTraitDataTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();
    private static final ResourceLocation GUARD = new ResourceLocation("resourcefulbees", "guard");
    private static final ResourceLocation FIRE = new ResourceLocation("a", "nested/fire");
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees", "fixture_bee");

    @Test public void packsOverrideLocalTraitsAndPacketsCarryServerProfiles() throws IOException {
        Path config = temp.newFolder("config").toPath();
        write(config.resolve("bee_traits/Guard.json"), "{\"damageImmunities\":[\"cactus\"]}");
        Path packs = temp.newFolder("packs").toPath();
        Path world = packs.resolve("pack");
        write(world.resolve("pack.mcmeta"), "{\"pack\":{}}");
        write(world.resolve("data/resourcefulbees/resourcefulbees/traits/guard.json"),
                "{\"damageImmunities\":[\"magic\"],\"specialAbilities\":[\"a:nested/fire\"]}");
        write(world.resolve("data/a/resourcefulbees/abilities/nested/fire.json"), "{\"type\":\"resourcefulbees:flammable\",\"duration\":1}");
        BundledDefaults startup = BundledDefaults.loadStartup(config, false, false, false);
        BeeDefinition server = definition(startup, "{\"traits\":[\"resourcefulbees:guard\"],\"auraRange\":15,\"sculkCharge\":95}");
        BeeDefinition localClient = definition(startup, "{}");
        BeeTraitData candidate = prepare(config, packs, startup, server);
        assertEquals(9, candidate.abilityCount());
        assertNotNull(candidate.ability(FIRE));
        assertEquals(Collections.singleton(FIRE), candidate.profile(server).abilities);
        assertEquals(Collections.singleton("magic"), candidate.profile(server).damageImmunities);
        assertEquals(Collections.singleton("cactus"), server.traits().damageImmunities);

        BeeTraitData received = BeeTraitData.fromPacket(candidate.packet());
        assertEquals(candidate.traitIds(), received.traitIds());
        assertEquals(Collections.singleton(FIRE), received.profile(localClient).abilities);
        assertEquals(Collections.singleton("magic"), received.profile(localClient).damageImmunities);
        assertEquals(15, received.profile(localClient).auraRange);
        assertEquals(95, received.profile(localClient).sculkCharge);
        received.trait(GUARD).remove("damageImmunities");
        byte[] packet = candidate.packet();
        packet[0] = 0;
        assertTrue(received.trait(GUARD).has("damageImmunities"));
        assertNotEquals(0, candidate.packet()[0]);
    }

    @Test public void invalidAbilityAndCollisionsDoNotModifyThePreviousCandidate() throws IOException {
        Path config = temp.newFolder("config").toPath();
        Path packs = temp.newFolder("packs").toPath();
        Path folder = packs.resolve("fixture");
        write(folder.resolve("pack.mcmeta"), "{\"pack\":{}}");
        Path trait = folder.resolve("data/resourcefulbees/resourcefulbees/traits/guard.json");
        Path ability = folder.resolve("data/resourcefulbees/resourcefulbees/abilities/teleport.json");
        write(trait, "{\"damageImmunities\":[\"cactus\"]}");
        BundledDefaults startup = BundledDefaults.loadStartup(config, false, false, false);
        BeeDefinition bee = definition(startup, "{\"traits\":[\"resourcefulbees:guard\"]}");
        BeeTraitData previous = prepare(config, packs, startup, bee);

        write(trait, "{\"damageImmunities\":[\"magic\"],\"specialAbilities\":[\"testing:missing\"]}");
        IOException invalid = assertThrows(IOException.class, () -> prepare(config, packs, startup, bee));
        assertTrue(invalid.getMessage(), invalid.getMessage().contains("references unknown ability testing:missing"));
        assertTrue(invalid.getMessage(), invalid.getMessage().contains("guard.json"));
        write(ability, "{\"type\":\"resourcefulbees:teleport\"}");
        IOException reserved = assertThrows(IOException.class, () -> prepare(config, packs, startup, bee));
        assertTrue(reserved.getMessage(), reserved.getMessage().contains("conflicts with built-in ability resourcefulbees:teleport"));
        assertEquals(Collections.singleton("cactus"), previous.profile(bee).damageImmunities);

        Files.delete(ability);
        Files.delete(trait);
        assertFalse(prepare(config, packs, startup, bee).traitIds().contains(GUARD));
        assertTrue(previous.traitIds().contains(GUARD));
    }

    @Test public void rejectsUnboundedAndMalformedClientPayloads() {
        assertThrows(IOException.class, () -> BeeTraitData.fromPacket(new byte[BeeTraitData.MAX_PACKET_BYTES + 1]));
        assertThrows(IOException.class, () -> BeeTraitData.fromPacket("{}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> BeeTraitData.fromPacket(
                "{\"traits\":{},\"abilities\":{},\"profiles\":{\"a:bad\":{\"auraRange\":200}}}".getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void detailUsesTheSameDecodedTraitValuesAsGameplay() throws IOException {
        Path config = temp.newFolder("config").toPath();
        Path packs = temp.newFolder("packs").toPath();
        write(config.resolve("bee_traits/Guard.json"), "{\"damageImmunities\":[\"wither\",\"wither\"],"
                + "\"potionImmunities\":[\"minecraft:wither\"],\"potionDamageEffects\":[{\"effect\":\"minecraft:hunger\",\"strength\":20}],"
                + "\"damageTypes\":[{\"damageType\":\"set_on_fire\",\"amplifier\":2}],\"specialAbilities\":[\"resourcefulbees:teleport\"],"
                + "\"particleType\":[\"minecraft:portal\"],\"auras\":[{\"aura\":\"HEALING\",\"modifier\":2}]}");
        BundledDefaults startup = BundledDefaults.loadStartup(config, false, false, false);
        BeeDefinition bee = definition(startup, "{\"traits\":[\"resourcefulbees:guard\"]}");
        BeeTraitData snapshot = BeeTraitData.fromPacket(prepare(config, packs, startup, bee).packet());
        BeeTraits.TraitDetail detail = new BeeTraits.TraitDetail(snapshot.trait(GUARD));
        BeeTraits gameplay = snapshot.profile(bee);
        assertEquals(gameplay.stingEffects, detail.stingEffects);
        assertEquals(gameplay.damageImmunities, detail.damageImmunities);
        assertEquals(gameplay.potionImmunities, detail.potionImmunities);
        assertEquals(gameplay.damageTypes, detail.damageTypes);
        assertEquals(gameplay.abilities, detail.abilities);
        assertEquals(gameplay.particles, detail.particles);
        assertEquals(gameplay.auras, detail.auras);
        assertEquals(Collections.singleton("wither"), detail.damageImmunities);
        assertEquals(1, detail.stingEffects.iterator().next().strength);
        assertEquals(2, detail.auras.iterator().next().modifier);
        assertThrows(UnsupportedOperationException.class, () -> detail.damageImmunities.clear());
    }

    @Test public void malformedUnusedDisplaySectionsDoNotHideValidSections() {
        BeeTraits.TraitDetail detail = new BeeTraits.TraitDetail(new JsonParser().parse(
                "{\"potionImmunities\":false,\"auras\":[{\"aura\":\"UNKNOWN\"}],\"damageImmunities\":[\"hotFloor\"]}").getAsJsonObject());
        assertTrue(detail.potionImmunities.isEmpty());
        assertTrue(detail.auras.isEmpty());
        assertEquals(Collections.singleton("hotFloor"), detail.damageImmunities);
    }

    @Test public void auraOrdinalsMatchTheFixed26_3TypeOrder() {
        String[] names = {"BURNING", "pOtIoN", "HEALING", "EXPERIENCE", "DAMAGING", "EXPERIENCE_DRAIN"};
        for (int ordinal = 0; ordinal < names.length; ordinal++) {
            Set<BeeTraits.Aura> numeric = auraDetail("{\"aura\":" + ordinal + "}").auras;
            assertEquals("aura ordinal " + ordinal, 1, numeric.size());
            assertEquals(auraDetail("{\"aura\":\"" + names[ordinal] + "\"}").auras, numeric);
        }
        // Codec.INT narrows the JSON Number before the enum checks the bounds.
        assertEquals(auraDetail("{\"aura\":\"HEALING\"}").auras, auraDetail("{\"aura\":2.75}").auras);
    }

    @Test public void ordinalHealsMergeWithTheBundledNamedHealAfterDefaults() throws IOException {
        Path config = temp.newFolder("config").toPath();
        Path packs = temp.newFolder("packs").toPath();
        write(config.resolve("bee_traits/Guard.json"), "{\"auras\":[{\"aura\":2,\"modifier\":2,"
                + "\"damageEffect\":{\"source\":\"minecraft:generic\",\"hasEntity\":false,\"strength\":0},"
                + "\"potionEffect\":{\"effect\":\"minecraft:luck\",\"strength\":1},\"calmingDisabled\":false},"
                + "{\"aura\":2,\"modifier\":4}]}");
        BundledDefaults startup = BundledDefaults.loadStartup(config, true, false, false);
        BeeDefinition bee = definition(startup, "{\"traits\":[\"resourcefulbees:healer\",\"resourcefulbees:guard\"]}");
        BeeTraitData snapshot = prepare(config, packs, startup, bee);
        Set<BeeTraits.Aura> expected = auraDetail("{\"aura\":\"HEALING\",\"modifier\":2},{\"aura\":\"HEALING\",\"modifier\":4}").auras;
        Set<BeeTraits.Aura> merged = snapshot.profile(bee).auras;
        assertEquals("identical heals merge but the distinct modifier survives", 2, merged.size());
        assertEquals(expected, merged);
        assertEquals(expected, bee.traits().auras);
        assertEquals(expected, BeeTraitData.fromPacket(snapshot.packet()).profile(bee).auras);
    }

    @Test public void invalidAuraSelectorsUseTheExistingEmptySectionFallback() {
        for (String token : new String[]{"-1", "6", "\"2\"", "true", "null"}) {
            BeeTraits.TraitDetail detail = new BeeTraits.TraitDetail(new JsonParser().parse("{\"damageImmunities\":[\"cactus\"],"
                    + "\"auras\":[{\"aura\":\"HEALING\"},{\"aura\":" + token + "}]}").getAsJsonObject());
            assertTrue("invalid aura selector " + token, detail.auras.isEmpty());
            assertEquals(Collections.singleton("cactus"), detail.damageImmunities);
        }
    }

    private static BeeTraits.TraitDetail auraDetail(String entries) {
        return new BeeTraits.TraitDetail(new JsonParser().parse("{\"auras\":[" + entries + "]}").getAsJsonObject());
    }

    private static BeeTraitData prepare(Path config, Path packs, BundledDefaults startup, BeeDefinition bee) throws IOException {
        return BeeTraitData.prepare(config, packs, Collections.emptyList(), startup, Collections.singletonList(bee));
    }

    private static BeeDefinition definition(BundledDefaults startup, String trait) {
        return BeeDefinition.decode(startup, BEE, new JsonParser().parse(
                "{\"resourcefulbees:trait/v1\":" + trait + "}").getAsJsonObject());
    }

    private static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }
}
