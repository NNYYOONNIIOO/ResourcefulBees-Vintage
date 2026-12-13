package com.teamresourceful.resourcefulbees.smoke.beekeepersave;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSign;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.worldgen.BeekeeperVillagePool;
import net.minecraft.block.Block;
import net.minecraft.block.BlockBed;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockWallSign;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTUtil;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Rotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkGeneratorFlat;
import net.minecraft.world.gen.structure.MapGenStructure;
import net.minecraft.world.gen.structure.MapGenStructureData;
import net.minecraft.world.gen.structure.MapGenStructureIO;
import net.minecraft.world.gen.structure.StructureBoundingBox;
import net.minecraft.world.gen.structure.StructureComponent;
import net.minecraft.world.gen.structure.StructureStart;
import net.minecraft.world.gen.structure.template.PlacementSettings;
import net.minecraft.world.gen.structure.template.Template;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;
import xy177.farmersfuturedelight.common.worldgen.FFDJigsawPlacement;
import xy177.farmersfuturedelight.common.worldgen.FFDJigsawStructureStart;
import xy177.farmersfuturedelight.common.worldgen.FFDModernVillageGenerator;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.position;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.readCompressed;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.require;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.registerLoadWitness;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.step;

/** Drives locate/provide/populate, not plan(), manual component placement, or synthetic StructureData. */
public final class VillageSaveWitness {
    private static final String VILLAGE = "Village";
    private static final String START_ID = "FFDJigsawStructure";
    private static final String PIECE_ID = "FFDJigsawPiece";
    private static final String PLAINS = "farmers_future_delight:village/plains/";
    private static final ResourceLocation NEST_ID = new ResourceLocation("resourcefulbees", "nest/oak/1");
    private static final ResourceLocation NEST_TILE_ID = new ResourceLocation("resourcefulbees", "tiered_beehive");
    private static final String WALL_SIGN = "waxed_wall_sign";
    private static final ResourceLocation SIGN_ITEM_ID = new ResourceLocation("resourcefulbees", "waxed_sign");
    private static final int SIGN_ANCHOR = 3;
    private static final BlockPos[] ANCHORS = {new BlockPos(0, 0, 3), new BlockPos(3, 1, 7),
            new BlockPos(4, 2, 4), new BlockPos(2, 3, 3), new BlockPos(8, 5, 7), new BlockPos(8, 5, 8)};
    private static final String[] KINDS = {"entrance", "nest", "pot", "sign", "bed_a", "bed_b"};

    private VillageSaveWitness() {}

    static Generated generate(WorldServer world, JsonObject proof) {
        villageGenerator(world);
        Set<ChunkPos> visited = new LinkedHashSet<>();
        for (int i = 0; i < 16; i++) {
            // Search distinct neighborhoods of a fixed seed. No weighted draw or template selection is overridden.
            BlockPos location = world.findNearestStructure(VILLAGE, new BlockPos(512 + (i % 4) * 512, 4,
                    512 + (i / 4) * 512), false);
            require(location != null, "No FFD village location on the plains fixture");
            ChunkPos start = new ChunkPos(location);
            if (!visited.add(start)) continue;
            FMLLog.log.info("[beekeeper save] located candidate {} from query {}", start, i);
            world.getChunkProvider().provideChunk(start.x, start.z);
            String key = MapGenStructureData.formatChunkCoords(start.x, start.z);
            NBTTagCompound tag = liveData(world).getCompoundTag(key);
            require(startTag(tag, start), "Locate/provide did not yield a real FFD start at " + start);
            NBTTagList pieces = tag.getTagList("Children", 10);
            if (!hasPrefix(pieces, PLAINS + "town_centers/") || !hasPrefix(pieces, PLAINS + "streets/")) continue;
            for (int j = 0; j < pieces.tagCount(); j++) {
                if (!BeekeeperVillagePool.HOUSE.equals(element(pieces.getCompoundTagAt(j)))) continue;
                StructureBoundingBox box = bounds(tag);
                require(box.maxX - box.minX < 256 && box.maxZ - box.minZ < 256, "Unbounded village fixture " + box);
                SignTrace sign = new SignTrace(world, pieces.getCompoundTagAt(j));
                sign.sample("before population", pieces.getCompoundTagAt(j));
                registerLoadWitness(sign);
                try {
                    // Structure population columns start at +8; the extra loaded halo lets normal population finish beds.
                    for (int x = cell(box.minX) - 2; x <= cell(box.maxX) + 2; x++) {
                        for (int z = cell(box.minZ) - 2; z <= cell(box.maxZ) + 2; z++) {
                            world.getChunkProvider().provideChunk(x, z);
                            sign.sample("provide " + x + "," + z, piece(liveData(world).getCompoundTag(key), j));
                        }
                    }
                    for (int tick = 0; tick < 40 && !placed(liveData(world).getCompoundTag(key), j); tick++) {
                        step(world, null);
                        sign.sample("population tick " + (tick + 1), piece(liveData(world).getCompoundTag(key), j));
                    }
                } finally {
                    MinecraftForge.EVENT_BUS.unregister(sign);
                }
                Generated result = new Generated(start, j);
                NBTTagCompound after = liveData(world).getCompoundTag(key);
                NBTTagCompound house = piece(after, j);
                require(placed(after, j), "Village population fixture incomplete at " + start + " bounds=" + box
                        + ", processed=" + after.getTagList("Processed", 4).tagCount()
                        + ", house placed=" + house.getTagList("Placed", 4).tagCount()
                        + ", pending=" + house.getTagList("Pending", 11).tagCount()
                        + ", deferred beds/attachments=" + house.getTagList("Beds", 10).tagCount());
                sign.proveGeneration(house, proof);
                return result;
            }
        }
        throw new AssertionError("Worldgen fixture did not find a natural plains village with a beekeeper piece; visited " + visited);
    }

