package local.rb112.r67client;

import com.google.common.hash.Hashing;
import com.google.common.io.ByteStreams;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.centrifuge.BlockCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifugeCrank;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** One integrated-server lane; the enclosing probe owns ticking, saving and shutdown. */
public final class CentrifugeLane {
    private static final ResourceLocation VISIBLE = new ResourceLocation("r67centrifuge", "visible_nested");
    private static final ResourceLocation HIDDEN = new ResourceLocation("r67centrifuge", "hidden_partial");
    private static final ResourceLocation FFD_BEE = new ResourceLocation("farmers_future_delight", "bee");
    private static final ResourceLocation COAL_BEE = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final String PACK_FILE = "r67-centrifuge-machine.zip";
    private static final String[] PACK_ENTRIES = {
        "pack.mcmeta",
        "data/r67centrifuge/tags/item/charcoal.json",
        "data/r67centrifuge/recipe/visible_nested.json",
        "data/r67centrifuge/recipe/hidden_partial.json"
    };
    private static final int STEPS_PER_ROTATION = 8;
    private static final int STEPS = 2 * STEPS_PER_ROTATION;
    private static final int MACHINE_SLOTS = 13;
    private static final EnumHand HAND = EnumHand.OFF_HAND;
    private static Run run;

    private CentrifugeLane() {}

    public static void start(WorldServer world, EntityPlayerMP player, Path gameDir) throws Exception {
        MinecraftServer server = checkOwner(world, player);
        require(run == null, "lane is single-use");
        Path game = gameDir.toRealPath();
        Path save = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
        require(Files.isDirectory(game) && !save.equals(game) && save.startsWith(game), "world is outside gameDir: " + save);
        BlockPos near = new BlockPos(player);
        int chunkX = near.getX() >> 4, chunkZ = near.getZ() >> 4;
        requireLoaded(world, chunkX, chunkZ);
        BlockPos[] rack = findRack(world, near);

        CentrifugeRecipes.Prepared prior = CentrifugeRecipes.current();
        require(!prior.ids().contains(VISIBLE) && !prior.ids().contains(HIDDEN), "fixture recipes already published");
        Path pack = installPack(save);
        String packHash = sha256(pack);
        JsonObject reload = reload(server, world.getTotalWorldTime());
        CentrifugeRecipes.Prepared active = CentrifugeRecipes.current();
        require(active != prior && active.ids().containsAll(Arrays.asList(VISIBLE, HIDDEN)),
                "/reload did not replace the server snapshot with both recipe IDs");
        reload.addProperty("snapshot_replaced", active != prior);

        ItemStack brick = new ItemStack(Items.BRICK, 3);
        FluidStack water = new FluidStack(FluidRegistry.WATER, 137);
        JsonObject declarations = declarations(active, brick, water);
        ItemStack namedCharcoal = new ItemStack(Items.COAL, 2, 1).setStackDisplayName("R67 non-strict fuel");
        ItemBeeJar jar = BeeContainers.jar();
        require(jar != null, "bee jar not registered");
        ItemStack capturedFfd = capture(world, player, jar, FFD_BEE);
        ItemStack capturedCoal = capture(world, player, jar, COAL_BEE);
        ItemStack empty = new ItemStack(jar);
        ItemStack displayOnly = jar.displayJar(FFD_BEE, LegacyColor.solid(0xE0C044));
        require(!ItemBeeJar.isFilled(empty) && ItemBeeJar.isFilled(displayOnly)
                && !ItemBeeJar.hasCapturedBee(displayOnly) && FFD_BEE.equals(ItemBeeJar.species(displayOnly)),
                "invalid empty or same-species display-only jar controls");

        Trial[] trials = {
            new Trial(world, player, rack[0], "charcoal_with_nbt", VISIBLE, namedCharcoal, brick, water),
            new Trial(world, player, rack[1], "subtracted_coal", VISIBLE, new ItemStack(Items.COAL)),
            new Trial(world, player, rack[2], "outside_holder_stick", VISIBLE, new ItemStack(Items.STICK)),
            new Trial(world, player, rack[3], "captured_ffd", HIDDEN, capturedFfd,
                    new ItemStack(Items.PAPER, 2), new FluidStack(FluidRegistry.LAVA, 73)),
            new Trial(world, player, rack[4], "captured_wrong_species", HIDDEN, capturedCoal),
            new Trial(world, player, rack[5], "empty_jar", HIDDEN, empty),
            new Trial(world, player, rack[6], "display_only_jar", HIDDEN, displayOnly)
        };
        run = new Run(world, player, chunkX, chunkZ, pack, packHash, reload, declarations, trials);
    }

