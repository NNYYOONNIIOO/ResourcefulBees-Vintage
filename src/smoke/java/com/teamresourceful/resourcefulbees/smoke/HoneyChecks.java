package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.item.ItemHoneyBucket;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumAction;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidActionResult;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;

final class HoneyChecks {
    private HoneyChecks() {}

    static HoneyContent.Variant rainbow() {
        return HoneyContent.variants().stream().filter(v -> PortContent.id("rainbow_honey").equals(v.stem))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing Rainbow honey"));
    }

    static void verify(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        int expected = PortConfig.enableDevBees ? 4 : 2;
        require(HoneyContent.variants().size() == expected, "Wrong ordinary/custom honey cardinality");
        HoneyContent.Variant plain = HoneyContent.variants().get(0), rainbow = HoneyChecks.rainbow();
        GameType oldType = player.interactionManager.getGameType();
        ItemStack old = player.getHeldItemMainhand();
        int hunger = player.getFoodStats().getFoodLevel();
        float saturation = player.getFoodStats().getSaturationLevel();
        player.setGameType(GameType.SURVIVAL);
        try {
            checkCrafting(world, plain, rainbow);
            checkDrink(world, player, rainbow);
            checkBlock(world, pos, rainbow);
            checkLiquid(world, player, pos.east(2), plain, 1450, 5000, 0);
            checkLiquid(world, player, pos.east(5), rainbow, 1000, 1000, 1);
            checkBucketCapability(rainbow);
            if (PortConfig.enableDevBees) {
                HoneyContent.Variant catnip = HoneyContent.variants().stream().filter(v -> PortContent.id("catnip_honey").equals(v.stem))
                        .findFirst().orElseThrow(() -> new IllegalStateException("Catnip was not registered"));
                checkBucketCapability(catnip);
                require(catnip.definition.liquid.tint.rgb() == 0xBD5331 && HoneyContent.fromUpstream(PortContent.id("catnip_honey_fluid_source")) == catnip.fluid(),
                        "Wrong Catnip fluid identity or tint");
                HoneyContent.Variant starry = HoneyContent.variants().stream().filter(v -> PortContent.id("starry_honey").equals(v.stem))
                        .findFirst().orElseThrow(() -> new IllegalStateException("Starry was not registered"));
                checkBucketCapability(starry);
                require(starry.definition.liquid.tint.rgb() == 0xFFA500 && HoneyContent.fromUpstream(PortContent.id("starry_honey_fluid_source")) == starry.fluid(),
                        "Wrong Starry fluid identity or tint");
                player.removePotionEffect(MobEffects.GLOWING);
                player.getFoodStats().setFoodLevel(1);
                player.getFoodStats().setFoodSaturationLevel(0F);
                ItemStack filled = new ItemStack(starry.bottle());
                ItemStack result = starry.bottle().onItemUseFinish(filled, world, player);
                PotionEffect effect = player.getActivePotionEffect(MobEffects.GLOWING);
                require(result.isEmpty() && player.getFoodStats().getFoodLevel() == 20 && player.getFoodStats().getSaturationLevel() == 20F
                        && effect != null && effect.getDuration() == 2400 && effect.getAmplifier() == 0, "Wrong Starry Honey drink results");
            }
            ResourceLocation strength = new ResourceLocation("minecraft", "strength");
            require(rainbow.definition.liquid.beeconCosts.size() == 6
                    && rainbow.definition.liquid.beeconCosts.stream().anyMatch(pair -> strength.equals(pair.effect) && pair.drainAmount == 87F),
                    "Rainbow fuel effect cost catalog was not retained");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
            player.setGameType(oldType);
            player.getFoodStats().setFoodLevel(hunger);
            player.getFoodStats().setFoodSaturationLevel(saturation);
            player.removePotionEffect(MobEffects.GLOWING);
        }
        FMLLog.log.info("[coal smoke] Verified Rainbow bottle and block, honey fluid variants, bucket placement/recovery and tank transfer");
    }

