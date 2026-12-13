package com.teamresourceful.resourcefulbees.smoke.openworldbee;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.terraingen.PopulateChunkEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.openworldbee.OpenWorldBeeProbe.require;

/** Only reads native population events, successful placement state, and loaded chunk data. */
public final class NestTrace implements AutoCloseable {
    static final String VILLAGE_NEST = "resourcefulbees:nest/oak/1";
    static final int HEIGHT = 256;
    private static volatile NestTrace active;
    private final Thread thread = Thread.currentThread();
    private final WorldServer world;
    private final ChunkProviderServer provider;
    private final Map<Long, Marks> targets = new HashMap<>();
    private int seq;
    private String problem;

    NestTrace(WorldServer world, List<SurveyPlan.Cell> selected) {
        require(active == null, "Another trace is active");
        this.world = world;
        provider = world.getChunkProvider();
        for (SurveyPlan.Cell cell : selected) targets.put(cell.key(), new Marks());
        MinecraftForge.EVENT_BUS.register(this);
        active = this;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void pre(PopulateChunkEvent.Pre event) { population(event, true); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void post(PopulateChunkEvent.Post event) { population(event, false); }

    private void population(PopulateChunkEvent event, boolean pre) {
        if (event.getWorld() != world) return;
        Marks mark = targets.get(SurveyPlan.Cell.key(event.getChunkX(), event.getChunkZ()));
        if (mark == null) return;
        if (Thread.currentThread() != thread || event.getGenerator() != provider.chunkGenerator
                || (pre ? mark.pre != 0 : mark.pre == 0 || mark.post != 0)) {
            problem = "Unexpected native population event for " + event.getChunkX() + "," + event.getChunkZ();
            return;
        }
        if (pre) mark.pre = ++seq;
        else mark.post = ++seq;
    }

    /** Entry hook on the registered native RB generator, even on a rarity miss. */
    public static void generating(World world, int x, int z) {
        NestTrace trace = active;
        if (trace == null || trace.world != world) return;
        Marks mark = trace.targets.get(SurveyPlan.Cell.key(x, z));
        if (mark == null) return;
        if (Thread.currentThread() != trace.thread || mark.post == 0 || mark.rb != 0) {
            trace.problem = "Unexpected RB generator call at " + x + "," + z;
            return;
        }
        mark.rb = ++trace.seq;
    }

    /** Success hook after the original placement/seeding, never invokes the generator or advances RNG. */
    public static void seeded(World world, BlockPos at) {
        NestTrace trace = active;
        if (trace == null || trace.world != world) return;
        int x = at.getX() >> 4, z = at.getZ() >> 4;
        Marks mark = trace.targets.get(SurveyPlan.Cell.key(x, z));
        if (mark == null) return;
        if (Thread.currentThread() != trace.thread || mark.rb == 0 || mark.placed != null) {
            trace.problem = "Unexpected natural nest success at " + at;
            return;
        }
        try {
            for (Chunk chunk : trace.provider.getLoadedChunks()) {
                if (chunk.x != x || chunk.z != z) continue;
                IBlockState state = chunk.getBlockState(at);
                TileResourcefulNest tile = existingNestTile(chunk, at);
                require(state.getBlock() instanceof BlockResourcefulNest
                        && ((BlockResourcefulNest) state.getBlock()).tier() == HiveTier.ONE,
                        "Native success lacks a tier-one nest");
                mark.placed = new Placement(at.toImmutable(), state, tile, tile.writeToNBT(new NBTTagCompound()), ++trace.seq);
                return;
            }
            trace.problem = "Natural nest success was outside a loaded chunk: " + at;
        } catch (RuntimeException observationFailure) {
            // Preserve normal/native generation; the runner will reject this census.
            trace.problem = "Cannot observe native success at " + at + ": " + observationFailure;
        }
    }

    JsonObject census(SurveyPlan.Cell cell, Chunk chunk, int expectedMask) {
        require(problem == null, "Population trace failed: " + problem);
        Marks mark = targets.get(cell.key());
        require(chunk.x == cell.x && chunk.z == cell.z && chunk.isTerrainPopulated() && !chunk.wasTicked()
                && mark.pre > 0 && mark.pre < mark.post && mark.post < mark.rb,
                "Missing first native population, unticked state, or RB generator at " + cell);
        require(chunk.getBlockStorageArray().length * 16 == HEIGHT && chunk.getBiomeArray().length == 256,
                "Unexpected Overworld section/biome layout at " + cell);
        Biome[] stored = new Biome[256];
        for (int i = 0; i < stored.length; i++) {
            int id = chunk.getBiomeArray()[i] & 255;
            stored[i] = Biome.getBiome(id);
            require(id != 255 && stored[i] != null && stored[i].getRegistryName() != null,
                    "Missing stored biome at " + cell + ", column " + i);
        }
        int mask = SurveyPlan.mask(stored);
        require(mask == expectedMask, "Scout disagrees with generated column biomes at " + cell);
        JsonObject row = new JsonObject();
        row.add("chunk", cell.json());
        row.addProperty("terrain_populated", chunk.isTerrainPopulated());
        row.addProperty("was_ticked", chunk.wasTicked());
        row.addProperty("pre_seq", mark.pre);
        row.addProperty("post_seq", mark.post);
        row.addProperty("rb_generate_seq", mark.rb);
        row.addProperty("plains_mask", mask);
        JsonArray blocks = new JsonArray();
        row.add("tier_one_blocks", blocks);
        boolean retained = false;
        int examined = 0;
        for (int y = 0; y < HEIGHT; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    IBlockState state = chunk.getBlockState(x, y, z);
                    examined++;
                    if (!(state.getBlock() instanceof BlockResourcefulNest)) continue;
                    BlockPos pos = new BlockPos((cell.x << 4) + x, y, (cell.z << 4) + z);
                    require(((BlockResourcefulNest) state.getBlock()).tier() == HiveTier.ONE,
                            "Unexpected upgraded nest in unplayed world at " + pos);
                    TileResourcefulNest tile = existingNestTile(chunk, pos);
                    NBTTagCompound tag = tile.writeToNBT(new NBTTagCompound());
                    Placement place = mark.placed;
                    boolean same = place != null && place.at.equals(pos) && tile == place.tile;
                    if (same) require(place.state.equals(state) && place.nbt.equals(tag),
                            "Successful natural nest changed in place before census: " + pos);
                    JsonObject block = block(pos, stored[z * 16 + x], state, tag, same);
                    blocks.add(block);
                    retained |= same;
                }
            }
        }
        row.addProperty("examined_positions", examined);
        row.add("native_placement", mark.placed == null ? JsonNull.INSTANCE : mark.placed.json(retained));
        return row;
    }

