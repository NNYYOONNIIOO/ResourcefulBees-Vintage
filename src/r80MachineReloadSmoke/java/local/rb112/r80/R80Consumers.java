package local.rb112.r80;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.entity.EntityThrownPollen;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.items.IItemHandler;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.UUID;

import static local.rb112.r80.R80Probe.require;

/** Real tiles/occupants and projectile. The coordinator observes, never advances their ticks. */
final class R80Consumers {
    static final ResourceLocation NATIVE = new ResourceLocation("farmers_future_delight:bee");
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees:coal_bee");
    private static final ResourceLocation REDSTONE = new ResourceLocation("resourcefulbees:redstone_bee");
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees:honey_fluid_source");
    private static final int SOLID_MB = 100, GENERATOR_MB = 29;
    private final WorldServer world;
    private final TileSolidificationChamber solid;
    private final TileHoneyGenerator generator;
    private final TileBreeder breeder;
    private final TileFlowHive flow;
    private final TileResourcefulNest hive;
    private final TileApiary apiary;
    private final Resident flowBee, hiveBee, apiaryBee;
    private final BlockPos target;
    private final EntityThrowable projectile;
    private final ItemStack[] parents;
    private final boolean pollenBound;
    private int impacts, impactAge;
    private boolean targetHit;

    R80Consumers(WorldServer world, BlockPos site, boolean masked, ItemStack oldPollen) {
        this.world = world;
        // Cells (>=4 blocks apart) have free exits, no neighbor energy sinks and no shared storage.
        solid = place(site.add(-12, 0, 0), SolidificationContent.CHAMBER, TileSolidificationChamber.class);
        generator = place(site.add(-8, 0, 0), GeneratorContent.GENERATOR, TileHoneyGenerator.class);
        breeder = place(site.add(-4, 0, 0), BreederContent.BREEDER, TileBreeder.class);
        flow = place(site, FlowHiveContent.FLOW_HIVE, TileFlowHive.class);
        hive = place(site.add(4, 0, 0), PortContent.nest(NestMaterial.OAK, HiveTier.ONE), TileResourcefulNest.class);
        apiary = place(site.add(8, 0, 0), ApiaryContent.apiary(ApiaryTier.ONE), TileApiary.class);
        target = site.add(12, 0, 0);
        Fluid fluid = masked ? FluidRegistry.LAVA : FluidRegistry.WATER;
        fill(solid, fluid, SOLID_MB);
        fill(generator, fluid, GENERATOR_MB);
        require(solid.output().getStackInSlot(0).isEmpty() && generator.energy().getEnergyStored() == 0,
                "machine did not start empty");
        ItemBeeJar jar = BeeContainers.jar();
        parents = new ItemStack[]{jar.displayJar(NATIVE, LegacyColor.solid(0xedc343)),
                jar.displayJar(COAL, LegacyColor.solid(0xedc343))};
        ItemStack[] inputs = {parents[0], new ItemStack(masked ? Items.REDSTONE : Items.PAPER, 2), parents[1],
                new ItemStack(Items.FLINT), new ItemStack(Items.PRISMARINE_SHARD)};
        require(output(breeder.items(), TileBreeder.OUTPUT_START).isEmpty(), "breeder was not empty");
        for (int i = 0; i < inputs.length; i++) {
            require(breeder.items().insertItem(TileBreeder.start(0) + i, inputs[i].copy(), false).isEmpty(), "breeder input rejected " + i);
        }

        require(flow.tank().getTankProperties()[0].getContents() == null, "flow tank was not empty");
        flowBee = admit(flow, masked ? COAL : NATIVE);
        hiveBee = admit(hive, masked ? REDSTONE : COAL);
        require(output(apiary.items(), 1).isEmpty(), "apiary was not empty");
        apiaryBee = admit(apiary, masked ? REDSTONE : COAL);

        require(oldPollen.getItem() == ApiaryContent.POLLEN, "lost original pollen item");
        pollenBound = ItemPollen.recipe(oldPollen) != null;
        for (int y = 0; y <= 4; y++) empty(target.up(y));
        require(world.getEntitiesWithinAABB(Entity.class, new AxisAlignedBB(target).expand(0, 4, 0),
                entity -> entity.canBeCollidedWith()).isEmpty(), "occupied pollen column");
        require(world.setBlockState(target, Blocks.STONE.getDefaultState()), "could not place pollen target");
        EntityThrownPollen shot = new EntityThrownPollen(world);
        shot.setPollen(oldPollen);
        projectile = shot;
        projectile.setPosition(target.getX() + .5, target.getY() + 3.5, target.getZ() + .5);
        projectile.shoot(0, -1, 0, .8F, 0F);
        require(world.spawnEntity(projectile), "could not spawn native thrown pollen");
    }

