package local.rb26.locator;

import com.teamresourceful.resourcefulbees.api.registry.BeeRegistry;
import com.teamresourceful.resourcefulbees.common.components.BeeLocatorData;
import com.teamresourceful.resourcefulbees.common.components.JarOccupant;
import com.teamresourceful.resourcefulbees.common.entities.CustomBeeEntityType;
import com.teamresourceful.resourcefulbees.common.items.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.common.items.locator.BeeLocatorWorker;
import com.teamresourceful.resourcefulbees.common.items.locator.DimensionalBeeHolder;
import com.teamresourceful.resourcefulbees.common.lib.constants.ModConstants;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModDataComponents;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModItems;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(LocatorProbe.ID)
public final class LocatorProbe {
    static final String ID = "rb26_locator_probe";
    private static final Identifier TEST = Identifier.fromNamespaceAndPath(ID, "locator");
    private static final Identifier EMERALD = rb("emerald_bee"), ZOMBEE = rb("zombee_bee"), ENDER = rb("ender_bee");
    private static final Identifier OCEAN = Identifier.withDefaultNamespace("ocean"), PLAINS = Identifier.withDefaultNamespace("plains");
    private static final Identifier HILLS = Identifier.withDefaultNamespace("windswept_hills");
    private static final int SLOT = 0;
    private static final List<String> ROWS = new ArrayList<>();
    private static Path profile;

    public LocatorProbe(IEventBus bus) {
        var functions = DeferredRegister.create(Registries.TEST_FUNCTION, ID);
        functions.register(TEST.getPath(), () -> LocatorProbe::test);
        functions.register(bus);
        bus.addListener(this::register);
    }

