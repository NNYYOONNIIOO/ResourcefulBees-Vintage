package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSign;
import net.minecraft.block.BlockWallSign;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import net.minecraft.world.gen.structure.template.Template;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** The upstream house is a rigid legacy element, appended to the normal plains pool only. */
public final class BeekeeperVillagePool {
    private static final ResourceLocation PLAINS_HOUSES =
            new ResourceLocation("farmers_future_delight", "village/plains/houses");
    public static final String HOUSE = "resourcefulbees:village/beekeeper_house_1";
    private static final int WEIGHT = 8;

    private BeekeeperVillagePool() {}

    public static JsonObject append(JsonObject pool, ResourceLocation id) {
        if (!PLAINS_HOUSES.equals(id)) return pool;
        JsonElement list = pool.get("elements");
        if (list == null || !list.isJsonArray()) return pool; // Leave malformed overrides to FFD's validator.
        JsonArray rows = list.getAsJsonArray();
        if (rows.size() >= 1024) return pool;
        int total = 0;
        for (JsonElement row : rows) {
            if (!row.isJsonObject()) return pool;
            JsonObject entry = row.getAsJsonObject();
            JsonElement definition = entry.get("element"), weight = entry.get("weight");
            if (definition == null || !definition.isJsonObject() || weight == null || !weight.isJsonPrimitive()) return pool;
            JsonElement location = definition.getAsJsonObject().get("location");
            if (location != null && location.isJsonPrimitive() && HOUSE.equals(location.getAsString())) return pool;
            try {
                int value = weight.getAsInt();
                if (value < 1 || value > 150 || (total += value) > 8192 - WEIGHT) return pool;
            } catch (NumberFormatException ignored) {
                return pool;
            }
        }
        JsonObject house = new JsonObject();
        house.addProperty("element_type", "minecraft:legacy_single_pool_element");
        house.addProperty("location", HOUSE);
        house.addProperty("processors", "minecraft:empty");
        house.addProperty("projection", "rigid");
        JsonObject entry = new JsonObject();
        entry.addProperty("weight", WEIGHT);
        entry.add("element", house);
        rows.add(entry);
        return pool;
    }

    public static Map<BlockPos, Template.BlockInfo> housePass(Map<BlockPos, Template.BlockInfo> beds,
            String definition, Set<Long> placed, StructureBoundingBox window) {
        return isHouse(definition) ? new HousePass(beds, placed, window) : beds;
    }

    public static boolean deferWallSign(IBlockState state, boolean attachment, Map<BlockPos, Template.BlockInfo> beds) {
        return attachment || (beds instanceof HousePass && isWallSign(state));
    }

    /** Shared by the saved piece's NBT reader and its pending/resume check. */
    public static boolean retainWallSign(IBlockState state, boolean attachment, String definition) {
        return attachment || (isWallSign(state) && isHouse(definition));
    }

    public static Collection<Template.BlockInfo> ordinaryAttachments(Map<BlockPos, Template.BlockInfo> beds) {
        if (!(beds instanceof HousePass)) return beds.values();
        Collection<Template.BlockInfo> ordinary = new ArrayList<>(beds.size());
        for (Template.BlockInfo block : beds.values()) {
            if (!isWallSign(block.blockState)) ordinary.add(block);
        }
        return ordinary;
    }

    public static boolean finishWallSigns(boolean changed, WorldServer world, Map<BlockPos, Template.BlockInfo> beds) {
        if (!(beds instanceof HousePass)) return changed;
        HousePass pass = (HousePass) beds;
        for (Iterator<Template.BlockInfo> entries = beds.values().iterator(); entries.hasNext(); ) {
            Template.BlockInfo sign = entries.next();
            if (!isWallSign(sign.blockState)) continue;
            BlockPos support = sign.pos.offset(sign.blockState.getValue(BlockWallSign.FACING).getOpposite());
            if (!pass.finished(support) || !world.isBlockLoaded(support) || !world.isBlockLoaded(sign.pos)) continue;
            // The backer's window has made its final write. Consume even if there is no solid
            // support (clipped/missing backer), or if a player already occupied the sign position.
            entries.remove();
            changed = true;
            if (world.getBlockState(support).getMaterial().isSolid()
                    && world.getBlockState(sign.pos).getBlock() == Blocks.AIR) {
                placeSign(world, sign);
            }
        }
        return changed;
    }

    private static void placeSign(WorldServer world, Template.BlockInfo sign) {
        if (!world.setBlockState(sign.pos, sign.blockState, 2)) return;
        TileEntity tile = world.getTileEntity(sign.pos);
        if (tile instanceof BlockWaxedSign.Tile && sign.tileentityData != null) {
            NBTTagCompound data = sign.tileentityData.copy();
            data.setInteger("x", sign.pos.getX());
            data.setInteger("y", sign.pos.getY());
            data.setInteger("z", sign.pos.getZ());
            tile.readFromNBT(data);
            tile.markDirty();
            world.notifyBlockUpdate(sign.pos, sign.blockState, sign.blockState, 2);
        }
        world.notifyNeighborsRespectDebug(sign.pos, sign.blockState.getBlock(), false);
    }

    private static boolean isWallSign(IBlockState state) {
        return state.getBlock() instanceof BlockWaxedSign.Wall;
    }

    private static boolean isHouse(String definition) {
        if (definition == null || !definition.contains(HOUSE)) return false;
        try {
            JsonElement element = new JsonParser().parse(definition);
            if (!element.isJsonObject()) return false;
            JsonElement location = element.getAsJsonObject().get("location");
            return location != null && location.isJsonPrimitive() && HOUSE.equals(location.getAsString());
        } catch (JsonParseException invalid) {
            return false;
        }
    }

    /** A per-call view of FFD's existing saved Beds map, with no world-global or tick state. */
    private static final class HousePass extends AbstractMap<BlockPos, Template.BlockInfo> {
        private final Map<BlockPos, Template.BlockInfo> beds;
        private final Set<Long> placed;
        private final StructureBoundingBox window;

        private HousePass(Map<BlockPos, Template.BlockInfo> beds, Set<Long> placed, StructureBoundingBox window) {
            this.beds = beds;
            this.placed = placed;
            this.window = window;
        }

        private boolean finished(BlockPos support) {
            // The just-written box may be a full component passed to addComponentParts,
            // not a standard population window. Test the backing column against that box.
            int x = support.getX(), z = support.getZ();
            if (window != null && x >= window.minX && x <= window.maxX && z >= window.minZ && z <= window.maxZ) return true;
            // Recorded natural FFD Placed keys are population-window minima, NOT physical chunk minima.
            int minX = ((x - 8) & ~15) + 8, minZ = ((z - 8) & ~15) + 8;
            return placed.contains((long) minX << 32 ^ minZ & 0xffffffffL);
        }

        @Override public Template.BlockInfo put(BlockPos pos, Template.BlockInfo block) { return beds.put(pos, block); }
        @Override public Template.BlockInfo remove(Object pos) { return beds.remove(pos); }
        @Override public Template.BlockInfo get(Object pos) { return beds.get(pos); }
        @Override public boolean containsKey(Object pos) { return beds.containsKey(pos); }
        @Override public boolean isEmpty() { return beds.isEmpty(); }
        @Override public int size() { return beds.size(); }
        @Override public Collection<Template.BlockInfo> values() { return beds.values(); }
        @Override public Set<Entry<BlockPos, Template.BlockInfo>> entrySet() { return beds.entrySet(); }
    }
}
