package com.teamresourceful.resourcefulbees.smoke.loosebeebudget;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Observe only the real global budget and its fall-through, with zero sent chunks. */
final class NativeCapFixture {
    private static final ChunkPos PLAYER = new ChunkPos(4, 8);
    private static final ChunkPos PEN = new ChunkPos(8, 9);
    private static final ThreadLocal<Capture> ACTIVE = new ThreadLocal<>();

    static void run(BudgetFixture fixture, WorldServer world, EnumCreatureType rbType, JsonArray matrix, JsonArray lanes) {
        BudgetMain.require(matrix.size() == 2 && world.provider.getDimension() == 0, "Use the two native cap controls in dimension 0");
        EntityEntry cow = entry("minecraft:cow", EntityCow.class);
        EntityEntry ffd = entry("farmers_future_delight:bee", EntityBee.class);
        EntityEntry rb = entry("resourcefulbees:coal_bee", EntityResourcefulBee.class);
        BudgetMain.require(cow.getEntityClass() == EntityCow.class && ffd.getEntityClass() == EntityBee.class,
                "Controls must use the exact vanilla cow and the official FFD bee");
        for (JsonElement element : matrix) {
            JsonObject spec = element.getAsJsonObject();
            int cows = spec.get("cows").getAsInt(), bees = spec.get("rb").getAsInt();
            BudgetMain.require(cows >= 8 && cows <= 10 && bees >= 0 && bees <= 2, "Native cap fixture is bounded");
            JsonObject row = new JsonObject();
            row.addProperty("id", spec.get("id").getAsString());
            row.addProperty("dimension", world.provider.getDimension());
            lanes.add(row);
            runLane(fixture, world, rbType, row, cow, cows, ffd, rb, bees);
        }
    }

    private static void runLane(BudgetFixture fixture, WorldServer world, EnumCreatureType rbType, JsonObject row,
                                EntityEntry cow, int cows, EntityEntry ffd, EntityEntry rb, int bees) {
        BudgetMain.require(world.loadedEntityList.isEmpty() && world.playerEntities.isEmpty(), "Dirty native-cap lane");
        List<Entity> residents = new ArrayList<>();
        try {
            EntityPlayerMP player = new EntityPlayerMP(world.getMinecraftServer(), world,
                    new GameProfile(new UUID(0x4e4154495645L, 1), "native-cap"), new PlayerInteractionManager(world));
            player.setLocationAndAngles(PLAYER.x * 16 + 8.5, BudgetTrace.Y, PLAYER.z * 16 + 8.5, 0, 0);
            BudgetMain.require(!player.isSpectator() && player.connection == null, "Use a disconnected non-spectator");
            world.playerEntities.add(player);
            row.add("player_chunk", BudgetTrace.point(new ChunkPos(player.getPosition())));
            BudgetFixture.room(world, PEN);
            BudgetMain.require(world.getPlayerChunkMap().getEntry(PEN.x, PEN.z) == null, "Resident pen must not be watched");
            row.add("resident_chunk", BudgetTrace.point(PEN));
            JsonObject roster = new JsonObject();
            row.add("residents", roster);
            spawn(world, cow, cows, residents, roster);
            spawn(world, ffd, 1, residents, roster);
            spawn(world, rb, bees, residents, roster);
            BudgetMain.require(world.loadedEntityList.equals(residents), "Unexpected resident roster before cap call");
            row.add("before", fixture.counts(world));
            Capture capture = new Capture(rbType);
            row.add("gates", capture.gates);
            ACTIVE.set(capture);
            try {
                // The third flag is required for vanilla animals. Set no watcher/sent flags; the
                // admitted branch reaches the real iterator but cannot visit a chunk or run a pack.
                row.addProperty("spawner_return_not_births", new WorldEntitySpawner().findChunksForSpawning(world, false, true, true));
            } finally {
                ACTIVE.remove();
            }
            BudgetMain.require(capture.gates.has("creature") && capture.gates.has("bee"), "Missing live cap gates");
            BudgetMain.require(world.loadedEntityList.equals(residents), "Resident roster changed during a cap-only call");
            row.addProperty("roster_unchanged", true);
            row.add("after", fixture.counts(world));
        } finally {
            world.playerEntities.clear();
            new ArrayList<>(world.loadedEntityList).forEach(world::removeEntityDangerously);
        }
    }

    private static EntityEntry entry(String name, Class<? extends Entity> type) {
        ResourceLocation id = new ResourceLocation(name);
        EntityEntry entry = ForgeRegistries.ENTITIES.getValue(id);
        BudgetMain.require(entry != null && id.equals(entry.getRegistryName()) && type.isAssignableFrom(entry.getEntityClass()),
                "Missing or substituted resident: " + name);
        return entry;
    }

    private static void spawn(WorldServer world, EntityEntry entry, int count, List<Entity> residents, JsonObject roster) {
        JsonArray ids = new JsonArray();
        roster.add(entry.getRegistryName().toString(), ids);
        for (int i = 0; i < count; i++) {
            Entity entity = entry.newInstance(world);
            int slot = residents.size();
            entity.setLocationAndAngles(PEN.x * 16 + 1.5 + 2 * (slot % 7), BudgetTrace.Y,
                    PEN.z * 16 + 1.5 + 2 * (slot / 7), 0, 0);
            BudgetMain.require(world.spawnEntity(entity), "Could not insert a native-cap control resident");
            residents.add(entity);
            ids.add(entity.getEntityId());
        }
    }

    static void cap(int count, int limit, int scanCount, EnumCreatureType type, int eligible) {
        Capture s = ACTIVE.get();
        if (s == null) return;
        BudgetMain.require(eligible == 0, "Native cap probe must have zero sent eligible chunks");
        s.atGate = null; // localGate can also follow a different peaceful category.
        String key = type == EnumCreatureType.CREATURE ? "creature" : type == s.rbType ? "bee" : null;
        if (key == null) return;
        BudgetMain.require(!s.gates.has(key), "Duplicate native-cap comparison: " + key);
        s.atGate = new JsonObject();
        s.atGate.addProperty("before", count);
        s.atGate.addProperty("limit", limit);
        s.atGate.addProperty("scan_count", scanCount);
        s.atGate.addProperty("eligible", eligible);
        s.atGate.addProperty("iterator_reached", false);
        s.gates.add(key, s.atGate);
    }

    static void localGate() {
        Capture s = ACTIVE.get();
        if (s == null || s.atGate == null) return;
        BudgetMain.require(!s.atGate.get("iterator_reached").getAsBoolean(), "Duplicate iterator after native-cap comparison");
        s.atGate.addProperty("iterator_reached", true);
    }

    private static final class Capture {
        final EnumCreatureType rbType;
        final JsonObject gates = new JsonObject();
        JsonObject atGate;

        Capture(EnumCreatureType rbType) { this.rbType = rbType; }
    }
}
