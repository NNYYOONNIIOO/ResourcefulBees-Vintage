package local.rb112.r71;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.common.util.FakePlayer;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.entity.FFDAgeLock;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/** Native END-tick witness; the coordinator owns the server, pack reload, and receipt. */
public final class R71BreederLane {
    private static final String NAMESPACE = "rbr71breeder";
    private static final String MARKER = "r71BreederWitness";
    private static final ResourceLocation PIG_LABEL = new ResourceLocation("minecraft:pig");
    private static final int CYCLE = 100;
    private static final int FINISH = 120;
    private static final int STORED_AGE = -24000;
    private static final long INSERTION_TIME = 0L;

    private final WorldServer world;
    private final BlockPos breederPos;
    private final TileBreeder tile;
    private final BreederRecipes.Snapshot recipes;
    private final long startTick;
    private final Trial[] trials;
    private final ItemStack[] before = new ItemStack[TileBreeder.SLOTS];
    private final JsonArray machineSamples = new JsonArray();
    private final JsonArray changedSlots = new JsonArray();
    private final JsonArray cases = new JsonArray();
    private ItemStack[] committed;
    private int lastOffset;
    private boolean failed;

    public static void writeFixtures(Path pack) throws Exception {
        Path dir = pack.resolve("data").resolve(NAMESPACE).resolve("recipe");
        Files.createDirectories(dir);
        for (Fixture fixture : Fixture.values()) {
            Files.write(dir.resolve(fixture.id.getResourcePath() + ".json"), fixture.recipe().toString().getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
    }

    public R71BreederLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        require(world != null && !world.isRemote && world.isCallingFromMinecraftThread() && player != null && player.world == world,
                "expected the coordinator's live server world and player");
        this.world = world;
        this.startTick = world.getTotalWorldTime();
        require(startTick >= INSERTION_TIME && startTick - INSERTION_TIME < -STORED_AGE - FINISH,
                "world age would make the unlocked control an adult before the last observation");
        this.recipes = BreederRecipes.active();
        this.breederPos = site.add(0, 0, -3);
        this.trials = new Trial[]{new Trial(Fixture.LOCKED, 0, site.add(-3, 0, 2)),
                new Trial(Fixture.UNLOCKED, 1, site.add(3, 0, 2))};
        clear(breederPos);
        clear(breederPos.up());
        for (Trial trial : trials) {
            require(world.getEntityFromUuid(trial.fixture.uuid) == null, "fixture UUID already loaded: " + trial.fixture.id);
            requireMatchingRecipe(trial);
            cell(trial.floor, false);
        }
        IBlockState state = BreederContent.BREEDER.getDefaultState();
        require(BreederContent.BREEDER.canPlaceBlockAt(world, breederPos) && world.setBlockState(breederPos, state, 3),
                "cannot place native breeder at " + breederPos);
        BreederContent.BREEDER.onBlockPlacedBy(world, breederPos, state, null, new ItemStack(BreederContent.BREEDER));
        require(world.getTileEntity(breederPos) instanceof TileBreeder, "no native TileBreeder at " + breederPos);
        tile = (TileBreeder) world.getTileEntity(breederPos);
        require(!tile.hasItems(), "new native breeder already contains items");
        for (Trial trial : trials) {
            cell(trial.floor, true);
            int base = TileBreeder.start(trial.row);
            for (int i = 0; i < trial.inputs.length; i++) tile.items().setStackInSlot(base + i, trial.inputs[i]);
        }
        for (int slot = 0; slot < before.length; slot++) before[slot] = stack(slot).copy();
        observeTile(0);
        machineSamples.add(machineSample(0));
    }

    public void tick(int offset) throws Exception {
        require(!failed, "refusing to continue a failed breeder witness");
        try {
            require(offset == lastOffset + 1 && offset <= FINISH && world.getTotalWorldTime() == startTick + offset,
                    "nonconsecutive END tick +" + offset + ", last +" + lastOffset + ", world " + world.getTotalWorldTime());
            observeTile(offset);
            if (offset == CYCLE) {
                for (Trial trial : trials) release(trial);
            } else if (offset > CYCLE) {
                for (Trial trial : trials) observeChild(trial, offset);
                if (offset == FINISH) finishCases();
            }
            if (offset == 1 || offset == FINISH || (offset >= CYCLE - 1 && offset <= CYCLE + 1)) {
                machineSamples.add(machineSample(offset));
            }
            lastOffset = offset;
        } catch (Exception error) {
            failed = true;
            throw error;
        }
    }

    public JsonObject evidence() throws Exception {
        require(!failed && lastOffset == FINISH && cases.size() == trials.length,
                "breeder witness incomplete: last tick +" + lastOffset);
        JsonObject result = new JsonObject();
        result.addProperty("schema", "rb-r71-breeder-age-lock/v1");
        result.addProperty("status", "PASS");
        result.addProperty("start_world_tick", startTick);
        result.addProperty("end_world_tick", startTick + lastOffset);
        result.addProperty("checked_world_ticks", lastOffset);
        result.addProperty("cycle_ticks", CYCLE);
        result.addProperty("slots_per_tile", TileBreeder.SLOTS);
        result.add("breeder_pos", position(breederPos));
        result.add("roof_pos", position(breederPos.up()));
        result.add("changed_slots", changedSlots);
        result.add("machine_samples", machineSamples);
        result.add("cases", cases);
        return new JsonParser().parse(result.toString()).getAsJsonObject();
    }

    private void observeTile(int offset) {
        require(BreederRecipes.active() == recipes, "recipe generation changed during the witness");
        require(world.isBlockLoaded(breederPos, false) && world.getBlockState(breederPos).getBlock() == BreederContent.BREEDER
                && world.getBlockState(breederPos.up()).getBlock() == BeeHouseContent.ROOF
                && world.getTileEntity(breederPos) == tile && !tile.isInvalid(), "lost native block pair or tile at +" + offset);
        if (offset == CYCLE) {
            committed = before.clone();
            for (Trial trial : trials) {
                int base = TileBreeder.start(trial.row);
                committed[base + 1] = committed[base + 3] = committed[base + 4] = ItemStack.EMPTY;
                ItemStack jar = stack(trial.output());
                require(jar.getItem() == BeeContainers.jar() && jar.getCount() == 1 && ItemBeeJar.hasCapturedBee(jar)
                        && PIG_LABEL.equals(ItemBeeJar.species(jar)), trial.fixture.id + " did not produce one captured child jar");
                NBTTagCompound occupant = jar.getTagCompound().getCompoundTag("JarBee");
                NBTTagCompound snapshot = occupant.getCompoundTag("EntityData");
                trial.snapshotAge = snapshot.getInteger("Age");
                trial.insertionTime = occupant.getLong("InsertionTime");
                require(FFDEntities.BEE_ID.toString().equals(snapshot.getString("id"))
                        && trial.snapshotAge == STORED_AGE && snapshot.hasKey("AgeLocked", NBT.TAG_BYTE)
                        && snapshot.getBoolean("AgeLocked") == trial.fixture.locked
                        && snapshot.hasUniqueId("UUID") && trial.fixture.uuid.equals(snapshot.getUniqueId("UUID"))
                        && occupant.hasKey("InsertionTime", NBT.TAG_LONG) && trial.insertionTime == INSERTION_TIME
                        && trial.fixture.id.toString().equals(snapshot.getCompoundTag("ForgeData").getString(MARKER)),
                        trial.fixture.id + " produced the wrong typed snapshot: " + snapshot);
                trial.snapshotFfdLock = snapshot.getCompoundTag("ForgeData").getBoolean("ffdAgeLocked");
                committed[trial.output()] = jar.copy();
            }
        }
        for (Trial trial : trials) {
            require(tile.elapsed(trial.row) == (offset < CYCLE ? offset : 0) && tile.end(trial.row) == (offset <= CYCLE ? CYCLE : 0),
                    trial.fixture.id + " timers at +" + offset + ": " + tile.elapsed(trial.row) + "/" + tile.end(trial.row));
        }
        ItemStack[] expected = offset < CYCLE ? before : committed;
        for (int slot = 0; slot < expected.length; slot++) {
            ItemStack actual = stack(slot);
            require(ItemStack.areItemStacksEqual(actual, expected[slot]), "slot " + slot + " changed unexpectedly at +" + offset
                    + ": expected " + expected[slot] + ", saw " + actual);
            if (offset == CYCLE && !ItemStack.areItemStacksEqual(actual, before[slot])) changedSlots.add(slot);
        }
    }

    private void release(Trial trial) {
        require(world.getEntityFromUuid(trial.fixture.uuid) == null, "child already in world before using its jar: " + trial.fixture.id);
        ItemStack copy = stack(trial.output()).copy();
        FakePlayer actor = new FakePlayer(world, new GameProfile(namedUuid("actor/" + trial.fixture.id.getResourcePath()), "[R71Breeder]"));
        actor.setHeldItem(EnumHand.MAIN_HAND, copy);
        EnumActionResult used = BeeContainers.jar().onItemUse(actor, world, trial.floor, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F);
        require(used == EnumActionResult.SUCCESS && copy.isEmpty(), "native jar-use did not consume the witness copy: " + trial.fixture.id);
        Entity spawned = world.getEntityFromUuid(trial.fixture.uuid);
        require(spawned != null && spawned.getClass() == EntityBee.class && FFDEntities.BEE_ID.equals(EntityList.getKey(spawned)),
                "native jar-use did not spawn its typed FFD child: " + trial.fixture.id);
        trial.child = (EntityBee) spawned;
        trial.releaseAge = trial.child.getGrowingAge();
        trial.releaseEntityTicks = trial.child.ticksExisted;
        trial.releaseLock = FFDAgeLock.isLocked(trial.child);
        int expected = trial.snapshotAge + (trial.fixture.locked ? 0 : (int) (world.getTotalWorldTime() - trial.insertionTime));
        require(trial.releaseAge == expected, trial.fixture.id + " release age expected " + expected + ", saw " + trial.releaseAge);
        observeChild(trial, CYCLE);
    }

    private void observeChild(Trial trial, int offset) {
        EntityBee bee = trial.child;
        int advancingTicks = offset - CYCLE;
        BlockPos pos = bee.getPosition();
        require(world.getEntityFromUuid(trial.fixture.uuid) == bee && bee.isEntityAlive() && bee.isChild()
                && bee.isAIDisabled() && bee.hasNoGravity() && bee.ticksExisted - trial.releaseEntityTicks == advancingTicks
                && pos.getX() == trial.floor.getX() && pos.getZ() == trial.floor.getZ()
                && pos.getY() > trial.floor.getY() && pos.getY() < trial.floor.getY() + 4
                && trial.fixture.id.toString().equals(bee.getEntityData().getString(MARKER)),
                trial.fixture.id + " lost its actual advancing child at +" + offset + " ticksExisted=" + bee.ticksExisted);
        int expectedAge = trial.releaseAge + (trial.fixture.locked ? 0 : advancingTicks);
        int age = bee.getGrowingAge();
        require(age == expectedAge, trial.fixture.id + " natural age at +" + offset + ": expected " + expectedAge + ", saw " + age);
        JsonObject sample = new JsonObject();
        sample.addProperty("offset", offset);
        sample.addProperty("world_tick", world.getTotalWorldTime());
        sample.addProperty("entity_ticks", bee.ticksExisted);
        sample.addProperty("age", age);
        sample.addProperty("ffd_age_locked", FFDAgeLock.isLocked(bee));
        trial.ageSamples.add(sample);
        if (offset > CYCLE) require(FFDAgeLock.isLocked(bee) == trial.fixture.locked, trial.fixture.id + " FFD lock state at +" + offset);
    }

    private void finishCases() {
        for (Trial trial : trials) {
            boolean locked = trial.fixture.locked;
            require(trial.snapshotFfdLock == locked && trial.releaseLock == locked && trial.ageSamples.size() == FINISH - CYCLE + 1,
                    trial.fixture.id + " lock flags or native sample count differ");
            JsonObject result = new JsonObject();
            result.addProperty("id", trial.fixture.id.getResourcePath());
            result.addProperty("recipe", trial.fixture.id.toString());
            result.addProperty("row", trial.row);
            result.addProperty("output_slot", trial.output());
            result.addProperty("display_species", PIG_LABEL.toString());
            result.addProperty("typed_entity", EntityList.getKey(trial.child).toString());
            result.addProperty("entity_id", trial.child.getEntityId());
            result.addProperty("entity_uuid", trial.child.getUniqueID().toString());
            result.add("jar_use_pos", position(trial.floor));
            result.addProperty("expected_locked", locked);
            result.addProperty("snapshot_ffd_age_locked", trial.snapshotFfdLock);
            result.addProperty("released_ffd_age_locked", trial.releaseLock);
            result.addProperty("snapshot_age", trial.snapshotAge);
            result.addProperty("insertion_game_time", trial.insertionTime);
            result.addProperty("release_age", trial.releaseAge);
            result.addProperty("final_age", trial.child.getGrowingAge());
            result.addProperty("natural_entity_ticks", trial.child.ticksExisted - trial.releaseEntityTicks);
            result.add("age_samples", trial.ageSamples);
            cases.add(result);
        }
    }

    private JsonObject machineSample(int offset) {
        JsonObject result = new JsonObject();
        result.addProperty("offset", offset);
        result.addProperty("world_tick", world.getTotalWorldTime());
        JsonArray elapsed = new JsonArray(), end = new JsonArray();
        for (Trial trial : trials) {
            elapsed.add(tile.elapsed(trial.row));
            end.add(tile.end(trial.row));
        }
        result.add("elapsed", elapsed);
        result.add("end", end);
        JsonObject slots = new JsonObject();
        for (int slot = 0; slot < TileBreeder.SLOTS; slot++) {
            ItemStack stack = stack(slot);
            if (stack.isEmpty()) continue;
            JsonObject item = new JsonObject();
            item.addProperty("id", stack.getItem().getRegistryName().toString());
            item.addProperty("count", stack.getCount());
            item.addProperty("meta", stack.getMetadata());
            if (stack.hasTagCompound()) item.addProperty("snbt", stack.getTagCompound().toString());
            slots.add(Integer.toString(slot), item);
        }
        result.add("slots", slots);
        return result;
    }

    private void requireMatchingRecipe(Trial trial) {
        ItemStack[] in = trial.inputs;
        List<ResourceLocation> matching = recipes.all().stream().filter(recipe -> recipe.matches(in[0], in[1], in[2], in[3], in[4]))
                .map(recipe -> recipe.id).collect(Collectors.toList());
        require(matching.equals(Collections.singletonList(trial.fixture.id)),
                trial.fixture.id + " is not the sole match after /reload: " + matching);
    }

    private ItemStack stack(int slot) { return tile.items().getStackInSlot(slot); }

    private void clear(BlockPos pos) {
        require(world.isValid(pos) && world.getWorldBorder().contains(pos) && world.isBlockLoaded(pos, false)
                && world.isAirBlock(pos) && world.getTileEntity(pos) == null, "site is not loaded clear air at " + pos);
    }

    /** Keep the actual NoAI child out of weather, traffic, and the other child's hitbox. */
    private void cell(BlockPos floor, boolean place) {
        for (int y = 0; y <= 4; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            BlockPos pos = floor.add(x, y, z);
            if (!place) clear(pos);
            else if (y == 0 || y == 4 || x != 0 || z != 0) {
                require(world.setBlockState(pos, Blocks.GLASS.getDefaultState(), 3), "cannot place witness glass at " + pos);
            }
        }
    }

    private static JsonArray position(BlockPos pos) {
        JsonArray result = new JsonArray();
        result.add(pos.getX());
        result.add(pos.getY());
        result.add(pos.getZ());
        return result;
    }

    private static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("R71 breeder: " + detail);
    }

