package local.rb112.r72;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorItem;
import com.teamresourceful.resourcefulbees.locator.BeeLocatorSearch;
import com.teamresourceful.resourcefulbees.locator.LocatorBinding;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.worldgen.LocatorHabitats;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.SPacketSetSlot;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** Native locator search, binding and unsupported registered-modifier witness. */
public final class R72LocatorLane {
    private static final int SLOT = 9, RANGE = 1, WAIT_LIMIT = 6;
    private static final String BINDING_KEY = "resourcefulbees:bee_locator_data";
    private static final String FIXTURE = "data/resourcefulbees/neoforge/biome_modifier/r72_locator_plains_emerald.json";
    private static final String FIXTURE_JSON = "{\"type\":\"resourcefulbees:spawns\",\"whitelist\":[\"minecraft:plains\"],"
            + "\"spawn\":{\"type\":\"resourcefulbees:emerald_bee\",\"weight\":8,"
            + "\"count\":{\"type\":\"minecraft:uniform\",\"min_inclusive\":1,\"max_inclusive\":3}}}\n";
    private static final ResourceLocation PLAINS = new ResourceLocation("minecraft", "plains");
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation EMERALD = new ResourceLocation("resourcefulbees", "emerald_bee");

    private final WorldServer world;
    private final EntityPlayerMP player;
    private final Item locator;
    private final Method boundedStart;
    private final JsonObject proof = new JsonObject();
    private final double playerX, playerY, playerZ;
    private ItemStack original, trial;
    private int selectedSlot, lastOffset;
    private BlockPos sample;
    private JsonObject coalBinding;
    private String phase = "waiting";
    private boolean retainedRecorded, complete;

