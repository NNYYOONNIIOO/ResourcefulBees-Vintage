package local.rb26.flowers;

import com.teamresourceful.resourcefulbees.api.registry.BeeRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(FlowersProbe.MOD)
public final class FlowersProbe {
    static final String MOD = "rb26_flower_domains";
    private static final String FN = "default_flowers";
    private static final Identifier KEY = Identifier.fromNamespaceAndPath(MOD, FN);
    private static Path out;

    public FlowersProbe(IEventBus bus) {
        var functions = DeferredRegister.create(Registries.TEST_FUNCTION, MOD);
        functions.register(FN, () -> FlowersProbe::probe);
        functions.register(bus);
        bus.addListener(this::register);
    }

    private void register(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(Identifier.fromNamespaceAndPath(MOD, "empty"),
                new TestEnvironmentDefinition.AllOf(List.of()));
        event.registerTest(KEY, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, KEY),
                new TestData<>(env, Identifier.withDefaultNamespace("empty"), 80, 0, true)));
    }

    public static void run(Path profile) throws Exception {
        if (!"26.3".equals(SharedConstants.getCurrentVersion().id())) {
            throw new IllegalArgumentException("Wrong game version");
        }
        out = profile.resolve("flower-domains.tsv");
        var storage = LevelStorageSource.createDefault(profile.resolve("test-worlds")).createAccess(FN);
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(KEY.toString()), false, 1))
                .getRunningThread().join();
    }

    private static void probe(GameTestHelper test) {
        var bees = new TreeMap<>(BeeRegistry.get().getBees());
        if (bees.size() != 30) {
            throw new IllegalStateException("Expected 30 shipped bee definitions: " + bees.keySet());
        }
        List<String> rows = new ArrayList<>();
        rows.add("bee\tblock_tag\tentity_tag\tblock_ids\tentity_ids");
        bees.forEach((id, bee) -> {
            var core = bee.getCoreData();
            String blockTag = core.blockFlowers().unwrap().left().map(tag -> tag.location().toString()).orElse("-");
            String entityTag = core.entityFlowers().unwrap().left().map(tag -> tag.location().toString()).orElse("-");
            var matchedBlocks = BuiltInRegistries.BLOCK.stream()
                    .filter(block -> core.isBlockFlower(block.defaultBlockState()))
                    .map(block -> BuiltInRegistries.BLOCK.getKey(block).toString()).sorted().toList();
            var matchedEntities = BuiltInRegistries.ENTITY_TYPE.stream().filter(core::isEntityFlower)
                    .map(type -> BuiltInRegistries.ENTITY_TYPE.getKey(type).toString()).sorted().toList();
            rows.add(String.join("\t", id.toString(), blockTag, entityTag,
                    String.join(",", matchedBlocks), String.join(",", matchedEntities)));
        });
        rows.add("PASS RB26 DEFAULT FLOWER DOMAINS");
        try {
            Files.writeString(out, String.join("\n", rows) + "\n");
        } catch (IOException failure) {
            throw new IllegalStateException("Could not write flower domains", failure);
        }
        test.succeed();
    }
}
