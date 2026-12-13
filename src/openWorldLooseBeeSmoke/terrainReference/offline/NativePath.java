package rb26.terrainreference;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;

/** Reads bytecode from the packaged scout and pinned patched client. No MC class loading. */
public final class NativePath {
    private static final String PROBE = "rb26/terrainreference/";
    private static final String GEN = "net/minecraft/world/level/levelgen/NoiseBasedChunkGenerator";
    private static final String BIOMES = "net/minecraft/world/level/biome/";
    private static final String LEVEL = "net/minecraft/server/level/ServerLevel";
    private static final String BASE_COLUMN = "net/minecraft/world/level/NoiseColumn";
    private static final String WORLD_SERVER = "net/minecraft/server/MinecraftServer";

    public static void main(String[] args) throws Exception {
        try (var probe = new JarFile(args[0]); var engine = new JarFile(args[1])) {
            var collector = code(probe, PROBE + "TerrainScout");
            ordered(collector, "collect", PROBE + "TerrainScout.boundary", PROBE + "BlindTerrain.collect",
                    PROBE + "TerrainScout.boundary", PROBE + "TerrainScout.write");
            ordered(collector, "clientTick", "net/minecraft/client/gui/screens/worldselection/WorldOpenFlows.createFreshLevel");
            ordered(collector, "clientTick", "net/minecraft/client/Minecraft.stop");
            var server = code(engine, WORLD_SERVER);
            ordered(server, "loadLevel", WORLD_SERVER + ".createLevels", WORLD_SERVER + ".prepareLevels");
            ordered(server, "createLevels", "net/neoforged/neoforge/event/level/LevelEvent$Load.<init>",
                    "net/neoforged/bus/api/IEventBus.post", WORLD_SERVER + ".setInitialSpawn");
            ordered(server, "runServer", WORLD_SERVER + ".initServer", WORLD_SERVER + ".processPacketsAndTick");

            var terrain = code(probe, PROBE + "NativeTerrain");
            ordered(terrain, "<init>", LEVEL + ".getBiomeManager", LEVEL + ".getUncachedNoiseBiome",
                    BIOMES + "BiomeManager.withDifferentSource");
            ordered(terrain, "baseColumn", GEN + ".getBaseColumn");
            ordered(terrain, "state", BASE_COLUMN + ".getBlock");
            ordered(terrain, "biome", BIOMES + "BiomeManager.getBiome", "net/minecraft/core/Holder.unwrapKey");
            ordered(terrain, "center", PROBE + "NativeTerrain.baseColumn", PROBE + "NativeTerrain.surfaceY",
                    "net/minecraft/world/level/block/state/BlockState.getFluidState",
                    "net/minecraft/world/level/material/FluidState.isEmpty",
                    "net/minecraft/world/level/block/state/BlockState.isCollisionShapeFullBlock",
                    PROBE + "NativeTerrain.clear", PROBE + "NativeTerrain.clear", PROBE + "NativeTerrain.biome");
            ordered(terrain, "clear", "net/minecraft/world/level/block/state/BlockState.isAir",
                    "net/minecraft/world/level/block/state/BlockState.getFluidState",
                    "net/minecraft/world/level/block/state/BlockState.getCollisionShape",
                    "net/minecraft/world/phys/shapes/VoxelShape.isEmpty");

            var nativeGen = code(engine, GEN);
            ordered(nativeGen, "getBaseColumn", GEN + ".iterateNoiseColumn");
            ordered(nativeGen, "iterateNoiseColumn", BASE_COLUMN + ".<init>",
                    "net/minecraft/world/level/levelgen/Aquifer.computeSubstance");
            var serverLevel = code(engine, LEVEL);
            ordered(serverLevel, "<init>", BIOMES + "BiomeSource.createUncachedResolver", LEVEL + ".uncachedBiomeResolver");
            ordered(serverLevel, "getUncachedNoiseBiome", LEVEL + ".uncachedBiomeResolver", BIOMES + "BiomeResolver.getNoiseBiome");
            var zoom = code(engine, BIOMES + "BiomeManager");
            ordered(zoom, "withDifferentSource", BIOMES + "BiomeManager.biomeZoomSeed", BIOMES + "BiomeManager.<init>");
            ordered(zoom, "getBiome", BIOMES + "BiomeManager.getFiddledDistance", BIOMES + "BiomeResolver.getNoiseBiome");

            var sampled = new LinkedHashMap<>(code(engine, BASE_COLUMN));
            sampled.put("nativeColumn", nativeGen.get("iterateNoiseColumn"));
            sampled.put("nativeBiomes", serverLevel.get("getUncachedNoiseBiome"));
            readOnly(sampled);
            for (var entry : probe.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                readOnly(code(probe, entry.getName().replaceFirst("\\.class$", "")));
            }
        }
        System.out.println("Pinned 26.3 terrain ABI and pre-initialization read path passed");
    }

    private static void readOnly(Map<String, List<String>> code) {
        Set<String> forbidden = Set.of("getChunk", "getChunkNow", "getChunkIfLoaded", "getBlockEntity", "setBlock", "getEntity",
                "getEntities", "players", "getPlayers", "setInitialSpawn", "getRespawnData", "getSharedSpawnPos", "getOrigin",
                "findSpawnPosition", "createBiomes", "applyBiomeDecoration", "buildSurface", "fillFromNoise", "runCommand");
        code.forEach((method, refs) -> {
            if (method.equals("setBlock")) return; // Inspect callers to this unrelated NoiseColumn helper.
            for (String ref : refs) {
                String name = ref.substring(ref.lastIndexOf('.') + 1);
                if (forbidden.contains(name) || ref.contains("NaturalSpawner") || ref.contains("BeeNestFeature")
                        || name.equals("getBlockState") && !ref.startsWith(PROBE + "NativeTerrain$ColumnView.")
                        || ref.contains("/world/entity/") || ref.endsWith("Minecraft.player")) {
                    throw new AssertionError(method + " used unexpected runtime state: " + ref);
                }
            }
        });
    }

    private static void ordered(Map<String, List<String>> code, String method, String... path) {
        var refs = code.getOrDefault(method, List.of());
        int cursor = 0;
        for (String ref : refs) if (cursor < path.length && path[cursor].equals(ref)) cursor++;
        if (cursor != path.length) throw new AssertionError(method + " missing " + Arrays.toString(path) + " in " + refs);
    }

    private static Map<String, List<String>> code(JarFile jar, String type) throws Exception {
        var entry = jar.getJarEntry(type + ".class");
        if (entry == null) throw new AssertionError("Missing class " + type);
        var refs = new LinkedHashMap<String, List<String>>();
        try (var stream = jar.getInputStream(entry)) {
            new ClassReader(stream).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] errors) {
                    var calls = refs.computeIfAbsent(name, key -> new ArrayList<>());
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override public void visitMethodInsn(int op, String owner, String method, String descriptor, boolean itf) {
                            calls.add(owner + "." + method);
                        }
                        @Override public void visitFieldInsn(int op, String owner, String field, String descriptor) {
                            calls.add(owner + "." + field);
                        }
                        @Override public void visitInvokeDynamicInsn(String method, String desc, Handle bootstrap, Object... args) {
                            for (Object arg : args) if (arg instanceof Handle target) calls.add(target.getOwner() + "." + target.getName());
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        return refs;
    }
}