    private static UUID namedUuid(String suffix) {
        return UUID.nameUUIDFromBytes((NAMESPACE + "/" + suffix).getBytes(StandardCharsets.UTF_8));
    }

    private enum Fixture {
        LOCKED("locked", "paper", true), UNLOCKED("unlocked", "redstone", false);

        final ResourceLocation id;
        final String feed;
        final boolean locked;
        final UUID uuid;

        Fixture(String path, String feed, boolean locked) {
            this.id = new ResourceLocation(NAMESPACE, "age_" + path);
            this.feed = feed;
            this.locked = locked;
            this.uuid = namedUuid(path);
        }

        JsonObject recipe() {
            JsonObject recipe = new JsonParser().parse("{\"type\":\"resourcefulbees:breeder\",\"time\":" + CYCLE
                    + ",\"optional\":\"minecraft:prismarine_shard\",\"parent1\":{\"parent\":\"minecraft:coal\",\"feedItems\":\"minecraft:" + feed
                    + "\",\"feedAmount\":2},\"parent2\":{\"parent\":\"minecraft:clay_ball\",\"feedItems\":\"minecraft:flint\"},"
                    + "\"outputs\":[{\"child\":{\"id\":\"resourcefulbees:bee_jar\",\"components\":{\"resourcefulbees:jar_bee\":{"
                    + "\"entity_type\":\"minecraft:pig\",\"display_name\":\"R71 witness jar\",\"color\":\"#edc343\"}}}}]}").getAsJsonObject();
            JsonObject jar = recipe.getAsJsonArray("outputs").get(0).getAsJsonObject().getAsJsonObject("child")
                    .getAsJsonObject("components").getAsJsonObject("resourcefulbees:jar_bee");
            jar.addProperty("insertion_game_time", INSERTION_TIME);
            JsonObject snapshot = new JsonObject();
            snapshot.addProperty("id", "minecraft:bee");
            snapshot.addProperty("Age", STORED_AGE);
            snapshot.addProperty("AgeLocked", locked);
            snapshot.addProperty("NoAI", 1);
            JsonArray uuidParts = new JsonArray();
            for (long half : new long[]{uuid.getMostSignificantBits(), uuid.getLeastSignificantBits()}) {
                uuidParts.add((int) (half >>> 32));
                uuidParts.add((int) half);
            }
            snapshot.add("UUID", uuidParts);
            JsonObject forge = new JsonObject();
            forge.addProperty(MARKER, id.toString());
            snapshot.add("ForgeData", forge);
            jar.add("entity_data", snapshot);
            return recipe;
        }
    }

    private static final class Trial {
        final Fixture fixture;
        final int row;
        final BlockPos floor;
        final ItemStack[] inputs;
        final JsonArray ageSamples = new JsonArray();
        boolean snapshotFfdLock, releaseLock;
        int snapshotAge, releaseAge, releaseEntityTicks;
        long insertionTime;
        EntityBee child;

        Trial(Fixture fixture, int row, BlockPos floor) {
            this.fixture = fixture;
            this.row = row;
            this.floor = floor;
            this.inputs = new ItemStack[]{new ItemStack(Items.COAL), new ItemStack(fixture.locked ? Items.PAPER : Items.REDSTONE, 2),
                    new ItemStack(Items.CLAY_BALL), new ItemStack(Items.FLINT), new ItemStack(Items.PRISMARINE_SHARD)};
        }

        int output() { return TileBreeder.OUTPUT_START + row; }
    }
}
