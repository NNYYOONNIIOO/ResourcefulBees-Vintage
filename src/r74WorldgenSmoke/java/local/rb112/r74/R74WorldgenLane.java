package local.rb112.r74;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.command.CommandResultStats;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandManager;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Native candidate queries and directed CheckSpawn events only; no probe entity joins the world. */
public final class R74WorldgenLane {
    private static final String SCHEMA = "rb-r74-location/v1", WORLD = "rb112-r74-worldgen";
    private static final String PACK = "saves/" + WORLD + "/datapacks/rb-r74-location/";
    private static final String DATA = PACK + "data/r74_fixture/";
    private static final String MODIFIER = DATA + "neoforge/biome_modifier/r74_location.json";
    private static final String BOOTSTRAP = "config/resourcefulbees/bees/r74_location.json";
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees", "r74_location_bee");
    private static final long SEED = 9983436L;
    private static final int WEIGHT = 37, CHANGED_WEIGHT = 53, BAD_WEIGHT = 97, HIVE_TIME = 12000;
    private static final BlockPos TARGET = new BlockPos(5239, 224, 5227);
    private static final String CATEGORY = "RESOURCEFULBEES_BEE", DRY = "#r74_fixture:dry", WET = "#r74_fixture:water";
    private static final String AIR = "minecraft:air", WIRE = "minecraft:redstone_wire";

    // These are all accessed on the logical server thread. The coordinator registers this class before launch
    // and calls closeEarlyWindow from its FMLServerStartingEvent handler, even if no observation was possible.
    private static MinecraftServer earlyServer, closedServer;
    private static JsonObject early;
    private static Throwable earlyFailure;

    private R74WorldgenLane() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void firstChunk(ChunkEvent.Load event) {
        if (earlyServer != null || closedServer != null || !(event.getWorld() instanceof WorldServer)) return;
        WorldServer world = (WorldServer) event.getWorld();
        if (!matchesWorld(world) || !world.getMinecraftServer().isCallingFromMinecraftThread()) return;
        Chunk chunk = event.getChunk();
        // Read the first eligible native load, not the first successful candidate query. No provideChunk,
        // block changes, spawn attempt, RNG draw, or production publication is made by this observer.
        BlockPos pos = new BlockPos(chunk.x * 16 + 8, 64, chunk.z * 16 + 8);
        ChunkProviderServer provider = world.getChunkProvider();
        if (!chunk.isLoaded() || !world.isBlockLoaded(pos)) return;
        earlyServer = world.getMinecraftServer();
        try {
            JsonObject row = new JsonObject();
            row.addProperty("event", "ChunkEvent.Load");
            row.addProperty("before_server_starting", closedServer == null);
            row.addProperty("world", world.getWorldInfo().getWorldName());
            row.addProperty("dimension", world.provider.getDimension());
            row.addProperty("server_thread", earlyServer.isCallingFromMinecraftThread());
            row.addProperty("rb_server_command_registered", earlyServer.getCommandManager().getCommands().containsKey("resourcefulbees"));
            row.add("chunk", numbers(chunk.x, chunk.z));
            row.add("pos", position(pos));
            row.addProperty("loaded_chunks_before", provider.getLoadedChunkCount());
            row.add("pool", pool(world, category(), pos));
            row.addProperty("loaded_chunks_after", provider.getLoadedChunkCount());
            early = row;
        } catch (RuntimeException | LinkageError | AssertionError problem) {
            // Report in capture rather than selecting a later, possibly successful, event.
            earlyFailure = problem;
        }
    }

    public static void closeEarlyWindow(MinecraftServer server) {
        require(server != null && server.isCallingFromMinecraftThread(), "Early cutoff must run on the server thread");
        require(closedServer == null, "More than one early worldgen window");
        closedServer = server;
    }

    public static JsonObject capture(WorldServer world, EntityPlayerMP player, Path profile) throws Exception {
        MinecraftServer server = world.getMinecraftServer();
        require(matchesWorld(world) && !server.isDedicatedServer() && server.isCallingFromMinecraftThread()
                && server.getWorld(0) == world && player != null && player.world == world
                && server.getPlayerList().getPlayerByUUID(player.getUniqueID()) == player, "Wrong R74 native integrated world/player/thread");
        if (earlyFailure != null) throw new IllegalStateException("First native chunk observation failed", earlyFailure);
        require(earlyServer == server && closedServer == server && early != null,
                "No native ChunkEvent.Load observation before ServerStarting; check coordinator registration/cutoff");
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ForgeVersion.getBuildVersion() == 2859 && ffd != null && "1.7.1".equals(ffd.getVersion())
                && "1.8".equals(System.getProperty("java.specification.version")), "Wrong Forge/FFD/Java runtime");
        EntityEntry registered = ForgeRegistries.ENTITIES.getValue(BEE);
        require(registered != null && BEE.equals(registered.getRegistryName()) && EntityList.getClass(BEE) == registered.getEntityClass()
                && BEE.equals(EntityList.getKey(registered.getEntityClass())) && EntityResourcefulBee.class.isAssignableFrom(registered.getEntityClass())
                && BeeContent.isDefined(BEE) && BeeContent.definition(BEE).hiveTime() == HIVE_TIME, "Missing bootstrap bee " + BEE);
        EnumCreatureType category = category();