    private static JsonObject block(BlockPos pos, Biome biome, IBlockState state, NBTTagCompound tag, boolean nativeNest) {
        String block = state.getBlock().getRegistryName().toString();
        require(tag.hasKey("Bees", Constants.NBT.TAG_LIST) && tag.hasKey("Honeycombs", Constants.NBT.TAG_LIST)
                        && ((NBTTagList) tag.getTag("Honeycombs")).tagCount() == 0 && !tag.getBoolean("smoked")
                        && !tag.getBoolean("ScrapeInProgress"), "Invalid initial nest tile payload at " + pos);
        NBTTagList bees = (NBTTagList) tag.getTag("Bees");
        require(nativeNest ? bees.tagCount() >= 1 && bees.tagCount() <= 2
                        && bees.getTagType() == Constants.NBT.TAG_COMPOUND
                        : VILLAGE_NEST.equals(block) && bees.tagCount() == 0,
                "Unattributed/invalid tier-one nest at " + pos + " (" + block + ")");
        JsonArray occupants = new JsonArray();
        for (int i = 0; i < bees.tagCount(); i++) {
            NBTTagCompound resident = bees.getCompoundTagAt(i);
            NBTTagCompound entity = resident.getCompoundTag("EntityData");
            String species = entity.getString("id");
            ResourceLocation id = new ResourceLocation(species);
            require("resourcefulbees".equals(id.getResourceDomain()) && species.equals(id.toString())
                            && entity.getKeySet().size() == 1 && ForgeRegistries.ENTITIES.containsKey(id) && BeeContent.isDefined(id)
                            && resident.hasKey("TicksInHive", Constants.NBT.TAG_INT)
                            && resident.hasKey("MinOccupationTicks", Constants.NBT.TAG_INT), "Unexpected stored bee at " + pos);
            int elapsed = resident.getInteger("TicksInHive"), min = resident.getInteger("MinOccupationTicks");
            int duration = BeeContent.definition(id).hiveTime();
            require(elapsed >= 0 && elapsed < duration && min == HiveTier.ONE.minimumOccupation(duration, true),
                    "Not a freshly seeded occupant at " + pos);
            JsonObject bee = new JsonObject();
            bee.addProperty("species", species);
            bee.addProperty("ticks_in_hive", elapsed);
            bee.addProperty("min_occupation_ticks", min);
            occupants.add(bee);
        }
        JsonObject found = new JsonObject();
        found.add("pos", SurveyPlan.xyz(pos.getX(), pos.getY(), pos.getZ()));
        found.addProperty("biome", biome.getRegistryName().toString());
        found.addProperty("block", block);
        found.addProperty("facing", state.getValue(BlockResourcefulNest.FACING).getName());
        found.addProperty("attribution", nativeNest ? "traced_natural" : "untraced_empty_village_template");
        found.add("occupants", occupants);
        return found;
    }

    private static TileResourcefulNest existingNestTile(Chunk chunk, BlockPos pos) {
        // Unlike World#getTileEntity or IMMEDIATE/QUEUED access, this cannot install a missing tile.
        TileEntity tile = chunk.getTileEntityMap().get(pos);
        require(tile instanceof TileResourcefulNest && !tile.isInvalid() && pos.equals(tile.getPos()),
                "Missing native RB nest tile at " + pos);
        return (TileResourcefulNest) tile;
    }

    int eventCount() { return seq; }

    @Override public void close() {
        active = null;
        MinecraftForge.EVENT_BUS.unregister(this);
    }

    private static final class Marks {
        int pre, post, rb;
        Placement placed;
    }

    private static final class Placement {
        final BlockPos at;
        final IBlockState state;
        final TileResourcefulNest tile;
        final NBTTagCompound nbt;
        final int seq;

        Placement(BlockPos at, IBlockState state, TileResourcefulNest tile, NBTTagCompound nbt, int seq) {
            this.at = at;
            this.state = state;
            this.tile = tile;
            this.nbt = nbt;
            this.seq = seq;
        }

        JsonObject json(boolean retained) {
            JsonObject snapshot = new JsonObject();
            snapshot.add("pos", SurveyPlan.xyz(at.getX(), at.getY(), at.getZ()));
            snapshot.addProperty("block", state.getBlock().getRegistryName().toString());
            snapshot.addProperty("seq", seq);
            snapshot.addProperty("retained", retained);
            return snapshot;
        }
    }
}
