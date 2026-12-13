package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSign;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.worldgen.BeekeeperVillagePool;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Rotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.structure.MapGenStructureIO;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import net.minecraft.world.gen.structure.StructureComponent;
import net.minecraft.world.gen.structure.template.PlacementSettings;
import net.minecraft.world.gen.structure.template.Template;
import xy177.farmersfuturedelight.common.worldgen.FFDJigsawPlacement;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;

/** Uses FFD's real pool parser, village planner and saved-component placement, not a local JSON simulator. */
final class BeekeeperVillageWitness {
    private static final String POOLS = "/assets/farmers_future_delight/template_pools/";
    private static final String PLAINS = "village/plains/houses";
    private static final BlockPos ENTRANCE = new BlockPos(0, 0, 3);
    private static final BlockPos NEST = new BlockPos(3, 1, 7);
    private static final BlockPos POT = new BlockPos(4, 2, 4);
    private static final BlockPos SIGN = new BlockPos(2, 3, 3);
    private static final BlockPos BED = new BlockPos(8, 5, 7);

    private BeekeeperVillageWitness() {}

    static void run(WorldServer world, BlockPos center, List<String> rows) throws Exception {
        Method readPool = FFDJigsawPlacement.class.getDeclaredMethod("readPool", WorldServer.class, ResourceLocation.class);
        readPool.setAccessible(true);
        int total = assertPool(world, readPool, PLAINS, true);
        assertPool(world, readPool, "village/desert/houses", false);
        assertPool(world, readPool, "village/plains/zombie/houses", false);
        rows.add("BEEKEEPER VILLAGE plains weight delta 8; desert and abandoned plains unchanged; total=" + total);

        ResourceLocation townCenter = new ResourceLocation("farmers_future_delight", "village/plains/town_centers");
        int villageSeed = -1;
        for (int seed = 0; seed < 16 && villageSeed < 0; seed++) {
            Random random = new Random(seed);
            FFDJigsawPlacement.Plan plan = FFDJigsawPlacement.plan(world, townCenter, null, 6, center,
                    random, (x, z) -> center.getY(), true);
            for (StructureComponent building : plan.components(random)) {
                if (isHouse(building.createStructureBaseNBT())) {
                    villageSeed = seed;
                    break;
                }
            }
        }
        require(villageSeed >= 0, "FFD planner never attached the RB house to a real plains street");
        rows.add("BEEKEEPER VILLAGE plains town and street planner selected the house with seed " + villageSeed);

        for (Rotation rotation : Rotation.values()) {
            BlockPos entrance = center.add(32 * (rotation.ordinal() + 1), 32, 0);
            int[] draws = {rotation.ordinal(), total - 1};
            // Select the appended element from the actual registered pool and exercise each rotation.
            Random controlled = new Random(0) {
                private int index;
                @Override public int nextInt(int bound) {
                    if (index >= draws.length) return super.nextInt(bound);
                    require(bound == (index == 0 ? 4 : total), "unexpected FFD weighted draw: " + bound);
                    return draws[index++];
                }
            };
            FFDJigsawPlacement.Plan plan = FFDJigsawPlacement.plan(world, ffd(PLAINS),
                    new ResourceLocation("minecraft", "building_entrance"), 0, entrance, controlled);
            List<StructureComponent> components = plan.components(controlled);
            require(components.size() == 1, "missing weighted house element");
            NBTTagCompound saved = components.get(0).createStructureBaseNBT();
            require(isHouse(saved), "weighted draw picked a different component");
            StructureComponent restored = MapGenStructureIO.getStructureComponent(saved, world);
            require(restored != null && isHouse(restored.createStructureBaseNBT()), "cannot reload the FFD component NBT");
            StructureBoundingBox box = restored.getBoundingBox();
            for (int x = (box.minX - 1) >> 4; x <= (box.maxX + 1) >> 4; x++) {
                for (int z = (box.minZ - 1) >> 4; z <= (box.maxZ + 1) >> 4; z++) world.getChunkProvider().provideChunk(x, z);
            }
            require(restored.addComponentParts(world, controlled, box), "house placement failed");
            NBTTagCompound placed = restored.createStructureBaseNBT();
            require(placed.getTagList("Placed", 4).tagCount() == 1, "house component did not finish placement");
            BlockPos origin = BlockPos.fromLong(saved.getLong("Origin"));
            PlacementSettings settings = new PlacementSettings().setRotation(rotation);
            require(at(origin, settings, ENTRANCE).equals(entrance), "wrong orientation or connector origin");
            IBlockState step = world.getBlockState(entrance);
            require(step.getBlock() == Blocks.OAK_STAIRS && step.getValue(BlockStairs.FACING) == rotation.rotate(EnumFacing.EAST),
                    "jigsaw did not resolve to a rotated entrance stair");
            BlockPos nest = at(origin, settings, NEST);
            require(world.getTileEntity(nest) instanceof TileResourcefulNest
                    && world.getBlockState(nest).getValue(BlockResourcefulNest.FACING) == rotation.rotate(EnumFacing.EAST),
                    "missing rotated tier-1 oak hive");
            BlockPos pot = at(origin, settings, POT);
            require(world.getTileEntity(pot) instanceof TileHoneyPot && ((TileHoneyPot) world.getTileEntity(pot)).tank().getFluid() == null
                    && world.getBlockState(pot).getValue(BlockHoneyPot.LID) == BlockHoneyPot.Lid.CLOSED, "honey pot missing, open, or full");
            TileEntity sign = world.getTileEntity(at(origin, settings, SIGN));
            require(sign instanceof BlockWaxedSign.Tile
                    && ((BlockWaxedSign.Tile) sign).signText[1].getUnformattedText().equals("Bee")
                    && ((BlockWaxedSign.Tile) sign).signText[2].getUnformattedText().equals("Positive!"), "incorrect sign text");
            for (BlockPos local : new BlockPos[]{BED, BED.south()}) {
                TileEntity bed = world.getTileEntity(at(origin, settings, local));
                require(bed instanceof TileEntityBed && ((TileEntityBed) bed).getColor() == EnumDyeColor.WHITE, "missing white bed half " + local);
            }
            rows.add("BEEKEEPER VILLAGE " + rotation + " saved component placed: rotated entrance, hive, empty pot, sign, white bed");
        }
        rows.add("BEEKEEPER VILLAGE COMPLETE");
    }

