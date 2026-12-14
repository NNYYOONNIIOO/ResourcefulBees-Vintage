package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.HoneyDefinition;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.honey.BlockCustomHoney;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.item.ItemCustomHoneyBottle;
import com.teamresourceful.resourcefulbees.item.ItemHoneyBucket;
import net.minecraft.block.Block;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Items;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.FillBucketEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.registries.IForgeRegistry;
import net.minecraftforge.registries.IForgeRegistryEntry;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Maps modern source/flowing names to one Forge fluid and its placed level states. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HoneyContent {
    private static final List<Variant> VARIANTS = new ArrayList<>();

    private HoneyContent() {}

    public static void load(BundledDefaults defaults) {
        VARIANTS.clear();
        VARIANTS.add(new Variant(PortContent.id("honey"), null));
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.HONEY)) {
            VARIANTS.add(new Variant(new ResourceLocation(id.getResourceDomain(), id.getResourcePath() + "_honey"),
                    HoneyDefinition.load(defaults, id)));
        }
    }

    public static List<Variant> variants() { return Collections.unmodifiableList(VARIANTS); }

    @Nullable
    public static Fluid fromUpstream(ResourceLocation id) {
        for (Variant v : VARIANTS) {
            if (id.equals(v.id("_fluid_source")) || id.equals(v.id("_fluid_flowing"))) return v.fluid;
        }
        return null;
    }

    @SubscribeEvent
    public static void registerBlocks(RegistryEvent.Register<Block> event) {
        for (Variant v : VARIANTS) {
            v.createBlocks();
            if (v.liquid != null) register(event.getRegistry(), v.liquid);
            if (v.solid != null) register(event.getRegistry(), v.solid);
        }
    }

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<Item> event) {
        for (Variant v : VARIANTS) {
            if (v.liquid != null) {
                ResourceLocation bucketId = v.id("_bucket");
                v.bucket = new ItemHoneyBucket(v.liquid, v.fluid).setRegistryName(bucketId)
                        .setUnlocalizedName(PortContent.translationPath(bucketId));
                register(event.getRegistry(), v.bucket);
            }
            if (v.definition != null) {
                ResourceLocation bottleId = v.id("_bottle");
                v.bottle = new ItemCustomHoneyBottle(v.definition.bottle).setRegistryName(bottleId)
                        .setUnlocalizedName(PortContent.translationPath(bottleId));
                register(event.getRegistry(), v.bottle);
            }
            if (v.solid != null) {
                v.solidItem = new ItemBlock(v.solid).setRegistryName(v.solid.getRegistryName());
                register(event.getRegistry(), v.solidItem);
            }
        }
    }

    private static <T extends IForgeRegistryEntry<T>> void register(IForgeRegistry<T> registry, T value) {
        if (registry.containsKey(value.getRegistryName())) throw new IllegalStateException("Honey ID already registered: " + value.getRegistryName());
        registry.register(value);
    }

    @SubscribeEvent
    public static void fillBucket(FillBucketEvent event) {
        RayTraceResult hit = event.getTarget();
        if (hit == null || hit.typeOfHit != RayTraceResult.Type.BLOCK || event.getResult() != Event.Result.DEFAULT
                || event.getEmptyBucket().getItem() != Items.BUCKET) return;
        World world = event.getWorld();
        BlockPos pos = hit.getBlockPos();
        Block block = world.getBlockState(pos).getBlock();
        for (Variant v : VARIANTS) {
            if (v.liquid != block) continue;
            if (!world.isBlockModifiable(event.getEntityPlayer(), pos)
                    || !event.getEntityPlayer().canPlayerEdit(pos.offset(hit.sideHit), hit.sideHit, event.getEmptyBucket())
                    || !v.liquid.canDrain(world, pos)) return;
            if (!world.isRemote) {
                FluidStack drained = v.liquid.drain(world, pos, true);
                if (drained == null) return;
                world.playSound(null, pos, SoundEvents.ITEM_BUCKET_FILL, SoundCategory.BLOCKS, 1F, 1F);
                event.getEntityPlayer().addStat(StatList.getObjectUseStats(Items.BUCKET));
            }
            event.setFilledBucket(new ItemStack(v.bucket));
            event.setResult(Event.Result.ALLOW);
            return;
        }
    }

    @SubscribeEvent
    public static void jump(LivingEvent.LivingJumpEvent event) {
        EntityLivingBase entity = event.getEntityLiving();
        // The collision surface is 15/16 high; sample just below the entity's feet, as for the vanilla block underfoot.
        Block block = entity.world.getBlockState(new BlockPos(entity.posX, entity.posY - 0.2D, entity.posZ)).getBlock();
        if (block instanceof BlockCustomHoney) entity.motionY += 0.42F * (((BlockCustomHoney) block).jumpFactor() - 1F);
    }

    public static final class Variant {
        public final ResourceLocation stem;
        @Nullable public final HoneyDefinition definition;
        private Fluid fluid;
        private BlockHoneyLiquid liquid;
        private BlockCustomHoney solid;
        private Item bucket, bottle, solidItem;

        private Variant(ResourceLocation stem, @Nullable HoneyDefinition definition) {
            this.stem = stem;
            this.definition = definition;
        }

        public ResourceLocation id(String suffix) {
            return new ResourceLocation(stem.getResourceDomain(), stem.getResourcePath() + suffix);
        }

        private String forgeFluidName() {
            if (definition == null) return "honey";
            // Keep existing names for custom honeys. Slash separates
            // the external form unambiguously from the flattened legacy local names.
            if (ResourcefulBees.MOD_ID.equals(stem.getResourceDomain()) && !stem.getResourcePath().contains("/")) {
                return "resourcefulbees_" + stem.getResourcePath();
            }
            return "resourcefulbees_external/" + stem.getResourceDomain() + "/" + stem.getResourcePath();
        }

        private void createBlocks() {
            if (definition == null || definition.liquid != null) createFluid(definition == null ? null : definition.liquid);
            if (definition != null && definition.solid != null) {
                ResourceLocation id = id("_block");
                solid = new BlockCustomHoney(definition.solid);
                solid.setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id));
            }
        }

        private void createFluid(@Nullable HoneyDefinition.Liquid props) {
            LegacyColor tint = props == null ? LegacyColor.WHITE : props.tint;
            fluid = new Fluid(forgeFluidName(),
                    props == null ? PortContent.id("block/honey/honey_still") : props.stillTexture,
                    props == null ? PortContent.id("block/honey/honey_flow") : props.flowTexture) {
                @Override
                public String getUnlocalizedName() { return "fluid." + PortContent.translationPath(stem); }

                @Override
                public int getColor() { return tint.animated() ? 0xFF000000 | tint.rgb() : super.getColor(); }
            };
            if (!tint.animated()) fluid.setColor(0xFF000000 | tint.rgb());
            fluid.setDensity(props == null ? 1450 : props.density).setTemperature(props == null ? 300 : props.temperature)
                    .setViscosity(props == null ? 5000 : props.viscosity).setLuminosity(props == null ? 0 : props.light);
            // Forge names are global. Share ordinary honey with an earlier provider, but
            // do not silently merge distinct custom honey definitions.
            Fluid existing = FluidRegistry.getFluid(fluid.getName());
            if (existing != null && definition == null) {
                fluid = existing;
            } else if (existing != null || !FluidRegistry.registerFluid(fluid)) {
                throw new IllegalStateException("Duplicate Resourceful Bees fluid " + stem);
            }
            FluidRegistry.addBucketForFluid(fluid);
            liquid = new BlockHoneyLiquid(fluid, tint, props != null && props.canCreateSources,
                    props == null || props.canSwim, props == null || props.canDrown, props == null || props.canPush,
                    props == null || props.canExtinguish, props == null || props.supportsBoating, props != null && props.canHydrate);
            ResourceLocation id = id("_fluid_block");
            liquid.setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id));
        }

        @Nullable public Fluid fluid() { return fluid; }
        @Nullable public BlockHoneyLiquid liquid() { return liquid; }
        @Nullable public BlockCustomHoney solid() { return solid; }
        @Nullable public Item bucket() { return bucket; }
        @Nullable public Item bottle() { return bottle; }
        @Nullable public Item solidItem() { return solidItem; }
    }
}