    public static void writeFixtures(Path pack) throws IOException {
        Path path = pack.resolve(FIXTURE);
        Files.createDirectories(path.getParent());
        Files.write(path, FIXTURE_JSON.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    public R72LocatorLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        require(world != null && !world.isRemote && world.isCallingFromMinecraftThread()
                && world.provider.getDimension() == 0 && player != null && player.world == world && player.connection != null,
                "Expected the connected owner in the live R72 server world");
        requirePreparedArea(world, site);
        this.world = world;
        this.player = player;
        playerX = player.posX;
        playerY = player.posY;
        playerZ = player.posZ;
        locator = ForgeRegistries.ITEMS.getValue(BeeLocatorItem.ID);
        require(locator instanceof BeeLocatorItem, "The native locator item is not registered");
        boundedStart = findBoundedStart();

        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/rbr72-parity");
        byte[] bytes = Files.readAllBytes(pack.resolve(FIXTURE));
        require(Arrays.equals(bytes, FIXTURE_JSON.getBytes(StandardCharsets.UTF_8)),
                "Wrong locator modifier fixture after the shared /reload");
        JsonObject fixture = new JsonObject();
        fixture.addProperty("path", FIXTURE);
        fixture.addProperty("sha256", sha256(bytes));
        proof.add("fixture_after_reload", fixture);
        proof.addProperty("schema", "rb-r72-locator/v1");
        proof.addProperty("range", RANGE);
        proof.addProperty("mob_spawning", world.getGameRules().getBoolean("doMobSpawning"));
        require(!world.getGameRules().getBoolean("doMobSpawning"), "The shared fixture must keep natural spawning disabled");
        JsonArray registered = new JsonArray();
        for (ResourceLocation bee : new ResourceLocation[]{COAL, EMERALD}) {
            EntityEntry entry = ForgeRegistries.ENTITIES.getValue(bee);
            require(entry != null && bee.equals(entry.getRegistryName()) && BeeContent.isDefined(bee),
                    "Missing registered bee " + bee);
            registered.add(entry.getRegistryName().toString());
        }
        proof.add("registered_bees", registered);
    }

    public void tick(int offset) {
        if (complete) return;
        require(offset == lastOffset + 1 && offset <= 400, "Unexpected locator native tick offset " + offset);
        lastOffset = offset;
        try {
            if ("waiting".equals(phase)) {
                require(offset == 1, "The first locator job must begin at native tick +1");
                begin(offset);
            } else if ("coal".equals(phase)) {
                advanceCoal(offset);
            } else if ("emerald".equals(phase)) {
                advanceEmerald(offset);
            } else {
                throw new IllegalStateException("Unknown locator lane phase " + phase);
            }
        } catch (RuntimeException | LinkageError | AssertionError failure) {
            try {
                restore();
            } catch (RuntimeException | LinkageError | AssertionError cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public JsonObject evidence() {
        require(complete, "Incomplete locator native witness");
        return proof;
    }

    private void begin(int offset) {
        BlockPos raw = player.getPosition();
        BlockPos origin = new BlockPos(raw.getX(), MathHelper.floor(player.posY), raw.getZ());
        sample = center(origin);
        require(world.isBlockLoaded(sample, false), "The locator sample chunk must already be loaded");
        proof.add("origin", coordinates(origin));
        proof.add("sample", coordinates(sample));
        proof.add("pool_before", pool());

        original = player.inventory.getStackInSlot(SLOT);
        selectedSlot = player.inventory.currentItem;
        require(original.isEmpty() && SLOT < player.inventory.mainInventory.size() && selectedSlot != SLOT
                && !player.capabilities.isCreativeMode && !player.getCooldownTracker().hasCooldown(locator),
                "Expected an empty non-held inventory slot and idle survival cooldown");
        trial = new ItemStack(locator);
        player.inventory.setInventorySlotContents(SLOT, trial);
        player.inventory.markDirty();
        phase = "coal";
        require(start(COAL), "Native range-one Coal locator search was rejected");
        addSnapshot("coal_start", offset, null, COAL, false);
    }

    private void advanceCoal(int offset) {
        requireTrial();
        require(offset <= 1 + WAIT_LIMIT, "Coal search did not finish within the observation window");
        LocatorBinding binding = LocatorBinding.read(trial);
        if (binding == null) {
            require(!player.getCooldownTracker().hasCooldown(locator), "Coal cooldown appeared without a binding");
            return;
        }
        require(offset > 1 && binding.position.equals(sample) && binding.biome.equals(PLAINS)
                && binding.bee.equals(COAL) && binding.dimension == world.provider.getDimension(),
                "Coal search wrote the wrong binding");
        coalBinding = binding(binding);
        addSnapshot("coal_hit", offset, coalBinding, null, true);
        player.getCooldownTracker().removeCooldown(locator);
        phase = "emerald";
        require(start(EMERALD), "Native range-one Emerald locator search was rejected");
        addSnapshot("emerald_start", offset, coalBinding, EMERALD, false);
    }

    private void advanceEmerald(int offset) {
        requireTrial();
        LocatorBinding binding = LocatorBinding.read(trial);
        boolean cooldown = player.getCooldownTracker().hasCooldown(locator);
        if (binding != null) {
            require(offset <= 1 + 2 * WAIT_LIMIT && !cooldown && coalBinding.equals(binding(binding)),
                    "The absent Emerald row changed the binding before exhaustion");
            if (!retainedRecorded) {
                addSnapshot("emerald_retained", offset, coalBinding, null, false);
                retainedRecorded = true;
            }
            return;
        }
        JsonObject start = proof.getAsJsonObject("emerald_start");
        int started = start.get("offset").getAsInt();
        require(retainedRecorded && offset > started && offset <= started + WAIT_LIMIT && cooldown,
                "The Emerald job did not retain its old binding before range exhaustion and cooldown");
        addSnapshot("emerald_exhausted", offset, null, null, true);
        proof.add("pool_after", pool());
        restore();
        complete = true;
    }

    private void addSnapshot(String key, int offset, JsonObject expectedBinding, ResourceLocation target, boolean expectedCooldown) {
        requireTrial();
        boolean cooldown = player.getCooldownTracker().hasCooldown(locator);
        NBTTagCompound tags = trial.getTagCompound();
        boolean bindingKey = tags != null && tags.hasKey(BINDING_KEY);
        LocatorBinding binding = LocatorBinding.read(trial);
        JsonObject observedBinding = binding == null ? null : binding(binding);
        require(cooldown == expectedCooldown && bindingKey == (expectedBinding != null)
                && Objects.equals(observedBinding, expectedBinding), "Unexpected native locator " + key);
        JsonObject row = new JsonObject();
        row.addProperty("offset", offset);
        row.addProperty("slot", SLOT);
        row.addProperty("item", trial.getItem().getRegistryName().toString());
        row.addProperty("count", trial.getCount());
        row.addProperty("cooldown", cooldown);
        row.addProperty("binding_key", bindingKey);
        if (observedBinding != null) row.add("binding", observedBinding);
        if (target != null) {
            row.addProperty("target", target.toString());
            row.addProperty("accepted", true);
        }
        proof.add(key, row);
    }

    private void requireTrial() {
        require(BeeLocatorItem.inSlot(player, SLOT) == trial && trial.getCount() == 1,
                "Lost the trial locator stack in ordinary inventory slot 9");
    }

    private boolean start(ResourceLocation bee) {
        requireTrial();
        try {
            return Boolean.TRUE.equals(boundedStart.invoke(null, player, SLOT, bee, RANGE));
        } catch (IllegalAccessException | InvocationTargetException problem) {
            Throwable cause = problem instanceof InvocationTargetException ? ((InvocationTargetException) problem).getCause() : problem;
            throw new IllegalStateException("Could not start the native locator job", cause);
        }
    }

    private JsonObject pool() {
        require(world.isBlockLoaded(sample, false), "Locator sample chunk was not loaded before the query");
        Biome biome = LocatorHabitats.sample(world, sample);
        require(PLAINS.equals(biome.getRegistryName()), "Expected Plains at " + sample + "; got " + biome.getRegistryName());
        List<ResourceLocation> candidates = LocatorHabitats.candidates(world);
        JsonObject row = new JsonObject();
        row.addProperty("biome", biome.getRegistryName().toString());
        row.addProperty("coal_row", LocatorHabitats.spawns(biome, COAL));
        row.addProperty("emerald_row", LocatorHabitats.spawns(biome, EMERALD));
        row.addProperty("coal_candidate", candidates.contains(COAL));
        row.addProperty("emerald_candidate", candidates.contains(EMERALD));
        require(row.get("coal_row").getAsBoolean() && row.get("coal_candidate").getAsBoolean()
                && !row.get("emerald_row").getAsBoolean() && !row.get("emerald_candidate").getAsBoolean(),
                "Unexpected fixed Forge Plains pool/candidate controls: " + row);
        return row;
    }

    private void restore() {
        if (trial == null) return;
        if (player.inventory.getStackInSlot(SLOT) == trial) {
            player.inventory.setInventorySlotContents(SLOT, original);
            player.inventory.markDirty();
            if (player.connection != null) player.connection.sendPacket(new SPacketSetSlot(-2, SLOT, original));
        }
        if (player.getCooldownTracker().hasCooldown(locator)) player.getCooldownTracker().removeCooldown(locator);
        ItemStack after = player.inventory.getStackInSlot(SLOT);
        boolean positionUnchanged = Double.doubleToLongBits(player.posX) == Double.doubleToLongBits(playerX)
                && Double.doubleToLongBits(player.posY) == Double.doubleToLongBits(playerY)
                && Double.doubleToLongBits(player.posZ) == Double.doubleToLongBits(playerZ);
        JsonObject cleanup = new JsonObject();
        cleanup.addProperty("slot", SLOT);
        cleanup.addProperty("count", after.getCount());
        cleanup.addProperty("cooldown", player.getCooldownTracker().hasCooldown(locator));
        cleanup.addProperty("selected_before", selectedSlot);
        cleanup.addProperty("selected_after", player.inventory.currentItem);
        cleanup.addProperty("player_position_unchanged", positionUnchanged);
        proof.add("cleanup", cleanup);
        trial = null;
        require(after.isEmpty() && !cleanup.get("cooldown").getAsBoolean()
                && player.inventory.currentItem == selectedSlot && positionUnchanged,
                "Locator lane did not restore the shared player's inventory, cooldown, selection and position");
    }

    private static void requirePreparedArea(WorldServer world, BlockPos site) {
        for (int dx = -6; dx <= 6; dx++) for (int dz = -6; dz <= 6; dz++) {
            BlockPos floor = site.add(dx, -1, dz);
            require(world.isBlockLoaded(floor, false) && world.getBlockState(floor).getBlock() == Blocks.STONE
                    && world.isAirBlock(floor.up()) && world.isAirBlock(floor.up(2)),
                    "Missing loaded prepared floor inside locator +/-6 site: " + floor);
        }
    }

    private static Method findBoundedStart() {
        Class<?>[] signature = {EntityPlayerMP.class, Integer.TYPE, ResourceLocation.class, Integer.TYPE};
        Method found = null;
        for (Method method : BeeLocatorSearch.class.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) && method.getReturnType() == Boolean.TYPE
                    && Arrays.equals(method.getParameterTypes(), signature)) {
                require(found == null, "Ambiguous bounded locator entry point");
                found = method;
            }
        }
        require(found != null, "Missing bounded locator entry point");
        found.setAccessible(true);
        return found;
    }

    private static JsonObject binding(LocatorBinding binding) {
        JsonObject row = new JsonObject();
        row.add("pos", coordinates(binding.position));
        row.addProperty("bee", binding.bee.toString());
        row.addProperty("biome", binding.biome.toString());
        row.addProperty("dimension", binding.dimension);
        row.addProperty("dimension_name", binding.dimensionName);
        return row;
    }

    private static BlockPos center(BlockPos origin) {
        return new BlockPos((origin.getX() >> 4 << 4) + 8, origin.getY(), (origin.getZ() >> 4 << 4) + 8);
    }

    private static JsonArray coordinates(BlockPos pos) {
        JsonArray row = new JsonArray();
        row.add(pos.getX());
        row.add(pos.getY());
        row.add(pos.getZ());
        return row;
    }

    private static String sha256(byte[] bytes) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(bytes)) out.append(String.format("%02x", value & 0xff));
        return out.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