    private static int assertPool(WorldServer world, Method readPool, String id, boolean changed) throws Exception {
        JsonObject bundled;
        try (InputStream input = FFDJigsawPlacement.class.getResourceAsStream(POOLS + id + ".json")) {
            require(input != null, "missing official pool asset " + id);
            bundled = new JsonParser().parse(new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        JsonArray unchanged = bundled.getAsJsonArray("elements");
        Object decoded = readPool.invoke(null, world, ffd(id));
        List<?> elements = (List<?>) field(decoded, "elements");
        require(elements.size() == unchanged.size() + (changed ? 1 : 0), "unexpected number of elements in FFD pool " + id);
        require(field(decoded, "fallback").toString().equals(bundled.get("fallback").getAsString()), "changed pool fallback " + id);
        int total = 0;
        for (int i = 0; i < unchanged.size(); i++) {
            JsonObject entry = unchanged.get(i).getAsJsonObject();
            int weight = (Integer) field(elements.get(i), "weight");
            require(weight == entry.get("weight").getAsInt() && entry.get("element").equals(field(elements.get(i), "definition")),
                    "rewrote existing FFD entry " + id + " #" + i);
            total += weight;
        }
        if (changed) {
            Object last = elements.get(elements.size() - 1);
            require(BeekeeperVillagePool.HOUSE.equals(field(last, "location").toString())
                    && (Integer) field(last, "weight") == 8, "wrong house weight or ID");
            total += 8;
        }
        return total;
    }

    private static Object field(Object owner, String name) throws ReflectiveOperationException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }

    private static ResourceLocation ffd(String path) { return new ResourceLocation("farmers_future_delight", path); }

    private static BlockPos at(BlockPos origin, PlacementSettings settings, BlockPos local) {
        return origin.add(Template.transformedBlockPos(settings, local));
    }

    private static boolean isHouse(NBTTagCompound piece) {
        String element = piece.getString("Element");
        if (element.isEmpty()) return false;
        JsonObject definition = new JsonParser().parse(element).getAsJsonObject();
        return definition.has("location") && BeekeeperVillagePool.HOUSE.equals(definition.get("location").getAsString());
    }

    private static void require(boolean value, String message) { if (!value) throw new AssertionError(message); }
}