    void impact(ProjectileImpactEvent.Throwable event) {
        if (event.getThrowable() != projectile) return;
        RayTraceResult hit = event.getRayTraceResult();
        impacts++;
        impactAge = projectile.ticksExisted;
        targetHit = hit.typeOfHit == RayTraceResult.Type.BLOCK && hit.sideHit == EnumFacing.UP
                && target.equals(hit.getBlockPos()) && world.getBlockState(target).getBlock() == Blocks.STONE;
    }

    JsonObject measure() {
        for (TileEntity tile : new TileEntity[]{solid, generator, breeder, flow, hive, apiary}) {
            require(world.getTileEntity(tile.getPos()) == tile && !tile.isInvalid(), "lost live tile " + tile.getPos());
        }
        JsonObject result = new JsonObject();
        result.add("solidification", tuple(item(solid.output().getStackInSlot(0)), solid.tank().getFluidAmount()));
        result.add("generation", tuple(generator.energy().getEnergyStored(), generator.tank().getFluidAmount()));
        int slot = TileBreeder.start(0);
        require(ItemStack.areItemStacksEqual(breeder.items().getStackInSlot(slot), parents[0])
                && ItemStack.areItemStacksEqual(breeder.items().getStackInSlot(slot + 2), parents[1]), "breeder parents changed");
        ItemStack child = output(breeder.items(), TileBreeder.OUTPUT_START);
        ResourceLocation species = ItemBeeJar.species(child);
        result.add("breeding", tuple(item(child), species == null ? "-" : species.toString(),
                breeder.items().getStackInSlot(slot + 1).getCount(), breeder.items().getStackInSlot(slot + 3).getCount(),
                breeder.items().getStackInSlot(slot + 4).getCount()));
        require(flow.bees().isEmpty() && apiary.bees().isEmpty(), "flow/apiary resident did not emerge");
        FluidStack contents = flow.tank().getTankProperties()[0].getContents();
        result.add("flow", tuple(contents == null ? "-" : contents.getFluid() == HoneyContent.fromUpstream(HONEY)
                        ? HONEY.toString() : FluidRegistry.getDefaultFluidName(contents.getFluid()),
                contents == null ? 0 : contents.amount, flowBee.released(world)));
        NBTTagCompound nest = hive.writeToNBT(new NBTTagCompound());
        NBTTagList combs = nest.getTagList("Honeycombs", 10);
        require(nest.getTagList("Bees", 10).hasNoTags() && combs.tagCount() <= 1, "nest did not make exactly one delivery attempt");
        result.add("hive", tuple(item(combs.hasNoTags() ? ItemStack.EMPTY : new ItemStack(combs.getCompoundTagAt(0))),
                item(output(apiary.items(), 1)), hiveBee.released(world), apiaryBee.released(world)));
        require(impacts == 1 && impactAge > 0 && impactAge <= 10 && targetHit && projectile.isDead,
                "no native pollen impact at " + target + " (count " + impacts + ", age " + impactAge + ")");
        result.add("mutation", tuple(world.getBlockState(target).getBlock().getRegistryName().toString(), pollenBound, impactAge));
        return result;
    }

    private void empty(BlockPos pos) {
        require(world.isBlockLoaded(pos, false) && world.isAirBlock(pos) && world.getTileEntity(pos) == null,
                "not unloaded-safe clear air at " + pos);
    }

