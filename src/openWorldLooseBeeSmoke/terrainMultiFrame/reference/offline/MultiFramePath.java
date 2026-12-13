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

/** Inspects the cached engine and the new JAR; never loads any game or mod class. */
public final class MultiFramePath {
    private static final String HOME = "rb26/terrainreference/";
    private static final String SCOUT = HOME + "MultiFrameScout";
    private static final String TERRAIN = HOME + "NativeTerrain";
    private static final String FRAME = "rb/openworldloose/multiframe/FrameRequest";
    private static final String LEVEL = "net/minecraft/server/level/ServerLevel";
    private static final String CACHE = "net/minecraft/server/level/ServerChunkCache";
    private static final String SERVER = "net/minecraft/server/MinecraftServer";
    private static final String GEN = "net/minecraft/world/level/levelgen/NoiseBasedChunkGenerator";
    private static final String COLUMN = "net/minecraft/world/level/NoiseColumn";
    private static final String BIOMES = "net/minecraft/world/level/biome/";
    private static final String STATE = "net/minecraft/world/level/block/state/BlockState";
    private static final String POS = "net/minecraft/core/BlockPos";
    private static final Set<String> FORBIDDEN = Set.of("getChunk", "getChunkNow", "getChunkIfLoaded", "getBlockEntity",
            "setBlock", "getEntity", "getEntities", "players", "getPlayers", "setInitialSpawn", "getRespawnData",
            "getSharedSpawnPos", "getOrigin", "findSpawnPosition", "createBiomes", "applyBiomeDecoration", "buildSurface",
            "fillFromNoise", "runCommand", "addFreshEntity", "addPlayer", "sendPacket", "teleportTo", "exit");

