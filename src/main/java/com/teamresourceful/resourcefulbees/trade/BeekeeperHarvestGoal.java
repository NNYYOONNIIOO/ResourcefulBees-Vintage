package com.teamresourceful.resourcefulbees.trade;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.common.registry.FFDVillagerHomes;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRoutines;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/** The beekeeper's independent work activity, alongside FFD's workstation and restock logic. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeekeeperHarvestGoal extends EntityAIBase {
    private static final int HARVEST_PRIORITY = 4;
    private static final int WORK_DURATION = 200;
    private static final int PATH_RETRY = 40;
    private static final int MIN_COOLDOWN = 40;
    private static final int MAX_COOLDOWN = 100;
    private static final double REACH_SQ = 4.0D;
    private static final double WALK_SPEED = 0.5D;

    private final EntityVillager villager;
    private final Supplier<BlockPos> confirmedWorksite;
    @Nullable private BlockPos target;
    @Nullable private Path walkingPath;
    private long deadline;
    private long nextPathTick;
    private long nextHarvestTick;

    // FFD installs its priority-5 routine at LOWEST. Inserting before it also gives the
    // older AI selector a chance to yield the routine's path before the harvest update.
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onVillagerJoin(EntityJoinWorldEvent event) {
        if (event.getWorld() instanceof WorldServer && event.getEntity().getClass() == EntityVillager.class) {
            install((EntityVillager) event.getEntity());
        }
    }

    static void install(EntityVillager villager) {
        for (EntityAITasks.EntityAITaskEntry entry : villager.tasks.taskEntries) {
            if (entry.action instanceof BeekeeperHarvestGoal) return;
        }
        FfdBeekeeperWork.resetWorkCheckOnLoad(villager);
        // A villager may gain the profession or enter modern mode after joining the world.
        villager.tasks.addTask(HARVEST_PRIORITY, new BeekeeperHarvestGoal(villager));
    }

    public BeekeeperHarvestGoal(EntityVillager villager) {
        this(villager, () -> ownedWorksite(villager));
    }

    BeekeeperHarvestGoal(EntityVillager villager, Supplier<BlockPos> confirmedWorksite) {
        this.villager = villager;
        this.confirmedWorksite = confirmedWorksite;
        setMutexBits(3); // Walk and look, matching the FFD routine's navigation ownership.
    }

    @Override public boolean shouldExecute() {
        if (villager.world.getTotalWorldTime() < nextHarvestTick) return false;
        target = availableWorksite();
        return target != null;
    }

    @Override public void startExecuting() {
        World world = villager.world;
        nextPathTick = world.getTotalWorldTime();
        // 26.3 Behavior.tryStart samples the duration even when both bounds are 200.
        deadline = nextPathTick + WORK_DURATION + world.rand.nextInt(1);
    }

    @Override public boolean shouldContinueExecuting() {
        return target != null && villager.world.getTotalWorldTime() <= deadline && target.equals(availableWorksite());
    }

    @Override public void updateTask() {
        BlockPos site = target;
        if (site == null) return;
        villager.getLookHelper().setLookPosition(site.getX() + 0.5D, site.getY() + 0.5D, site.getZ() + 0.5D,
                10.0F, villager.getVerticalFaceSpeed());
        World world = villager.world;
        long now = world.getTotalWorldTime();
        if (villager.getDistanceSqToCenter(site) >= REACH_SQ) {
            approach(site, now);
            return;
        }
        if (scrape(world, site)) {
            nextHarvestTick = now + MIN_COOLDOWN + world.rand.nextInt(MAX_COOLDOWN - MIN_COOLDOWN + 1);
        }
        target = null;
    }

    @Override public void resetTask() {
        PathNavigate navigator = villager.getNavigator();
        if (walkingPath != null && walkingPath == navigator.getPath()) navigator.clearPath();
        walkingPath = null;
        target = null;
    }

    private void approach(BlockPos site, long now) {
        PathNavigate navigator = villager.getNavigator();
        if (now < nextPathTick || (walkingPath == navigator.getPath() && !navigator.noPath())) return;
        nextPathTick = now + PATH_RETRY;
        Path path = FFDWorkstationLifecycle.findWorkstationPath(villager, site);
        if (path != null && navigator.setPath(path, WALK_SPEED)) walkingPath = navigator.getPath();
    }

    @Nullable private BlockPos availableWorksite() {
        World world = villager.world;
        if (world.isRemote || !FFDConfig.modernVillagerSystem || !villager.isEntityAlive() || villager.isChild()
                || villager.isTrading()) return null;
        VillagerProfession profession = villager.getProfessionForge();
        if (profession == null || !BeekeeperProfession.ID.equals(profession.getRegistryName())
                || FFDVillagerHomes.isSleeping(villager)
                || FFDVillagerRoutines.getActivity(villager) != FFDVillagerRoutines.Activity.WORK) return null;
        BlockPos site = confirmedWorksite.get();
        return site != null && world.isBlockLoaded(site) && isFullNest(world, site, world.getBlockState(site)) ? site : null;
    }

    @Nullable private static BlockPos ownedWorksite(EntityVillager villager) {
        if (!(villager.world instanceof WorldServer)) return null;
        WorldServer world = (WorldServer) villager.world;
        BlockPos site = FFDWorkstationLifecycle.getWorkstation(villager);
        if (site == null || !world.isBlockLoaded(site)
                || FFDProfessionWorkstations.findMapping(villager, world.getBlockState(site)) == null) return null;
        FFDWorkstationData claims = FFDWorkstationData.get(world);
        return claims.isClaimed(site) && !claims.isClaimedByOther(site, villager.getUniqueID()) ? site : null;
    }

    private static boolean isFullNest(World world, BlockPos site, IBlockState state) {
        return state.getBlock() instanceof BlockResourcefulNest
                && state.getActualState(world, site).getValue(BlockResourcefulNest.HONEY_LEVEL) >= 5;
    }

    private static boolean scrape(World world, BlockPos site) {
        if (!world.isBlockLoaded(site)) return false;
        IBlockState state = world.getBlockState(site);
        if (!isFullNest(world, site, state)) return false;
        world.playSound(null, site, FFDSounds.BEEHIVE_SHEAR, SoundCategory.BLOCKS, 1.0F, 1.0F);
        IBlockState current = world.getBlockState(site);
        return current.getBlock() == state.getBlock()
                && ((BlockResourcefulNest) current.getBlock()).dispenseHarvest(world, site, current, true);
    }
}
