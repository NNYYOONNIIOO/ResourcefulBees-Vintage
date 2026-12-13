package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeAbilityDefinition;
import com.teamresourceful.resourcefulbees.data.BeeAbilityDefinition.Type;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.border.WorldBorder;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.EnderTeleportEvent;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import javax.annotation.Nullable;
import java.util.Random;

/** Built-in abilities registered by the pinned upstream's DefaultTraitAbilities. */
final class BeeAbilities {
    static final ResourceLocation COURIER = PortContent.id("courier");

    private BeeAbilities() {}

    @Nullable static BeeAbilityDefinition first(EntityResourcefulBee bee, Type type) {
        for (ResourceLocation id : bee.traits().abilities) {
            BeeAbilityDefinition ability = BeeTraitRuntime.ability(id, bee.world.isRemote);
            if (ability != null && ability.type() == type) return ability;
        }
        return null;
    }

    static void tick(EntityResourcefulBee bee) {
        for (ResourceLocation id : bee.traits().abilities) {
            BeeAbilityDefinition ability = BeeTraitRuntime.ability(id, false);
            if (ability == null) continue;
            switch (ability.type()) {
                case TELEPORT: teleport(bee, ability); break;
                case FLAMMABLE:
                    if (bee.ticksExisted % ability.cooldown() == 0) bee.setFire(ability.duration());
                    break;
                case SLIMY: slimy(bee, ability); break;
                case ANGRY: angry(bee, ability); break;
                case SCULK: bee.sculk().tick(bee.world, new BlockPos(bee)); break;
                default: break; // Courier/Clingy use their goals; Spider is used by setInWeb.
            }
        }
    }

    static void pollinationComplete(EntityResourcefulBee bee, @Nullable BlockPos flower) {
        if (bee.world.isRemote || flower == null) return;
        for (ResourceLocation id : bee.traits().abilities) {
            BeeAbilityDefinition ability = BeeTraitRuntime.ability(id, false);
            if (ability != null && ability.type() == Type.SCULK) {
                bee.sculk().addCharge(flower.up(), 1 + bee.getRNG().nextInt(bee.traits().sculkCharge - 1));
            }
        }
    }

    private static void teleport(EntityResourcefulBee bee, BeeAbilityDefinition ability) {
        World world = bee.world;
        if (world.isRemote || !bee.isEntityAlive() || bee.ticksExisted % ability.cooldown() != 0 || bee.hasCustomName()
                || !world.provider.hasSkyLight() || !world.isDaytime() || bee.isPollinating() || bee.hasHiveInRange() || bee.hasDisruptorInRange()) return;
        Random random = bee.getRNG();
        double x = bee.posX + (random.nextDouble() - 0.5D) * 2D * ability.range();
        double y = bee.posY + random.nextInt(4) - 2;
        double z = bee.posZ + (random.nextDouble() - 0.5D) * 2D * ability.range();
        EnderTeleportEvent event = new EnderTeleportEvent(bee, x, y, z, 0F);
        if (MinecraftForge.EVENT_BUS.post(event)) return;
        if (tryTeleport(bee, event.getTargetX(), event.getTargetY(), event.getTargetZ())) {
            world.playSound(null, event.getTargetX(), event.getTargetY(), event.getTargetZ(), SoundEvents.ENTITY_ENDERMEN_TELEPORT,
                    bee.getSoundCategory(), 1F, 1F);
        }
    }

    private static boolean tryTeleport(EntityResourcefulBee bee, double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return false;
        WorldServer world = (WorldServer) bee.world;
        WorldBorder border = world.getWorldBorder();
        x = MathHelper.clamp(x, border.minX(), border.maxX() - 0.00001D);
        z = MathHelper.clamp(z, border.minZ(), border.maxZ() - 0.00001D);
        // The native 1.12 teleport stops at zero; use FFD's actual lower height and check without moving the bee first.
        int minimum = FFDHeightHooks.minY(world);
        int maximum = FFDHeightHooks.maxYExclusive(world);
        if (y <= minimum || y >= maximum) return false;
        BlockPos floor = new BlockPos(x, y, z);
        if (!world.isBlockLoaded(floor)) return false;
        boolean supported = false;
        while (floor.getY() > minimum) {
            floor = floor.down();
            if (world.getBlockState(floor).getMaterial().blocksMovement()) { supported = true; break; }
            y--;
        }
        if (!supported) return false;
        AxisAlignedBB destination = bee.getEntityBoundingBox().offset(x - bee.posX, y - bee.posY, z - bee.posZ);
        if (!world.getCollisionBoxes(bee, destination).isEmpty() || world.containsAnyLiquid(destination)) return false;
        Vec3d from = bee.getPositionVector();
        bee.setPositionAndUpdate(x, y, z);
        bee.getNavigator().clearPath();
        PortNetwork.teleportTrail(bee, from);
        return true;
    }

    private static void slimy(EntityResourcefulBee bee, BeeAbilityDefinition ability) {
        if (bee.hasSquished() || bee.world.checkNoEntityCollision(bee.getEntityBoundingBox(), bee)) return;
        // The original server-side addParticle overload does not broadcast individual slime particles.
        Random random = bee.getRNG();
        for (int i = 0; i < ability.particleCount(); ++i) {
            float angle = random.nextFloat() * ((float) Math.PI * 2F);
            float distance = random.nextFloat() * 0.5F + 0.5F;
            bee.world.spawnParticle(net.minecraft.util.EnumParticleTypes.SLIME,
                    bee.posX + MathHelper.sin(angle) * ability.particleSpread() * distance, bee.posY,
                    bee.posZ + MathHelper.cos(angle) * ability.particleSpread() * distance, 0D, 0D, 0D);
        }
        bee.playSound(SoundEvents.ENTITY_SLIME_SQUISH,
                ability.soundVolume(), ((random.nextFloat() - random.nextFloat()) * 0.2F + 1F) / 0.8F);
        bee.markSquished();
    }

    private static void angry(EntityResourcefulBee bee, BeeAbilityDefinition ability) {
        if (bee.isPotionActive(CalmingContent.CALMING)) return;
        EntityPlayer player = bee.world.getClosestPlayerToEntity(bee, ability.targetRange());
        // The fixed source writes the configured duration to an absolute end-time field.
        int remaining = (int) Math.max(0L, ability.angerDuration() - bee.world.getTotalWorldTime());
        if (remaining > 0 && player != null && !player.isCreative() && !player.isSpectator()) {
            bee.setBeeAttacker(player, remaining);
        } else {
            bee.setAngerTarget(player == null ? null : player.getUniqueID());
            bee.setAnger(remaining);
            if (remaining == 0) bee.setAttackTarget(null);
        }
    }
}
