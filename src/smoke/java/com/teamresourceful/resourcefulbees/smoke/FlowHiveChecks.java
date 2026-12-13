package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.beehouse.ApiaryOccupant;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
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
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.block.BlockBeehive;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.util.List;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.registry.FlowHiveContent.FLOW_HIVE;
import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class FlowHiveChecks {
    private static final Fluid HONEY = HoneyContent.fromUpstream(PortContent.id("honey_fluid_source"));
    private static final Fluid RAINBOW = HoneyContent.fromUpstream(PortContent.id("rainbow_honey_fluid_source"));
    private final BlockPos naturalPos;
    private final UUID naturalBee;
    private final NativeEntryTrial nativeEntry;
    private boolean naturalDone;

    FlowHiveChecks(WorldServer world, EntityPlayerMP player, BlockPos pos, BlockPos arena) {
        GameType game = player.interactionManager.getGameType();
        ItemStack held = player.getHeldItemMainhand();
        player.setGameType(GameType.SURVIVAL);
        try { verify(world, player, pos); }
        finally { player.setHeldItem(EnumHand.MAIN_HAND, held); player.setGameType(game); }
        naturalPos = arena.add(-2, 1, 0);
        for (BlockPos block : BlockPos.getAllInBox(arena.add(-4, 0, -3), arena.add(4, 5, 3))) {
            if (Math.abs(block.getX() - arena.getX()) == 4 || Math.abs(block.getZ() - arena.getZ()) == 3
                    || block.getY() == arena.getY() || block.getY() == arena.getY() + 5) world.setBlockState(block, Blocks.GLASS.getDefaultState());
        }
        world.setBlockState(arena.add(2, 1, 0), Blocks.COAL_BLOCK.getDefaultState());
        IBlockState state = FLOW_HIVE.getDefaultState().withProperty(BeeHousePart.FACING, EnumFacing.EAST);
        world.setBlockState(naturalPos, state);
        FLOW_HIVE.onBlockPlacedBy(world, naturalPos, state, player, ItemStack.EMPTY);
        EntityResourcefulBee bee = bee(world, "coal_bee");
        bee.setPosition(arena.getX() + .5, arena.getY() + 1.5, arena.getZ() + .5);
        naturalBee = bee.getUniqueID();
        require(bee.getHivePos() == null && !bee.hasNectar() && world.spawnEntity(bee), "Could not start natural flow hive trial");
        // Stay out of range of the Coal Bee's hive search while keeping the fixtures in ticking chunks.
        nativeEntry = new NativeEntryTrial(world, arena.up(28));
    }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        require(models.getModel(new ModelResourceLocation(FLOW_HIVE.getRegistryName(), "inventory")) != models.getMissingModel(), "Flow hive item model missing");
        for (IBlockState state : FLOW_HIVE.getBlockState().getValidStates()) {
            require(client.getBlockRendererDispatcher().getModelForState(state) != models.getMissingModel(), "Flow hive facing model missing");
        }
    }

    private static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        require(FlowHiveRecipes.all().size() == 4 && HONEY != null && RAINBOW != null, "Flow hive recipes or fluids missing");
        require(FlowHiveRecipes.output(PortContent.COAL_BEE).getFluid() == HONEY
                && FlowHiveRecipes.output(PortContent.id("rgbee_bee")).getFluid() == RAINBOW, "Flow hive mapped the wrong output fluid");
        ItemStack wax = new ItemStack(WaxContent.wax());
        ItemStack bottle = FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE);
        ItemStack tierTwo = new ItemStack(PortContent.nest(NestMaterial.OAK, HiveTier.TWO));
        NestProgressionChecks.craft(world, "flow_hive", new ItemStack(FLOW_HIVE), wax, bottle, wax, bottle, tierTwo, bottle, wax, bottle, wax);
        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(FLOW_HIVE));
        require(player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(), EnumHand.MAIN_HAND,
                pos.down(), EnumFacing.UP, .5F, 1F, .5F) == EnumActionResult.SUCCESS
                && world.getBlockState(pos.up()).getBlock() == BeeHouseContent.ROOF, "Flow hive failed to place its two halves");
        TileFlowHive tile = tile(world, pos);
        require(!tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.DOWN)
                && tile.tank().fill(new FluidStack(HONEY, 250), true) == 0
                && tile.tank().getTankProperties()[0].getCapacity() == 32000, "Flow hive tank has incorrect capacity or exposes input/automation");
        UUID[] ids = new UUID[TileFlowHive.BEE_CAPACITY];
        for (int i = 0; i < ids.length; i++) ids[i] = store(tile, world, "coal_bee");
        require(!tile.tryEnter(bee(world, "coal_bee")) && !tile.canEnter(), "Flow hive admitted a seventh bee");
        BlockPos exit = pos.offset(world.getBlockState(pos).getValue(BeeHousePart.FACING));
        world.setBlockState(exit, Blocks.STONE.getDefaultState());
        advance(tile, 299);
        require(amount(tile) == 0 && tile.bees().get(0).ticksLeft() == 1, "Incorrect flow hive residence time");
        advance(tile, 1);
        require(amount(tile) == 0 && tile.bees().size() == 6, "Blocked flow hive produced nectar");
        NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
        TileFlowHive restored = new TileFlowHive();
        restored.readFromNBT(saved);
        world.setTileEntity(pos, restored);
        tile = restored;
        require(tile.bees().get(0).ticksLeft() == 0 && ids[0].equals(tile.bees().get(0).id()), "Flow hive lost the occupant/timer on NBT reconstruction");
        world.setBlockToAir(exit);
        advance(tile, 1);
        require(tile.bees().isEmpty() && amount(tile) == 1500 && fluid(tile).getFluid() == HONEY, "Six bees did not produce 1500 mB honey");
        for (UUID id : ids) discard(world, id);
        // The bundled Courier Bee has no Flow Hive recipe. Leave room for a false-positive output.
        require(FlowHiveRecipes.output(PortContent.id("courier_bee")) == null, "Courier Bee unexpectedly matches a flow hive recipe");
        verifyReleaseWithoutOutput(tile, world, "courier_bee", "no matching recipe");
        UUID rainbow = store(tile, world, "rgbee_bee");
        advance(tile, 300);
        require(amount(tile) == 1500 && tile.bees().isEmpty() && fluid(tile).getFluid() == HONEY, "Flow hive mixed two fluid types or stalled its bee");
        discard(world, rainbow);
        require(activate(world, player, pos, new ItemStack(Items.BUCKET)) && amount(tile) == 500
                && player.getHeldItemMainhand().getItem() == HoneyContent.variants().get(0).bucket(), "Bucket could not drain 1000 mB from flow hive");
        require(activate(world, player, pos, new ItemStack(Items.GLASS_BOTTLE)) && amount(tile) == 250
                && player.getHeldItemMainhand().getItem() == bottle.getItem(), "Bottle could not drain 250 mB from flow hive");
        require(!activate(world, player, pos, bottle.copy()) && amount(tile) == 250, "Flow hive accepted a full honey bottle");
        tile.tank().drain(250, true);
        rainbow = store(tile, world, "rgbee_bee");
        advance(tile, 300);
        require(amount(tile) == 250 && fluid(tile).getFluid() == RAINBOW, "Empty tank did not accept Rainbow Honey");
        discard(world, rainbow);
        saved = tile.writeToNBT(new NBTTagCompound());
        saved.getCompoundTag("Nectar").setInteger("Amount", 31950);
        tile.readFromNBT(saved);
        rainbow = store(tile, world, "rgbee_bee");
        advance(tile, 300);
        require(amount(tile) == 32000 && fluid(tile).getFluid() == RAINBOW && tile.bees().isEmpty(),
                "Flow hive overfilled or blocked release at the tank limit");
        discard(world, rainbow);
        // Same bee and output fluid as the partial fill above, but this delivery starts with no room.
        verifyReleaseWithoutOutput(tile, world, "rgbee_bee", "already full");
        store(tile, world, "coal_bee");
        require(player.interactionManager.tryHarvestBlock(pos.up()) && world.isAirBlock(pos) && world.isAirBlock(pos.up()), "Flow hive roof left an orphan block");
        List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(2),
                item -> !item.isDead && item.getItem().getItem() == Item.getItemFromBlock(FLOW_HIVE));
        require(drops.size() == 1 && !drops.get(0).getItem().hasTagCompound(), "Flow hive drop copied tank contents or occupants");
        drops.get(0).setDead();
        FMLLog.log.info("[coal smoke] Verified flow hive recipe, six occupants, 300-tick release, NBT, two fluids, bucket/bottle, tank limits and empty harvest");
    }

    private static void verifyReleaseWithoutOutput(TileFlowHive tile, WorldServer world, String species, String scenario) {
        FluidStack before = fluid(tile).copy();
        UUID id = store(tile, world, species);
        NBTTagCompound storedBee = tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND)
                .getCompoundTagAt(0).getCompoundTag("EntityData");
        require(storedBee.getBoolean("HasNectar") && id.equals(storedBee.getUniqueId("UUID")),
                scenario + ": did not store the fixture bee with nectar");
        advance(tile, 299);
        require(tile.bees().size() == 1 && id.equals(tile.bees().get(0).id()) && tile.bees().get(0).ticksLeft() == 1
                        && world.getEntityFromUuid(id) == null && before.isFluidStackIdentical(fluid(tile)),
                scenario + ": occupant released early or tank changed before release");
        advance(tile, 1);
        Entity released = world.getEntityFromUuid(id);
        require(released instanceof EntityResourcefulBee && released.isEntityAlive() && PortContent.id(species).equals(EntityList.getKey(released))
                        && tile.bees().isEmpty(), scenario + ": expected the same bee back in the world and the occupant removed");
        require(!((EntityResourcefulBee) released).hasNectar(), scenario + ": released bee kept its nectar");
        require(before.isFluidStackIdentical(fluid(tile)), scenario + ": release changed a tank that should not accept output");
        released.setDead();
        FMLLog.log.info("[flow hive parity] PASS: {} ({}, {} mB) - released same bee, cleared nectar, tank unchanged",
                scenario, species, before.amount);
    }

    void tick(WorldServer world) {
        nativeEntry.tick(world);
        if (naturalDone || amount(tile(world, naturalPos)) == 0) return;
        Entity bee = world.getEntityFromUuid(naturalBee);
        require(bee instanceof EntityResourcefulBee && !((EntityResourcefulBee) bee).hasNectar()
                && amount(tile(world, naturalPos)) == 250 && fluid(tile(world, naturalPos)).getFluid() == HONEY,
                "Flow hive did not produce 250 mB from a naturally pollinated Coal Bee");
        bee.setDead();
        naturalDone = true;
        FMLLog.log.info("[coal smoke] Verified natural coal pollination, flow hive discovery and 250 mB honey without injected nectar");
    }

    boolean isComplete() { return naturalDone && nativeEntry.done; }

    /** World tick only: set the bee's destination/nectar, not its entry, delivery or release. */
    private static final class NativeEntryTrial {
        private static final EnumFacing FACE = EnumFacing.NORTH;
        private final TileFlowHive hive;
        private final TileApiary apiary;
        private final TileEntityBeehive ffdHive;
        private final EntityBee original, apiaryBee, ffdBee;
        private final long start;
        private long enteredAt;
        private int firstStoredTicks;
        private boolean done;

        NativeEntryTrial(WorldServer world, BlockPos pos) {
            placeHouse(world, pos, FLOW_HIVE);
            hive = tile(world, pos);
            BlockPos apiaryPos = pos.west(6);
            placeHouse(world, apiaryPos, ApiaryContent.apiary(ApiaryTier.ONE));
            apiary = (TileApiary) world.getTileEntity(apiaryPos);
            BlockPos ffdPos = pos.east(6);
            world.setBlockState(ffdPos, FFDBlocks.BEEHIVE.getDefaultState().withProperty(BlockBeehive.FACING, FACE));
            ffdHive = (TileEntityBeehive) world.getTileEntity(ffdPos);
            require(hive != null && hive.bees().isEmpty() && amount(hive) == 0 && apiary != null
                    && apiary.bees().isEmpty() && ffdHive != null && ffdHive.isEmpty(), "Native entry fixtures not empty/placed");
            original = spawnAssigned(world, pos);
            apiaryBee = spawnAssigned(world, apiaryPos);
            ffdBee = spawnAssigned(world, ffdPos);
            start = world.getTotalWorldTime();
        }

        void tick(WorldServer world) {
            if (done) return;
            long tick = world.getTotalWorldTime() - start;
            if (tick == 10) {
                require(apiaryBee.ticksExisted > 0 && apiaryBee.isEntityAlive() && apiary.bees().isEmpty(),
                        "Apiary admitted a native bee via the assigned AI entry");
                require(ffdBee.isDead && ffdHive.getOccupantCount() == 1, "FFD hive lost its native entry");
                apiaryBee.setDead();
                FMLLog.log.info("[flow hive parity] PASS: assigned native bee excluded from Apiary; FFD hive still admitted its own bee");
            }
            UUID id = original.getUniqueID();
            if (enteredAt == 0) {
                require(amount(hive) == 0, "Native flow hive produced honey before entry was observed");
                if (hive.bees().isEmpty()) {
                    require(tick < 20, "Assigned native FFD bee never entered Flow Hive (target=" + original.getHivePos() + ")");
                    return;
                }
                require(tick > 0 && hive.bees().size() == 1 && original.isDead, "Native entry did not store and remove the bee");
                ApiaryOccupant saved = hive.bees().get(0);
                NBTTagCompound snapshot = hive.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND)
                        .getCompoundTagAt(0).getCompoundTag("EntityData");
                require(id.equals(saved.id()) && FFDEntities.BEE_ID.toString().equals(snapshot.getString("id"))
                        && snapshot.getBoolean("HasNectar") && saved.ticks() + saved.ticksLeft() == 300,
                        "Native occupant has wrong ID, nectar or residence time");
                enteredAt = tick;
                firstStoredTicks = saved.ticks();
            }
            Entity found = world.getEntityFromUuid(id);
            long inHive = tick - enteredAt + firstStoredTicks;
            if (inHive < 300) {
                require(hive.bees().size() == 1 && id.equals(hive.bees().get(0).id()) && hive.bees().get(0).ticksLeft() == 300 - inHive
                        && (found == null || tick == enteredAt && found == original && original.isDead) && amount(hive) == 0,
                        "Native bee lost residence or produced honey before tick 300 (" + inHive + ")");
                return;
            }
            require(inHive == 300 && found != null && found.getClass() == EntityBee.class && found != original && found.isEntityAlive()
                    && id.equals(found.getUniqueID()) && FFDEntities.BEE_ID.equals(EntityList.getKey(found)) && hive.bees().isEmpty(),
                    "Expected the same native bee to be reconstructed at tick 300 and removed from storage");
            EntityBee released = (EntityBee) found;
            require(!released.hasNectar() && hive.getPos().equals(released.getHivePos()) && released.posZ < hive.getPos().getZ()
                    && amount(hive) == 250 && fluid(hive).getFluid() == HONEY, "Incorrect native exit, nectar or honey");
            released.setDead();
            done = true;
            FMLLog.log.info("[flow hive parity] PASS: assigned {} {} entered at tick {} (stored ticks={}), released at tick {} with same UUID, no nectar and 250 mB honey",
                    FFDEntities.BEE_ID, id, enteredAt, firstStoredTicks, tick);
        }

        private static void placeHouse(WorldServer world, BlockPos pos, BlockBeeHouse block) {
            world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
            IBlockState state = block.getDefaultState().withProperty(BeeHousePart.FACING, FACE);
            require(world.setBlockState(pos, state), "Could not place native entry fixture " + block.getRegistryName());
            block.onBlockPlacedBy(world, pos, state, null, ItemStack.EMPTY);
        }

        private static EntityBee spawnAssigned(WorldServer world, BlockPos pos) {
            Entity entity = EntityList.createEntityByIDFromName(FFDEntities.BEE_ID, world);
            require(entity != null && entity.getClass() == EntityBee.class, "Missing native FFD bee");
            EntityBee bee = (EntityBee) entity;
            BlockPos exit = pos.offset(FACE);
            world.setBlockState(exit.down(), Blocks.STONE.getDefaultState());
            world.setBlockToAir(exit);
            bee.setPosition(exit.getX() + .5, exit.getY() + .3, exit.getZ() + .5);
            bee.setHivePos(pos);
            bee.setHasNectar(true);
            require(!bee.isAIDisabled() && world.spawnEntity(bee), "Could not spawn AI-enabled native bee for " + pos);
            return bee;
        }
    }

    private static EntityResourcefulBee bee(WorldServer world, String id) {
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id(id), world);
        require(bee != null, "Missing bee " + id);
        return bee;
    }

    private static UUID store(TileFlowHive tile, WorldServer world, String id) {
        EntityResourcefulBee bee = bee(world, id);
        bee.setHasNectar(true);
        require(tile.tryEnter(bee), "Flow hive refused " + id);
        return bee.getUniqueID();
    }

    private static void discard(WorldServer world, UUID id) {
        Entity released = world.getEntityFromUuid(id);
        require(released != null, "Missing released bee " + id);
        released.setDead();
    }

    private static boolean activate(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack stack) {
        player.setHeldItem(EnumHand.MAIN_HAND, stack);
        return FLOW_HIVE.onBlockActivated(world, pos, world.getBlockState(pos), player, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, .5F, .5F);
    }

    private static void advance(TileFlowHive hive, int ticks) { for (int i = 0; i < ticks; i++) hive.update(); }
    private static TileFlowHive tile(WorldServer world, BlockPos pos) { return (TileFlowHive) world.getTileEntity(pos); }
    private static FluidStack fluid(TileFlowHive hive) { return hive.tank().getTankProperties()[0].getContents(); }
    private static int amount(TileFlowHive hive) {
        FluidStack contents = hive == null ? null : fluid(hive);
        return contents == null ? 0 : contents.amount;
    }
}
