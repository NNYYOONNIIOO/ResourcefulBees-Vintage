package com.teamresourceful.resourcefulbees.smoke.loosebeebudget;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.LivingPackSizeEvent;
import net.minecraftforge.event.entity.living.LivingSpawnEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.common.world.nether.NetherGeneration;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Supplies watched rooms and explicit controls; the real spawner makes every admission/insertion decision. */
public final class BudgetFixture {
    private final EnumCreatureType bee = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");
    private final Method watch = ReflectionHelper.findMethod(PlayerChunkMap.class, "getOrCreateEntry", "func_187302_c", int.class, int.class);

    void run(WorldServer over, WorldServer nether, JsonArray matrix, JsonObject proof) throws Exception {
        JsonObject category = new JsonObject();
        category.addProperty("max", bee.getMaxNumberOfCreature());
        category.addProperty("peaceful", bee.getPeacefulCreature());
        category.addProperty("animal", bee.getAnimal());
        category.addProperty("base", bee.getCreatureClass().getName());
        proof.add("category", category);
        JsonArray lanes = new JsonArray();
        proof.add("lanes", lanes);
        if (BudgetTrace.NATIVE_CAP) {
            NativeCapFixture.run(this, over, bee, matrix, lanes);
            return; // No pack fixture events and no legacy lanes.
        }
        MinecraftForge.EVENT_BUS.register(this);
        try {
            int index = 0;
            for (com.google.gson.JsonElement row : matrix) {
                JsonObject lane = row.getAsJsonObject();
                WorldServer world = lane.get("dimension").getAsInt() == 0 ? over : nether;
                JsonObject result = new JsonObject();
                result.addProperty("id", lane.get("id").getAsString());
                result.addProperty("dimension", world.provider.getDimension());
                lanes.add(result);
                runLane(world, lane, result, BudgetMain.SEED + index++);
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(this);
        }
    }

    private void runLane(WorldServer world, JsonObject lane, JsonObject result, long seed) throws Exception {
        BudgetMain.require(world.loadedEntityList.isEmpty() && world.playerEntities.isEmpty(), "Dirty fixture at lane start");
        EntityEntry entry = ForgeRegistries.ENTITIES.getValue(new ResourceLocation(lane.get("species").getAsString()));
        BudgetMain.require(entry != null && EntityResourcefulBee.class.isAssignableFrom(entry.getEntityClass()), "Wrong fixture entity");
        BudgetTrace.Session session = new BudgetTrace.Session(world, entry, bee, NetherGeneration.source(world), result,
                budgets(lane.getAsJsonArray("budgets")), lane.get("chunk_override").getAsInt(), lane.get("rejections").getAsBoolean(),
                BudgetTrace.PRODUCTION && lane.get("cancel_first_join").getAsBoolean());
        List<PlayerChunkMapEntry> watchers = new ArrayList<>();
        JsonArray players = new JsonArray();
        result.add("player_chunks", players);
        try {
            int nextPlayer = 0;
            for (ChunkPos pos : chunks(lane.getAsJsonArray("players"))) {
                EntityPlayerMP player = new EntityPlayerMP(world.getMinecraftServer(), world,
                        new GameProfile(new UUID(0x425544474554L, ++nextPlayer), "budget-" + nextPlayer),
                        new PlayerInteractionManager(world));
                player.setLocationAndAngles(pos.x * 16 + 8.5, BudgetTrace.Y, pos.z * 16 + 8.5, 0, 0);
                BudgetMain.require(!player.isSpectator() && player.connection == null, "Use a disconnected non-spectator");
                world.playerEntities.add(player); // The position drives vanilla scanning; no login, tracking or packets.
                players.add(BudgetTrace.point(new ChunkPos(player.getPosition())));
            }
            List<ChunkPos> rooms = chunks(lane.getAsJsonArray("rooms"));
            for (ChunkPos pos : rooms) {
                Chunk chunk = room(world, pos);
                PlayerChunkMap map = world.getPlayerChunkMap();
                PlayerChunkMapEntry watcher = (PlayerChunkMapEntry) watch.invoke(map, pos.x, pos.z);
                watchers.add(watcher);
                BudgetMain.require(map.getEntry(pos.x, pos.z) == watcher && watcher.getChunk() == chunk,
                        "Wrong cached watcher/chunk");
                boolean sent = lane.get("sent").getAsBoolean();
                setSent(watcher, sent);
                BudgetMain.require(watcher.isSentToPlayers() == sent && watcher.getWatchingPlayers().isEmpty(),
                        "Wrong sent flag, or an unexpected real watcher");
            }
            int ordinary = lane.get("ordinary").getAsInt(), persistent = lane.get("persistent").getAsInt();
            if (ordinary + persistent > 0) {
                ChunkPos pen = new ChunkPos(rooms.get(0).x, rooms.get(0).z + 1); // Loaded but never watched.
                room(world, pen);
                for (int i = 0; i < ordinary + persistent; i++) {
                    EntityResourcefulBee resident = (EntityResourcefulBee) entry.newInstance(world);
                    resident.setLocationAndAngles(pen.x * 16 + 1.5 + 2 * (i % 7), BudgetTrace.Y,
                            pen.z * 16 + 1.5 + 2 * (i / 7), 0, 0);
                    if (i >= ordinary) resident.enablePersistence();
                    BudgetMain.require(world.spawnEntity(resident), "Could not insert a control resident");
                }
                result.add("resident_chunk", BudgetTrace.point(pen));
            }
            result.add("before", counts(world));
            List<Entity> existing = new ArrayList<>(world.loadedEntityList);
            result.addProperty("world_rng_seed", seed);
            world.rand.setSeed(seed); // Math.random() and Collections.shuffle() are independent and are not seeded here.
            BudgetTrace.ACTIVE.set(session);
            try {
                result.addProperty("spawner_return_not_births", new WorldEntitySpawner().findChunksForSpawning(world, false, true, false));
            } finally {
                BudgetTrace.ACTIVE.remove();
            }
            BudgetMain.require(result.has("cap"), "The agent did not observe the actual bee cap branch");
            BudgetMain.require(world.loadedEntityList.containsAll(existing), "Control resident disappeared in an unticked loop");
            result.add("after", counts(world));
            JsonArray added = new JsonArray();
            world.loadedEntityList.stream().filter(e -> e instanceof EntityResourcefulBee && !existing.contains(e))
                    .forEach(e -> added.add(e.getEntityId()));
            result.add("added_rb_ids", added);
        } finally {
            if (session.blocked != null) {
                BlockPos p = session.blocked;
                world.getChunkFromBlockCoords(p).setBlockState(p, Blocks.AIR.getDefaultState());
            }
            world.playerEntities.clear();
            watchers.forEach(w -> setSent(w, false));
            new ArrayList<>(world.loadedEntityList).forEach(world::removeEntityDangerously);
        }
    }

    JsonObject counts(WorldServer world) {
        JsonObject row = new JsonObject();
        row.addProperty("bee", world.countEntities(bee, true));
        row.addProperty("bee_all", world.countEntities(bee, false));
        row.addProperty("creature", world.countEntities(EnumCreatureType.CREATURE, true));
        row.addProperty("creature_all", world.countEntities(EnumCreatureType.CREATURE, false));
        return row;
    }

    static Chunk room(WorldServer world, ChunkPos pos) {
        Chunk present = world.getChunkProvider().getLoadedChunk(pos.x, pos.z);
        if (present != null) return present;
        // A real in-memory Chunk, not populated or saved. The provider/generator and its biome lists
        // stay official: only the floor/roof geometry and the flat Overworld biome are fixed here.
        ChunkPrimer primer = new ChunkPrimer();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                primer.setBlockState(x, BudgetTrace.Y - 1, z, Blocks.STONE.getDefaultState());
                for (int y = BudgetTrace.Y + 2; y < BudgetTrace.Y + 6; y++) {
                    primer.setBlockState(x, y, z, Blocks.STONE.getDefaultState());
                }
            }
        }
        Chunk chunk = new Chunk(world, primer, pos.x, pos.z);
        if (world.provider.getDimension() == 0) {
            Arrays.fill(chunk.getBiomeArray(), (byte) Biome.getIdForBiome(Biomes.PLAINS));
        }
        chunk.generateSkylightMap();
        chunk.setTerrainPopulated(true);
        chunk.setLightPopulated(true);
        world.getChunkProvider().id2ChunkMap.put(ChunkPos.asLong(pos.x, pos.z), chunk);
        chunk.onLoad();
        return chunk;
    }

    private static void setSent(PlayerChunkMapEntry watcher, boolean sent) {
        ReflectionHelper.setPrivateValue(PlayerChunkMapEntry.class, watcher, sent, "sentToPlayers", "field_187290_j");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void chooseBee(WorldEvent.PotentialSpawns event) {
        BudgetTrace.Session s = BudgetTrace.current();
        if (s != null && event.getWorld() == s.world && event.getType() == s.category) {
            // Forge copied the list into the event; retain the original production entry object.
            event.getList().removeIf(row -> row.entityClass != s.entry.getEntityClass());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void deny(LivingSpawnEvent.CheckSpawn event) {
        BudgetTrace.Session s = BudgetTrace.current();
        if (matches(s, event.getEntityLiving()) && s.rejectingAt(0) && !event.isSpawner()) {
            event.setResult(Event.Result.DENY);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void blockAfterCheck(LivingSpawnEvent.SpecialSpawn event) {
        BudgetTrace.Session s = BudgetTrace.current();
        if (matches(s, event.getEntityLiving()) && s.rejectingAt(1) && event.getEntityLiving().getEntityId() == s.entityId) {
            BlockPos pos = new BlockPos(event.getEntityLiving());
            BudgetMain.require(s.blocked == null && s.world.isAirBlock(pos), "Collision cell was not open at CheckSpawn");
            s.blocked = pos;
            s.world.getChunkFromBlockCoords(pos).setBlockState(pos, Blocks.STONE.getDefaultState());
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void cancelJoin(EntityJoinWorldEvent event) {
        BudgetTrace.Session s = BudgetTrace.current();
        if (matches(s, event.getEntity()) && event.getEntity().getEntityId() == s.entityId
                && (s.rejectingAt(2) || (s.cancelFirstJoin && s.packIndex == 0 && s.attemptIndex == 0))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void lowerChunkLimit(LivingPackSizeEvent event) {
        BudgetTrace.Session s = BudgetTrace.current();
        if (matches(s, event.getEntityLiving()) && s.capOverride > 0 && event.getEntityLiving().getEntityId() == s.entityId) {
            event.setMaxPackSize(s.capOverride);
            event.setResult(Event.Result.ALLOW);
        }
    }

    private static boolean matches(BudgetTrace.Session s, Entity entity) {
        return s != null && entity.world == s.world && entity.getClass() == s.entry.getEntityClass();
    }

    private static List<ChunkPos> chunks(JsonArray rows) {
        List<ChunkPos> result = new ArrayList<>();
        rows.forEach(r -> result.add(new ChunkPos(r.getAsJsonArray().get(0).getAsInt(), r.getAsJsonArray().get(1).getAsInt())));
        return result;
    }

    private static int[] budgets(JsonArray rows) {
        return new int[] {rows.get(0).getAsInt(), rows.get(1).getAsInt(), rows.get(2).getAsInt()};
    }
}
