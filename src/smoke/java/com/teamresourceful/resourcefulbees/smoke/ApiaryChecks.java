package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.ContainerApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouseTop;
import com.teamresourceful.resourcefulbees.client.GuiApiary;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.items.CapabilityItemHandler;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.List;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class ApiaryChecks {
    private final BlockPos guiPos;
    private final BlockPos naturalPos;
    private final UUID guiBee;
    private final UUID naturalBee;
    private volatile boolean requestedLock;
    private volatile boolean lockedOnClient;
    private boolean guiOpened;
    private boolean guiDone;
    private boolean naturalDone;

    ApiaryChecks(WorldServer world, EntityPlayerMP player, BlockPos guiPos, BlockPos arena) {
        this.guiPos = guiPos;
        naturalPos = arena.add(-2, 1, 0);
        GameType game = player.interactionManager.getGameType();
        ItemStack held = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try {
            verifyTiers(world, player, guiPos.east(4));
            TileApiary gui = place(world, player, guiPos, ApiaryTier.ONE, false);
            blockEntrance(world, guiPos, true);
            EntityResourcefulBee bee = bee(world);
            bee.setGrowingAge(-12000);
            bee.setCustomNameTag("Apiary GUI Bee");
            guiBee = bee.getUniqueID();
            require(gui.tryEnter(bee), "Gui apiary did not accept the preview bee");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            player.setGameType(game);
            player.setSneaking(false);
        }

        // The apiary trial runs alongside the independent coal nest trial. No nectar is injected.
        for (BlockPos pos : BlockPos.getAllInBox(arena.add(-4, 0, -3), arena.add(4, 5, 3))) {
            if (Math.abs(pos.getX() - arena.getX()) == 4 || Math.abs(pos.getZ() - arena.getZ()) == 3
                    || pos.getY() == arena.getY() || pos.getY() == arena.getY() + 5) world.setBlockState(pos, Blocks.GLASS.getDefaultState());
        }
        world.setBlockState(arena.add(2, 1, 0), Blocks.COAL_BLOCK.getDefaultState());
        BlockApiary apiary = ApiaryContent.apiary(ApiaryTier.ONE);
        world.setBlockState(naturalPos, apiary.getDefaultState());
        apiary.onBlockPlacedBy(world, naturalPos, apiary.getDefaultState(), player, ItemStack.EMPTY);
        EntityResourcefulBee nativeFlight = bee(world);
        nativeFlight.setPosition(arena.getX() + .5, arena.getY() + 1.5, arena.getZ() + .5);
        nativeFlight.setNoAI(false);
        naturalBee = nativeFlight.getUniqueID();
        require(!nativeFlight.hasNectar() && nativeFlight.getHivePos() == null && world.spawnEntity(nativeFlight), "Could not spawn natural apiary bee");
        FMLLog.log.info("[coal smoke] Verified 4 apiary recipes, both halves, tier capacities/timing/output, automation, lock, blocked exit and portable data");
    }

    private static void verifyTiers(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        ItemStack combBlock = FFDItems.effectiveStack(FFDItems.HONEYCOMB_BLOCK);
        ItemStack middle = new ItemStack(Items.NETHER_STAR);
        ItemStack previous = new ItemStack(PortContent.nest(NestMaterial.BIRCH, HiveTier.FOUR));
        int[] waits = {480, 420, 360, 300};
        for (ApiaryTier tier : ApiaryTier.values()) {
            boolean first = tier == ApiaryTier.ONE;
            BlockApiary base = ApiaryContent.apiary(tier);
            ItemStack result = new ItemStack(base);
            NestProgressionChecks.craft(world, "apiary/" + tier.number(), result,
                    combBlock, previous, combBlock, previous, middle, previous, combBlock, previous, combBlock);
            previous = result;
            world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
            world.setBlockState(pos.up(), Blocks.STONE.getDefaultState());
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(base));
            require(use(world, player, pos.down()) != EnumActionResult.SUCCESS && world.isAirBlock(pos), "Apiary overwrote a solid roof target");
            world.setBlockToAir(pos.up());
            TileApiary tile = place(world, player, pos, tier, !first);
            require(tile.tier() == tier && tile.items().getSlots() == 28
                    && tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.DOWN) == first,
                    "Incorrect apiary tier or automation registration");
            EntityBee vanilla = (EntityBee) EntityList.createEntityByIDFromName(new net.minecraft.util.ResourceLocation("farmers_future_delight:bee"), world);
            require(vanilla != null && !tile.tryEnter(vanilla) && vanilla.isEntityAlive(), "Apiary admitted a native FFD bee");
            require(tile.items().insertItem(1, combBlock, false) == combBlock, "Inserted into an output slot");
            ItemStack upgrade = new ItemStack(ApiaryContent.POLLEN_UPGRADE, 2);
            require(tile.items().insertItem(0, upgrade, false).getCount() == 1 && tile.items().getStackInSlot(0).getCount() == 1,
                    "Pollen upgrade not limited to one per slot");
            if (first) tile.items().extractItem(0, 1, false);
            EntityResourcefulBee forage = bee(world);
            forage.setHasNectar(true);
            forage.setGrowingAge(-12345);
            UUID id = forage.getUniqueID();
            require(tile.tryEnter(forage) && forage.isDead, "Could not store the bee");
            if (first) {
                for (int i = 1; i < tier.capacity(); i++) {
                    EntityResourcefulBee extra = bee(world);
                    require(tile.tryEnter(extra) && tile.toggle(extra.getUniqueID()), "Incorrect tier-one apiary capacity or lock");
                }
                EntityResourcefulBee refused = bee(world);
                require(!tile.tryEnter(refused) && !refused.isDead, "Overfilled the apiary");
            }
            require(tile.bees().get(0).ticksLeft() == waits[tier.ordinal()], "Wrong nectar residence time for " + tier);
            tick(tile, waits[tier.ordinal()] - 1);
            require(tile.bees().get(0).ticksLeft() == 1 && tile.items().getStackInSlot(1).isEmpty(), "Bee delivered too early");
            if (first) {
                require(tile.toggle(id), "Failed to lock the occupant");
                tick(tile, 1);
                require(tile.bees().get(0).locked() && tile.items().getStackInSlot(1).isEmpty(), "Locked bee exited");
                NBTTagCompound snapshot = tile.writeToNBT(new NBTTagCompound());
                require(player.interactionManager.tryHarvestBlock(pos.up()), "Upper half could not be harvested");
                require(world.isAirBlock(pos.up()) && world.isAirBlock(pos), "Breaking roof left the base or roof behind");
                List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(2),
                        item -> !item.isDead && item.getItem().getItem() == Item.getItemFromBlock(base));
                require(drops.size() == 1 && drops.get(0).getItem().hasTagCompound(), "Roof break did not drop exactly one loaded apiary");
                ItemStack portable = drops.get(0).getItem().copy();
                drops.get(0).setDead();
                player.setHeldItem(EnumHand.MAIN_HAND, portable);
                require(use(world, player, pos.down()) == EnumActionResult.SUCCESS, "Could not re-place a loaded apiary");
                tile = tile(world, pos);
                require(tile.writeToNBT(new NBTTagCompound()).getTag("Bees").equals(snapshot.getTag("Bees")), "Apiary item lost bees or lock/tick state");
                require(tile.toggle(id) && !tile.bees().get(0).locked(), "Failed to unlock an occupant after placing");
                blockEntrance(world, pos, true);
                tick(tile, 1);
                require(tile.bees().size() == tier.capacity() && tile.items().getStackInSlot(1).isEmpty(), "Blocked apiary exit did not keep bees");
                blockEntrance(world, pos, false);
            }
            long time = world.getWorldTime();
            try {
                world.setWorldTime(18000);
                tick(tile, 1);
            } finally { world.setWorldTime(time); }
            ItemStack output = tile.items().getStackInSlot(1);
            Item expected = tier.outputsBlock() ? Item.getItemFromBlock(PortContent.coalCombBlock()) : PortContent.coalComb();
            require(output.getItem() == expected && output.getCount() == tier.quantity(), "Wrong apiary output for " + tier + ": " + output);
            Entity released = world.getEntityFromUuid(id);
            require(released instanceof EntityResourcefulBee && !((EntityResourcefulBee) released).hasNectar()
                    && pos.equals(((EntityResourcefulBee) released).getHivePos()), "Apiary release lost the bee UUID/home or kept its nectar");
            released.setDead();
            for (EntityResourcefulBee other : world.getEntitiesWithinAABB(EntityResourcefulBee.class, new AxisAlignedBB(pos).grow(3))) other.setDead();
            // Break the base, which must also clear the roof; no extra entity drops from the roof.
            world.destroyBlock(pos, false);
            require(world.isAirBlock(pos.up()), "Breaking apiary base left the roof behind");
        }
    }

    private static TileApiary place(WorldServer world, EntityPlayerMP player, BlockPos pos, ApiaryTier tier, boolean reverse) {
        BlockApiary base = ApiaryContent.apiary(tier);
        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(base));
        player.setSneaking(reverse);
        EnumFacing expected = reverse ? player.getHorizontalFacing() : player.getHorizontalFacing().getOpposite();
        require(use(world, player, pos.down()) == EnumActionResult.SUCCESS, "Apiary placement failed");
        player.setSneaking(false);
        IBlockState state = world.getBlockState(pos);
        IBlockState roof = world.getBlockState(pos.up());
        require(state.getBlock() == base && state.getValue(BlockApiary.FACING) == expected
                && roof.getBlock() == BeeHouseContent.ROOF && roof.getValue(BlockBeeHouseTop.FACING) == expected,
                "Apiary placement did not create an aligned roof");
        Vec3d roofPoint = new Vec3d(pos.getX() + .5, pos.getY() + 2, pos.getZ() + .5);
        RayTraceResult hit = roof.getBlock().collisionRayTrace(roof, world, pos.up(), roofPoint, roofPoint.addVector(0, -1, 0));
        require(hit != null && Math.abs(hit.hitVec.y - pos.getY() - 1.5) < .01
                && roof.getBlock().getPickBlock(roof, hit, world, pos.up(), player).getItem() == Item.getItemFromBlock(base),
                "Roof hit shape or pick block did not use the original house");
        return tile(world, pos);
    }

    private static EnumActionResult use(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        return player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(), EnumHand.MAIN_HAND,
                pos, EnumFacing.UP, .5F, 1F, .5F);
    }

    private static void tick(TileApiary tile, int ticks) { for (int i = 0; i < ticks; i++) tile.update(); }
    private static void blockEntrance(WorldServer world, BlockPos pos, boolean block) {
        BlockPos front = pos.offset(world.getBlockState(pos).getValue(BlockApiary.FACING));
        if (block) world.setBlockState(front, Blocks.GLASS.getDefaultState());
        else world.setBlockToAir(front);
    }
    private static TileApiary tile(WorldServer world, BlockPos pos) { return (TileApiary) world.getTileEntity(pos); }
    private static EntityResourcefulBee bee(WorldServer world) {
        return (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
    }

    static void models(Minecraft client) {
        ModelManager manager = client.getRenderItem().getItemModelMesher().getModelManager();
        for (ApiaryTier tier : ApiaryTier.values()) {
            Block block = ApiaryContent.apiary(tier);
            require(manager.getModel(new ModelResourceLocation(block.getRegistryName(), "inventory")) != manager.getMissingModel(), "Apiary item missing");
            for (IBlockState face : block.getBlockState().getValidStates()) require(client.getBlockRendererDispatcher().getModelForState(face)
                    != manager.getMissingModel(), "Apiary facing model missing: " + face);
        }
    }

    void tick(WorldServer world, EntityPlayerMP player, boolean available) {
        if (!naturalDone && tile(world, naturalPos) != null && tile(world, naturalPos).items().getStackInSlot(1).getCount() >= 8) {
            Entity released = world.getEntityFromUuid(naturalBee);
            require(released instanceof EntityResourcefulBee && !((EntityResourcefulBee) released).hasNectar()
                    && tile(world, naturalPos).items().getStackInSlot(1).getItem() == PortContent.coalComb(), "Natural apiary produced the wrong output");
            naturalDone = true;
            released.setDead();
            FMLLog.log.info("[coal smoke] Verified natural coal pollination, discovery of an apiary, and eight coal combs");
        }
        if (guiDone || !available) return;
        if (!guiOpened) {
            ItemStack held = player.getHeldItemMainhand();
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            use(world, player, guiPos.up()); // Forge returns PASS after activation when the held stack is empty.
            require(player.openContainer instanceof ContainerApiary && ((ContainerApiary) player.openContainer).tile() == tile(world, guiPos),
                    "Apiary roof did not open the lower tile's menu");
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            guiOpened = true;
        } else if (lockedOnClient) {
            require(tile(world, guiPos).bees().get(0).locked(), "Client lock was not applied on the server");
            player.closeScreen();
            guiDone = true;
            FMLLog.log.info("[coal smoke] Verified apiary inventory, occupant timer and client lock packet from roof GUI");
        }
    }

    void clientTick(Minecraft client) {
        if (!(client.currentScreen instanceof GuiApiary) || !(client.player.openContainer instanceof ContainerApiary)) return;
        ContainerApiary menu = (ContainerApiary) client.player.openContainer;
        TileApiary tile = menu.tile();
        if (tile.bees().isEmpty()) return;
        require(guiBee.equals(tile.bees().get(0).id()) && "Apiary GUI Bee".equals(tile.bees().get(0).name().getUnformattedText()), "Apiary GUI has wrong occupant");
        if (!requestedLock && tile.bees().get(0).ticks() > 0) {
            requestedLock = true;
            PortNetwork.toggleApiaryBee(menu.windowId, guiBee);
        } else if (requestedLock && tile.bees().get(0).locked()) lockedOnClient = true;
    }

    boolean isGuiComplete() { return guiDone; }

    boolean isComplete() { return naturalDone && guiDone; }
}
