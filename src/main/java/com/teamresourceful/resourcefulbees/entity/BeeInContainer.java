package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;

/** Portable bee snapshot with the 26.3 occupant rules, adapted to legacy NBT names. */
public final class BeeInContainer {
    private static final String[] IGNORED = {"Air", "ArmorItems", "ArmorDropChances", "HandItems", "HandDropChances",
            "CanPickUpLoot", "DeathTime", "FallDistance", "FallFlying", "Fire", "HurtTime", "LeftHanded", "Motion",
            "NoGravity", "OnGround", "PortalCooldown", "Pos", "Rotation", "CannotEnterHiveTicks",
            "TicksSincePollination", "TicksWithoutNectar",
            "CropsGrownSincePollination", "HivePos", "ResourcefulHivePos", "ResourcefulHiveCooldown", "Passengers", "Leashed", "Leash"};

    private BeeInContainer() {}

    @Nullable
    public static NBTTagCompound capture(EntityBee bee) {
        NBTTagCompound data = new NBTTagCompound();
        if (!bee.writeToNBTAtomically(data)) return null;
        stripTransient(data);
        return data;
    }

    @Nullable
    public static EntityBee release(ResourceLocation id, @Nullable NBTTagCompound snapshot, long insertionTime, World world) {
        Class<? extends Entity> type = EntityList.getClass(id);
        if (type == null || !EntityBee.class.isAssignableFrom(type)) return null;
        Entity entity;
        if (snapshot == null) {
            entity = EntityList.createEntityByIDFromName(id, world);
        } else {
            NBTTagCompound data = snapshot.copy();
            stripTransient(data);
            data.setString("id", id.toString());
            int elapsed = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, world.getTotalWorldTime() - insertionTime));
            advanceOccupantClocks(data, elapsed);
            entity = EntityList.createEntityFromNBT(data, world);
            if (entity != null) entity.setNoGravity(true);
        }
        return entity instanceof EntityBee ? (EntityBee) entity : null;
    }

    @Nullable
    public static Entity releaseJar(ResourceLocation id, @Nullable NBTTagCompound snapshot, long insertionTime, World world) {
        if (snapshot == null) return EntityList.createEntityByIDFromName(id, world);
        // The type being released comes from TypedEntityData, not from the jar label or tint.
        if (!BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS).contains(id)) return null;
        Entity entity = EntityList.createEntityByIDFromName(id, world);
        if (entity == null) return null;
        NBTTagCompound data = snapshot.copy();
        stripTransient(data);
        if (entity instanceof EntityBee) {
            int elapsed = (int) (world.getTotalWorldTime() - insertionTime);
            advanceOccupantClocks(data, elapsed);
        }
        try {
            entity.readFromNBT(data);
        } catch (RuntimeException invalid) {
            FMLLog.log.warn("Cannot release the saved jar entity {}", id, invalid);
            return null;
        }
        entity.setNoGravity(true);
        return entity;
    }

    static void advanceOccupantClocks(NBTTagCompound data, int elapsed) {
        advanceStoredAge(data, elapsed);
        // Both bee types lose one interval. In 26.3 the first, vanilla timer setter is a
        // no-op on a custom bee; only the ensuing setLoveTime call changes its clock.
        advanceStoredLove(data, elapsed);
    }

    public static void advanceStoredLove(NBTTagCompound data, int elapsed) {
        long remaining = (long) data.getInteger("InLove") - elapsed;
        data.setInteger("InLove", (int) Math.max(0L, Math.min(Integer.MAX_VALUE, remaining)));
    }

    /** Advances a copy of an occupant's age; a locked bee remains the same age in storage. */
    public static void advanceStoredAge(NBTTagCompound data, int elapsed) {
        // Forge stores FFD's persistent entity data under ForgeData. Keep supporting the
        // donor-style AgeLocked tag that older portable snapshots could already carry.
        if (data.getBoolean("AgeLocked") || data.getCompoundTag("ForgeData").getBoolean("ffdAgeLocked")) return;
        int age = data.getInteger("Age");
        if (age < 0) data.setInteger("Age", Math.min(0, age + elapsed));
        else if (age > 0) data.setInteger("Age", Math.max(0, age - elapsed));
    }

    private static void stripTransient(NBTTagCompound data) {
        for (String tag : IGNORED) data.removeTag(tag);
    }

    public static void position(Entity entity, BlockPos pos, EnumFacing facing) {
        double offset = 0.65D + entity.width / 2.0F;
        entity.setLocationAndAngles(pos.getX() + 0.5D + offset * facing.getFrontOffsetX(),
                pos.getY() + Math.max(0.5D - entity.height / 2.0F, 0),
                pos.getZ() + 0.5D + offset * facing.getFrontOffsetZ(), entity.rotationYaw, entity.rotationPitch);
    }
}
