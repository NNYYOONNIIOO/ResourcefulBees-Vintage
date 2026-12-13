package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.HashSet;
import java.util.Set;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class BeeCatalogChecks {
    private BeeCatalogChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        Set<Class<?>> seen = new HashSet<>();
        Set<ResourceLocation> ids = new HashSet<>();
        for (BeeDefinition bee : BeeContent.definitions()) {
            ids.add(bee.id());
            EntityResourcefulBee entity = create(world, bee.id());
            require(seen.add(entity.getClass()), "Class alias would collapse bee registry and save IDs: " + bee.id());
            NBTTagCompound snapshot = new NBTTagCompound();
            require(entity.writeToNBTAtomically(snapshot) && bee.id().toString().equals(snapshot.getString("id")),
                    "Wrong serialized ID for " + bee.id());
            Entity restored = EntityList.createEntityFromNBT(snapshot, world);
            require(restored != null && restored.getClass() == entity.getClass() && restored.getUniqueID().equals(entity.getUniqueID()),
                    "Could not reconstruct " + bee.id() + " from NBT");
            require(Math.abs(entity.width - 0.7F * bee.sizeModifier()) < 0.001F
                    && Math.abs(entity.height - 0.6F * bee.sizeModifier()) < 0.001F, "Wrong size " + bee.id());
        }
        require(ids.equals(ResourcefulBees.defaults().ids(BundledDefaults.Kind.BEE)), "Wrong default bee registry membership");
        checkRareSpawns();
        match(world, pos, "iron_bee", Blocks.IRON_BLOCK, Blocks.GOLD_BLOCK);
        match(world, pos, "pigman_bee", Blocks.NETHER_WART, Blocks.BEETROOTS);
        match(world, pos, "dungeon_bee", Blocks.MOB_SPAWNER, Blocks.COBBLESTONE);
        match(world, pos, "wither_bee", FFDItems.effectiveBlock(FFDBlocks.WITHER_ROSE), Blocks.RED_FLOWER);
        match(world, pos, "netherite_bee", FFDItems.effectiveBlock(FFDBlocks.NETHERITE_BLOCK), Blocks.OBSIDIAN);
        match(world, pos, "brown_mushroom_bee", Blocks.BROWN_MUSHROOM, Blocks.RED_MUSHROOM);
        match(world, pos, "zombee_bee", Blocks.PUMPKIN_STEM, Blocks.SAPLING);
        match(world, pos, "icy_bee", Blocks.FLOWING_WATER, Blocks.ICE);
        if (BeeContent.isDefined(PortContent.id("starry_bee"))) match(world, pos, "starry_bee", Blocks.BEACON, Blocks.IRON_BLOCK);
        EntityResourcefulBee skeleton = create(world, PortContent.id("skeleton_bee"));
        require(skeleton.isBreedingItem(new ItemStack(Blocks.RED_FLOWER, 1, 8))
                && skeleton.isBreedingItem(new ItemStack(Blocks.DOUBLE_PLANT, 1, 4))
                && !skeleton.isBreedingItem(new ItemStack(Blocks.DOUBLE_PLANT, 1, 2)), "Flower feed tag mishandles 1.12 metadata");
        checkFeedReturn(world, player);
        checkGoldProduction(world, pos);
        checkRareProduction(world, pos.up(4));
        FMLLog.log.info("[coal smoke] Verified {} bee entity IDs/NBT, rare biome spawn rows, selector mappings, breeding feed return and Gold Bee output", seen.size());
    }

    private static void checkRareSpawns() {
        EnumCreatureType category = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");
        Biome rare = ForgeRegistries.BIOMES.getValue(new ResourceLocation("mushroom_island"));
        Biome ordinary = ForgeRegistries.BIOMES.getValue(new ResourceLocation("plains"));
        require(rare != null && ordinary != null, "Missing spawn fixture biomes");
        for (String path : new String[]{"kitten_bee", "oreo_bee", "yeti_bee", "abbee_bee"}) {
            ResourceLocation id = PortContent.id(path);
            EntityEntry entry = ForgeRegistries.ENTITIES.getValue(id);
            require((entry != null) == BeeContent.isDefined(id), "Wrong rare species registry state for " + id);
            if (entry == null) continue;
            Class<?> type = entry.getEntityClass();
            require(rare.getSpawnableList(category).stream().filter(row -> row.entityClass == type).count() == 1
                    && rare.getSpawnableList(category).stream().anyMatch(row -> row.entityClass == type
                    && row.itemWeight == 3 && row.minGroupCount == 1 && row.maxGroupCount == 1),
                    "Missing or incorrect rare biome spawn row for " + id);
            require(ordinary.getSpawnableList(category).stream().noneMatch(row -> row.entityClass == type)
                    && rare.getSpawnableList(EnumCreatureType.CREATURE).stream().noneMatch(row -> row.entityClass == type),
                    "Rare bee leaked into an ordinary biome or vanilla animal category: " + id);
        }
    }

    private static void checkRareProduction(WorldServer world, BlockPos pos) {
        checkRareDelivery(world, pos, "kitten_bee", "catnip_honeycomb");
        checkRareDelivery(world, pos, "starry_bee", "starry_honeycomb");
        checkRareDelivery(world, pos.up(3), "oreo_bee", "oreo_cookie");
        checkRareDelivery(world, pos.up(6), "yeti_bee", null);
        checkRareDelivery(world, pos.up(9), "abbee_bee", "strawbeerry_milkshake");
        for (String variation : new String[]{"oreo", "abbee"}) {
            ResourceLocation id = new ResourceLocation("minecraft", variation);
            boolean enabled = BeeContent.isDefined(PortContent.id(variation + "_bee"));
            ResourceLocation item = PortContent.id("oreo".equals(variation) ? "oreo_cookie" : "strawbeerry_milkshake");
            for (ApiaryTier tier : ApiaryTier.values()) {
                ItemStack stack = PortContent.apiaryOutput(id, tier);
                require(enabled ? !stack.isEmpty() && item.equals(stack.getItem().getRegistryName())
                        && stack.getCount() == tier.ordinal() + 1 : stack.isEmpty(), "Wrong " + variation + " apiary output at " + tier);
            }
        }
        FMLLog.log.info("[coal smoke] Verified enabled rare-bee nest release and four-tier special food outputs");
    }

    private static void checkRareDelivery(WorldServer world, BlockPos pos, String species, String expected) {
        ResourceLocation beeId = PortContent.id(species);
        if (!BeeContent.isDefined(beeId)) return;
        world.setBlockState(pos, PortContent.nest(NestMaterial.OAK, HiveTier.TWO).getDefaultState());
        TileResourcefulNest nest = (TileResourcefulNest) world.getTileEntity(pos);
        EntityResourcefulBee bee = create(world, beeId);
        bee.setHasNectar(true);
        require(nest.tryEnter(bee), species + " did not enter the nest");
        NBTTagCompound data = nest.writeToNBT(new NBTTagCompound());
        NBTTagCompound occupied = data.getTagList("Bees", Constants.NBT.TAG_COMPOUND).getCompoundTagAt(0);
        occupied.setInteger("TicksInHive", occupied.getInteger("MinOccupationTicks") + 1);
        nest.readFromNBT(data);
        nest.update();
        NBTTagList loot = nest.writeToNBT(new NBTTagCompound()).getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND);
        if (expected == null) {
            require(loot.tagCount() == 0 && nest.honeyLevel() == 0, species + " produced an unexpected nest output");
        } else {
            ItemStack produced = new ItemStack(loot.getCompoundTagAt(0));
            require(nest.honeyLevel() == HiveTier.TWO.honeyLevel(1) && loot.tagCount() == 1 && produced.getCount() == 1
                    && PortContent.id(expected).equals(produced.getItem().getRegistryName()),
                    species + " did not produce one " + expected + ": " + produced + ", honey level " + nest.honeyLevel());
        }
        Entity released = world.getEntityFromUuid(bee.getUniqueID());
        require(released instanceof EntityResourcefulBee && ((EntityResourcefulBee) released).definition().id().equals(beeId),
                species + " did not leave with the saved identity");
        released.setDead();
        world.setBlockToAir(pos);
    }

    private static EntityResourcefulBee create(WorldServer world, ResourceLocation id) {
        Entity e = EntityList.createEntityByIDFromName(id, world);
        require(e instanceof EntityResourcefulBee && id.equals(((EntityResourcefulBee) e).definition().id()), "Wrong entity factory " + id);
        return (EntityResourcefulBee) e;
    }

    private static void match(WorldServer world, BlockPos pos, String id, Block correct, Block incorrect) {
        EntityResourcefulBee bee = create(world, PortContent.id(id));
        world.setBlockState(pos, correct.getDefaultState());
        require(bee.isFlower(pos), "Correct flower did not match " + id + ": " + correct.getRegistryName());
        world.setBlockState(pos, incorrect.getDefaultState());
        require(!bee.isFlower(pos), "Incorrect flower matched " + id + ": " + incorrect.getRegistryName());
    }

    private static void checkFeedReturn(WorldServer world, EntityPlayerMP player) {
        GameType previous = player.interactionManager.getGameType();
        ItemStack old = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try {
            EntityResourcefulBee bee = create(world, PortContent.id("diamond_bee"));
            ItemStack lava = new ItemStack(Items.LAVA_BUCKET);
            player.setHeldItem(EnumHand.MAIN_HAND, lava);
            require(bee.processInteract(player, EnumHand.MAIN_HAND) && bee.isInLove() && lava.isEmpty(), "Diamond feed failed");
            require(player.inventory.hasItemStack(new ItemStack(Items.BUCKET)), "Container item did not return");
            player.inventory.clearMatchingItems(Items.BUCKET, -1, 1, null);
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
            player.setGameType(previous);
        }
    }

    private static void checkGoldProduction(WorldServer world, BlockPos pos) {
        IBlockState state = PortContent.nest(NestMaterial.OAK, HiveTier.TWO).getDefaultState();
        world.setBlockState(pos, state);
        TileResourcefulNest nest = (TileResourcefulNest) world.getTileEntity(pos);
        EntityResourcefulBee gold = create(world, PortContent.id("gold_bee"));
        gold.setHasNectar(true);
        require(nest.tryEnter(gold), "Gold Bee could not enter tier-two nest");
        NBTTagCompound storage = nest.writeToNBT(new NBTTagCompound());
        NBTTagCompound occupied = storage.getTagList("Bees", Constants.NBT.TAG_COMPOUND).getCompoundTagAt(0);
        require(occupied.getInteger("MinOccupationTicks") == 1280, "Incorrect Gold Bee tier-two duration");
        occupied.setInteger("TicksInHive", 1281);
        nest.readFromNBT(storage);
        nest.update();
        NBTTagList output = nest.writeToNBT(new NBTTagCompound()).getTagList("Honeycombs", Constants.NBT.TAG_COMPOUND);
        require(output.tagCount() == 1 && new ItemStack(output.getCompoundTagAt(0)).getItem().getRegistryName()
                .equals(PortContent.id("gold_honeycomb")), "Gold Bee produced the wrong output");
        Entity released = world.getEntityFromUuid(gold.getUniqueID());
        require(released != null && released.getClass() == gold.getClass(), "Gold Bee lost identity exiting the nest");
        released.setDead();
    }
}
