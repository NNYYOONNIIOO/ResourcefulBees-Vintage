package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.GuiHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.BlockHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.ContainerHoneyGenerator;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.items.CapabilityItemHandler;

import javax.annotation.Nullable;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;

final class GeneratorChecks {
    private static final BlockHoneyGenerator BLOCK = GeneratorContent.GENERATOR;
    private final HoneyContent.Variant honey = HoneyContent.variants().get(0), rainbow = HoneyChecks.rainbow();
    private final BlockPos pos;
    private final TileHoneyGenerator tile;
    private volatile boolean initialSync, updatedSync;
    private int guiTicks;
    private boolean complete;

    GeneratorChecks(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        this.pos = pos;
        verifyCraft(world, honey, new ItemStack(Blocks.GLASS_PANE));
        verifyCraft(world, rainbow, new ItemStack(Blocks.STAINED_GLASS_PANE, 1, 8));
        verifyMachine(world, player, pos.south(10));
        tile = place(world, pos);
        tile.tank().fill(new FluidStack(honey.fluid(), 32_000), true);
        tile.energy().receiveEnergy(100_000, false);
    }

    private void verifyMachine(WorldServer world, EntityPlayerMP player, BlockPos test) {
        TileHoneyGenerator gen = place(world, test);
        require(gen.tank().getCapacity() == 64_000 && gen.energy().getMaxEnergyStored() == 100_000 && gen.transferRate() == 100,
                "Unexpected Honey Generator base capacity or RF transfer");
        require(gen.getCapability(CapabilityEnergy.ENERGY, EnumFacing.UP) == gen.energy()
                && gen.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, null) == gen.tank()
                && !gen.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.UP), "Wrong Honey Generator capabilities");
        require(gen.tank().fill(new FluidStack(FluidRegistry.WATER, 1000), true) == 0, "Generator accepted water");
        gen.tank().fill(new FluidStack(honey.fluid(), 17), true);
        for (int i = 1; i <= 3; i++) {
            gen.update();
            require(gen.tank().getFluidAmount() == 17 - i * 5 && gen.energy().getEnergyStored() == i * 125
                    && world.getBlockState(test).getValue(BlockHoneyGenerator.ACTIVE), "Wrong ordinary honey rates on tick " + i);
        }
        gen.update();
        require(gen.tank().getFluidAmount() == 2 && gen.energy().getEnergyStored() == 375
                && !world.getBlockState(test).getValue(BlockHoneyGenerator.ACTIVE), "Partial dose was used or block did not become inactive");
        gen.tank().drain(2, true);
        gen.tank().fill(new FluidStack(rainbow.fluid(), 50), true);
        gen.update();
        require(gen.tank().getFluidAmount() == 45 && gen.energy().getEnergyStored() == 500, "Wrong Rainbow fuel conversion");

        ContainerHoneyGenerator menu = new ContainerHoneyGenerator(player.inventory, gen);
        for (int i = 0; i < 4; i++) {
            ItemStack upgrade = new ItemStack(GeneratorContent.upgrade(i));
            require(upgrade.getMaxStackSize() == 16 && !menu.getSlot((i + 1) % 4).isItemValid(upgrade)
                    && menu.getSlot(i).isItemValid(upgrade), "Wrong slot or limit for upgrade " + i);
            menu.getSlot(i).putStack(upgrade);
        }
        require(gen.tank().getCapacity() == 96_000 && gen.energy().getMaxEnergyStored() == 325_000 && gen.transferRate() == 150,
                "Upgrades did not apply configured capacity and transfer bonuses");
        gen.update();
        require(gen.tank().getFluidAmount() == 27 && gen.energy().getEnergyStored() == 656,
                "Conversion upgrade did not apply source rounding and fuel penalty");
        gen.tank().fill(new FluidStack(rainbow.fluid(), 80_000 - 27), true);
        // Charge through repeated valid inserts; a capacity upgrade does not raise the per-call limit.
        while (gen.energy().getEnergyStored() < 220_000) {
            int missing = 220_000 - gen.energy().getEnergyStored();
            require(gen.energy().receiveEnergy(missing, false) > 0, "Could not seed upgraded generator battery");
        }
        require(menu.getSlot(0).isItemValid(new ItemStack(GeneratorContent.upgrade(0)))
                && menu.getSlot(1).getItemStackLimit(new ItemStack(GeneratorContent.upgrade(1))) == 16
                && gen.tank().getFluidAmount() == 80_000 && gen.energy().getEnergyStored() == 220_000,
                "Probing the upgrade slot clamped the stored fluid or energy");

        NBTTagCompound serialized = gen.writeToNBT(new NBTTagCompound());
        world.removeTileEntity(test);
        gen = (TileHoneyGenerator) TileEntity.create(world, serialized);
        require(gen != null && gen.tank().getFluidAmount() == 80_000 && gen.energy().getEnergyStored() == 220_000
                && gen.tank().getCapacity() == 96_000 && gen.transferRate() == 150, "Upgraded generator did not restore correctly from NBT");
        world.setTileEntity(test, gen);
        gen.upgrades().setStackInSlot(0, ItemStack.EMPTY);
        gen.upgrades().setStackInSlot(1, ItemStack.EMPTY);
        require(gen.tank().getFluidAmount() == 64_000 && gen.energy().getEnergyStored() == 100_000,
                "Lowering capacity did not clamp both stores");

        BlockPos neighbor = test.east();
        world.setBlockState(neighbor, BLOCK.getDefaultState());
        Sink sink = new Sink();
        world.setTileEntity(neighbor, sink);
        gen.update();
        require(sink.storage.getEnergyStored() == 0 && gen.energy().getEnergyStored() == 100_000 && gen.tank().getFluidAmount() == 64_000,
                "Generator partially pushed a rejected batch or burned fuel without battery room");
        sink.accepted = 150;
        gen.update();
        require(sink.storage.getEnergyStored() == 150 && gen.energy().getEnergyStored() == 99_850 && gen.tank().getFluidAmount() == 64_000,
                "Generator did not push 150 RF on the source-facing side");
        world.setBlockToAir(neighbor);
        world.setBlockToAir(test);
        Fluid starry = HoneyContent.fromUpstream(PortContent.id("starry_honey_fluid_source"));
        if (starry != null) {
            TileHoneyGenerator starryGenerator = place(world, test);
            require(starryGenerator.tank().fill(new FluidStack(starry, 45), true) == 45, "Generator rejected Starry honey");
            starryGenerator.update();
            require(starryGenerator.tank().getFluidAmount() == 25 && starryGenerator.energy().getEnergyStored() == 1500,
                    "Starry honey must consume 20 mB to generate 1,500 RF");
            starryGenerator.update();
            starryGenerator.update();
            require(starryGenerator.tank().getFluidAmount() == 5 && starryGenerator.energy().getEnergyStored() == 3000,
                    "Generator consumed a partial dose of Starry honey");
            world.setBlockToAir(test);
        }
        FMLLog.log.info("[coal smoke] Verified generator fuels, all four upgrade slots, exact energy transfer, blockage and upgraded NBT");
    }

    void tick(WorldServer world, EntityPlayerMP player, boolean available) {
        if (complete || !available) return;
        require(++guiTicks < 240, "Generator GUI did not receive tank and battery state (initial=" + initialSync + ")");
        if (guiTicks == 1) {
            ItemStack held = player.getHeldItemMainhand();
            try {
                player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
                player.interactionManager.processRightClickBlock(player, world, ItemStack.EMPTY, EnumHand.MAIN_HAND, pos,
                        EnumFacing.UP, 0.5F, 1F, 0.5F);
                require(player.openContainer instanceof ContainerHoneyGenerator && player.openContainer.inventorySlots.size() == 40,
                        "Generator GUI did not open with four upgrade slots");
            } finally {
                player.setHeldItem(EnumHand.MAIN_HAND, held);
            }
        }
        if (initialSync && tile.energy().getEnergyStored() == 100_000) {
            tile.energy().extractEnergy(100, false);
            tile.tank().drain(250, true);
        }
        if (updatedSync) {
            player.closeScreen();
            complete = true;
            FMLLog.log.info("[coal smoke] Verified generator tank and battery GUI update");
        }
    }

    void clientTick(Minecraft client) {
        if (updatedSync || !(client.currentScreen instanceof GuiHoneyGenerator)) return;
        if (!(client.player.openContainer instanceof ContainerHoneyGenerator)) return;
        TileHoneyGenerator gen = ((ContainerHoneyGenerator) client.player.openContainer).tile();
        if (gen.tank().getFluidAmount() == 32_000 && gen.energy().getEnergyStored() == 100_000) initialSync = true;
        if (initialSync && gen.tank().getFluidAmount() == 31_750 && gen.energy().getEnergyStored() == 99_900) updatedSync = true;
    }

    boolean isComplete() { return complete; }

    static void models(Minecraft client) {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        require(models.getModel(new ModelResourceLocation(BLOCK.getRegistryName(), "inventory")) != models.getMissingModel(), "Missing Generator item model");
        for (int i = 0; i < 4; i++) {
            Item upgrade = GeneratorContent.upgrade(i);
            require(models.getModel(new ModelResourceLocation(upgrade.getRegistryName(), "inventory")) != models.getMissingModel(), "Missing Generator upgrade model " + i);
        }
        for (EnumFacing facing : EnumFacing.HORIZONTALS) for (boolean active : new boolean[]{false, true}) {
            IBlockState state = BLOCK.getDefaultState().withProperty(BlockHoneyGenerator.FACING, facing).withProperty(BlockHoneyGenerator.ACTIVE, active);
            require(BLOCK.getStateFromMeta(BLOCK.getMetaFromState(state)) == state
                    && client.getBlockRendererDispatcher().getModelForState(state) != models.getMissingModel(), "Missing Generator variant " + state);
        }
    }

    private static void verifyCraft(WorldServer world, HoneyContent.Variant variant, ItemStack pane) {
        ItemStack iron = new ItemStack(Items.IRON_INGOT);
        craft(world, "honey_generator", new ItemStack(BLOCK), iron, new ItemStack(Blocks.IRON_BLOCK), iron, new ItemStack(Blocks.IRON_BARS), pane,
                new ItemStack(Items.REDSTONE), iron, new ItemStack(variant.bucket()), iron);
    }

    private static TileHoneyGenerator place(WorldServer world, BlockPos pos) {
        world.setBlockState(pos, BLOCK.getDefaultState());
        return (TileHoneyGenerator) world.getTileEntity(pos);
    }

    private static final class Sink extends TileEntity {
        int accepted = 149;
        final EnergyStorage storage = new EnergyStorage(1_000) {
            @Override public int receiveEnergy(int amount, boolean simulate) { return super.receiveEnergy(Math.min(accepted, amount), simulate); }
        };
        @Nullable @Override public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing side) {
            return capability == CapabilityEnergy.ENERGY && side == EnumFacing.EAST ? CapabilityEnergy.ENERGY.cast(storage) : super.getCapability(capability, side);
        }
    }
}
