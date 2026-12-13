package com.teamresourceful.resourcefulbees.smoke.watercycle;

import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.SharedMonsterAttributes;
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
import net.minecraft.util.DamageSource;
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
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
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

import static com.teamresourceful.resourcefulbees.smoke.watercycle.WaterCycleTrace.*;

/** Real registered RB/FFD bees, ticked by World.updateEntity; no goal callback is invoked by the fixture. */
public final class CoalWaterCycleProbe {
    private static final String MOD = "com.teamresourceful.resourcefulbees.entity.";
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation FFD = new ResourceLocation("farmers_future_delight", "bee");
    private static final Field JUMPING = ObfuscationReflectionHelper.findField(EntityLivingBase.class, "field_70703_bu");
    private static final Field WET_TICKS = ReflectionHelper.findField(EntityBee.class, "underWaterTicks");
    private static final Field INITIAL_FLOWER_WAIT = ReflectionHelper.findField(EntityBee.class, "remainingCooldownBeforeLocatingNewFlower");

    public static void main(String[] args) {
        int exitCode = 1;
        try {
            require(Boolean.getBoolean("rb.coalWaterCycle.release"), "Use the pinned release launcher");
            privateProfile();
            List<String> rows = run();
            privateProfile();
            rows.add(SENTINEL);
            Files.write(Paths.get(FILE), rows, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            exitCode = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[coal water cycle] failed", failure);
        }
        FMLCommonHandler.instance().exitJava(exitCode, false);
    }

    private static void privateProfile() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")),
                "Normal DedicatedServer bootstrap must not run");
    }

    private static List<String> run() throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, SCHEMA);
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "coal-cycle-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Cannot start a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(dir, "coal-cycle-server.properties")), "settings", "field_71340_o");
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

        String name = "coal-water-cycle";
        WorldSettings flat = new WorldSettings(seed(BREATH), GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = new WorldServer(server, new AnvilSaveHandler(dir, name, false, server.getDataFixer()),
                new WorldInfo(flat, name), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(fml.handleServerStarting(server), "Forge rejected server start");
        fml.handleServerStarted();
        try {
            return exercise(world);
        } finally {
            fml.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            fml.handleServerStopped();
        }
    }

    private static List<String> exercise(WorldServer world) throws IllegalAccessException {
        world.setSpawnPoint(new BlockPos(7, 64, 7));
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.setWorldTime(1000);
        // World.updateEntity's 32-block loaded-area guard must not silently skip actual ticks.
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) world.getChunkProvider().provideChunk(x, z);
        List<Trial> trials = new ArrayList<>();
        for (int group = 0; group < 2; group++) {
            for (int lane = BREATH; lane < FLOAT_LANES; lane++) trials.add(new Trial(world, group, lane));
        }
        List<String> rows = new ArrayList<>();
        rows.add(SCHEMA + "\tforge");
        DamageTrace damage = new DamageTrace();
        MinecraftForge.EVENT_BUS.register(damage);
        try {
            for (int tick = 1; tick <= BREATH_TICKS; tick++) {
                world.tick();
                for (Trial trial : trials) {
                    if (tick > duration(trial.lane)) continue;
                    trial.prepare(tick);
                    world.rand.setSeed(seed(trial.lane) + 104729L * tick);
                    damage.watch(trial.bee);
                    world.updateEntity(trial.bee);
                    rows.add(trial.observe(tick, damage));
                    damage.watch(null);
                    if (tick == duration(trial.lane)) world.removeEntity(trial.bee);
                }
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(damage);
        }
        return rows;
    }

    private static void build(World world, BlockPos base) {
        Block[] blocks = {Blocks.AIR, Blocks.STONE, Blocks.WATER};
        for (int x = X_MIN; x <= X_MAX; x++) for (int y = Y_MIN; y <= Y_MAX; y++) for (int z = Z_MIN; z <= Z_MAX; z++) {
            BlockPos at = base.add(x, y, z);
            IBlockState state = blocks[block(x, y, z)].getDefaultState();
            world.setBlockState(at, state, 2);
            require(world.getBlockState(at) == state, "Wrong arena state at " + at);
        }
    }

    private static final class Trial {
        final String actor;
        final int lane;
        final BlockPos base;
        final EntityLiving bee;
        final EntityAITasks.EntityAITaskEntry floating;

        Trial(WorldServer world, int group, int lane) throws IllegalAccessException {
            this.lane = lane;
            actor = group == 0 ? "rb" : "ffd";
            base = new BlockPos(7, arenaHeight(group, lane), 7);
            build(world, base);
            ResourceLocation id = group == 0 ? COAL : FFD;
            Entity registered = EntityList.createEntityByIDFromName(id, world);
            require(registered instanceof EntityBee && id.equals(EntityList.getKey(registered)), "Missing registered " + id);
            bee = (EntityLiving) registered;
            require(group == 0 ? bee instanceof EntityResourcefulBee
                    && bee.width == WIDTH && bee.height == HEIGHT : bee.getClass() == EntityBee.class, "Wrong specimen: " + id);
            bee.setEntityId(entityId(group, lane));
            bee.getRNG().setSeed(seed(lane));
            // The FFD constructor already consumed an unseeded roll. Use one legal initial value (20..60)
            // for A/B reproducibility; this is unrelated to the native swim task or drowning state.
            INITIAL_FLOWER_WAIT.setInt(bee, 60);
            bee.enablePersistence();
            bee.setNoGravity(lane != BREATH);
            // Only breath bees get a health reserve: native 1-HP hits would kill them before 300 air elapses.
            if (lane == BREATH) {
                bee.getEntityAttribute(SharedMonsterAttributes.MAX_HEALTH).setBaseValue(HEALTH);
                bee.setHealth(HEALTH);
            }
            require(bee.getAir() == 300 && bee.ticksExisted == 0, "Expected a fresh bee with full air: " + id);
            EntityAITasks.EntityAITaskEntry found = null;
            for (EntityAITasks.EntityAITaskEntry entry : bee.tasks.taskEntries) {
                if (entry.priority != (group == 0 ? 10 : 9) || !(entry.action instanceof EntityAISwimming)) continue;
                require(found == null, "Duplicate float goal for " + id);
                found = entry;
            }
            require(found != null && (group == 0 ? found.action.getClass().getName().equals(MOD + "BeeFloatingGoal")
                    : found.action.getClass() == EntityAISwimming.class), "Wrong float registration for " + id);
            floating = found;
            prepare(1);
            require(world.spawnEntity(bee), "Cannot spawn " + id);
        }

        void prepare(int tick) {
            if (reposition(lane, tick)) {
                bee.setLocationAndAngles(base.getX() + (wet(lane, tick) ? WET_X : DRY_X),
                        base.getY() + FEET_Y, base.getZ() + Z, 0F, 0F);
                bee.setRotationYawHead(0F);
                bee.motionX = bee.motionY = bee.motionZ = 0D;
            }
        }

        String observe(int tick, DamageTrace damage) throws IllegalAccessException {
            require(bee.isEntityAlive() && bee.ticksExisted == tick && bee.isServerWorld(),
                    "Missed live server tick: " + actor + '/' + laneName(lane) + '/' + tick + " age=" + bee.ticksExisted);
            return frame(actor, lane, tick, bee.ticksExisted, bee.getEntityId(), bee.isInWater(),
                    bee.isInsideOfMaterial(Material.WATER), WET_TICKS.getInt(bee), bee.getAir(), bee.getHealth(),
                    bee.hurtResistantTime, bee.hurtTime, floating.using, JUMPING.getBoolean(bee),
                    bee.posX - base.getX(), bee.posY - base.getY(), bee.posZ - base.getZ(),
                    bee.motionX, bee.motionY, bee.motionZ, damage.attacks, damage.losses);
        }
    }

    /** Observe attempt and applied amount; do not cancel, replace or call damage. */
    public static final class DamageTrace {
        private EntityLivingBase watched;
        final List<Float> attacks = new ArrayList<>(), losses = new ArrayList<>();

        void watch(EntityLivingBase bee) { watched = bee; attacks.clear(); losses.clear(); }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void before(LivingAttackEvent event) {
            if (event.getEntityLiving() != watched) return;
            require(event.getSource() == DamageSource.DROWN, "Unexpected damage " + event.getSource());
            attacks.add(event.getAmount());
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void after(LivingDamageEvent event) {
            if (event.getEntityLiving() == watched && event.getAmount() > 0F) losses.add(event.getAmount());
        }
    }
}