    private <T extends TileEntity> T place(BlockPos pos, Block block, Class<T> type) {
        empty(pos);
        IBlockState state = block.getDefaultState();
        if (block instanceof BlockBeeHouse) empty(pos.up());
        require(block.canPlaceBlockAt(world, pos) && world.setBlockState(pos, state, 3), "could not place " + block + " at " + pos);
        if (block instanceof BlockBeeHouse) block.onBlockPlacedBy(world, pos, state, null, new ItemStack(block));
        TileEntity tile = world.getTileEntity(pos);
        require(type.isInstance(tile), "wrong native tile at " + pos + ": " + tile);
        return type.cast(tile);
    }

    private static void fill(TileEntity tile, Fluid fluid, int amount) {
        IFluidHandler input = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.UP);
        require(input != null && input.fill(new FluidStack(fluid, amount), true) == amount,
                "failed native tank input " + fluid.getName() + " into " + tile.getPos());
    }

    private EntityBee nectar(ResourceLocation species) {
        Entity bee = EntityList.createEntityByIDFromName(species, world);
        require(bee instanceof EntityBee, "not a registered real bee: " + species);
        ((EntityLiving) bee).setNoAI(true);
        bee.setNoGravity(true);
        ((EntityBee) bee).setHasNectar(true);
        return (EntityBee) bee;
    }

    private Resident admit(TileBeeHouse house, ResourceLocation species) {
        EntityBee bee = nectar(species);
        Resident resident = new Resident(bee, species);
        require(house.bees().isEmpty() && house.tryEnter(bee) && house.bees().size() == 1, "house rejected " + species);
        // Advance only the stored input clock. The next native tick must release and supply all output.
        house.bees().get(0).syncTicks(house.bees().get(0).ticksLeft());
        return resident;
    }

    private Resident admit(TileResourcefulNest nest, ResourceLocation species) {
        EntityBee bee = nectar(species);
        Resident resident = new Resident(bee, species);
        require(nest.tryEnter(bee), "nest rejected " + species);
        NBTTagCompound nbt = nest.writeToNBT(new NBTTagCompound());
        NBTTagList bees = nbt.getTagList("Bees", 10);
        require(bees.tagCount() == 1 && nbt.getTagList("Honeycombs", 10).hasNoTags(), "unexpected initial nest contents");
        NBTTagCompound stored = bees.getCompoundTagAt(0);
        stored.setInteger("TicksInHive", stored.getInteger("MinOccupationTicks") + 1);
        nest.readFromNBT(nbt);
        return resident;
    }

    private static ItemStack output(IItemHandler handler, int firstOutput) {
        ItemStack found = ItemStack.EMPTY;
        for (int i = firstOutput; i < handler.getSlots(); i++) {
            ItemStack stack = handler.getStackInSlot(i);
            if (!stack.isEmpty()) {
                require(found.isEmpty(), "extra real machine output at slot " + i);
                found = stack;
            }
        }
        return found;
    }

    static JsonArray tuple(Object... fields) {
        JsonArray row = new JsonArray();
        for (Object value : fields) {
            if (value instanceof JsonArray) row.add((JsonArray) value);
            else if (value instanceof Number) row.add((Number) value);
            else if (value instanceof Boolean) row.add((Boolean) value);
            else row.add((String) value);
        }
        return row;
    }

    private static JsonArray item(ItemStack stack) {
        return tuple(stack.isEmpty() ? "-" : stack.getItem().getRegistryName().toString(), stack.getCount());
    }

    private static final class Resident {
        final UUID id;
        final ResourceLocation type;
        Resident(Entity bee, ResourceLocation type) { this.id = bee.getUniqueID(); this.type = type; }
        String released(WorldServer world) {
            Entity emerged = world.getEntityFromUuid(id);
            require(emerged instanceof EntityBee && emerged.isEntityAlive() && !((EntityBee) emerged).hasNectar()
                    && type.equals(EntityList.getKey(emerged)), "no real nectar delivery/release for " + type + " " + id);
            return id.toString();
        }
    }
}