    private void register(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(Identifier.fromNamespaceAndPath(ID, "empty"), new TestEnvironmentDefinition.AllOf(List.of()));
        event.registerTest(TEST, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, TEST),
                new TestData<>(env, Identifier.withDefaultNamespace("empty"), 100, 0, true)));
    }

    public static void run(Path directory) throws Exception {
        profile = directory;
        require(SharedConstants.getCurrentVersion().id().equals("26.3"), "wrong Minecraft version");
        var storage = LevelStorageSource.createDefault(directory.resolve("test-worlds")).createAccess("locator");
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(TEST.toString()), false, 1))
                .getRunningThread().join();
    }

    private record Domain(TreeSet<Identifier> biomes, TreeSet<Identifier> bees) {
        String row(String profileName, Identifier dimension) {
            return String.join("\t", profileName, dimension.toString(), join(biomes), join(bees));
        }
    }

    private static String join(TreeSet<Identifier> ids) {
        return ids.stream().map(Identifier::toString).collect(Collectors.joining(","));
    }

    private static Domain domain(BiomeSource source) {
        var result = new Domain(new TreeSet<>(), new TreeSet<>());
        for (Holder<Biome> holder : source.possibleBiomes()) {
            if (!holder.isBound()) continue;
            result.biomes().add(holder.unwrapKey().orElseThrow().identifier());
            var setting = holder.value().getModifiedEnvironmentAttributes().get(EnvironmentAttributes.NATURAL_MOB_SPAWNS);
            if (setting == null) continue;
            var spawns = setting.applyModifier(MobSpawnSettings.EMPTY).getMobsInCategory(ModConstants.RESOURCEFUL_BEE_CATEGORY);
            if (spawns == null) continue;
            for (var spawn : spawns.unwrap()) {
                if (spawn.value().type() instanceof CustomBeeEntityType bee) result.bees().add(bee.getBeeType());
            }
        }
        return result;
    }

    private static void locatorDomains(ServerLevel level) {
        var result = new ArrayList<String>();
        result.add("profile\tdimension\tpossible_biomes\tlocator_bees");
        try {
            var server = level.getServer();
            // GameTest has no player datapack sync; call the actual updater that sync normally uses.
            var refresh = DimensionalBeeHolder.class.getDeclaredMethod("updateBees", MinecraftServer.class);
            refresh.setAccessible(true);
            refresh.invoke(null, server);
            for (var gameLevel : server.getAllLevels()) {
                Domain live = domain(gameLevel.getChunkSource().getGenerator().getBiomeSource());
                require(live.bees().equals(new TreeSet<>(DimensionalBeeHolder.getBees(gameLevel.dimension()))),
                        "projection must match the pinned locator menu in the live flat dimension " + gameLevel.dimension());
                result.add(live.row("live_gametest", gameLevel.dimension().identifier()));
            }
            var registry = level.registryAccess().lookupOrThrow(Registries.WORLD_PRESET);
            for (var preset : List.of(WorldPresets.NORMAL, WorldPresets.LARGE_BIOMES, WorldPresets.AMPLIFIED,
                    WorldPresets.SINGLE_BIOME_SURFACE, WorldPresets.FLAT, WorldPresets.DEBUG)) {
                var generated = registry.getOrThrow(preset).value().createWorldDimensions().dimensions();
                for (var dimension : List.of(LevelStem.OVERWORLD, LevelStem.NETHER, LevelStem.END)) {
                    var fromPreset = domain(generated.get(dimension).generator().getBiomeSource());
                    result.add(fromPreset.row(preset.identifier().getPath(), dimension.identifier()));
                }
            }
            result.subList(1, result.size()).sort(String::compareTo);
            Files.writeString(profile.resolve("locator-domains.tsv"), String.join("\n", result) + "\n");
        } catch (ReflectiveOperationException | java.io.IOException failure) {
            throw new AssertionError("locator candidate domain probe failed", failure);
        }
    }

    private static void test(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        if (!Files.exists(profile.resolve("ocean-negative"))) locatorDomains(level);
        ServerPlayer player = helper.makeMockServerPlayerInLevel(); // Vanilla helper, EmbeddedChannel only.
        player.getAbilities().instabuild = false;
        require(!player.hasDisconnected(), "mock player is disconnected");
        BlockPos center = helper.absolutePos(BlockPos.ZERO);
        var origin = new ChunkPos(center.getX() >> 4, center.getZ() >> 4);
        var northWest = new ChunkPos(origin.x() - 1, origin.z() - 1);
        var southWest = new ChunkPos(origin.x() - 1, origin.z() + 1);
        Identifier originBiome = Files.exists(profile.resolve("ocean-negative")) ? OCEAN : PLAINS;
        stageBiome(level, origin, originBiome);
        stageBiome(level, northWest, HILLS);
        stageBiome(level, southWest, HILLS);
        int lowY = 81, sampleY = 100;
        BlockPos start = origin.getMiddleBlockPosition(lowY);
        BlockPos expected = northWest.getMiddleBlockPosition(sampleY);
        BlockPos competing = southWest.getMiddleBlockPosition(sampleY);
        require(level.getBiome(start).unwrapKey().orElseThrow().identifier().equals(originBiome), "origin biome");
        require(level.getBiome(expected).unwrapKey().orElseThrow().identifier().equals(HILLS), "north-west biome");
        require(level.getBiome(competing).unwrapKey().orElseThrow().identifier().equals(HILLS), "south-west biome");
        move(player, start);
        recipes(level);

        ItemStack locator = new ItemStack(ModItems.BEE_LOCATOR.get());
        require(locator.getMaxStackSize() == 1, "locator is stackable");
        BeeLocatorItem.run(player, ZOMBEE, -1);
        BeeLocatorItem.run(player, ZOMBEE, player.getInventory().getContainerSize());
        BeeLocatorItem.run(player, ZOMBEE, SLOT); // Empty slot.
        player.getInventory().setItem(SLOT, locator);
        BeeLocatorData prior = new BeeLocatorData(new BlockPos(-31, 64, 99), OCEAN, ENDER, Level.END);
        locator.set(ModDataComponents.BEE_LOCATOR_DATA.get(), prior);
        BeeLocatorItem.run(player, EMERALD, SLOT);
        BeeLocatorItem.run(player, ENDER, SLOT); // Duplicate key; must not replace target.
        require(searching(locator) && prior.equals(data(locator)), "pending should retain previous binding");
        var nbt = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var saved = ItemStack.CODEC.parse(nbt, ItemStack.CODEC.encodeStart(nbt, locator).getOrThrow()).getOrThrow();
        require(!searching(saved) && prior.equals(data(saved)), "persistent and transient components");
        var bytes = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        try {
            ItemStack.STREAM_CODEC.encode(bytes, locator);
            ItemStack network = ItemStack.STREAM_CODEC.decode(bytes);
            require(searching(network) && prior.equals(data(network)), "inventory stream components");
        } finally {
            bytes.release();
        }
        // Move horizontally too: the origin is captured at request time, whereas Y is read per sample.
        move(player, competing);
        ROWS.add("queued origin=" + start.toShortString() + " newPlayer=" + competing.toShortString()
                + " searching=true priorRetained=true saveSearch=false wireSearch=true");
        helper.runAfterDelay(5, () -> {
            BeeLocatorData bound = data(locator);
            require(bound != null && bound.position().equals(expected) && bound.biome().equals(HILLS)
                    && bound.bee().equals(EMERALD) && bound.dimension().equals(level.dimension()), "unexpected binding " + bound);
            require(!searching(locator) && player.getCooldowns().isOnCooldown(locator), "success cleanup / survival cooldown");
            BeeLocatorItem.run(player, ENDER, SLOT);
            require(!searching(locator) && bound.equals(data(locator)), "cooldown did not reject new request");
            ROWS.add("natural world post-ticks hit=" + bound + " originBiome=" + originBiome
                    + " noLiveBeeNeeded=true survivalCooldown=true");

            player.getCooldowns().removeCooldown(rb("bee_locator"));
            int screenSlot = player.getInventory().getContainerSize() - 1;
            int offhandSlot = Inventory.SLOT_OFFHAND;
            ItemStack offhand = new ItemStack(ModItems.BEE_LOCATOR.get());
            player.getInventory().setItem(offhandSlot, offhand);
            require(player.getOffhandItem() == offhand && screenSlot != offhandSlot, "fixed offhand mapping changed");
            player.getAbilities().instabuild = true;
            player.getCooldowns().addCooldown(offhand, 30);
            BeeLocatorItem.run(player, ZOMBEE, screenSlot);
            require(!searching(offhand), "screen chose a non-offhand slot that nevertheless queued a search");
            ROWS.add("fixed screen slot formula gives " + screenSlot + " vs true offhand " + offhandSlot
                    + "; same request using the screen slot did not start");
            BeeLocatorItem.run(player, ZOMBEE, offhandSlot);
            require(searching(offhand), "creative must bypass cooldown");
            player.getCooldowns().removeCooldown(rb("bee_locator"));
            helper.runAfterDelay(4, () -> {
                require(data(offhand) != null && data(offhand).position().equals(competing) && !searching(offhand)
                        && !player.getCooldowns().isOnCooldown(offhand), "creative offhand result or cooldown");
                require(level.getMaxLocalRawBrightness(competing) > 7, "test must be brighter than the Zombee spawn predicate");
                ROWS.add("creative offhand=" + offhandSlot + " hit=" + data(offhand)
                        + " brightness=" + level.getMaxLocalRawBrightness(competing) + " cooldownBypassed=true cooldownAdded=false");
                cancellation(helper, player, locator);
            });
        });
    }

    private static void cancellation(GameTestHelper helper, ServerPlayer player, ItemStack locator) {
        var previous = data(locator);
        BeeLocatorItem.run(player, ENDER, SLOT);
        require(searching(locator), "cancellation was not queued");
        player.getInventory().setItem(SLOT, ItemStack.EMPTY);
        helper.runAfterDelay(3, () -> {
            require(searching(locator) && previous.equals(data(locator)), "detached upstream marker or previous binding changed");
            require(!player.getCooldowns().isOnCooldown(locator), "cancel must not cool down");
            ROWS.add("slot removed: noCooldown=true detachedSearchMarker=true (not persisted)");
            ItemStack replacement = new ItemStack(ModItems.BEE_LOCATOR.get());
            player.getInventory().setItem(SLOT, replacement);
            BeeLocatorItem.run(player, ZOMBEE, SLOT);
            require(searching(replacement), "slot should be available after cancellation");
            helper.runAfterDelay(3, () -> {
                require(data(replacement) != null && !searching(replacement), "slot reuse");
                player.getAbilities().instabuild = false;
                boolean[] finished = {false};
                // Exercise production miss terminal behavior without waiting 39,602 ordinary ticks.
                var worker = new BeeLocatorWorker(player, SLOT, ENDER, 1, () -> finished[0] = true);
                require(worker.work() && !finished[0] && data(replacement) != null, "one-sample miss should be pending");
                require(!worker.work() && finished[0] && data(replacement) == null
                        && player.getCooldowns().isOnCooldown(replacement), "miss must clear binding and apply cooldown");
                ROWS.add("explicit worker range=1: misses windswept_hills for ender, exhausts next work, clears binding, survival cooldown=true");
                ROWS.add("PASS RB26 BEE LOCATOR");
                try {
                    Files.write(profile.resolve("locator-evidence.txt"), ROWS);
                } catch (java.io.IOException ex) {
                    throw new IllegalStateException(ex);
                }
                helper.succeed();
            });
        });
    }

    private static void recipes(ServerLevel level) {
        var manager = level.getServer().getRecipeManager();
        var locator = ModItems.BEE_LOCATOR.get();
        var normal = (ShapedRecipe) manager.byKey(ResourceKey.create(Registries.RECIPE, rb("bee_locator"))).orElseThrow().value();
        var jarRecipe = (ShapedRecipe) manager.byKey(ResourceKey.create(Registries.RECIPE, rb("crafting/bee_locator"))).orElseThrow().value();
        var e = ItemStack.EMPTY;
        var iron = new ItemStack(Items.IRON_INGOT);
        var compass = new ItemStack(Items.COMPASS);
        var rods = CraftingInput.of(3, 3, List.of(e, new ItemStack(Items.END_ROD), e, iron, compass, iron, iron,
                new ItemStack(Items.COMPARATOR), iron));
        var emptyJar = new ItemStack(ModItems.BEE_JAR.get());
        var captured = emptyJar.copy();
        var bee = BeeRegistry.get().getBeeData(ZOMBEE).entityType().create(level, EntitySpawnReason.COMMAND);
        require(bee != null && !bee.isAddedToLevel(), "fixture bee must not exist in the world");
        captured.set(ModDataComponents.JAR_BEE.get(), JarOccupant.from(bee));
        var wax = new ItemStack(ModItems.WAX.get());
        var withBee = CraftingInput.of(3, 3, List.of(captured, wax, captured, wax, compass, wax, captured, wax, captured));
        var withoutBee = CraftingInput.of(3, 3, List.of(emptyJar, wax, captured, wax, compass, wax, captured, wax, captured));
        require(normal.matches(rods, level) && normal.assemble(rods).is(locator), "end rod recipe");
        require(jarRecipe.matches(withBee, level) && jarRecipe.assemble(withBee).is(locator) && !jarRecipe.matches(withoutBee, level), "captured jar recipe");
        ROWS.add("loaded recipes resourcefulbees:bee_locator + resourcefulbees:crafting/bee_locator; both craft original ID; empty jar rejected");
    }

    private static void stageBiome(ServerLevel level, ChunkPos pos, Identifier id) {
        var biome = level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(ResourceKey.<Biome>create(Registries.BIOME, id));
        level.getChunk(pos.x(), pos.z()).fillBiomesFromNoise((x, y, z) -> biome);
    }

    private static void move(ServerPlayer player, BlockPos pos) {
        player.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
    }

    private static BeeLocatorData data(ItemStack stack) { return stack.get(ModDataComponents.BEE_LOCATOR_DATA.get()); }
    private static boolean searching(ItemStack stack) { return Boolean.TRUE.equals(stack.get(ModDataComponents.BEE_LOCATOR_SEARCHING.get())); }
    private static Identifier rb(String path) { return Identifier.fromNamespaceAndPath("resourcefulbees", path); }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
