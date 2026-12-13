package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.EnderTeleportEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

public final class BeeFlightChecks {
    private BeeFlightChecks() {}

    public static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        teleport(world, pos);
        slimy(world, pos);
        resolve(world, player);
        FMLLog.log.info("[coal smoke] Verified Ender teleport/event, named and pollinating guards, empty nest and funded Beecon suppression, Slimy collision and Resolve flight timing");
    }

    private static void teleport(WorldServer world, BlockPos pos) {
        EntityResourcefulBee ender = bee(world, pos, "ender_bee");
        EntityResourcefulBee dragon = bee(world, pos.south(), "dragon_bee");
        BlockPos floor = pos.east(5);
        BlockPos fluid = floor.up();
        BlockPos nest = pos.north(4);
        BlockPos beecon = pos.south(4);
        IBlockState beforeFloor = world.getBlockState(floor), beforeFluid = world.getBlockState(fluid);
        IBlockState beforeNest = world.getBlockState(nest), beforeBeecon = world.getBlockState(beecon);
        long time = world.getTotalWorldTime();
        EventCheck tracker = new EventCheck(floor.up(3), ender, dragon);
        MinecraftForge.EVENT_BUS.register(tracker);
        try {
            require(world.isDaytime(), "Teleport flight fixture did not start in daylight");
            require(world.spawnEntity(ender) && world.spawnEntity(dragon), "Could not spawn flight fixtures");
            world.setBlockState(floor, Blocks.STONE.getDefaultState(), 3);
            Vec3d origin = ender.getPositionVector();
            ender.ticksExisted = 149;
            ender.updateAITasks();
            ender.ticksExisted++;
            ender.setCustomNameTag("Assigned bee");
            ender.updateAITasks();
            ender.setCustomNameTag("");
            ender.setPollinating(true);
            ender.updateAITasks();
            ender.setPollinating(false);
            require(tracker.attempts == 0, "Teleport ignored cooldown, name or pollination");
            tracker.cancel = true;
            ender.updateAITasks();
            require(tracker.attempts == 1 && origin.equals(ender.getPositionVector()), "Forge teleport cancellation did not preserve the position");
            tracker.cancel = false;
            ender.updateAITasks();
            require(tracker.attempts == 2 && ender.posY == fluid.getY() && ender.getPosition().equals(fluid),
                    "Teleport did not honor Forge's new destination and land above the safety floor");
            ender.setPosition(origin.x, origin.y, origin.z);
            world.setBlockState(fluid, Blocks.WATER.getDefaultState(), 3);
            ender.updateAITasks();
            require(tracker.attempts == 3 && origin.equals(ender.getPositionVector()), "Teleport landed in water");
            world.setBlockState(fluid, beforeFluid, 3);

            world.setBlockState(nest, PortContent.nest(NestMaterial.OAK, HiveTier.ONE).getDefaultState(), 3);
            TileResourcefulNest hive = (TileResourcefulNest) world.getTileEntity(nest);
            for (int i = 0; i < 79; i++) hive.update();
            require(!ender.hasHiveInRange(), "Hive flagged bees before the 80 tick source interval");
            hive.update();
            require(ender.hasHiveInRange() && hive.canEnter(), "Empty resource hive did not flag nearby bees at tick 80");
            ender.updateAITasks();
            require(tracker.attempts == 3 && origin.equals(ender.getPositionVector()), "Ender bee teleported while a nest flag was active");
            ender.ticksExisted = 200;
            ender.setNoAI(true);
            ender.onLivingUpdate();
            require(!ender.hasHiveInRange(), "Hive proximity flag did not expire at tick 100 multiples");

            // A newly loaded bee has no nest flag. A real, inactive Beecon suppresses before any effect is selected.
            dragon.setDead();
            EntityResourcefulBee disrupted = bee(world, pos.south(), "dragon_bee");
            tracker.dragon = disrupted;
            require(world.spawnEntity(disrupted), "Could not spawn translation trial bee");
            try {
                world.setBlockState(beecon, BeeconContent.BEECON.getDefaultState(), 3);
                TileBeecon tile = (TileBeecon) world.getTileEntity(beecon);
                tile.tank().fill(new FluidStack(HoneyContent.fromUpstream(PortContent.id("honey_fluid_source")), 1000), true);
                world.setTotalWorldTime(time - time % 80);
                tile.update();
                require(!tile.active() && disrupted.hasDisruptorInRange() && !disrupted.hasHiveInRange(), "No inactive Beecon disruption flag");
                disrupted.ticksExisted = 150;
                disrupted.updateAITasks();
                require(tracker.attempts == 3, "Dragon bee still tried to teleport in the funded Beecon range");
            } finally {
                disrupted.setDead();
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(tracker);
            ender.setDead();
            dragon.setDead();
            world.setTotalWorldTime(time);
            world.setBlockState(beecon, beforeBeecon, 3);
            world.setBlockState(nest, beforeNest, 3);
            world.setBlockState(fluid, beforeFluid, 3);
            world.setBlockState(floor, beforeFloor, 3);
        }
    }

    private static void slimy(WorldServer world, BlockPos pos) {
        EntityResourcefulBee slimy = bee(world, pos, "slimy_bee");
        slimy.updateAITasks();
        require(!slimy.hasSquished(), "Slimy fired without entity obstruction");
        EntityPig pig = new EntityPig(world);
        pig.setPosition(slimy.posX, slimy.posY, slimy.posZ);
        require(world.spawnEntity(pig), "Could not spawn Slimy obstruction");
        try {
            slimy.updateAITasks();
            require(slimy.hasSquished(), "Slimy did not react to its first entity obstruction");
        } finally {
            pig.setDead();
        }
    }

    private static void resolve(WorldServer world, EntityPlayerMP player) {
        PotionEffect initial = player.getActivePotionEffect(BeekeeperContent.RESOLVE);
        if (initial != null) player.removePotionEffect(BeekeeperContent.RESOLVE);
        BlockPos nearby = player.getPosition().up(3);
        BlockPos remote = nearby.add(10, 0, 0);
        IBlockState nearState = world.getBlockState(nearby), farState = world.getBlockState(remote);
        try {
            EntityResourcefulBee helped = bee(world, nearby, "coal_bee");
            EntityResourcefulBee alone = bee(world, remote, "coal_bee");
            player.addPotionEffect(new PotionEffect(BeekeeperContent.RESOLVE, 100));
            sampleResolve(helped);
            sampleResolve(alone);
            require(helped.hasBeekeeperInRange() && !alone.hasBeekeeperInRange(), "Resolve range was not sampled from real player effects");
            failedSearch(helped, PortConfig.beekeeperCooldown);
            failedSearch(alone, 600);
            world.setBlockState(nearby, Blocks.COAL_BLOCK.getDefaultState(), 3);
            world.setBlockState(remote, Blocks.COAL_BLOCK.getDefaultState(), 3);
            pollinate(helped, nearby, 200, false);
            pollinate(helped, nearby, 201, true);
            pollinate(alone, remote, 400, false);
            pollinate(alone, remote, 401, true);
        } finally {
            player.removePotionEffect(BeekeeperContent.RESOLVE);
            if (initial != null) player.addPotionEffect(initial);
            world.setBlockState(nearby, nearState, 3);
            world.setBlockState(remote, farState, 3);
        }
    }

    private static void sampleResolve(EntityResourcefulBee bee) {
        bee.setNoAI(true);
        bee.ticksExisted = 20;
        bee.onLivingUpdate();
    }

    private static void failedSearch(EntityResourcefulBee bee, int cooldown) {
        BeePollinationGoal goal = new BeePollinationGoal(bee);
        bee.setFlowerPos(null);
        bee.setPollinationCooldown(0);
        for (int i = 0; bee.pollinationCooldown() == 0 && i < 100; i++) {
            require(!goal.shouldExecute(), "Failed-search fixture accidentally found its flower");
        }
        require(bee.pollinationCooldown() == cooldown, "Wrong failed-search cooldown: " + bee.pollinationCooldown() + " instead of " + cooldown);
    }

    private static void pollinate(EntityResourcefulBee bee, BlockPos pos, int ticks, boolean nectar) {
        BeePollinationGoal goal = new BeePollinationGoal(bee);
        bee.setHasNectar(false);
        bee.setPosition(pos.getX() + 0.5D, pos.getY() + 1.5D, pos.getZ() + 0.5D);
        bee.setFlowerPos(pos);
        goal.startExecuting();
        for (int i = 0; i < 2 * ticks; i++, bee.ticksExisted++) goal.updateTask();
        goal.resetTask();
        require(bee.hasNectar() == nectar && bee.pollinationCooldown() == 200,
                "Wrong Resolve completion at " + ticks + " pollination ticks (nectar=" + bee.hasNectar() + ")");
    }

    private static EntityResourcefulBee bee(WorldServer world, BlockPos pos, String id) {
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id(id), world);
        require(bee != null, "Missing flight bee " + id);
        bee.setPosition(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        bee.setPollinationCooldown(0);
        return bee;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    public static final class EventCheck {
        private final BlockPos target;
        private final EntityResourcefulBee ender;
        private EntityResourcefulBee dragon;
        private int attempts;
        private boolean cancel;

        private EventCheck(BlockPos target, EntityResourcefulBee ender, EntityResourcefulBee dragon) {
            this.target = target;
            this.ender = ender;
            this.dragon = dragon;
        }

        @SubscribeEvent public void teleport(EnderTeleportEvent event) {
            if (event.getEntity() != ender && event.getEntity() != dragon) return;
            attempts++;
            if (cancel) event.setCanceled(true);
            else {
                event.setTargetX(target.getX() + 0.5D);
                event.setTargetY(target.getY());
                event.setTargetZ(target.getZ() + 0.5D);
            }
        }
    }
}