    private static void checkCrafting(WorldServer world, HoneyContent.Variant plain, HoneyContent.Variant rainbow) {
        ItemStack bottle = FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE);
        ItemStack empty = new ItemStack(Items.GLASS_BOTTLE);
        ItemStack custom = new ItemStack(rainbow.bottle());
        craft(world, "honey_bucket", new ItemStack(plain.bucket()), bottle, bottle, bottle, bottle, new ItemStack(Items.BUCKET));
        craft(world, "honey_bucket_to_bottles", new ItemStack(bottle.getItem(), 4), empty, empty, empty, empty, new ItemStack(plain.bucket()));
        craft(world, "crafting/rainbow_honey_block", new ItemStack(rainbow.solidItem()), custom, custom, ItemStack.EMPTY, custom, custom);
        craft(world, "crafting/rainbow_honey_bottle", new ItemStack(rainbow.bottle(), 4), empty, empty, empty, empty, new ItemStack(rainbow.solidItem()));
        require(rainbow.bottle().getContainerItem(custom).getItem() == Items.GLASS_BOTTLE
                && plain.bucket().getContainerItem(new ItemStack(plain.bucket())).getItem() == Items.BUCKET,
                "Honey recipes did not retain container remainders");
    }

    private static void checkDrink(WorldServer world, EntityPlayerMP player, HoneyContent.Variant rainbow) {
        ItemStack drink = new ItemStack(rainbow.bottle(), 2);
        player.setHeldItem(EnumHand.MAIN_HAND, drink);
        require(rainbow.bottle().getItemUseAction(drink) == EnumAction.DRINK && rainbow.bottle().getMaxItemUseDuration(drink) == 40
                && rainbow.bottle().getItemStackLimit() == 16, "Wrong Rainbow Honey bottle drinking properties");
        player.getFoodStats().setFoodLevel(20);
        require(rainbow.bottle().onItemRightClick(world, player, EnumHand.MAIN_HAND).getType() == EnumActionResult.FAIL,
                "Custom honey can be drunk when not hungry");
        player.getFoodStats().setFoodLevel(10);
        player.getFoodStats().setFoodSaturationLevel(0F);
        require(rainbow.bottle().onItemUseFinish(drink, world, player).getCount() == 1
                && player.getFoodStats().getFoodLevel() == 13 && Math.abs(player.getFoodStats().getSaturationLevel() - 1.5F) < 0.001F,
                "Rainbow Honey did not restore 3 hunger and a 0.25 saturation modifier");
        PotionEffect glowing = player.getActivePotionEffect(MobEffects.GLOWING);
        require(glowing != null && glowing.getDuration() == 2400 && glowing.getAmplifier() == 0,
                "Rainbow Honey did not apply Glowing for 2,400 ticks");
    }

    private static void checkBlock(WorldServer world, BlockPos pos, HoneyContent.Variant rainbow) {
        world.setBlockState(pos, rainbow.solid().getDefaultState());
        IBlockState state = world.getBlockState(pos);
        require(state.getCollisionBoundingBox(world, pos).maxY == 0.9375D && rainbow.solid().jumpFactor() == 0.5F,
                "Solid Rainbow honey does not match upstream collision height/jump factor");
        EntityItem walker = new EntityItem(world, pos.getX() + 0.5D, pos.getY() + 0.9375D, pos.getZ() + 0.5D, new ItemStack(Items.STICK));
        walker.motionX = 1.0D;
        rainbow.solid().onEntityWalk(world, pos, walker);
        require(Math.abs(walker.motionX - 0.4D) < 1.0E-6D, "Wrong honey block movement factor");
        walker.posX = pos.getX() + 1.08D;
        walker.posY = pos.getY() + 0.65D;
        walker.motionY = -0.3D;
        walker.fallDistance = 12F;
        rainbow.solid().onEntityCollidedWithBlock(world, pos, state, walker);
        require(walker.fallDistance == 0F && Math.abs(walker.motionY - (-0.13D * 0.98F)) < 1.0E-6D, "Honey slide did not slow descent");
    }

    private static void checkLiquid(WorldServer world, EntityPlayerMP player, BlockPos pos, HoneyContent.Variant v,
                                    int density, int viscosity, int light) {
        Fluid fluid = v.fluid();
        BlockHoneyLiquid liquid = v.liquid();
        require(HoneyContent.fromUpstream(v.id("_fluid_source")) == fluid
                && HoneyContent.fromUpstream(v.id("_fluid_flowing")) == fluid, "Modern fluid alias is missing");
        require(fluid.getDensity() == density && fluid.getViscosity() == viscosity && fluid.getTemperature() == 300
                && fluid.getLuminosity() == light && liquid.tickRate(world) == 30, "Wrong fluid attributes for " + fluid.getName());
        world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
        require(((ItemHoneyBucket) v.bucket()).tryPlaceContainedLiquid(player, world, pos) && liquid.canDrain(world, pos),
                "Honey bucket did not place a source");
        require(world.getBlockState(pos).getMaterial() != Material.WATER, "Honey incorrectly shared crop-hydrating water material");
        EntityItem swimmer = new EntityItem(world, pos.getX() + 0.5D, pos.getY() + 0.1D, pos.getZ() + 0.5D, new ItemStack(Items.STICK));
        require(Boolean.TRUE.equals(liquid.isEntityInsideMaterial(world, pos, world.getBlockState(pos), swimmer, pos.getY() + 0.1D,
                Material.WATER, true)), "Fluid did not support submerged material probes");
        liquid.updateTick(world, pos, world.getBlockState(pos), world.rand);
        boolean flowed = false;
        for (EnumFacing dir : EnumFacing.HORIZONTALS) {
            BlockPos next = pos.offset(dir);
            if (world.getBlockState(next).getBlock() == liquid && !liquid.canDrain(world, next)) {
                flowed = true;
                RayTraceResult hitFlow = new RayTraceResult(new Vec3d(next).addVector(0.5D, 0.5D, 0.5D), EnumFacing.UP, next);
                require(ForgeEventFactory.onBucketUse(player, world, new ItemStack(Items.BUCKET), hitFlow) == null,
                        "Empty bucket recovered flowing rather than source honey");
                world.setBlockToAir(next);
            }
        }
        require(flowed, "Placed source failed to spread on update");
        RayTraceResult hit = new RayTraceResult(new Vec3d(pos).addVector(0.5D, 0.5D, 0.5D), EnumFacing.UP, pos);
        ActionResult<ItemStack> result = ForgeEventFactory.onBucketUse(player, world, new ItemStack(Items.BUCKET), hit);
        require(result != null && result.getType() == EnumActionResult.SUCCESS && result.getResult().getItem() == v.bucket()
                && world.isAirBlock(pos), "Bucket pickup did not preserve honey species");
    }

    private static void checkBucketCapability(HoneyContent.Variant honey) {
        FluidTank tank = new FluidTank(1500);
        ItemStack bucket = new ItemStack(honey.bucket());
        FluidActionResult simulated = FluidUtil.tryEmptyContainer(bucket, tank, 1000, null, false);
        require(simulated.isSuccess() && tank.getFluidAmount() == 0, "Simulated bucket transfer changed tank");
        FluidActionResult partial = FluidUtil.tryEmptyContainer(bucket, tank, 999, null, true);
        require(!partial.isSuccess() && tank.getFluidAmount() == 0, "Bucket accepted a partial drain");
        FluidActionResult deposited = FluidUtil.tryEmptyContainer(bucket, tank, 1000, null, true);
        require(deposited.isSuccess() && deposited.getResult().getItem() == Items.BUCKET && tank.getFluidAmount() == 1000
                && tank.getFluid().getFluid() == honey.fluid(), "Filled bucket did not transfer exactly 1,000 mB and return its container");
    }
}
