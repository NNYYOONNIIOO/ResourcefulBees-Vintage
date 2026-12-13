package com.teamresourceful.resourcefulbees.smoke.loosebeebudget;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.IEntityLivingData;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.registry.EntityEntry;
import xy177.farmersfuturedelight.common.world.nether.NetherBiomeSource;

import java.util.IdentityHashMap;
import java.util.Set;

/** Hooks preserve all decisions except the declared origin, walk and optional loop-bound inputs. */
public final class BudgetTrace {
    static final int Y = 72;
    static final boolean PRODUCTION = Boolean.getBoolean("rb.looseBeeBudget.production");
    static final boolean NATIVE_CAP = Boolean.getBoolean("rb.looseBeeBudget.nativeCap");
    static final ThreadLocal<Session> ACTIVE = new ThreadLocal<>();

    static final class Session {
        final WorldServer world;
        final EntityEntry entry;
        final EnumCreatureType category;
        final NetherBiomeSource nether;
        final JsonObject result;
        final int[] budgets;
        final int capOverride;
        final boolean rejections;
        final boolean cancelFirstJoin;
        final JsonArray chunks = new JsonArray();
        final IdentityHashMap<IEntityLivingData, Integer> groups = new IdentityHashMap<>();
        boolean inBeeCategory;
        JsonArray packs, attempts;
        JsonObject pack, candidate;
        int packIndex, attemptIndex, entityId;
        BlockPos blocked;

        Session(WorldServer world, EntityEntry entry, EnumCreatureType category, NetherBiomeSource nether,
                JsonObject result, int[] budgets, int capOverride, boolean rejections, boolean cancelFirstJoin) {
            this.world = world;
            this.entry = entry;
            this.category = category;
            this.nether = nether;
            this.result = result;
            this.budgets = budgets;
            this.capOverride = capOverride;
            this.rejections = rejections;
            this.cancelFirstJoin = cancelFirstJoin;
            result.add("chunks", chunks);
        }

        boolean rejectingAt(int index) {
            return rejections && packIndex == 0 && attemptIndex == index;
        }

        int token(IEntityLivingData data) {
            if (data == null) return 0;
            return groups.computeIfAbsent(data, ignored -> groups.size() + 1);
        }
    }

    static Session current() {
        Session s = ACTIVE.get();
        return s != null && s.inBeeCategory ? s : null;
    }

    public static void cap(int count, int limit, int scanCount, EnumCreatureType type, Set<ChunkPos> eligible) {
        if (NATIVE_CAP) {
            NativeCapFixture.cap(count, limit, scanCount, type, eligible.size());
            return;
        }
        Session s = ACTIVE.get();
        if (s == null) return;
        s.inBeeCategory = type == s.category;
        if (!s.inBeeCategory) return;
        if (s.result.has("cap")) throw new IllegalStateException("Bee category was counted twice in one call");
        JsonObject row = new JsonObject();
        row.addProperty("before", count);
        row.addProperty("limit", limit);
        row.addProperty("scan_count", scanCount);
        row.addProperty("eligible", eligible.size());
        if (PRODUCTION) row.addProperty("local_gate_reached", false);
        s.result.add("cap", row);
    }

    public static void localGate() {
        if (NATIVE_CAP) {
            NativeCapFixture.localGate();
            return;
        }
        Session s = current();
        if (s != null) s.result.getAsJsonObject("cap").addProperty("local_gate_reached", true);
    }

    public static void selectedBudget(int count) {
        Session s = current();
        if (s != null) s.pack.addProperty("selected_budget", count);
    }

    public static BlockPos origin(BlockPos sampled) {
        Session s = current();
        if (s == null) return sampled;
        BlockPos planted = new BlockPos((sampled.getX() & ~15) + 3, Y, (sampled.getZ() & ~15) + 4);
        JsonObject chunk = new JsonObject();
        chunk.add("ffd_sample", point(sampled));
        chunk.add("origin", point(planted));
        chunk.addProperty("biome", s.nether == null ? s.world.getBiome(planted).getRegistryName().toString()
                : s.nether.get(planted.getX(), planted.getY(), planted.getZ()).registryName().toString());
        s.packs = new JsonArray();
        chunk.add("packs", s.packs);
        s.chunks.add(chunk);
        return planted;
    }

    public static int beginPack(int sampled) {
        Session s = current();
        if (s == null) return sampled;
        s.packIndex = s.packs.size();
        int script = s.budgets[s.packIndex];
        int budget = script < 0 ? sampled : script;
        s.pack = new JsonObject();
        s.pack.addProperty(PRODUCTION ? "initial_budget" : "math_budget", sampled);
        s.pack.addProperty("budget", budget);
        s.attempts = new JsonArray();
        s.pack.add("attempts", s.attempts);
        s.packs.add(s.pack);
        return budget;
    }

    public static int walkDraw(int original, int draw) {
        Session s = current();
        if (s == null) return original;
        if (draw == 0) return 2;
        if (draw == 4 && s.attempts.size() == 0) return s.packIndex * 2;
        return 0;
    }

    public static void attempt(BlockPos pos) {
        Session s = current();
        if (s == null) return;
        s.attemptIndex = s.attempts.size();
        s.entityId = 0;
        s.candidate = new JsonObject();
        s.candidate.add("pos", point(pos));
        s.candidate.addProperty("light", s.world.getLight(pos, false));
        s.attempts.add(s.candidate);
    }

    public static void selected(Biome.SpawnListEntry entry) {
        Session s = current();
        if (s == null) return;
        if (entry == null) {
            s.pack.add("row", JsonNull.INSTANCE);
        } else {
            if (entry.entityClass != s.entry.getEntityClass()) throw new IllegalStateException("Wrong bee selected: " + entry);
            JsonObject row = new JsonObject();
            row.addProperty("id", s.entry.getRegistryName().toString());
            row.addProperty("weight", entry.itemWeight);
            row.addProperty("min", entry.minGroupCount);
            row.addProperty("max", entry.maxGroupCount);
            s.pack.add("row", row);
        }
    }

    public static void check(Event.Result result, EntityLiving entity) {
        Session s = current();
        if (s == null) return;
        s.entityId = entity.getEntityId();
        s.candidate.addProperty("entity_id", s.entityId);
        s.candidate.addProperty("check", result.name());
    }

    public static void ffdIn(IEntityLivingData data) {
        Session s = current();
        if (s != null) s.candidate.addProperty("ffd_in", s.token(data));
    }

    public static void ffdOut(IEntityLivingData data) {
        Session s = current();
        if (s == null) return;
        s.candidate.addProperty("ffd_out", s.token(data));
        if (data != null) s.candidate.addProperty("ffd_group_class", data.getClass().getName());
    }

    public static void postInitClear(boolean clear) {
        Session s = current();
        if (s != null) s.candidate.addProperty("post_init_clear", clear);
    }

    public static void inserted(boolean inserted) {
        Session s = current();
        if (s != null) s.candidate.addProperty("inserted", inserted);
    }

    public static void chunkLimit(int counter, int cap) {
        Session s = current();
        if (s == null) return;
        s.candidate.addProperty("chunk_counter", counter);
        s.candidate.addProperty("chunk_limit", cap);
    }

    static JsonArray point(BlockPos pos) {
        JsonArray p = new JsonArray();
        p.add(pos.getX()); p.add(pos.getY()); p.add(pos.getZ());
        return p;
    }

    static JsonArray point(ChunkPos pos) {
        JsonArray p = new JsonArray();
        p.add(pos.x); p.add(pos.z);
        return p;
    }
}
