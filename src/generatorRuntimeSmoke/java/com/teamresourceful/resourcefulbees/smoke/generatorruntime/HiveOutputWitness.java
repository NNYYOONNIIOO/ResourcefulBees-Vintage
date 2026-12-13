package com.teamresourceful.resourcefulbees.smoke.generatorruntime;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Install actual world recipes and observe one real nest/apiary release tick and the native save. */
public final class HiveOutputWitness {
    static final String WRITE = "r67-recipes-write", READ = "r67-recipes-read";
    private static final BlockPos NEST = new BlockPos(7, 96, 8), APIARY = new BlockPos(11, 96, 8);
    private static final ResourceLocation NATIVE_RECIPE = new ResourceLocation("resourcefulbees", "hive/vanilla_hive_output");
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final String PREFIX = "{\"type\":\"resourcefulbees:hive\",\"bees\":";
    private static final String PACK_META = "{\"pack\":{\"description\":\"R67 recipe data witness\",\"min_format\":101,\"max_format\":101}}";

    static void write(WorldServer world, JsonObject proof, JsonObject rows) throws IOException {
        world.setWorldTime(6_000);
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        Path packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks");
        Path data = packs.resolve("r67-hive-output/data");
        Path recipes = data.resolve("resourcefulbees/recipe/hive");
        Files.createDirectories(recipes);
        Files.write(data.resolveSibling("pack.mcmeta"), PACK_META.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        Path entityTags = data.resolve("r67_hive/tags/entity_type");
        Files.createDirectories(entityTags);
        recipe(entityTags, "a_native", "{\"values\":[\"minecraft:bee\",\"resourcefulbees:coal_bee\","
                + "{\"id\":\"#r67_hive:z_required\",\"required\":false}],\"remove\":[\"#r67_hive:excluded\"]}");
        recipe(entityTags, "excluded", "{\"values\":[\"resourcefulbees:coal_bee\"]}");
        recipe(entityTags, "z_required", "{\"values\":[\"#r67_hive:a_native\"]}");
        JsonObject nestFixture = fixture("nest_t2.json");
        nestFixture.addProperty("bees", "#r67_hive:z_required");
        String zippedWinner = nestFixture.toString();
        nestFixture.getAsJsonObject("hiveCombs").getAsJsonObject("resourcefulbees:t2")
                .getAsJsonObject("components").addProperty("minecraft:damage", 2);
        recipe(recipes, "vanilla_hive_output", nestFixture.toString());
        try (ZipOutputStream overlay = new ZipOutputStream(Files.newOutputStream(
                packs.resolve("z_r67-hive-output.zip"), StandardOpenOption.CREATE_NEW))) {
            zipEntry(overlay, "pack.mcmeta", PACK_META);
            zipEntry(overlay, "data/resourcefulbees/recipe/hive/vanilla_hive_output.json", zippedWinner);
        }
        JsonObject apiaryFixture = fixture("apiary_t3.json");
        // This runtime apiary admits mod bees only. Use exactly the reference output template with a coal bee selector.
        apiaryFixture.addProperty("bees", COAL.toString());
        recipe(recipes, "coal_bee_hive_output", apiaryFixture.toString());
        HoneyGeneratorUnionWitness.stage(data);
        HiveRecipes.Prepared before = HiveRecipes.current();
        MinecraftServer server = world.getMinecraftServer();
        int applied = server.getCommandManager().executeCommand(server, "/reload");
        HiveRecipes.Prepared active = HiveRecipes.current();
        require(applied == 1 && active != before, "Good world recipe /reload was not published");
        JsonArray projected = new JsonArray();
        active.displays().stream().filter(row -> row.recipe.equals(NATIVE_RECIPE))
                .forEach(row -> projected.add(new JsonPrimitive(row.bee.toString())));
        require(projected.size() == 1 && FFDEntities.BEE_ID.toString().equals(projected.get(0).getAsString()),
                "The required entity tag did not retain exactly the FFD bee");
        proof.add("hive_selector_bees", projected);
        Path invalid = recipe(recipes, "r67_hive_invalid", PREFIX + "\"minecraft:bee\",\"hiveCombs\":{"
                + "\"resourcefulbees:t1\":{\"id\":\"minecraft:paper\",\"components\":{\"minecraft:custom_data\":false}}}}");
        HoneyGeneratorRecipes.Prepared fuels = HoneyGeneratorRecipes.current();
        ReloadTrace trace = new ReloadTrace(server);
        int badResult;
        MinecraftForge.EVENT_BUS.register(trace);
        try {
            badResult = server.getCommandManager().executeCommand(server, "/reload");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(trace);
            Files.delete(invalid);
        }
        boolean unchanged = HiveRecipes.current() == active && HoneyGeneratorRecipes.current() == fuels;
        // Forge 2859 returns 1 for a canceled command; witness the canceled event, not the numeric result alone.
        require(badResult == 1 && trace.calls == 1 && trace.canceled && unchanged,
                "Invalid recipe did not cancel /reload while preserving both published rules");
        proof.addProperty("reload_applied", applied);
        proof.addProperty("reload_bad_command_result", badResult);
        proof.addProperty("reload_rejected", trace.canceled);
        proof.addProperty("rollback_identity", unchanged);

        require(world.isAirBlock(NEST) && world.setBlockState(NEST, PortContent.nest(NestMaterial.OAK, HiveTier.TWO).getDefaultState()),
                "Cannot place the stock T2 oak nest");
        BlockApiary block = ApiaryContent.apiary(ApiaryTier.THREE);
        require(world.isAirBlock(APIARY) && world.setBlockState(APIARY, block.getDefaultState()), "Cannot place the stock T3 apiary");
        block.onBlockPlacedBy(world, APIARY, world.getBlockState(APIARY), null, new ItemStack(block));
        TileResourcefulNest nest = nest(world);
        TileApiary apiary = apiary(world);
        ItemStack plain = PortContent.combOutputItem(new ResourceLocation("minecraft", "honeycomb"));
        require(!plain.isEmpty(), "Missing the native FFD honeycomb control");
        apiary.items().setStackInSlot(1, plain);

        EntityBee nativeBee = nectarBee(world, FFDEntities.BEE_ID);
        EntityBee coalA = nectarBee(world, COAL), coalB = nectarBee(world, COAL);
        require(nest.tryEnter(nativeBee) && apiary.tryEnter(coalA) && apiary.tryEnter(coalB), "Could not admit three nectar-bearing bees");
        NBTTagCompound nestSave = nest.writeToNBT(new NBTTagCompound());
        NBTTagList nestBees = nestSave.getTagList("Bees", 10);
        require(nestBees.tagCount() == 1 && apiary.bees().size() == 2, "Wrong starting occupancy");
        NBTTagCompound ready = nestBees.getCompoundTagAt(0);
        ready.setInteger("TicksInHive", ready.getInteger("MinOccupationTicks") + 1);
        nest.readFromNBT(nestSave);
        apiary.bees().forEach(bee -> bee.syncTicks(bee.ticks() + bee.ticksLeft()));
        HoneyGeneratorUnionWitness.prepare(world);
        rows.add("before", observe(world));
        GeneratorRuntimeProbe.tick(world, () -> {});
        rows.add("after", observe(world));
        JsonArray releases = new JsonArray();
        releases.add(released(world, nativeBee.getUniqueID(), FFDEntities.BEE_ID));
        releases.add(released(world, coalA.getUniqueID(), COAL));
        releases.add(released(world, coalB.getUniqueID(), COAL));
        proof.add("releases", releases);
        proof.addProperty("world_tick", world.getTotalWorldTime());
    }

    static void read(WorldServer world, JsonObject proof, JsonObject rows) {
        proof.addProperty("world_tick", world.getTotalWorldTime());
        rows.add("saved", observe(world));
    }

    private static void zipEntry(ZipOutputStream archive, String path, String body) throws IOException {
        archive.putNextEntry(new ZipEntry(path));
        archive.write(body.getBytes(StandardCharsets.UTF_8));
        archive.closeEntry();
    }

    private static JsonObject fixture(String name) throws IOException {
        try (InputStream stream = HiveOutputWitness.class.getResourceAsStream("fixtures/" + name)) {
            if (stream == null) throw new IOException("Missing fixed hive fixture " + name);
            return new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private static Path recipe(Path directory, String name, String source) throws IOException {
        Path path = directory.resolve(name + ".json");
        return Files.write(path, source.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static EntityBee nectarBee(WorldServer world, ResourceLocation species) {
        Entity entity = EntityList.createEntityByIDFromName(species, world);
        require(entity instanceof EntityBee, "Missing bee " + species);
        EntityBee bee = (EntityBee) entity;
        bee.setHasNectar(true);
        bee.setNoAI(true);
        return bee;
    }

    private static JsonObject released(WorldServer world, UUID id, ResourceLocation species) {
        Entity emerged = world.getEntityFromUuid(id);
        require(emerged instanceof EntityBee && emerged.isEntityAlive() && species.equals(EntityList.getKey(emerged))
                && !((EntityBee) emerged).hasNectar(), "Did not release nectarless bee " + id);
        JsonObject result = new JsonObject();
        result.addProperty("uuid", id.toString());
        result.addProperty("species", species.toString());
        return result;
    }

    private static TileEntity existingTile(WorldServer world, BlockPos pos) {
        Chunk loaded = world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        return loaded == null ? null : loaded.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
    }

    private static TileResourcefulNest nest(WorldServer world) {
        TileEntity tile = existingTile(world, NEST);
        require(tile instanceof TileResourcefulNest && !tile.isInvalid()
                && tile.getBlockType() == PortContent.nest(NestMaterial.OAK, HiveTier.TWO), "Missing T2 oak nest");
        return (TileResourcefulNest) tile;
    }

    private static TileApiary apiary(WorldServer world) {
        TileEntity tile = existingTile(world, APIARY);
        require(tile instanceof TileApiary && !tile.isInvalid() && ((TileApiary) tile).tier() == ApiaryTier.THREE, "Missing T3 apiary");
        return (TileApiary) tile;
    }

    private static JsonObject observe(WorldServer world) {
        JsonObject row = new JsonObject();
        row.addProperty("tick", world.getTotalWorldTime());
        NBTTagCompound nestSave = nest(world).writeToNBT(new NBTTagCompound());
        row.addProperty("nest_occupants", nestSave.getTagList("Bees", 10).tagCount());
        NBTTagList combs = nestSave.getTagList("Honeycombs", 10);
        JsonArray nestOutputs = new JsonArray();
        for (int i = 0; i < combs.tagCount(); i++) nestOutputs.add(stack(new ItemStack(combs.getCompoundTagAt(i))));
        row.add("nest_outputs", nestOutputs);
        TileApiary apiary = apiary(world);
        row.addProperty("apiary_occupants", apiary.bees().size());
        JsonObject apiaryOutputs = new JsonObject();
        for (int i = 0; i < apiary.items().getSlots(); i++) {
            ItemStack output = apiary.items().getStackInSlot(i);
            if (!output.isEmpty()) apiaryOutputs.add(Integer.toString(i), stack(output));
        }
        row.add("apiary_slots", apiaryOutputs);
        row.add("generators", HoneyGeneratorUnionWitness.sample(world));
        return row;
    }

    private static JsonObject stack(ItemStack stack) {
        JsonObject data = new JsonObject();
        data.addProperty("id", stack.getItem().getRegistryName().toString());
        data.addProperty("count", stack.getCount());
        data.addProperty("damage", stack.getItemDamage());
        data.addProperty("repair_cost", stack.getRepairCost());
        NBTTagCompound tag = stack.getTagCompound();
        data.addProperty("unbreakable", tag != null && tag.getBoolean("Unbreakable"));
        if (tag != null && tag.hasKey("minecraft:custom_data", 10)) {
            NBTTagCompound custom = tag.getCompoundTag("minecraft:custom_data");
            JsonObject component = new JsonObject();
            component.addProperty("batch", custom.getString("batch"));
            require(custom.hasKey("serial", 4), "Serial was not a 64-bit NBT long");
            component.addProperty("serial", custom.getLong("serial"));
            if (custom.hasKey("Unbreakable")) component.addProperty("Unbreakable", custom.getBoolean("Unbreakable"));
            if (custom.hasKey("RepairCost")) component.addProperty("RepairCost", custom.getInteger("RepairCost"));
            data.add("custom_data", component);
        }
        return data;
    }

    public static final class ReloadTrace {
        private final MinecraftServer server;
        private int calls;
        private boolean canceled;

        ReloadTrace(MinecraftServer server) { this.server = server; }

        @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
        public void record(CommandEvent event) {
            if (event.getSender() == server && event.getCommand() instanceof CommandReload) {
                calls++;
                canceled = event.isCanceled();
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