    /** Real item use and a normal neighbor update, outside all village placement and at a different anchor. */
    static void ordinarySupportLoss(WorldServer world, JsonObject proof) {
        BlockPos backer = LegacyStationWitness.FLOOR.up(4), signPos = backer.east();
        require(world.isBlockLoaded(backer) && world.isBlockLoaded(signPos) && world.isAirBlock(backer)
                && world.isAirBlock(signPos), "Ordinary sign fixture must start in loaded air outside the village");
        Item sign = ForgeRegistries.ITEMS.getValue(SIGN_ITEM_ID);
        require(sign != null && SIGN_ITEM_ID.equals(sign.getRegistryName()), "Missing registered waxed sign item");
        // Use the real placement path with a detached player; only EntityPlayerMP tries to send an editor packet.
        EntityPlayer player = new EntityPlayer(world, new GameProfile(new UUID(0L, 1L), "RBSignProbe")) {
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return false; }
        };
        ItemStack stack = new ItemStack(sign);
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        OrdinaryDrop drop = new OrdinaryDrop(world, signPos);
        registerLoadWitness(drop);
        try {
            EnumActionResult unsupported = sign.onItemUse(player, world, signPos, EnumHand.MAIN_HAND, EnumFacing.EAST, .5F, .5F, .5F);
            require(unsupported == EnumActionResult.FAIL && stack.getCount() == 1 && world.isAirBlock(signPos)
                    && drop.items == 0, "Player could place a waxed wall sign without support");
            require(world.setBlockState(backer, Blocks.COBBLESTONE.getDefaultState(), 3), "Cannot place ordinary sign support");
            EnumActionResult supported = sign.onItemUse(player, world, backer, EnumHand.MAIN_HAND, EnumFacing.EAST, .5F, .5F, .5F);
            IBlockState state = world.getBlockState(signPos);
            require(supported == EnumActionResult.SUCCESS && state.getBlock() == WaxContent.block(WALL_SIGN)
                    && state.getValue(BlockWallSign.FACING) == EnumFacing.EAST
                    && world.getTileEntity(signPos) instanceof BlockWaxedSign.Tile && drop.items == 0,
                    "Player's supported waxed wall sign was not placed");
            require(world.setBlockToAir(backer) && world.isAirBlock(signPos) && world.getTileEntity(signPos) == null
                    && drop.items == 1 && drop.entities == 1, "Loaded support loss did not remove the wall sign and drop one waxed item");
            JsonObject result = new JsonObject();
            result.add("sign", position(signPos));
            result.add("backer", position(backer));
            result.addProperty("unsupported_placement", unsupported.name());
            result.addProperty("supported_block", state.getBlock().getRegistryName().toString());
            result.addProperty("removed_on_support_loss", world.isAirBlock(signPos));
            result.addProperty("drop_item", drop.last.getItem().getItem().getRegistryName().toString());
            result.addProperty("drop_count", drop.items);
            result.addProperty("drop_entities", drop.entities);
            proof.add("ordinary_wall_sign", result);
            FMLLog.log.info("[beekeeper save] ordinary waxed wall sign rejected unsupported placement and dropped once on loaded support loss");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(drop);
            if (drop.last != null) drop.last.setDead();
        }
    }

    public static final class OrdinaryDrop {
        private final WorldServer world;
        private final BlockPos at;
        private int items, entities;
        private EntityItem last;

        private OrdinaryDrop(WorldServer world, BlockPos at) { this.world = world; this.at = at; }

        @SubscribeEvent public void drop(EntityJoinWorldEvent event) {
            if (event.getWorld() != world || !(event.getEntity() instanceof EntityItem)) return;
            EntityItem item = (EntityItem) event.getEntity();
            if (!at.equals(new BlockPos(item.posX, item.posY, item.posZ))
                    || !SIGN_ITEM_ID.equals(item.getItem().getItem().getRegistryName())) return;
            entities++;
            items += item.getItem().getCount();
            last = item;
        }
    }

    static int nestBlockId() {
        Block block = ForgeRegistries.BLOCKS.getValue(NEST_ID);
        return block != null && NEST_ID.equals(block.getRegistryName()) ? Block.getIdFromBlock(block) : -1;
    }

    static void checkSaved(WorldServer world, NBTTagCompound expected, int startupId, JsonObject proof) throws Exception {
        NBTTagCompound disk = checkDisk(world, expected);
        NestTrace nest = new NestTrace(world, piece(disk, expected.getInteger("HouseIndex")), "write", startupId, proof);
        nest.live("live", nest.loaded(world));
        // Log a semantic disk mismatch without preventing the reader from witnessing its effect on load.
        nest.disk(world);
    }

    static void reopen(WorldServer world, NBTTagCompound expected, int startupId, JsonObject proof) throws Exception {
        NBTTagCompound disk = checkDisk(world, expected);
        ChunkPos start = new ChunkPos(disk.getInteger("ChunkX"), disk.getInteger("ChunkZ"));
        Generated result = new Generated(start, expected.getInteger("HouseIndex"));
        NBTTagCompound piece = piece(disk, result.index);
        Set<ChunkPos> chunks = new LinkedHashSet<>();
        chunks.add(start);
        for (BlockPos pos : anchors(piece)) chunks.add(new ChunkPos(pos));
        NestTrace nest = new NestTrace(world, piece, "read", startupId, proof);
        boolean diskMatches = nest.disk(world);
        AnvilVillageChunks witness = new AnvilVillageChunks(world, chunks, nest);
        registerLoadWitness(witness);
        try {
            for (ChunkPos pos : chunks) {
                // No provideChunk fallback on read. Native Anvil load also reconstructs the generator's saved starts.
                Chunk chunk = world.getChunkProvider().loadChunk(pos.x, pos.z);
                require(chunk != null && chunk.isTerrainPopulated(), "Missing populated village chunk on cold load: " + pos);
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(witness);
        }
        require(witness.loaded.equals(chunks), "Not all village witness chunks came from populated Anvil data: " + witness.loaded);
        require(disk.equals(liveData(world).getCompoundTag(result.key())), "Village.dat entry changed during Anvil load");
        nest.live("live", nest.loaded(world));
        result.verifyAndReport(world, disk, proof);
        require(diskMatches, "Tier-1 oak nest did not persist at " + nest.at + ": " + nest.evidence);
        proof.addProperty("cold_populated_village_chunks", chunks.size());
    }

    private static NBTTagCompound checkDisk(WorldServer world, NBTTagCompound expected) throws Exception {
        NBTTagCompound checkpoint = expected.getCompoundTag("Start");
        String key = MapGenStructureData.formatChunkCoords(checkpoint.getInteger("ChunkX"), checkpoint.getInteger("ChunkZ"));
        NBTTagCompound tag = readCompressed(world.getSaveHandler().getMapFileFromName(VILLAGE).toPath())
                .getCompoundTag("data").getCompoundTag("Features").getCompoundTag(key);
        require(checkpoint.equals(tag) && placed(tag, expected.getInteger("HouseIndex")), "Village.dat saved a different or incomplete start " + key);
        return tag;
    }

    static final class Generated {
        private final ChunkPos start;
        private final int index;

        Generated(ChunkPos start, int index) { this.start = start; this.index = index; }
        String key() { return MapGenStructureData.formatChunkCoords(start.x, start.z); }

        NBTTagCompound checkpoint(WorldServer world, JsonObject proof) {
            NBTTagCompound tag = liveData(world).getCompoundTag(key());
            verifyAndReport(world, tag, proof);
            NBTTagCompound result = new NBTTagCompound();
            result.setTag("Start", tag.copy());
            result.setInteger("HouseIndex", index);
            return result;
        }

        void verifyAndReport(WorldServer world, NBTTagCompound tag, JsonObject proof) {
            require(startTag(tag, start) && placed(tag, index), "Incomplete plains village start " + key());
            Map<Long, StructureStart> starts = ObfuscationReflectionHelper.getPrivateValue(MapGenStructure.class,
                    villageGenerator(world), "field_75053_d");
            StructureStart active = starts.get(ChunkPos.asLong(start.x, start.z));
            require(active instanceof FFDJigsawStructureStart && active.getComponents().size() == tag.getTagList("Children", 10).tagCount()
                    && active.getComponents().get(index) instanceof FFDJigsawPlacement.SavedPiece,
                    "Generator did not hold the restored FFD start and house component " + key());
            NBTTagCompound live = active.writeStructureComponentsToNBT(start.x, start.z);
            require(normalize(tag).equals(normalize(live)), "Generator's live village differs from saved start " + key());
            NBTTagCompound house = piece(tag, index);
            BlockPos[] pos = anchors(house);
            require(world.getChunkProvider().isInsideStructure(world, VILLAGE, pos[1]), "House is not in the live village index");
            JsonObject evidence = new JsonObject();
            evidence.addProperty("storage", tag.getString("Storage"));
            evidence.addProperty("start_type", tag.getString("id"));
            evidence.addProperty("start_x", start.x);
            evidence.addProperty("start_z", start.z);
            evidence.addProperty("component_count", active.getComponents().size());
            evidence.addProperty("processed_columns", tag.getTagList("Processed", 4).tagCount());
            evidence.addProperty("house_piece_type", house.getString("id"));
            evidence.addProperty("house_template", element(house));
            evidence.addProperty("house_index", index);
            evidence.addProperty("house_columns", house.getTagList("Placed", 4).tagCount());
            evidence.addProperty("rotation", house.getString("Rotation"));
            evidence.add("origin", position(BlockPos.fromLong(house.getLong("Origin"))));
            evidence.add("anchors", placedBlocks(world, house, pos));
            proof.add("village", evidence);
        }
    }

    private static JsonArray placedBlocks(WorldServer world, NBTTagCompound house, BlockPos[] pos) {
        for (BlockPos at : pos) {
            Chunk chunk = world.getChunkProvider().getLoadedChunk(at.getX() >> 4, at.getZ() >> 4);
            require(chunk != null && chunk.isTerrainPopulated(), "Witness anchor is not in a loaded populated chunk: " + at);
        }
        EnumFacing east = Rotation.valueOf(house.getString("Rotation")).rotate(EnumFacing.EAST);
        IBlockState entrance = world.getBlockState(pos[0]);
        require(entrance.getBlock() == Blocks.OAK_STAIRS && entrance.getValue(BlockStairs.FACING) == east, "Wrong entrance stair");
        IBlockState nest = world.getBlockState(pos[1]);
        TileEntity nestTile = world.getChunkProvider().getLoadedChunk(pos[1].getX() >> 4, pos[1].getZ() >> 4)
                .getTileEntityMap().get(pos[1]); // World#getTileEntity could create a fresh tile on a missing entry.
        require(NEST_ID.equals(nest.getBlock().getRegistryName()) && facing(nest) == east
                        && nestTile instanceof TileResourcefulNest && !nestTile.isInvalid() && pos[1].equals(nestTile.getPos()),
                "Wrong tier-1 oak nest at " + pos[1] + " in " + new ChunkPos(pos[1]) + "; expected " + NEST_ID
                        + " facing=" + east + " and valid " + NEST_TILE_ID + "; observed " + liveNest(nest, nestTile));
        TileEntity pot = world.getTileEntity(pos[2]);
        require(pot instanceof TileHoneyPot && ((TileHoneyPot) pot).tank().getFluid() == null
                && world.getBlockState(pos[2]).getValue(BlockHoneyPot.LID) == BlockHoneyPot.Lid.CLOSED, "Wrong honey pot");
        new SignTrace(world, house).check(house);
        IBlockState a = world.getBlockState(pos[4]), b = world.getBlockState(pos[5]);
        for (int i = 4; i <= 5; i++) {
            TileEntity bed = world.getTileEntity(pos[i]);
            require(world.getBlockState(pos[i]).getBlock() == Blocks.BED && bed instanceof TileEntityBed
                    && ((TileEntityBed) bed).getColor() == EnumDyeColor.WHITE, "Missing white bed half " + pos[i]);
        }
        EnumFacing south = Rotation.valueOf(house.getString("Rotation")).rotate(EnumFacing.SOUTH);
        require(a.getValue(BlockBed.PART) == BlockBed.EnumPartType.FOOT && b.getValue(BlockBed.PART) == BlockBed.EnumPartType.HEAD
                        && a.getValue(BlockBed.FACING) == south && b.getValue(BlockBed.FACING) == south,
                "Beds are not matching halves");
        String[] details = {east.getName(), east.getName(), "closed_empty", "Bee|Positive!",
                "white:" + a.getValue(BlockBed.PART).getName(), "white:" + b.getValue(BlockBed.PART).getName()};
        JsonArray rows = new JsonArray();
        for (int i = 0; i < pos.length; i++) {
            JsonObject row = new JsonObject();
            row.addProperty("kind", KINDS[i]);
            row.add("pos", position(pos[i]));
            row.addProperty("block", world.getBlockState(pos[i]).getBlock().getRegistryName().toString());
            row.addProperty("detail", details[i]);
            rows.add(row);
        }
        return rows;
    }

    private static NBTTagCompound liveData(WorldServer world) {
        MapGenStructureData data = (MapGenStructureData) world.getPerWorldStorage().getOrLoadData(MapGenStructureData.class, VILLAGE);
        require(data != null, "No generator-owned Village data");
        return data.getTagCompound();
    }

    private static FFDModernVillageGenerator villageGenerator(WorldServer world) {
        require(world.getChunkProvider().chunkGenerator instanceof ChunkGeneratorFlat, "Not the fixture's flat chunk generator");
        Map<String, MapGenStructure> structures = ObfuscationReflectionHelper.getPrivateValue(ChunkGeneratorFlat.class,
                (ChunkGeneratorFlat) world.getChunkProvider().chunkGenerator, "field_82696_f");
        require(structures.get(VILLAGE) instanceof FFDModernVillageGenerator, "No FFD VILLAGE generator installed by WorldEvent.Load");
        return (FFDModernVillageGenerator) structures.get(VILLAGE);
    }

    private static boolean startTag(NBTTagCompound start, ChunkPos pos) {
        return START_ID.equals(start.getString("id")) && VILLAGE.equals(start.getString("Storage"))
                && start.getInteger("ChunkX") == pos.x && start.getInteger("ChunkZ") == pos.z;
    }

    private static boolean placed(NBTTagCompound start, int index) {
        NBTTagList pieces = start.getTagList("Children", 10);
        if (index < 0 || index >= pieces.tagCount() || !hasPrefix(pieces, PLAINS + "town_centers/")
                || !hasPrefix(pieces, PLAINS + "streets/")) return false;
        NBTTagCompound house = pieces.getCompoundTagAt(index);
        if (!PIECE_ID.equals(house.getString("id")) || !BeekeeperVillagePool.HOUSE.equals(element(house))
                || house.getTagList("Pending", 11).tagCount() != 0 || house.getTagList("Beds", 10).tagCount() != 0) return false;
        Set<Long> processed = longs(start, "Processed"), placed = longs(house, "Placed");
        StructureBoundingBox whole = bounds(start), building = bounds(house);
        for (int x = cell(whole.minX); x <= cell(whole.maxX); x++) for (int z = cell(whole.minZ); z <= cell(whole.maxZ); z++) {
            if (!processed.contains(ChunkPos.asLong(x, z))) return false;
        }
        for (int x = cell(building.minX); x <= cell(building.maxX); x++) for (int z = cell(building.minZ); z <= cell(building.maxZ); z++) {
            if (!placed.contains(placementKey(x, z))) return false;
        }
        return !placed.isEmpty();
    }

    private static int cell(int block) { return (block - 8) >> 4; }
    private static long placementKey(int x, int z) { return ((long) (x * 16 + 8) << 32) ^ ((z * 16 + 8) & 0xffffffffL); }
    private static StructureBoundingBox bounds(NBTTagCompound tag) { return new StructureBoundingBox(tag.getIntArray("BB")); }
    private static NBTTagCompound piece(NBTTagCompound start, int index) { return start.getTagList("Children", 10).getCompoundTagAt(index); }

    private static boolean hasPrefix(NBTTagList pieces, String prefix) {
        for (int i = 0; i < pieces.tagCount(); i++) if (element(pieces.getCompoundTagAt(i)).startsWith(prefix)) return true;
        return false;
    }

    private static String element(NBTTagCompound piece) {
        if (!PIECE_ID.equals(piece.getString("id"))) return "";
        JsonObject element = new JsonParser().parse(piece.getString("Element")).getAsJsonObject();
        return element.has("location") ? element.get("location").getAsString() : "";
    }

    private static BlockPos[] anchors(NBTTagCompound piece) {
        BlockPos origin = BlockPos.fromLong(piece.getLong("Origin"));
        PlacementSettings settings = new PlacementSettings().setRotation(Rotation.valueOf(piece.getString("Rotation")));
        BlockPos[] result = new BlockPos[ANCHORS.length];
        for (int i = 0; i < ANCHORS.length; i++) result[i] = origin.add(Template.transformedBlockPos(settings, ANCHORS[i]));
        return result;
    }

    private static Set<Long> longs(NBTTagCompound nbt, String key) {
        NBTTagList list = nbt.getTagList(key, 4);
        Set<Long> result = new TreeSet<>();
        for (int i = 0; i < list.tagCount(); i++) result.add(((NBTTagLong) list.get(i)).getLong());
        return result;
    }

    private static NBTTagCompound normalize(NBTTagCompound start) {
        // FFD serializes two HashSets as lists. Their order isn't a persisted behavior.
        NBTTagCompound result = start.copy();
        sortLongList(result, "Processed");
        NBTTagList children = result.getTagList("Children", 10);
        for (int i = 0; i < children.tagCount(); i++) {
            NBTTagCompound child = children.getCompoundTagAt(i);
            if (child.hasKey("Placed")) sortLongList(child, "Placed");
        }
        return result;
    }

    private static void sortLongList(NBTTagCompound nbt, String key) {
        NBTTagList list = new NBTTagList();
        for (long value : longs(nbt, key)) list.appendTag(new NBTTagLong(value));
        nbt.setTag(key, list);
    }

    /** Observe the template sign and its backer without providing chunks, changing blocks, or creating tiles. */
    public static final class SignTrace {
        private final WorldServer world;
        private final BlockPos origin, at, backer;
        private final Rotation rotation;
        private final EnumFacing facing;
        private String previous;
        private boolean pendingRoundTrip;
        private int drops;

        private SignTrace(WorldServer world, NBTTagCompound house) {
            this.world = world;
            origin = BlockPos.fromLong(house.getLong("Origin"));
            rotation = Rotation.valueOf(house.getString("Rotation"));
            at = anchors(house)[SIGN_ANCHOR];
            facing = rotation.rotate(EnumFacing.EAST);
            backer = at.offset(facing.getOpposite());
        }

        private Chunk peek(BlockPos pos) {
            // getLoadedChunk() clears unloadQueued. Use the read-only view of already loaded chunks instead.
            for (Chunk chunk : world.getChunkProvider().getLoadedChunks()) {
                if (chunk.x == (pos.getX() >> 4) && chunk.z == (pos.getZ() >> 4)) return chunk;
            }
            return null;
        }

        private String observed() {
            Chunk signChunk = peek(at), backerChunk = peek(backer);
            TileEntity sign = signChunk == null ? null : signChunk.getTileEntityMap().get(at);
            return "sign=" + block(signChunk, at) + ", tile=" + (sign == null ? "none" : sign.getClass().getName())
                    + ", text2=" + text(sign, 1) + ", text3=" + text(sign, 2)
                    + "; backer=" + block(backerChunk, backer)
                    + (backerChunk == null ? "" : ", solid=" + backerChunk.getBlockState(backer).getMaterial().isSolid());
        }

        private static String block(Chunk chunk, BlockPos pos) {
            return chunk == null ? "unloaded" : chunk.getBlockState(pos) + " (terrainPopulated=" + chunk.isTerrainPopulated() + ")";
        }

        private static String text(TileEntity tile, int line) {
            if (!(tile instanceof TileEntitySign)) return "<none>";
            TileEntitySign sign = (TileEntitySign) tile; // Vanilla owner for inherited SRG field.
            return sign.signText[line] == null ? "<null>" : sign.signText[line].getUnformattedText();
        }

        private static String column(BlockPos pos) { return "[" + cell(pos.getX()) + "," + cell(pos.getZ()) + "]"; }

        private String expected() {
            return "origin=" + origin + ", rotation=" + rotation
                    + ", expected resourcefulbees:" + WALL_SIGN + " facing=" + facing + " at=" + at + " column=" + column(at)
                    + "; expected minecraft:cobblestone backer at=" + backer + " column=" + column(backer);
        }

        private boolean placedColumn(Set<Long> placed, BlockPos pos) {
            return placed.contains(placementKey(cell(pos.getX()), cell(pos.getZ())));
        }

        private String placement(NBTTagCompound house) {
            Set<Long> placed = longs(house, "Placed");
            return "signColumnPlaced=" + placedColumn(placed, at) + ", backerColumnPlaced=" + placedColumn(placed, backer);
        }

        private NBTTagCompound queuedSign(NBTTagCompound house) {
            NBTTagList beds = house.getTagList("Beds", 10);
            NBTTagCompound found = null;
            for (int i = 0; i < beds.tagCount(); i++) {
                NBTTagCompound bed = beds.getCompoundTagAt(i);
                if (bed.getLong("Pos") != at.toLong()) continue;
                require(found == null, "Duplicate deferred entries at village sign " + at);
                found = bed;
            }
            return found;
        }

        private void checkDeferred(NBTTagCompound saved) {
            IBlockState state = NBTUtil.readBlockState(saved.getCompoundTag("State"));
            NBTTagCompound data = saved.getCompoundTag("Data");
            ITextComponent text2 = ITextComponent.Serializer.jsonToComponent(data.getString("Text2"));
            ITextComponent text3 = ITextComponent.Serializer.jsonToComponent(data.getString("Text3"));
            require(state.getBlock() == WaxContent.block(WALL_SIGN) && state.getValue(BlockWallSign.FACING) == facing
                    && text2 != null && "Bee".equals(text2.getUnformattedText())
                    && text3 != null && "Positive!".equals(text3.getUnformattedText()),
                    "Pending sign lost its rotated state or tile NBT: " + saved);
        }

        private void sample(String step, NBTTagCompound house) {
            NBTTagCompound queued = queuedSign(house);
            String current = observed() + "; " + placement(house) + ", signQueued=" + (queued != null);
            if (!current.equals(previous)) {
                FMLLog.log.info("[beekeeper save] sign {} (worldTick={}): {}; {}", step, world.getTotalWorldTime(), expected(), current);
                previous = current;
            }
            Set<Long> placed = longs(house, "Placed");
            if (pendingRoundTrip || !placedColumn(placed, at) || placedColumn(placed, backer)) return;
            Chunk chunk = peek(at), support = peek(backer);
            require(queued != null && chunk != null && chunk.getBlockState(at).getBlock() == Blocks.AIR
                    && !chunk.getTileEntityMap().containsKey(at) && support != null
                    && !support.getBlockState(backer).getMaterial().isSolid(),
                    "Sign should be queued off-world while the backing window is unplaced: " + current);
            checkDeferred(queued);
            // Deserialize a detached copy of the *real* intermediate component, without putting it in the world.
            StructureComponent detached = MapGenStructureIO.getStructureComponent(house.copy(), world);
            require(detached instanceof FFDJigsawPlacement.SavedPiece
                    && queued.equals(queuedSign(detached.createStructureBaseNBT())), "SavedPiece lost the pending sign on NBT read/write");
            pendingRoundTrip = true;
        }

        private void proveGeneration(NBTTagCompound house, JsonObject proof) {
            Set<Long> placed = longs(house, "Placed");
            require(new ChunkPos(at).equals(new ChunkPos(backer)) && !column(at).equals(column(backer))
                    && pendingRoundTrip && placedColumn(placed, at) && placedColumn(placed, backer) && drops == 0,
                    "Did not prove the R9 same-chunk, split-window sign path without drops: " + expected()
                            + "; " + placement(house) + "; pending NBT round trip=" + pendingRoundTrip + "; drops=" + drops);
            check(house);
            JsonObject result = new JsonObject();
            result.add("sign", position(at));
            result.add("backer", position(backer));
            result.addProperty("deferred_nbt_round_trip", pendingRoundTrip);
            result.addProperty("queued_after_population", queuedSign(house) != null);
            result.addProperty("drop_count", drops);
            proof.add("village_sign_generation", result);
        }

        @SubscribeEvent
        public void drop(EntityJoinWorldEvent event) {
            if (event.getWorld() != world || !(event.getEntity() instanceof EntityItem)) return;
            EntityItem item = (EntityItem) event.getEntity();
            if (at.equals(new BlockPos(item.posX, item.posY, item.posZ))
                    && SIGN_ITEM_ID.equals(item.getItem().getItem().getRegistryName())) {
                drops += item.getItem().getCount();
                // BlockWallSign drops an item before replacing an unsupported sign with air.
                FMLLog.log.warn("[beekeeper save] waxed sign item spawned at anchor (worldTick={}): {}; {}",
                        world.getTotalWorldTime(), expected(), observed());
            }
        }

        private void check(NBTTagCompound house) {
            Chunk chunk = peek(at);
            IBlockState state = chunk == null ? null : chunk.getBlockState(at);
            TileEntity tile = chunk == null ? null : chunk.getTileEntityMap().get(at);
            Chunk support = peek(backer);
            if (queuedSign(house) != null || support == null || support.getBlockState(backer).getBlock() != Blocks.COBBLESTONE
                    || state == null || state.getBlock() != WaxContent.block(WALL_SIGN)
                    || !(state.getBlock() instanceof BlockWallSign) || state.getValue(BlockWallSign.FACING) != facing
                    || !(tile instanceof BlockWaxedSign.Tile) || tile.isInvalid()
                    || !"Bee".equals(text(tile, 1)) || !"Positive!".equals(text(tile, 2))) {
                throw new AssertionError("Natural village waxed wall sign mismatch: " + expected() + "; " + observed()
                        + "; " + placement(house) + "; registered waxed wall sign=" + WaxContent.block(WALL_SIGN));
            }
        }
    }

    private static EnumFacing facing(IBlockState state) {
        return state.getPropertyKeys().contains(BlockHorizontal.FACING) ? state.getValue(BlockHorizontal.FACING) : null;
    }

    private static JsonObject liveNest(IBlockState state, TileEntity tile) {
        JsonObject observation = new JsonObject();
        Block block = state.getBlock();
        observation.addProperty("block", String.valueOf(block.getRegistryName()));
        observation.addProperty("block_id", Block.getIdFromBlock(block));
        observation.addProperty("state", state.toString());
        observation.addProperty("meta", block.getMetaFromState(state));
        observation.addProperty("palette_id", Block.BLOCK_STATE_IDS.get(state));
        EnumFacing direction = facing(state);
        observation.addProperty("facing", direction == null ? null : direction.getName());
        observation.addProperty("tile_class", tile == null ? null : tile.getClass().getName());
        if (tile != null) {
            observation.addProperty("tile_id", String.valueOf(TileEntity.getKey(tile.getClass())));
            observation.add("tile_pos", position(tile.getPos()));
            observation.addProperty("tile_invalid", tile.isInvalid());
        }
        return observation;
    }

    /** Actual region bytes, not an Anvil loader's data-fixed compound or in-memory pending-save buffer. */
    private static NBTTagCompound readRegionChunk(File file, ChunkPos chunk) throws IOException {
        try (RandomAccessFile region = new RandomAccessFile(file, "r")) {
            region.seek(4L * ((chunk.x & 31) + (chunk.z & 31) * 32));
            int location = region.readInt();
            long offset = (location >>> 8) * 4096L;
            int sectors = location & 255;
            require(offset >= 8192 && sectors > 0 && offset + 5 <= region.length(), "No Anvil record for " + chunk + " in " + file);
            region.seek(offset);
            int length = region.readInt();
            int codec = region.readUnsignedByte();
            require(length > 1 && offset + 4L + length <= region.length() && length <= sectors * 4096 - 4
                    && (codec == 1 || codec == 2), "Invalid Anvil payload for " + chunk + " in " + file);
            byte[] bytes = new byte[length - 1];
            region.readFully(bytes);
            ByteArrayInputStream compressed = new ByteArrayInputStream(bytes);
            try (DataInputStream data = new DataInputStream(codec == 1 ? new GZIPInputStream(compressed)
                    : new InflaterInputStream(compressed))) {
                return CompressedStreamTools.read(data);
            }
        }
    }

    private static int nibble(byte[] bytes, int cell) {
        return (bytes[cell >> 1] >>> ((cell & 1) * 4)) & 15;
    }

    private static final class NestTrace {
        private final BlockPos at;
        private final ChunkPos chunk;
        private final EnumFacing expectedFacing;
        private final String phase;
        private final Map<ResourceLocation, Integer> savedIds;
        private final JsonObject evidence = new JsonObject();

        private NestTrace(WorldServer world, NBTTagCompound house, String phase, int startupId, JsonObject proof) throws Exception {
            this.phase = phase;
            at = anchors(house)[1];
            chunk = new ChunkPos(at);
            expectedFacing = Rotation.valueOf(house.getString("Rotation")).rotate(EnumFacing.EAST);
            NBTTagCompound level = readCompressed(new File(world.getSaveHandler().getWorldDirectory(), "level.dat").toPath());
            savedIds = ForgeRegistry.Snapshot.read(level.getCompoundTag("FML").getCompoundTag("Registries")
                    .getCompoundTag("minecraft:blocks")).ids;
            proof.add("village_nest", evidence);
            evidence.add("pos", position(at));
            evidence.addProperty("expected_block", NEST_ID.toString());
            evidence.addProperty("expected_facing", expectedFacing.getName());
            evidence.addProperty("expected_meta", expectedFacing.getHorizontalIndex());
            evidence.addProperty("expected_tile_id", NEST_TILE_ID.toString());
            JsonObject registry = new JsonObject();
            registry.addProperty("effective_side", FMLCommonHandler.instance().getEffectiveSide().name());
            registry.addProperty("before_level_load", startupId);
            registry.addProperty("runtime_id", nestBlockId());
            registry.addProperty("level_dat_id", savedIds.get(NEST_ID));
            record("registry", registry);
        }

        private Chunk loaded(WorldServer world) {
            return world.getChunkProvider().getLoadedChunk(chunk.x, chunk.z);
        }

        private void live(String stage, Chunk actual) {
            require(actual != null, "Unloaded nest witness at " + at + " in " + chunk);
            record(stage, liveNest(actual.getBlockState(at), actual.getTileEntityMap().get(at)));
        }

        private boolean disk(WorldServer world) throws IOException {
            File region = new File(world.getSaveHandler().getWorldDirectory(),
                    "region/r." + (chunk.x >> 5) + "." + (chunk.z >> 5) + ".mca");
            JsonObject data = raw(readRegionChunk(region, chunk));
            data.addProperty("region", region.getName());
            record("disk", data);
            return data.get("matches_expected").getAsBoolean();
        }

        private JsonObject raw(NBTTagCompound root) {
            NBTTagCompound level = root.getCompoundTag("Level");
            int sectionY = at.getY() >> 4;
            int cell = ((at.getY() & 15) << 8) | ((at.getZ() & 15) << 4) | (at.getX() & 15);
            JsonObject data = new JsonObject();
            data.addProperty("data_version", root.getInteger("DataVersion"));
            data.addProperty("chunk_x", level.getInteger("xPos"));
            data.addProperty("chunk_z", level.getInteger("zPos"));
            data.addProperty("section_y", sectionY);
            data.addProperty("cell", cell);
            NBTTagList sections = level.getTagList("Sections", 10);
            int sectionCount = 0;
            boolean blockMatches = false;
            for (int i = 0; i < sections.tagCount(); i++) {
                NBTTagCompound section = sections.getCompoundTagAt(i);
                if (!section.hasKey("Y", 1) || section.getByte("Y") != sectionY) continue;
                if (++sectionCount != 1) continue;
                byte[] blocks = section.getByteArray("Blocks"), add = section.getByteArray("Add"), meta = section.getByteArray("Data");
                boolean hasAdd = section.hasKey("Add");
                data.addProperty("blocks_length", blocks.length);
                data.addProperty("add_length", hasAdd ? add.length : null);
                data.addProperty("data_length", meta.length);
                if (blocks.length != 4096 || meta.length != 2048 || (hasAdd && add.length != 2048)) continue;
                int low = blocks[cell] & 255, high = hasAdd ? nibble(add, cell) : 0, metadata = nibble(meta, cell);
                int id = (high << 8) | low, palette = (id << 4) | metadata;
                data.addProperty("blocks_byte", low);
                data.addProperty("add_nibble", hasAdd ? high : null);
                data.addProperty("data_nibble", metadata);
                data.addProperty("block_id", id);
                data.addProperty("level_dat_block", savedIds.entrySet().stream().filter(e -> e.getValue() == id)
                        .map(e -> e.getKey().toString()).findFirst().orElse(null));
                data.addProperty("runtime_block", String.valueOf(Block.getBlockById(id).getRegistryName()));
                data.addProperty("palette_id", palette);
                IBlockState canonical = Block.BLOCK_STATE_IDS.getByValue(palette);
                data.addProperty("runtime_palette_state", canonical == null ? null : canonical.toString());
                blockMatches = Integer.valueOf(id).equals(savedIds.get(NEST_ID)) && metadata == expectedFacing.getHorizontalIndex();
            }
            data.addProperty("section_count", sectionCount);
            JsonArray tiles = new JsonArray();
            NBTTagList entries = level.getTagList("TileEntities", 10);
            for (int i = 0; i < entries.tagCount(); i++) {
                NBTTagCompound entry = entries.getCompoundTagAt(i);
                if (entry.getInteger("x") != at.getX() || entry.getInteger("y") != at.getY() || entry.getInteger("z") != at.getZ()) continue;
                JsonObject row = new JsonObject();
                row.addProperty("id", entry.getString("id"));
                row.add("pos", position(at));
                tiles.add(row);
            }
            data.add("tiles", tiles);
            data.addProperty("matches_expected", level.getInteger("xPos") == chunk.x && level.getInteger("zPos") == chunk.z
                    && level.getBoolean("TerrainPopulated") && sectionCount == 1 && blockMatches && tiles.size() == 1
                    && NEST_TILE_ID.toString().equals(tiles.get(0).getAsJsonObject().get("id").getAsString()));
            return data;
        }

        private void record(String stage, JsonObject value) {
            evidence.add(stage, value);
            FMLLog.log.info("[beekeeper save] nest phase={} stage={} at={} chunk={} expected={}/{} tile={}: {}",
                    phase, stage, at, chunk, NEST_ID, expectedFacing, NEST_TILE_ID, value);
        }
    }

    /** Distinguishes populated on disk from a chunk that merely looks populated after load. */
    public static final class AnvilVillageChunks {
        private final WorldServer world;
        private final Set<ChunkPos> expected;
        private final Set<ChunkPos> loaded = new HashSet<>();
        private final NestTrace nest;

        private AnvilVillageChunks(WorldServer world, Set<ChunkPos> expected, NestTrace nest) {
            this.world = world;
            this.expected = expected;
            this.nest = nest;
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void loaded(ChunkDataEvent.Load event) {
            if (event.getWorld() != world) return;
            ChunkPos pos = event.getChunk().getPos();
            if (expected.contains(pos)) {
                NBTTagCompound level = event.getData().getCompoundTag("Level");
                require(level.getBoolean("TerrainPopulated") && level.getInteger("xPos") == pos.x
                        && level.getInteger("zPos") == pos.z && loaded.add(pos), "Wrong village load payload: " + pos);
                if (pos.equals(nest.chunk)) {
                    // The event receives data-fixed NBT after native block/tile decode, before chunk.onLoad/populate.
                    nest.record("load_nbt", nest.raw(event.getData()));
                    nest.live("load_event", event.getChunk());
                }
            }
        }
    }
}
