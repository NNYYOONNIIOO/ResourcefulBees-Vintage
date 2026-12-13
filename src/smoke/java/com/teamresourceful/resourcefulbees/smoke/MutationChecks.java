package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.entity.EntityThrownPollen;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockStone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.passive.EntityMooshroom;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.FFDMooshroomData;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class MutationChecks {
    private final BlockPos target;
    private final UUID projectile;
    private final UUID beeId;
    private boolean projectileDone;
    private boolean beeDone;

    MutationChecks(WorldServer world, EntityPlayerMP player, BlockPos pos, BlockPos arena) {
        verifyData(world, pos);
        verifyApiary(world, player, pos.east(6));
        target = pos.east(9);
        world.setBlockState(target, Blocks.STONE.getDefaultState());
        ItemStack stack = ItemPollen.create(recipe("skeleton"));
        EntityThrownPollen pollen = new EntityThrownPollen(world);
        pollen.setPollen(stack);
        pollen.setPosition(target.getX() + .5, target.getY() + 2.5, target.getZ() + .5);
        pollen.shoot(0, -1, 0, .8F, 0F);
        NBTTagCompound data = pollen.writeToNBT(new NBTTagCompound());
        EntityThrownPollen replay = new EntityThrownPollen(world);
        replay.readFromNBT(data);
        require(ItemStack.areItemStacksEqual(stack, replay.pollen()) && world.spawnEntity(replay), "Recipe/tints lost in projectile NBT");
        projectile = replay.getUniqueID();

        for (BlockPos block : BlockPos.getAllInBox(arena.add(-2, 0, -2), arena.add(2, 3, 2))) {
            boolean wall = Math.abs(block.getX() - arena.getX()) == 2 || Math.abs(block.getZ() - arena.getZ()) == 2;
            if (wall || block.getY() == arena.getY() + 3) world.setBlockState(block, Blocks.GLASS.getDefaultState());
            else if (block.getY() == arena.getY()) world.setBlockState(block, Blocks.STONE.getDefaultState());
        }
        EntityResourcefulBee bee = bee(world, "skeleton_bee");
        bee.setHasNectar(true); // Isolate the mutation goal; natural pollination is tested independently.
        bee.setPosition(arena.getX() + .5, arena.getY() + 1.8, arena.getZ() + .5);
        require(world.spawnEntity(bee), "Could not spawn an active bee to exercise the mutation goal");
        beeId = bee.getUniqueID();
    }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        require(models.getModel(new ModelResourceLocation(ApiaryContent.POLLEN.getRegistryName(), "inventory")) != models.getMissingModel(), "Original pollen model missing");
        ItemStack pollen = ItemPollen.create(recipe("coal"));
        require(client.getItemColors().colorMultiplier(pollen, 0) == recipe("coal").baseColor
                && client.getItemColors().colorMultiplier(pollen, 1) == recipe("coal").topColor, "Pollen render tint not registered");
    }

    private static void verifyData(WorldServer world, BlockPos pos) {
        boolean hasStarryBlock = ForgeRegistries.BLOCKS.containsKey(PortContent.id("starry_honey_block"));
        require(MutationRecipes.all().size() == 25, "Mutation recipe inventory did not match the bundled defaults");
        for (MutationRecipes.Recipe entry : MutationRecipes.all().values()) {
            require(entry.active() == (hasStarryBlock || !entry.id.equals(recipe("starry").id)), "Unexpected mutation state: " + entry.id);
        }
        require(bee(world, "dungeon_bee").definition().mutationLimit() == 10, "Source codec's count default was not preserved");
        ItemStack colored = ItemPollen.create(recipe("skeleton"));
        ItemStack restored = new ItemStack(colored.writeToNBT(new NBTTagCompound()));
        require(ItemPollen.recipe(restored) == recipe("skeleton") && ItemPollen.color(restored, 0) == recipe("skeleton").baseColor
                && ItemPollen.recipe(new ItemStack(ApiaryContent.POLLEN)) == null, "Pollen recipe/colors failed item NBT roundtrip");

        world.setBlockState(pos, Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.GRANITE));
        require(!recipe("skeleton").apply(world, pos.up()), "Flattened mutation matched granite instead of stone");
        world.setBlockState(pos, Blocks.STONE.getDefaultState());
        require(recipe("skeleton").apply(world, pos.up(2)) && world.getBlockState(pos).getBlock() == Blocks.GRAVEL,
                "Two-block-down mutation did not replace stone with gravel");
        world.setBlockState(pos, Blocks.FLOWING_LAVA.getDefaultState().withProperty(BlockLiquid.LEVEL, 7));
        require(!recipe("wither").apply(world, pos.up()), "Fluid mutation should match a source, not flowing lava");
        world.setBlockState(pos, Blocks.LAVA.getDefaultState());
        require(recipe("wither").apply(world, pos.up()), "Fluid source mutation failed");
        Block fluidOutput = world.getBlockState(pos).getBlock();
        require(fluidOutput == Blocks.OBSIDIAN || fluidOutput == Blocks.STONE, "Unexpected lava mutation result");
        world.setBlockToAir(pos);

        EntityCow cow = new EntityCow(world);
        cow.setPosition(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        require(world.spawnEntity(cow) && recipe("brown_mushroom").apply(world, pos.up()) && cow.isDead, "Mutation did not replace the cow");
        List<EntityMooshroom> mooshrooms = world.getEntitiesWithinAABB(EntityMooshroom.class, new AxisAlignedBB(pos).grow(3));
        require(mooshrooms.size() == 1 && FFDMooshroomData.isBrown(mooshrooms.get(0)), "Brown mooshroom NBT was not adapted to FFD");
        mooshrooms.get(0).setDead();
        BlockPos nether = pos.east(3);
        Entity zoglin = EntityList.createEntityByIDFromName(new ResourceLocation("farmers_future_delight", "zoglin"), world);
        require(zoglin != null, "FFD zoglin absent");
        zoglin.setPosition(nether.getX() + .5, nether.getY(), nether.getZ() + .5);
        require(world.spawnEntity(zoglin) && recipe("warped_fungus").apply(world, nether.up()) && zoglin.isDead, "Mutation did not replace the zoglin");
        List<Entity> hoglins = world.getEntitiesWithinAABB(Entity.class, new AxisAlignedBB(nether).grow(2),
                entity -> new ResourceLocation("farmers_future_delight", "hoglin").equals(EntityList.getKey(entity)));
        require(hoglins.size() == 1 && hoglins.get(0).writeToNBT(new NBTTagCompound()).getBoolean("IsImmuneToZombification"),
                "Mutated FFD hoglin lost source immunity NBT");
        hoglins.get(0).setDead();

        world.setBlockState(pos.down(), Blocks.GLASS.getDefaultState());
        ItemStack found = ItemStack.EMPTY;
        for (int i = 0; i < 160 && found.isEmpty(); i++) {
            world.setBlockState(pos, Blocks.SNOW_LAYER.getDefaultState());
            if (recipe("yeti").apply(world, pos.up())) {
                List<EntityItem> items = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(2),
                        item -> !item.isDead && item.getItem().getItem() == Items.SNOWBALL);
                require(items.size() == 1, "Item mutation did not spawn one item entity");
                found = items.get(0).getItem().copy();
                items.get(0).setDead();
            }
        }
        require(found.getItem() == Items.SNOWBALL && found.getCount() == 1, "Item mutation did not preserve activation's single-item output");
        world.setBlockToAir(pos.down());
        FMLLog.log.info("[coal smoke] Verified bundled mutation IDs, stone flattening, fluids, brown mooshroom, hoglin NBT and item output");
    }

    private static void verifyApiary(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        BlockApiary apiary = ApiaryContent.apiary(ApiaryTier.FOUR);
        world.setBlockState(pos, apiary.getDefaultState().withProperty(BlockApiary.FACING, EnumFacing.NORTH));
        apiary.onBlockPlacedBy(world, pos, world.getBlockState(pos), player, ItemStack.EMPTY);
        TileApiary tile = (TileApiary) world.getTileEntity(pos);
        require(tile != null && tile.items().insertItem(0, new ItemStack(ApiaryContent.POLLEN_UPGRADE), false).isEmpty(), "Pollen upgrade fixture failed");
        List<UUID> occupants = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            EntityResourcefulBee bee = bee(world, "coal_bee");
            bee.setHasNectar(true);
            require(tile.tryEnter(bee), "Apiary refused pollen trial bee");
            occupants.add(bee.getUniqueID());
        }
        for (int i = 0; i < 300; i++) tile.update();
        int found = 0;
        for (int i = 1; i < tile.items().getSlots(); i++) {
            ItemStack output = tile.items().getStackInSlot(i);
            if (output.getItem() == ApiaryContent.POLLEN) {
                require(ItemPollen.recipe(output) != null && ItemPollen.recipe(output).active(), "Produced pollen with no active recipe");
                found += output.getCount();
            }
        }
        require(found > 0 && tile.bees().isEmpty(), "No recipe-bearing pollen after 80 rolls");
        for (UUID id : occupants) {
            Entity released = world.getEntityFromUuid(id);
            if (released != null) released.setDead();
        }
        world.setBlockToAir(pos);
        FMLLog.log.info("[coal smoke] Verified apiary pollen upgrade generates recipe-tagged and tinted pollen");
    }

    void tick(WorldServer world) {
        if (!projectileDone && world.getBlockState(target).getBlock() == Blocks.GRAVEL) {
            Entity entity = world.getEntityFromUuid(projectile);
            require(entity == null || entity.isDead, "Pollen projectile survived a hit");
            projectileDone = true;
        }
        if (!beeDone) {
            Entity entity = world.getEntityFromUuid(beeId);
            if (entity instanceof EntityResourcefulBee && ((EntityResourcefulBee) entity).numberOfMutations() > 0) {
                EntityResourcefulBee bee = (EntityResourcefulBee) entity;
                EntityResourcefulBee replay = bee(world, "skeleton_bee");
                replay.readFromNBT(bee.writeToNBT(new NBTTagCompound()));
                require(replay.numberOfMutations() == bee.numberOfMutations(), "Mutation count did not persist");
                replay.onHoneyDelivered();
                require(replay.numberOfMutations() == 0, "Nectar delivery did not reset mutation count");
                bee.setDead();
                beeDone = true;
            }
        }
    }

    boolean isComplete() { return projectileDone && beeDone; }

    private static MutationRecipes.Recipe recipe(String key) {
        MutationRecipes.Recipe recipe = MutationRecipes.get(PortContent.id("mutations/" + key));
        require(recipe != null, "Missing mutation " + key);
        return recipe;
    }

    private static EntityResourcefulBee bee(WorldServer world, String key) {
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id(key), world);
        require(bee != null, "Missing bee " + key);
        return bee;
    }
}
