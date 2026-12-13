package com.teamresourceful.resourcefulbees.smoke.grounded;

import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAISwimming;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.File;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.grounded.GroundedExitTrace.*;

/** Real registered bees through EntityLivingBase's jump branch, observed before travel. */
public final class CoalGroundedExitProbe {
    private static final Field JUMPING = ObfuscationReflectionHelper.findField(EntityLivingBase.class, "field_70703_bu");

    public static void main(String[] args) {
        int exit = 1;
        try {
            require(Boolean.getBoolean("rb.coalGroundedExit.release"), "Use the dedicated probe launcher");
            List<String> rows = run();
            rows.add(SENTINEL);
            Files.write(Paths.get(FILE), rows, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            exit = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[coal grounded exit] failed", failure);
        }
        FMLCommonHandler.instance().exitJava(exit, false);
    }

    private static List<String> run() throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, SCHEMA);
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "grounded-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Unexpected dedicated server start"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "grounded-server.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        server.setCanSpawnAnimals(true);
        FMLCommonHandler fml = FMLCommonHandler.instance();
        fml.onServerStart(server);
        fml.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        ModContainer rb = Loader.instance().getIndexedModList().get("resourcefulbees");
        require(ffd != null && "1.7.1".equals(ffd.getVersion())
                && "farmers-future-delight-9983436.jar".equals(ffd.getSource().getName()), "Wrong FFD runtime");
        require(rb != null && "resourcefulbees-port.jar".equals(rb.getSource().getName()), "Wrong RB runtime");
        require(fml.handleServerAboutToStart(server), "Forge rejected server setup");
        WorldSettings flat = new WorldSettings(731161L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = new WorldServer(server, new AnvilSaveHandler(dir, SCHEMA, false, server.getDataFixer()),
                new WorldInfo(flat, SCHEMA), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected server start");
        fml.handleServerStarted();
        try {
            world.setSpawnPoint(new BlockPos(7, 64, 7));
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) world.getChunkProvider().provideChunk(x, z);
            List<String> rows = new ArrayList<>();
            rows.add(SCHEMA + "\tforge");
            for (String actor : new String[]{"rb", "ffd"}) {
                for (int lane = 0; lane < CASES.size(); lane++) rows.add(exercise(world, actor, lane));
            }
            return rows;
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
    }

    private static String exercise(WorldServer world, String actor, int lane) throws Exception {
        boolean port = actor.equals("rb");
        BlockPos wet = new BlockPos(7, floorY(lane), 7);
        BlockPos dry = wet.add(3, 0, 0);
        place(world, wet.down(), Blocks.STONE);
        place(world, wet, Blocks.WATER);
        place(world, wet.up(), Blocks.WATER);
        place(world, dry.down(), Blocks.STONE);
        for (int y = 0; y < 3; y++) place(world, dry.up(y), Blocks.AIR);
        ResourceLocation id = port ? new ResourceLocation("resourcefulbees", "coal_bee")
                : new ResourceLocation("farmers_future_delight", "bee");
        Entity registered = EntityList.createEntityByIDFromName(id, world);
        require(registered != null && id.equals(EntityList.getKey(registered))
                && (port ? registered instanceof EntityResourcefulBee : registered.getClass() == EntityBee.class),
                "Wrong registered specimen: " + id);
        EntityLiving bee = (EntityLiving) registered;
        bee.setEntityId(42000 + lane * 2 + (port ? 0 : 16));
        bee.enablePersistence();
        bee.setNoGravity(true);
        EntityAITasks.EntityAITaskEntry original = bee.tasks.taskEntries.stream()
                .filter(entry -> entry.action instanceof EntityAISwimming).findFirst().orElseThrow(AssertionError::new);
        clear(bee.tasks);
        clear(bee.targetTasks);
        bee.tasks.addTask(0, new EntityAIBase() {
            @Override public boolean shouldExecute() { return true; }
            @Override public void updateTask() {
                if (bee.ticksExisted != EXIT_AGE) return;
                // The real RB FloatGoal draws next. FFD gets the same dry request via its native helper.
                if (port) bee.getRNG().setSeed(exitSeed(lane));
                else if (request(lane)) bee.getJumpHelper().setJumping();
            }
        });
        bee.tasks.addTask(original.priority, original.action);
        EntityAITasks.EntityAITaskEntry floating = bee.tasks.taskEntries.stream()
                .filter(entry -> entry.action == original.action).findFirst().orElseThrow(AssertionError::new);
        bee.setLocationAndAngles(wet.getX() + 0.5D, wet.getY() + 0.125D, wet.getZ() + 0.5D, 0F, 0F);
        require(world.spawnEntity(bee), "Cannot spawn " + id);
        try {
            world.updateEntity(bee);
            world.updateEntity(bee);
            boolean wetBefore = bee.ticksExisted == 2 && bee.isInWater() && floating.using;
            require(wetBefore, actor + ": native swimming not running at age 2");
            bee.setLocationAndAngles(dry.getX() + 0.5D, dry.getY() + 0.0625D, dry.getZ() + 0.5D, 0F, 0F);
            bee.move(MoverType.SELF, 0D, -0.125D, 0D);
            boolean grounded = bee.onGround;
            require(grounded && bee.posY == dry.getY(), actor + ": did not collide with dry stone");
            bee.motionX = bee.motionZ = 0D;
            bee.motionY = incoming(lane);
            double before = bee.motionY;
            JumpTrace trace = new JumpTrace(bee);
            MinecraftForge.EVENT_BUS.register(trace);
            try {
                world.updateEntity(bee);
            } finally {
                MinecraftForge.EVENT_BUS.unregister(trace);
            }
            return sample(actor, lane, bee.ticksExisted, wetBefore, grounded, bee.isInWater(), bee.isInsideOfMaterial(Material.WATER),
                    floating.using, JUMPING.getBoolean(bee), before, trace.count, trace.velocity,
                    bee.posY - dry.getY(), bee.motionY);
        } finally {
            world.removeEntity(bee);
        }
    }

    private static void clear(EntityAITasks tasks) {
        for (EntityAITasks.EntityAITaskEntry entry : new ArrayList<>(tasks.taskEntries)) tasks.removeTask(entry.action);
    }

    private static void place(World world, BlockPos pos, Block block) {
        world.setBlockState(pos, block.getDefaultState(), 2);
        require(world.getBlockState(pos).getBlock() == block, "Cannot place fixture block at " + pos);
    }

    public static final class JumpTrace {
        private final EntityLiving bee;
        private int count;
        private double velocity;

        JumpTrace(EntityLiving bee) { this.bee = bee; }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void jump(LivingEvent.LivingJumpEvent event) {
            if (event.getEntityLiving() != bee) return;
            require(bee.onGround && !bee.isInWater() && !bee.isInLava() && !bee.isSprinting(), "Wrong ground-jump branch");
            count++;
            velocity = bee.motionY;
        }
    }
}
