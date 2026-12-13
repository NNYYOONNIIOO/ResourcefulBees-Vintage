package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Observes Anvil save and entity reload before stepping the same installed goal again. */
final class EntityFlowerSaveWitness {
    private static final String BEE_NAME = "RB entity flower checkpoint bee";
    private static final Path CHECKPOINT = Paths.get("entity-flower-checkpoint.json");
    private static final Gson JSON = new Gson();
    private final Map<String, Object> stages = new LinkedHashMap<>();
    private Checkpoint checkpoint;
    private EntityResourcefulBee bee;
    private BeePollinationGoal goal;
    private EntityPig pig;
    private int loadCooldown;
    private boolean savedCoordinate, runtimeIdReset;
    private int waitTicks;
    private long stoppedAt = -1;

    static void write(WorldServer world, EntityPlayerMP player, BlockPos origin, List<String> rows) throws Exception {
        require(!Files.exists(CHECKPOINT), "Expected a fresh private writer");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.setBlockState(origin.add(0, -1, 3), Blocks.STONE.getDefaultState(), 2);
        player.setPositionAndUpdate(origin.getX() + .5, origin.getY(), origin.getZ() + 3.5);
        Entity entity = EntityList.createEntityByIDFromName(PortContent.id("manual_mode_entity_bee"), world);
        require(entity instanceof EntityResourcefulBee, "Missing registered entity-flower bee");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        int constructorCooldown = bee.pollinationCooldown();
        bee.setCustomNameTag(BEE_NAME);
        bee.setNoAI(true); // Let the real level tick and save; control only the goal calls and the arena movement.
        bee.enablePersistence();
        spawn(world, bee, origin);
        BlockPos old = origin.east(2), moved = origin.add(4, 0, 1);
        EntityPig pig = new EntityPig(world);
        pig.setNoAI(true);
        pig.enablePersistence();
        spawn(world, pig, old);

        BeePollinationGoal goal = goal(bee);
        bee.setPollinationCooldown(0);
        seed(bee, 5);
        require(goal.shouldExecute(), "Writer did not find the pig");
        goal.startExecuting();
        require(bee.isPollinating() && old.equals(bee.getFlowerPos()) && targetId(goal) == pig.getEntityId(),
                "Writer never acquired the indexed pig");
        position(pig, moved); // Save a stale coordinate and the same pig in a distinct nearby cell.
        bee.setPollinationCooldown(347);
        NBTTagCompound nbt = new NBTTagCompound();
        bee.writeEntityToNBT(nbt);
        NBTTagCompound pos = nbt.getCompoundTag("FlowerPos");
        require(nbt.hasKey("FlowerPos", Constants.NBT.TAG_COMPOUND)
                && old.equals(new BlockPos(pos.getInteger("X"), pos.getInteger("Y"), pos.getInteger("Z"))),
                "Writer did not serialize its normal saved flower position");
        Checkpoint checkpoint = new Checkpoint(bee, pig, old, moved);
        player.getServer().getPlayerList().saveAllPlayerData();
        world.saveAllChunks(true, null);
        world.flushToDisk();
        Files.write(CHECKPOINT, JSON.toJson(checkpoint).getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        Map<String, Object> proof = new LinkedHashMap<>();
        proof.put("checkpoint", checkpoint);
        proof.put("savedFlowerTag", true);
        proof.put("searchCooldownTag", nbt.hasKey("FlowerSearchCooldown", Constants.NBT.TAG_INT));
        proof.put("constructorCooldown", constructorCooldown);
        rows.add("entity-flower-write " + JSON.toJson(proof));
    }

    EntityFlowerSaveWitness() throws Exception {
        checkpoint = JSON.fromJson(new String(Files.readAllBytes(CHECKPOINT), StandardCharsets.UTF_8), Checkpoint.class);
    }

    void captureJoin(Entity entity) {
        if (entity.world.isRemote || !checkpoint.beeUuid.equals(entity.getUniqueID().toString())
                || !(entity instanceof EntityResourcefulBee) || bee != null) return;
        bee = (EntityResourcefulBee) entity;
        goal = goal(bee);
        loadCooldown = bee.pollinationCooldown();
        savedCoordinate = checkpoint.old().equals(bee.getFlowerPos());
        runtimeIdReset = targetId(goal) == 0;
        record("initial-gated"); // EntityJoinWorldEvent observes NBT before any living tick consumes the cooldown.
    }

    boolean advance(WorldServer world, List<String> rows) {
        require(++waitTicks < 800, "Did not finish alive in the one reopened world");
        if (bee == null || bee.world != world || world.getEntityFromUuid(bee.getUniqueID()) != bee) return false;
        if (pig == null) {
            Entity found = world.getEntityFromUuid(UUID.fromString(checkpoint.pigUuid));
            if (!(found instanceof EntityPig)) return false;
            pig = (EntityPig) found;
            require(checkpoint.moved().equals(pig.getPosition()), "Writer's relocated pig was not restored by Anvil");
        }
        require(!bee.hasNectar() && bee.isEntityAlive() && pig.isEntityAlive(), "Animals must stay alive and nectar-free");
        if (bee.pollinationCooldown() > 0) {
            require(!goal.shouldExecute(), "Goal started during the real cooldown");
            return false;
        }
        if (stoppedAt < 0) {
            seed(bee, 21); // Only a saved coordinate can start on this age; an opportunistic new search cannot.
            require(goal.shouldExecute(), "Stale saved coordinate was not used for the first visit");
            goal.startExecuting();
            record("stale-start");
            require(!goal.shouldContinueExecuting(), "Stale saved coordinate was accepted without a runtime ID");
            record("stale-rejected");
            goal.resetTask();
            record("formal-stop");
            seed(bee, 25);
            require(!goal.shouldExecute(), "Stop cooldown did not gate a valid new search");
            record("retry-gated");
            stoppedAt = world.getTotalWorldTime();
            return false;
        }
        seed(bee, 25);
        require(goal.shouldExecute(), "Entity selector did not run after the real stop cooldown");
        goal.startExecuting();
        record("research");
        Map<String, Object> proof = new LinkedHashMap<>();
        proof.put("checkpoint", checkpoint);
        proof.put("savedCoordinate", savedCoordinate);
        proof.put("runtimeIdReset", runtimeIdReset);
        proof.put("savedCooldown", loadCooldown);
        proof.put("retryTicks", world.getTotalWorldTime() - stoppedAt);
        proof.put("stages", stages);
        rows.add("entity-flower-reopen " + JSON.toJson(proof));
        return true;
    }

    private void record(String name) {
        BlockPos address = bee.getFlowerPos();
        int id = targetId(goal);
        Map<String, Object> stage = new LinkedHashMap<>();
        stage.put("started", bee.isPollinating());
        stage.put("address", address == null ? "none" : checkpoint.old().equals(address) ? "old"
                : checkpoint.moved().equals(address) ? "moved" : "other");
        stage.put("target", id == 0 ? "none" : pig != null && id == pig.getEntityId() ? "pig" : "other");
        stage.put("cooldown", bee.pollinationCooldown());
        stage.put("nectar", bee.hasNectar());
        stages.put(name, stage);
    }

    private static int targetId(BeePollinationGoal goal) {
        try {
            Field field = BeePollinationGoal.class.getDeclaredField("entityFlower");
            field.setAccessible(true);
            return field.getInt(goal);
        } catch (ReflectiveOperationException error) { throw new IllegalStateException("Missing runtime identity", error); }
    }

    private static BeePollinationGoal goal(EntityResourcefulBee bee) {
        return bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(BeePollinationGoal.class::isInstance)
                .map(BeePollinationGoal.class::cast).findFirst().orElseThrow(AssertionError::new);
    }

    private static void seed(EntityResourcefulBee bee, int age) {
        bee.ticksExisted = age;
        bee.getRNG().setSeed(0L);
    }

    private static void spawn(WorldServer world, Entity entity, BlockPos pos) {
        entity.setNoGravity(true);
        position(entity, pos);
        require(world.spawnEntity(entity) && world.getEntityFromUuid(entity.getUniqueID()) == entity, "Cannot spawn checkpoint animal");
    }

    private static void position(Entity entity, BlockPos pos) {
        entity.setPosition(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
    }

    private static void require(boolean condition, String detail) { if (!condition) throw new AssertionError(detail); }

    private static final class Checkpoint {
        final String beeUuid, pigUuid;
        final int[] old, moved;

        Checkpoint(EntityResourcefulBee bee, EntityPig pig, BlockPos old, BlockPos moved) {
            beeUuid = bee.getUniqueID().toString();
            pigUuid = pig.getUniqueID().toString();
            this.old = new int[]{old.getX(), old.getY(), old.getZ()};
            this.moved = new int[]{moved.getX(), moved.getY(), moved.getZ()};
        }

        BlockPos old() { return new BlockPos(old[0], old[1], old[2]); }
        BlockPos moved() { return new BlockPos(moved[0], moved[1], moved[2]); }
    }
}