    public static void main(String[] args) throws Exception {
        try (var probe = new JarFile(args[0]); var engine = new JarFile(args[1])) {
            var scout = code(probe, SCOUT);
            ordered(scout, "clientTick", SCOUT + ".prepare", FRAME + ".seed", "net/minecraft/world/level/levelgen/WorldOptions.<init>",
                    "net/minecraft/client/gui/screens/worldselection/WorldOpenFlows.createFreshLevel");
            ordered(scout, "clientTick", "net/minecraft/client/Minecraft.stop");
            ordered(scout, "prepare", FRAME + ".load", FRAME + ".worldName", SCOUT + ".emptySaves");
            ordered(scout, "levelLoad", LEVEL + ".dimension", SCOUT + ".collect");
            ordered(scout, "collect", LEVEL + ".getSeed", "net/minecraft/world/level/levelgen/WorldOptions.seed",
                    GEN + ".stable", BIOMES + "MultiNoiseBiomeSource.stable", SCOUT + ".boundary", SCOUT + ".measured",
                    TERRAIN + ".<init>", FRAME + ".beginMarker", FRAME + ".scan", SCOUT + ".boundary",
                    SCOUT + "$NativeReader.centers", SCOUT + "$NativeReader.columns",
                    SCOUT + ".writeNew", SCOUT + ".writeNew", SCOUT + ".writeNew", SCOUT + ".log",
                    FRAME + ".completeMarker", SCOUT + ".log");
            ordered(scout, "boundary", SERVER + ".getTickCount", CACHE + ".getLoadedChunksCount", LEVEL + ".getGameTime");
            ordered(scout, "writeNew", "java/nio/file/StandardOpenOption.CREATE_NEW", "java/nio/channels/FileChannel.open",
                    "java/nio/channels/FileChannel.write", "java/nio/channels/FileChannel.force");
            var adapter = code(probe, SCOUT + "$NativeReader");
            ordered(adapter, "center", FRAME + ".allows", TERRAIN + ".center", SCOUT + "$NativeReader.centers", FRAME + "$Center.<init>");
            ordered(adapter, "column", FRAME + ".allows", TERRAIN + ".column", SCOUT + "$NativeReader.columns", FRAME + "$Column.<init>");
            ordered(code(probe, FRAME), "scan", FRAME + "$Reader.center", FRAME + "$Reader.column", FRAME + "$Capture.<init>");

            var server = code(engine, SERVER);
            ordered(server, "loadLevel", SERVER + ".createLevels", SERVER + ".prepareLevels");
            ordered(server, "createLevels", "net/neoforged/neoforge/event/level/LevelEvent$Load.<init>",
                    "net/neoforged/bus/api/IEventBus.post", SERVER + ".setInitialSpawn");
            ordered(server, "runServer", SERVER + ".initServer", SERVER + ".processPacketsAndTick");

            var terrain = code(probe, TERRAIN);
            ordered(terrain, "<init>", LEVEL + ".getBiomeManager", LEVEL + ".getUncachedNoiseBiome", BIOMES + "BiomeManager.withDifferentSource");
            ordered(terrain, "baseColumn", GEN + ".getBaseColumn");
            ordered(terrain, "state", COLUMN + ".getBlock");
            ordered(terrain, "surfaceY", HOME + "BlindTerrain.surfaceY");
            ordered(terrain, "biome", BIOMES + "BiomeManager.getBiome", "net/minecraft/core/Holder.unwrapKey");
            ordered(terrain, "center", TERRAIN + ".baseColumn", TERRAIN + ".surfaceY", POS + ".above", POS + ".above",
                    STATE + ".getFluidState", "net/minecraft/world/level/material/FluidState.isEmpty", STATE + ".isCollisionShapeFullBlock",
                    TERRAIN + ".clear", TERRAIN + ".clear", TERRAIN + ".biome");
            ordered(terrain, "clear", STATE + ".isAir", STATE + ".getFluidState", STATE + ".getCollisionShape", "net/minecraft/world/phys/shapes/VoxelShape.isEmpty");
            ordered(terrain, "column", TERRAIN + ".baseColumn", TERRAIN + ".surfaceY", POS + ".<init>", TERRAIN + ".biome");

            var nativeGen = code(engine, GEN);
            ordered(nativeGen, "getBaseColumn", GEN + ".iterateNoiseColumn");
            ordered(nativeGen, "iterateNoiseColumn", COLUMN + ".<init>", "net/minecraft/world/level/levelgen/Aquifer.computeSubstance");
            var serverLevel = code(engine, LEVEL);
            ordered(serverLevel, "<init>", BIOMES + "BiomeSource.createUncachedResolver", LEVEL + ".uncachedBiomeResolver");
            ordered(serverLevel, "getUncachedNoiseBiome", LEVEL + ".uncachedBiomeResolver", BIOMES + "BiomeResolver.getNoiseBiome");
            var zoom = code(engine, BIOMES + "BiomeManager");
            ordered(zoom, "withDifferentSource", BIOMES + "BiomeManager.biomeZoomSeed", BIOMES + "BiomeManager.<init>");
            ordered(zoom, "getBiome", BIOMES + "BiomeManager.getFiddledDistance", BIOMES + "BiomeResolver.getNoiseBiome");
            readOnly(Map.of("nativeColumn", nativeGen.get("iterateNoiseColumn"), "readBlock", code(engine, COLUMN).get("getBlock"),
                    "nativeBiomes", serverLevel.get("getUncachedNoiseBiome"), "zoom", zoom.get("getBiome")));
            for (var entry : probe.stream().filter(e -> e.getName().endsWith(".class")).toList()) {
                readOnly(code(probe, entry.getName().replaceFirst("\\.class$", "")));
            }
        }
        System.out.println("Pinned Java 25 pre-init LevelEvent.Load -> FrameRequest -> native ground/zoom and count/write path PASS");
    }

    private static void readOnly(Map<String, List<String>> code) {
        code.forEach((method, refs) -> {
            for (String ref : refs) {
                String name = ref.substring(ref.lastIndexOf('.') + 1);
                if (FORBIDDEN.contains(name) || ref.contains("NaturalSpawner") || ref.contains("BeeNestFeature")
                        || name.equals("getBlockState") && !ref.startsWith(TERRAIN + "$ColumnView.")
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