    public static JsonObject tick(WorldServer world, EntityPlayerMP player) throws Exception {
        Run current = run;
        if (current == null) return null;
        checkOwner(world, player);
        require(world == current.world && player == current.player, "world/player changed mid-lane");
        if (current.result != null) return current.result;
        long now = world.getTotalWorldTime();
        require(now >= current.lastTick, "world clock moved backward");
        if (now == current.lastTick) return null;
        requireLoaded(world, current.chunkX, current.chunkZ);

        ItemStack held = player.getHeldItem(HAND);
        try {
            player.setHeldItem(HAND, ItemStack.EMPTY);
            for (Trial trial : current.trials) trial.step(world, player, current.steps + 1);
        } finally {
            player.setHeldItem(HAND, held);
        }
        current.lastTick = now;
        current.attemptTicks.add(now);
        if (++current.steps < STEPS) return null;
        current.result = current.finish(now);
        return current.result;
    }

    private static MinecraftServer checkOwner(WorldServer world, EntityPlayerMP player) {
        MinecraftServer server = world.getMinecraftServer();
        require(server != null && server.isCallingFromMinecraftThread() && !world.isRemote
                && server.getWorld(0) == world && player.getServerWorld() == world
                && server.getPlayerList().getPlayerByUUID(player.getUniqueID()) == player,
                "expected the logged-in overworld player on the server thread");
        return server;
    }

    private static void requireLoaded(WorldServer world, int x, int z) {
        require(world.getChunkProvider().getLoadedChunk(x, z) != null, "rack chunk not loaded: " + x + "," + z);
    }

    private static BlockPos[] findRack(WorldServer world, BlockPos near) {
        int x = (near.getX() & ~15) + 3, z = (near.getZ() & ~15) + 4;
        // Keep both levels and their immediate neighbor notifications inside the loaded chunk.
        for (int y = Math.max(2, near.getY() + 5); y + 1 < world.getActualHeight(); y++) {
            BlockPos[] positions = new BlockPos[7];
            boolean free = true;
            for (int i = 0; i < positions.length; i++) {
                BlockPos pos = new BlockPos(x + 3 * (i % 4), y, z + 4 * (i / 4));
                positions[i] = pos;
                free &= world.isAirBlock(pos) && world.isAirBlock(pos.up());
            }
            if (free) return positions;
        }
        throw new IllegalStateException("r67 centrifuge: no empty rack above the player in the loaded chunk");
    }

