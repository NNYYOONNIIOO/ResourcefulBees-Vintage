package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingSpawnEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.COAL;
import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.require;

/** Exact boundary samples on the live server, plus an unmodified in-world entity tick. */
public final class DespawnWitness {
    private static final String FFD = "farmers_future_delight:bee";
    private static final long HIT = 923L, MISS = 0L;
    private static final Method CHECK = ReflectionHelper.findMethod(EntityLiving.class,
            "despawnEntity", "func_70623_bb");
    private static final Field IDLE = ReflectionHelper.findField(EntityLivingBase.class, "idleTime", "field_70708_bq");

    final Observed report = new Observed();
    private EntityLiving ticking;
    private long start;

    DespawnWitness(WorldServer world, EntityPlayerMP player) {
        require(new Random(HIT).nextInt(800) == 0 && new Random(MISS).nextInt(800) == 560, "Bad roll fixtures");
        sample("wild_at_128", at(world, player, COAL, 128), 0, HIT, false, 0);
        sample("wild_beyond_128", at(world, player, COAL, 129), 0, HIT, true, 0);
        sample("wild_at_32", at(world, player, COAL, 32), 601, HIT, false, 601);
        sample("wild_within_32", at(world, player, COAL, 31), 601, HIT, false, 0);
        sample("idle_at_600", at(world, player, COAL, 33), 600, HIT, false, 600);
        sample("idle_601_hit", at(world, player, COAL, 33), 601, HIT, true, 601);
        sample("idle_601_miss", at(world, player, COAL, 33), 601, MISS, false, 601);
        EntityLiving persistent = at(world, player, COAL, 129);
        persistent.enablePersistence();
        sample("persistent", persistent, 601, HIT, false, 601);
        EntityLiving rider = at(world, player, COAL, 33);
        require(rider.startRiding(new EntityBoat(world), true), "Could not arrange a riding bee");
        sample("riding", rider, 601, HIT, false, 601);
        rider.dismountRidingEntity();
        require(!rider.isNoDespawnRequired(), "Riding must not mark a bee permanently persistent");
        sample("dismounted", rider, 601, HIT, true, 601);
        EntityLiving leashed = at(world, player, COAL, 33);
        leashed.setLeashHolder(player, false);
        require(leashed.getLeashed(), "Could not arrange a leashed bee");
        sample("leashed", leashed, 601, HIT, false, 601);
        leashed.setPosition(player.posX + 31D, player.posY, player.posZ);
        sample("leashed_within_32", leashed, 601, HIT, false, 0);
        leashed.clearLeashed(false, false);
        leashed.setPosition(player.posX + 33D, player.posY, player.posZ);
        require(!leashed.isNoDespawnRequired(), "A leash must not mark a bee permanently persistent");
        sample("unleashed", leashed, 601, HIT, true, 601);
        sample("ffd_native", at(world, player, FFD, 129), 601, HIT, false, 601);

        EntityLiving denied = at(world, player, COAL, 129);
        ForgeDenial listener = new ForgeDenial(denied);
        MinecraftForge.EVENT_BUS.register(listener);
        try {
            sample("forge_deny", denied, 607, HIT, false, 0);
            require(listener.called, "The Forge AllowDespawn hook was not consulted");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(listener);
        }
    }

    void start(WorldServer world, EntityPlayerMP player) {
        require(ticking == null, "The live despawn witness was already started");
        // Keep the wild bee in the host's active x/z chunk while putting it outside the 3D hard limit.
        ticking = at(world, player, COAL, 0);
        ticking.setPosition(player.posX, player.posY + 129D, player.posZ);
        start = world.getTotalWorldTime();
        require(ticking.getDistanceSq(player) == 129D * 129D && world.isBlockLoaded(ticking.getPosition())
                && world.spawnEntity(ticking), "Could not spawn the live, distant wild bee");
    }

    void observe(WorldServer world) {
        require(ticking != null, "The live despawn witness was not started");
        if (report.removedByTick) return;
        if (ticking.isDead && world.getEntityFromUuid(ticking.getUniqueID()) == null) {
            require(ticking.ticksExisted > 0, "The wild bee disappeared without an entity tick");
            report.removedByTick = true;
            report.removalWorldTicks = world.getTotalWorldTime() - start;
            report.removalEntityTicks = ticking.ticksExisted;
        } else {
            require(world.getTotalWorldTime() - start < 6, "The distant wild bee did not naturally despawn");
        }
    }

    private static EntityLiving at(WorldServer world, EntityPlayerMP player, String id, int dx) {
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(id), world);
        require(entity instanceof EntityLiving && (entity instanceof EntityResourcefulBee) == COAL.equals(id),
                "Wrong despawn fixture species: " + id);
        EntityLiving bee = (EntityLiving) entity;
        bee.setPosition(player.posX + dx, player.posY, player.posZ);
        require(!bee.isNoDespawnRequired() && bee.getDistanceSq(player) == (double) dx * dx,
                "Invalid distance or persistence for " + id);
        return bee;
    }

    private void sample(String label, EntityLiving bee, int idle, long seed, boolean removed, int remaining) {
        try {
            IDLE.setInt(bee, idle);
            bee.getRNG().setSeed(seed);
            CHECK.invoke(bee);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Could not invoke the real Forge despawn callback", error);
        }
        report.boundaries.put(label, bee.isDead == removed && bee.getIdleTime() == remaining);
        require(report.boundaries.get(label), label + ": removed=" + bee.isDead + ", idle=" + bee.getIdleTime());
        if (bee.isNoDespawnRequired() || bee.isRiding() || bee.getLeashed()) {
            require(bee.getRNG().nextInt(800) == 0, label + ": protected bee consumed the despawn roll");
        }
    }

    static final class Observed {
        final Map<String, Boolean> boundaries = new LinkedHashMap<>();
        boolean removedByTick;
        long removalWorldTicks;
        int removalEntityTicks;
    }

    public static final class ForgeDenial {
        private final EntityLiving expected;
        boolean called;

        private ForgeDenial(EntityLiving expected) { this.expected = expected; }

        @SubscribeEvent public void deny(LivingSpawnEvent.AllowDespawn event) {
            if (event.getEntityLiving() == expected) {
                called = true;
                event.setResult(Event.Result.DENY);
            }
        }
    }
}
