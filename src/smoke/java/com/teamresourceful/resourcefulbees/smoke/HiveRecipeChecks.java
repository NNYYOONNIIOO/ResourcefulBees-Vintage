package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class HiveRecipeChecks {
    private HiveRecipeChecks() {}

    static void deliver(WorldServer world, EntityPlayerMP player) {
        BlockPos nestPos = player.getPosition().up(4).east(24), apiaryPos = nestPos.east(2);
        long pastTime = world.getWorldTime();
        UUID nativeId = null, coalId = null;
        try {
            world.setWorldTime(6000);
            require(world.isDaytime() && !world.isRaining(), "Hive recipe delivery smoke needs a dry daytime world");
            require(world.isAirBlock(nestPos) && world.setBlockState(nestPos,
                    PortContent.nest(NestMaterial.BIRCH, HiveTier.FOUR).getDefaultState()), "Could not place the nest fixture");
            TileResourcefulNest nest = (TileResourcefulNest) world.getTileEntity(nestPos);
            EntityBee nativeBee = bee(world, FFDEntities.BEE_ID);
            nativeId = nativeBee.getUniqueID();
            require(nest != null && nest.tryEnter(nativeBee), "The nest did not admit the native FFD bee");
            for (int i = 0; i < 610; i++) nest.update();
            NBTTagList output = nest.writeToNBT(new NBTTagCompound()).getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND);
            ItemStack batch = output.tagCount() == 0 ? ItemStack.EMPTY : new ItemStack(output.getCompoundTagAt(0));
            require(output.tagCount() == 1 && batch.getItem() == Items.FLINT && batch.getCount() == 3,
                    "Native bee delivery ignored the winning tier-four hive recipe");

            BlockApiary block = ApiaryContent.apiary(ApiaryTier.ONE);
            require(world.isAirBlock(apiaryPos) && world.isAirBlock(apiaryPos.up())
                    && world.setBlockState(apiaryPos, block.getDefaultState()), "Could not place the apiary fixture");
            block.onBlockPlacedBy(world, apiaryPos, world.getBlockState(apiaryPos), player, new ItemStack(block));
            TileApiary apiary = (TileApiary) world.getTileEntity(apiaryPos);
            EntityBee coal = bee(world, PortContent.COAL_BEE);
            coalId = coal.getUniqueID();
            require(apiary != null && apiary.tryEnter(coal), "The apiary did not admit the coal bee");
            for (int i = 0; i < ApiaryTier.ONE.duration(600, true) + 2; i++) apiary.update();
            ItemStack lapis = apiary.items().getStackInSlot(1);
            require(lapis.getItem() == Items.DYE && lapis.getMetadata() == 4 && lapis.getCount() == 5,
                    "Apiary did not deliver the exact stack from the higher-priority recipe: " + lapis);
        } finally {
            world.setWorldTime(pastTime);
            for (UUID id : new UUID[]{nativeId, coalId}) {
                Entity released = id == null ? null : world.getEntityFromUuid(id);
                if (released != null) released.setDead();
            }
            world.setBlockToAir(nestPos);
            world.setBlockToAir(apiaryPos);
        }
    }

    private static EntityBee bee(WorldServer world, ResourceLocation id) {
        Entity entity = EntityList.createEntityByIDFromName(id, world);
        require(entity instanceof EntityBee, "Missing hive recipe fixture bee " + id);
        EntityBee bee = (EntityBee) entity;
        bee.setNoAI(true);
        bee.setHasNectar(true);
        return bee;
    }
}