    private static Path installPack(Path save) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (String name : PACK_ENTRIES) {
                try (InputStream in = CentrifugeLane.class.getResourceAsStream("/r67centrifuge/pack/" + name)) {
                    if (in == null) throw new IOException("Missing centrifuge lane resource: " + name);
                    ZipEntry entry = new ZipEntry(name);
                    entry.setTime(0);
                    zip.putNextEntry(entry);
                    ByteStreams.copy(in, zip);
                    zip.closeEntry();
                }
            }
        }
        Path packs = save.resolve("datapacks");
        if (Files.notExists(packs, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(packs);
        require(Files.isDirectory(packs, LinkOption.NOFOLLOW_LINKS) && packs.toRealPath().equals(packs),
                "datapacks is not a real directory in the save: " + packs);
        return Files.write(packs.resolve(PACK_FILE), bytes.toByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private static String sha256(Path pack) throws IOException {
        return Hashing.sha256().hashBytes(Files.readAllBytes(pack)).toString();
    }

    private static JsonObject reload(MinecraftServer server, long time) {
        ReloadTrace trace = new ReloadTrace(server);
        int result;
        MinecraftForge.EVENT_BUS.register(trace);
        try {
            result = server.getCommandManager().executeCommand(server, "/reload");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(trace);
        }
        // Forge 2859 can return 1 even for a canceled command.
        require(result == 1 && trace.calls == 1 && !trace.canceled,
                "/reload result=" + result + " events=" + trace.calls + " canceled=" + trace.canceled);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("command", "/reload");
        evidence.addProperty("sender", "server");
        evidence.addProperty("return_value", result);
        evidence.addProperty("forge_events", trace.calls);
        evidence.addProperty("canceled", trace.canceled);
        evidence.addProperty("world_tick", time);
        return evidence;
    }

    public static final class ReloadTrace {
        private final MinecraftServer server;
        private int calls;
        private boolean canceled;

        private ReloadTrace(MinecraftServer server) { this.server = server; }

        @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
        public void onCommand(CommandEvent event) {
            if (event.getSender() == server && event.getCommand() instanceof CommandReload && event.getParameters().length == 0) {
                calls++;
                canceled = event.isCanceled();
            }
        }
    }

    private static JsonObject declarations(CentrifugeRecipes.Prepared snapshot, ItemStack brick, FluidStack water) {
        List<CentrifugeDisplay> rows = snapshot.displayRecipes();
        CentrifugeDisplay visible = null;
        for (CentrifugeDisplay row : rows) {
            require(!HIDDEN.equals(row.id()), "partial jar predicate declared an input in the server display view");
            if (VISIBLE.equals(row.id())) {
                require(visible == null, "duplicate visible recipe display row");
                visible = row;
            }
        }
        require(visible != null, "missing nested recipe in the server display view");
        List<ItemStack> inputs = visible.inputs();
        require(inputs.size() == 1 && ItemStack.areItemStacksEqual(new ItemStack(Items.COAL, 1, 1), inputs.get(0)),
                "nested display did not reduce to one untagged charcoal");
        List<CentrifugeDisplay.Pool<ItemStack>> items = visible.itemPools();
        List<CentrifugeDisplay.Pool<FluidStack>> fluids = visible.fluidPools();
        require(items.size() == 2 && fluids.size() == 1, "wrong visible display pool counts");
        require(singleton(items.get(0), 1) && ItemStack.areItemStacksEqual(brick, items.get(0).stacks().get(0))
                && singleton(items.get(1), 0) && ItemStack.areItemStacksEqual(new ItemStack(Items.APPLE), items.get(1).stacks().get(0))
                && singleton(fluids.get(0), 1) && water.isFluidStackIdentical(fluids.get(0).stacks().get(0)),
                "wrong output stacks, default odds or zero-chance display pool");
        JsonObject evidence = new JsonObject();
        evidence.add(VISIBLE.toString(), declaration(snapshot.ids().contains(VISIBLE), inputs));
        evidence.add(HIDDEN.toString(), declaration(snapshot.ids().contains(HIDDEN), java.util.Collections.emptyList()));
        return evidence;
    }

    private static boolean singleton(CentrifugeDisplay.Pool<?> pool, double chance) {
        return pool.chance() == chance && pool.weights().equals(Arrays.asList(1d));
    }

    private static JsonObject declaration(boolean bound, List<ItemStack> inputs) {
        JsonObject evidence = new JsonObject();
        evidence.addProperty("server_bound", bound);
        evidence.addProperty("server_display_row", !inputs.isEmpty());
        JsonArray samples = new JsonArray();
        for (ItemStack input : inputs) samples.add(stack(input));
        evidence.add("display_inputs", samples);
        return evidence;
    }

    private static ItemStack capture(WorldServer world, EntityPlayerMP player, ItemBeeJar jar, ResourceLocation species) {
        Entity bee = EntityList.createEntityByIDFromName(species, world);
        require(bee instanceof EntityLivingBase && bee.isEntityAlive(), "could not construct live bee " + species);
        bee.setPosition(player.posX, player.posY, player.posZ);
        ItemStack held = player.getHeldItem(HAND);
        ItemStack input = new ItemStack(jar);
        try {
            player.setHeldItem(HAND, input);
            require(jar.itemInteractionForEntity(input, player, (EntityLivingBase) bee, HAND) && bee.isDead,
                    "native jar capture failed for " + species);
            ItemStack result = player.getHeldItem(HAND).copy();
            require(result.getCount() == 1 && ItemBeeJar.hasCapturedBee(result) && species.equals(ItemBeeJar.species(result))
                    && species.toString().equals(result.getSubCompound("JarBee").getCompoundTag("EntityData").getString("id")),
                    "native capture did not write the typed snapshot for " + species);
            return result;
        } finally {
            player.setHeldItem(HAND, held);
        }
    }

    private static final class Trial {
        private final BlockPos pos;
        private final String name;
        private final ResourceLocation fixture;
        private final ItemStack input, item, remainder;
        private final FluidStack fluid;
        private final TileCentrifuge tile;
        private final ContainerCentrifuge slots;
        private final JsonObject before;
        private final JsonArray stepPositions = new JsonArray();
        private int accepted;

        private Trial(WorldServer world, EntityPlayerMP player, BlockPos pos, String name, ResourceLocation fixture, ItemStack input) {
            this(world, player, pos, name, fixture, input, ItemStack.EMPTY, null);
        }

        private Trial(WorldServer world, EntityPlayerMP player, BlockPos pos, String name, ResourceLocation fixture,
                      ItemStack input, ItemStack item, FluidStack fluid) {
            this.pos = pos;
            this.name = name;
            this.fixture = fixture;
            this.input = input.copy();
            this.item = item;
            this.fluid = fluid;
            this.remainder = input.copy();
            if (matches()) remainder.shrink(1);
            require(world.isAirBlock(pos) && world.isAirBlock(pos.up())
                    && world.setBlockState(pos, CentrifugeContent.CENTRIFUGE.getDefaultState())
                    && world.setBlockState(pos.up(), CentrifugeContent.CRANK.getDefaultState()), name + ": could not place machine");
            require(world.getTileEntity(pos) instanceof TileCentrifuge && world.getTileEntity(pos.up()) instanceof TileCentrifugeCrank,
                    name + ": did not get the native machine tiles");
            tile = (TileCentrifuge) world.getTileEntity(pos);
            slots = new ContainerCentrifuge(player.inventory, tile);
            require(slots.getSlot(0).getStack().isEmpty() && slots.getSlot(0).isItemValid(input), name + ": input slot not ready");
            slots.getSlot(0).putStack(input.copy());
            checkState(world, 0);
            before = observe(world);
        }

        private boolean matches() { return !item.isEmpty(); }

        private void step(WorldServer world, EntityPlayerMP player, int step) {
            checkState(world, step - 1);
            BlockPos crank = pos.up();
            IBlockState state = world.getBlockState(crank);
            require(state.getBlock() == CentrifugeContent.CRANK, name + ": crank replaced");
            boolean used = state.getBlock().onBlockActivated(world, crank, state, player, HAND, EnumFacing.UP, .5f, .5f, .5f);
            require(used == matches(), name + ": unexpected crank acceptance " + used + " at step " + step);
            if (used) accepted++;
            stepPositions.add(checkState(world, step));
        }

        private int checkState(WorldServer world, int step) {
            IBlockState state = world.getBlockState(pos);
            String where = name + " at step " + step;
            require(state.getBlock() == CentrifugeContent.CENTRIFUGE && world.getTileEntity(pos) == tile && !tile.isInvalid(),
                    where + ": lost native base tile");
            int rotation = state.getValue(BlockCentrifuge.ROTATION);
            boolean finished = matches() && step == STEPS;
            require(rotation == (matches() ? 1 + step % STEPS_PER_ROTATION : 1), where + ": unexpected crank position " + rotation);
            if (!finished) require(state.getValue(BlockCentrifuge.USABLE) == matches(), where + ": wrong usable flag");
            require(ItemStack.areItemStacksEqual(slots.getSlot(0).getStack(), finished ? remainder : input),
                    where + ": incorrect input consumption, metadata or NBT");
            for (int i = 1; i < MACHINE_SLOTS; i++) {
                ItemStack actual = slots.getSlot(i).getStack();
                require(ItemStack.areItemStacksEqual(actual, finished && i == 1 ? item : ItemStack.EMPTY),
                        where + ": unexpected item in slot " + i + ": " + actual);
            }
            IFluidTankProperties[] tanks = tile.tanks().getTankProperties();
            require(tanks.length == ContainerCentrifuge.TANK_COUNT, where + ": wrong tank count");
            for (int i = 0; i < tanks.length; i++) {
                FluidStack actual = tanks[i].getContents(), expected = finished && i == 0 ? fluid : null;
                require(expected == null ? actual == null : actual != null && expected.isFluidStackIdentical(actual),
                        where + ": unexpected fluid in tank " + i + ": " + actual);
            }
            return rotation;
        }

        private JsonObject observe(WorldServer world) {
            JsonObject result = new JsonObject();
            result.addProperty("world_tick", world.getTotalWorldTime());
            IBlockState state = world.getBlockState(pos);
            result.addProperty("crank_position", state.getValue(BlockCentrifuge.ROTATION));
            result.addProperty("usable", state.getValue(BlockCentrifuge.USABLE));
            result.add("input", stack(slots.getSlot(0).getStack()));
            JsonArray items = new JsonArray();
            for (int i = 1; i < MACHINE_SLOTS; i++) {
                ItemStack actual = slots.getSlot(i).getStack();
                if (actual.isEmpty()) continue;
                JsonObject row = stack(actual);
                row.addProperty("slot", i);
                items.add(row);
            }
            result.add("items", items);
            JsonArray fluids = new JsonArray();
            IFluidTankProperties[] tanks = tile.tanks().getTankProperties();
            for (int i = 0; i < tanks.length; i++) {
                FluidStack actual = tanks[i].getContents();
                if (actual == null) continue;
                JsonObject row = new JsonObject();
                row.addProperty("tank", i);
                row.addProperty("fluid", actual.getFluid().getName());
                row.addProperty("amount_mb", actual.amount);
                fluids.add(row);
            }
            result.add("fluids", fluids);
            return result;
        }

        private JsonObject evidence(WorldServer world) {
            JsonObject evidence = new JsonObject();
            evidence.addProperty("fixture_recipe", fixture.toString());
            evidence.addProperty("expected_match", matches());
            evidence.addProperty("activations_accepted", accepted);
            evidence.addProperty("input_consumed", input.getCount() - slots.getSlot(0).getStack().getCount());
            JsonArray coordinates = new JsonArray();
            coordinates.add(pos.getX()); coordinates.add(pos.getY()); coordinates.add(pos.getZ());
            evidence.add("base_pos", coordinates);
            evidence.add("crank_positions_after_steps", stepPositions);
            evidence.add("before", before);
            evidence.add("after", observe(world));
            return evidence;
        }
    }

    private static JsonObject stack(ItemStack stack) {
        JsonObject evidence = new JsonObject();
        evidence.addProperty("count", stack.getCount());
        if (!stack.isEmpty()) {
            evidence.addProperty("id", stack.getItem().getRegistryName().toString());
            evidence.addProperty("metadata", stack.getMetadata());
            if (stack.hasTagCompound()) evidence.addProperty("tag_snbt", stack.getTagCompound().toString());
            if (stack.getItem() instanceof ItemBeeJar) {
                evidence.addProperty("captured_bee", ItemBeeJar.hasCapturedBee(stack));
                ResourceLocation species = ItemBeeJar.species(stack);
                if (species != null) evidence.addProperty("bee_species", species.toString());
            }
        }
        return evidence;
    }

    private static final class Run {
        private final WorldServer world;
        private final EntityPlayerMP player;
        private final int chunkX, chunkZ;
        private final Path pack;
        private final String packHash;
        private final JsonObject reload, declarations;
        private final Trial[] trials;
        private final long startTick;
        private final JsonArray attemptTicks = new JsonArray();
        private long lastTick;
        private int steps;
        private JsonObject result;

        private Run(WorldServer world, EntityPlayerMP player, int chunkX, int chunkZ, Path pack, String packHash,
                    JsonObject reload, JsonObject declarations, Trial[] trials) {
            this.world = world;
            this.player = player;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.pack = pack;
            this.packHash = packHash;
            this.reload = reload;
            this.declarations = declarations;
            this.trials = trials;
            startTick = lastTick = world.getTotalWorldTime();
        }

        private JsonObject finish(long now) throws IOException {
            require(Files.isRegularFile(pack, LinkOption.NOFOLLOW_LINKS) && packHash.equals(sha256(pack)), "fixture pack changed during lane");
            require(CentrifugeRecipes.current().ids().containsAll(Arrays.asList(VISIBLE, HIDDEN)), "fixture recipes no longer published");
            JsonObject result = new JsonObject();
            result.addProperty("schema", "r67-centrifuge-lane/v1");
            result.addProperty("pack_relative_to_world", "datapacks/" + PACK_FILE);
            result.addProperty("pack_sha256", packHash);
            result.addProperty("dimension", world.provider.getDimension());
            result.addProperty("chunk_x", chunkX);
            result.addProperty("chunk_z", chunkZ);
            result.addProperty("start_world_tick", startTick);
            result.addProperty("end_world_tick", now);
            result.add("attempt_world_ticks", attemptTicks);
            result.add("reload", reload);
            result.add("recipe_declarations", declarations);
            JsonObject cases = new JsonObject();
            for (Trial trial : trials) cases.add(trial.name, trial.evidence(world));
            result.add("cases", cases);
            return result;
        }
    }

    private static void require(boolean pass, String message) {
        if (!pass) throw new IllegalStateException("r67 centrifuge: " + message);
    }
}