        Path root = profile.toAbsolutePath().normalize();
        require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && root.equals(root.toRealPath())
                && Files.isSameFile(root.resolve("config"), Loader.instance().getConfigDir().toPath())
                && Files.isSameFile(root.resolve("saves").resolve(WORLD), world.getSaveHandler().getWorldDirectory().toPath()),
                "Not the owned R74 profile/world");
        Path modifier = fixtureFile(root, MODIFIER);
        byte[] original = Files.readAllBytes(modifier);
        JsonObject startup = parse(original);
        require(startup.equals(rule(WEIGHT, AIR, new JsonPrimitive(DRY), TARGET.getX())), "Unexpected startup fixture; refusing to edit " + modifier);

        JsonObject evidence = new JsonObject();
        evidence.addProperty("schema", SCHEMA);
        evidence.addProperty("scope", "native_potential_spawns_and_directed_check_spawn_not_births");
        evidence.addProperty("world", world.getWorldInfo().getWorldName());
        evidence.addProperty("world_seed", world.getSeed());
        evidence.addProperty("world_type", world.getWorldType().getName());
        evidence.addProperty("dimension", world.provider.getDimension());
        evidence.addProperty("registered_bee", registered.getRegistryName().toString());
        evidence.addProperty("hive_time", BeeContent.definition(BEE).hiveTime());
        evidence.addProperty("category", category.name());
        evidence.addProperty("forge_build", ForgeVersion.getBuildVersion());
        evidence.addProperty("ffd_version", ffd.getVersion());
        evidence.addProperty("java_specification", System.getProperty("java.specification.version"));
        evidence.addProperty("integrated", !server.isDedicatedServer());
        evidence.addProperty("server_thread", server.isCallingFromMinecraftThread());
        evidence.add("early", early);
        JsonObject pack = new JsonObject();
        pack.addProperty("modifier", MODIFIER);
        pack.addProperty("initial_sha256", sha256(original));
        pack.add("bootstrap", parse(Files.readAllBytes(fixtureFile(root, BOOTSTRAP))));
        pack.add("dry_tag", parse(Files.readAllBytes(fixtureFile(root, DATA + "tags/fluid/dry.json"))));
        pack.add("water_tag", parse(Files.readAllBytes(fixtureFile(root, DATA + "tags/fluid/water.json"))));
        evidence.add("pack", pack);

        // A native chunk, with its original biome columns; only the three block cells of each local
        // pad are temporarily staged. No test entity is spawned, teleported into the world list, or ticked.
        world.getChunkProvider().provideChunk(TARGET.getX() >> 4, TARGET.getZ() >> 4);
        JsonArray steps = new JsonArray();
        steps.add(observeStep("startup", modifier, world, category, null));
        try {
            replace(root, modifier, encode(rule(WEIGHT, AIR, new JsonPrimitive(WET), TARGET.getX())));
            steps.add(observeStep("wet_only", modifier, world, category, dispatch(world)));

            replace(root, modifier, encode(rule(CHANGED_WEIGHT, WIRE, new JsonPrimitive(DRY), TARGET.getX())));
            steps.add(observeStep("changed", modifier, world, category, dispatch(world)));

            // A structurally invalid fluid holder, not an unknown/unsupported ID. The rest of this
            // proposed replacement is different (candidate weight, block selector and x coordinate).
            JsonObject invalidHolder = new JsonObject();
            invalidHolder.add("values", strings("minecraft:empty"));
            replace(root, modifier, encode(rule(BAD_WEIGHT, AIR, invalidHolder, TARGET.getX() + 1)));
            steps.add(observeStep("malformed", modifier, world, category, dispatch(world)));

            replace(root, modifier, original);
            steps.add(observeStep("repaired", modifier, world, category, dispatch(world)));
            byte[] repaired = Files.readAllBytes(modifier);
            pack.addProperty("final_sha256", sha256(repaired));
            require(Arrays.equals(original, repaired), "Repair did not restore exact startup bytes");
        } catch (Exception | LinkageError | AssertionError failure) {
            // A failed observation must not strand an invalid datapack or intentionally changed snapshot.
            try {
                replace(root, modifier, original);
                dispatch(world);
            } catch (Exception | LinkageError | AssertionError cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
        evidence.add("steps", steps);
        return evidence;
    }

    private static boolean matchesWorld(WorldServer world) {
        return !world.isRemote && world.provider.getDimension() == 0 && world.getWorldType() == WorldType.DEFAULT
                && world.getSeed() == SEED && WORLD.equals(world.getWorldInfo().getWorldName());
    }

    static EnumCreatureType category() { return EnumCreatureType.valueOf(CATEGORY); }

    private static JsonObject observeStep(String name, Path modifier, WorldServer world, EnumCreatureType category, JsonObject reload) throws Exception {
        JsonObject step = new JsonObject();
        step.addProperty("stage", name);
        step.add("rule", parse(Files.readAllBytes(modifier)));
        if (reload != null) step.add("reload", reload);
        JsonObject observed = new JsonObject();
        IBlockState air = Blocks.AIR.getDefaultState(), wire = Blocks.REDSTONE_WIRE.getDefaultState();
        observed.add("target_air", observe(world, category, TARGET, air));
        observed.add("target_wire", observe(world, category, TARGET, wire));
        observed.add("target_water_source", observe(world, category, TARGET, Blocks.WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 0)));
        observed.add("target_water_flowing", observe(world, category, TARGET, Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 3)));
        for (String axis : new String[]{"x", "y", "z"}) {
            BlockPos outside = TARGET.add("x".equals(axis) ? 1 : 0, "y".equals(axis) ? 1 : 0, "z".equals(axis) ? 1 : 0);
            observed.add("outside_" + axis + "_air", observe(world, category, outside, air));
            observed.add("outside_" + axis + "_wire", observe(world, category, outside, wire));
        }
        step.add("observations", observed);
        return step;
    }

    private static JsonObject observe(WorldServer world, EnumCreatureType category, BlockPos pos, IBlockState feet) {
        return observe(world, category, pos, feet, BEE);
    }

    @SuppressWarnings("deprecation") // Exact non-spawner overload used by Forge 2859 WorldEntitySpawner.
    static JsonObject observe(WorldServer world, EnumCreatureType category, BlockPos pos, IBlockState feet, ResourceLocation species) {
        require(world.isBlockLoaded(pos) && world.isBlockLoaded(pos.down()) && world.isBlockLoaded(pos.up()), "Probe outside loaded native chunk");
        BlockPos[] cells = {pos.down(), pos, pos.up()};
        IBlockState[] previous = new IBlockState[cells.length];
        for (int i = 0; i < cells.length; i++) {
            previous[i] = world.getBlockState(cells[i]);
            require(world.getTileEntity(cells[i]) == null, "Refusing to replace a native tile at " + cells[i]);
        }
        try {
            put(world, pos.down(), Blocks.STONE.getDefaultState());
            put(world, pos.up(), Blocks.AIR.getDefaultState());
            put(world, pos, feet);
            Entity created = EntityList.createEntityByIDFromName(species, world);
            require(created instanceof EntityResourcefulBee && species.equals(EntityList.getKey(created))
                    && species.equals(((EntityResourcefulBee) created).definition().id()), "Wrong actual probe entity");
            EntityResourcefulBee bee = (EntityResourcefulBee) created;
            bee.setLocationAndAngles(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 0F, 0F);
            BlockPos actual = new BlockPos(bee);
            require(pos.equals(actual), "Probe entity is not at the staged cell");
            IBlockState actualFeet = world.getBlockState(actual);
            IBlockState actualFluid = WaterloggedBlockApi.getFluidState(world, actual);
            AxisAlignedBB box = bee.getEntityBoundingBox();

            JsonObject row = new JsonObject();
            row.add("pos", position(actual));
            row.add("entity_position", numbers(bee.posX, bee.posY, bee.posZ));
            row.addProperty("entity", EntityList.getKey(bee).toString());
            row.addProperty("loaded", world.isBlockLoaded(actual));
            row.addProperty("support", blockId(world.getBlockState(actual.down())));
            row.addProperty("head", blockId(world.getBlockState(actual.up())));
            row.addProperty("feet", blockId(actualFeet));
            row.addProperty("foot_meta", actualFeet.getBlock().getMetaFromState(actualFeet));
            row.addProperty("liquid_material", actualFeet.getMaterial().isLiquid());
            row.addProperty("liquid_level", actualFeet.getBlock() instanceof BlockLiquid ? actualFeet.getValue(BlockLiquid.LEVEL) : -1);
            row.addProperty("ffd_fluid_block", blockId(actualFluid));
            row.addProperty("ffd_fluid_level", actualFluid.getBlock() instanceof BlockLiquid ? actualFluid.getValue(BlockLiquid.LEVEL) : -1);
            row.addProperty("contains_liquid", world.containsAnyLiquid(box));
            row.addProperty("block_collision_free", world.getCollisionBoxes(bee, box).isEmpty());
            row.addProperty("entity_collision_free", world.checkNoEntityCollision(box, bee));
            row.add("pool", pool(world, category, actual, species));
            row.addProperty("inserted_before", inserted(world, bee));
            // Forge's own non-spawner dispatch used by the world spawner. An ALLOW result is not a birth,
            // and in particular a water-cell DENY also has the independent vanilla liquid collision reason.
            row.addProperty("check_spawn", ForgeEventFactory.canEntitySpawn(bee, world, (float) bee.posX, (float) bee.posY, (float) bee.posZ, false).name());
            row.addProperty("inserted_after", inserted(world, bee));
            return row;
        } finally {
            // Restore feet first, while their staged support is still present.
            put(world, cells[1], previous[1]);
            put(world, cells[2], previous[2]);
            put(world, cells[0], previous[0]);
        }
    }

    private static boolean inserted(WorldServer world, Entity entity) {
        return world.getEntityFromUuid(entity.getUniqueID()) != null || world.loadedEntityList.contains(entity);
    }

    private static JsonObject pool(WorldServer world, EnumCreatureType category, BlockPos pos) {
        return pool(world, category, pos, BEE);
    }

    private static JsonObject pool(WorldServer world, EnumCreatureType category, BlockPos pos, ResourceLocation species) {
        ChunkProviderServer provider = world.getChunkProvider();
        List<Biome.SpawnListEntry> nativeRows = provider.getPossibleCreatures(category, pos);
        JsonObject row = new JsonObject();
        row.addProperty("biome", world.getBiome(pos).getRegistryName().toString());
        row.add("base", rows(nativeRows));
        List<Biome.SpawnListEntry> live = ForgeEventFactory.getPotentialSpawns(world, category, pos, nativeRows);
        require(live != null, "Cancelled native PotentialSpawns query at " + pos);
        row.add("effective", rows(live));
        Biome.SpawnListEntry selected = null;
        for (Biome.SpawnListEntry entry : live) if (species.equals(EntityList.getKey(entry.entityClass))) selected = entry;
        row.addProperty("native_membership", selected != null && world.canCreatureTypeSpawnHere(category, selected, pos));
        row.add("base_after", rows(provider.getPossibleCreatures(category, pos)));
        return row;
    }

    private static JsonArray rows(List<Biome.SpawnListEntry> entries) {
        JsonArray result = new JsonArray();
        for (Biome.SpawnListEntry entry : entries) {
            ResourceLocation id = EntityList.getKey(entry.entityClass);
            require(id != null && EntityList.getClass(id) == entry.entityClass
                    && EntityResourcefulBee.class.isAssignableFrom(entry.entityClass), "Non-registered/native bee pool row");
            JsonArray row = new JsonArray();
            row.add(new JsonPrimitive(id.toString()));
            row.add(new JsonPrimitive(entry.itemWeight));
            row.add(new JsonPrimitive(entry.minGroupCount));
            row.add(new JsonPrimitive(entry.maxGroupCount));
            result.add(row);
        }
        return result;
    }

    static JsonObject dispatch(WorldServer world) {
        MinecraftServer server = world.getMinecraftServer();
        ICommandManager manager = server.getCommandManager();
        ICommand registered = manager.getCommands().get("reload");
        require(registered instanceof CommandReload, "The native /reload command is not registered");
        RecordingSender sender = new RecordingSender(world);
        JsonObject row = new JsonObject();
        row.addProperty("command", "/reload");
        row.addProperty("command_class", registered.getClass().getName());
        row.addProperty("manager_class", manager.getClass().getName());
        row.addProperty("sender", sender.getName());
        row.addProperty("feedback_enabled", world.getGameRules().getBoolean("sendCommandFeedback"));
        // Forge 2859 returns 1 even for a cancelled CommandEvent; the stat callbacks and actual messages
        // distinguish native completion from Resourceful Bees rejecting and retaining the prior snapshot.
        row.addProperty("dispatch_count", manager.executeCommand(sender, "/reload"));
        row.add("stats", sender.stats);
        row.add("feedback", sender.feedback);
        return row;
    }

    private static final class RecordingSender implements ICommandSender {
        private final WorldServer world;
        final JsonObject stats = new JsonObject();
        final JsonArray feedback = new JsonArray();

        RecordingSender(WorldServer world) { this.world = world; }
        @Override public String getName() { return "rb-r74-location"; }
        @Override public boolean canUseCommand(int level, String name) { return level <= 4 && "reload".equals(name); }
        @Override public World getEntityWorld() { return world; }
        @Override public MinecraftServer getServer() { return world.getMinecraftServer(); }
        @Override public boolean sendCommandFeedback() { return true; }
        @Override public void setCommandStat(CommandResultStats.Type type, int amount) { stats.addProperty(type.name(), amount); }
        @Override public void sendMessage(ITextComponent message) {
            JsonObject row = new JsonObject();
            if (message instanceof TextComponentTranslation) {
                row.addProperty("kind", "translation");
                row.addProperty("value", ((TextComponentTranslation) message).getKey());
            } else {
                row.addProperty("kind", "literal");
                row.addProperty("value", message.getUnformattedText());
            }
            feedback.add(row);
        }
    }

    private static JsonObject rule(int weight, String block, JsonElement fluids, int x) {
        JsonObject result = new JsonObject();
        result.addProperty("type", "resourcefulbees:spawns");
        result.addProperty("whitelist", "#minecraft:is_overworld");
        JsonObject spawn = new JsonObject(), count = new JsonObject();
        spawn.addProperty("type", BEE.toString());
        spawn.addProperty("weight", weight);
        count.addProperty("type", "minecraft:uniform");
        count.addProperty("min_inclusive", 2);
        count.addProperty("max_inclusive", 4);
        spawn.add("count", count);
        result.add("spawn", spawn);
        JsonObject predicate = new JsonObject(), coords = new JsonObject(), y = new JsonObject();
        predicate.addProperty("dimension", "minecraft:overworld");
        coords.addProperty("x", x);
        y.addProperty("min", TARGET.getY());
        y.addProperty("max", TARGET.getY());
        coords.add("y", y);
        coords.addProperty("z", TARGET.getZ());
        predicate.add("position", coords);
        JsonObject blocks = new JsonObject(), fluid = new JsonObject();
        blocks.add("blocks", strings(block));
        fluid.add("fluids", fluids);
        predicate.add("block", blocks);
        predicate.add("fluid", fluid);
        result.add("spawnPredicate", predicate);
        return result;
    }

    static Path fixtureFile(Path root, String relative) throws Exception {
        Path path = root.resolve(relative).normalize();
        require(path.startsWith(root) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
                && path.equals(path.toRealPath()) && Files.size(path) <= 16 * 1024, "Not a private small fixture file: " + path);
        for (Path parent = path.getParent(); !parent.equals(root); parent = parent.getParent()) {
            require(Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) && parent.equals(parent.toRealPath()), "Linked fixture parent " + parent);
        }
        return path;
    }

    private static void replace(Path root, Path modifier, byte[] bytes) throws Exception {
        require(modifier.equals(root.resolve(MODIFIER)), "Refusing to edit another pack");
        replaceFixture(root, MODIFIER, bytes);
    }

    static void replaceFixture(Path root, String relative, byte[] bytes) throws Exception {
        Path modifier = fixtureFile(root, relative);
        // Same-directory replacement avoids truncating even an unexpectedly hard-linked file.
        Path temp = Files.createTempFile(modifier.getParent(), ".r74-location-", ".tmp");
        try {
            Files.write(temp, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            Files.move(temp, modifier, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static JsonObject parse(byte[] bytes) { return new JsonParser().parse(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject(); }
    static byte[] encode(JsonObject value) {
        return (new GsonBuilder().setPrettyPrinting().create().toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
    }
    static String sha256(byte[] bytes) throws Exception {
        StringBuilder result = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(bytes)) result.append(String.format(Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }
    static void put(WorldServer world, BlockPos pos, IBlockState state) {
        if (world.getBlockState(pos) != state) require(world.setBlockState(pos, state, 2), "Cannot stage/restore native block at " + pos);
    }
    private static String blockId(IBlockState state) { return state.getBlock().getRegistryName().toString(); }
    static JsonArray position(BlockPos pos) { return numbers(pos.getX(), pos.getY(), pos.getZ()); }
    private static JsonArray numbers(Number... values) {
        JsonArray result = new JsonArray();
        for (Number value : values) result.add(new JsonPrimitive(value));
        return result;
    }
    static JsonArray strings(String... values) {
        JsonArray result = new JsonArray();
        for (String value : values) result.add(new JsonPrimitive(value));
        return result;
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }
}
