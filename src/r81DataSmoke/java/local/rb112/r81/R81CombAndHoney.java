package local.rb112.r81;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.honey.BlockCustomHoney;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.item.ItemCustomHoneyBottle;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumAction;
import net.minecraft.item.EnumRarity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ITickable;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.items.ItemStackHandler;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Client-hosted Forge witness; all world operations run on the integrated server thread. */
public final class R81CombAndHoney {
    private static final ResourceLocation BEE = id("r81_comb_worker_bee");
    private static final ResourceLocation COMB = id("r81_lane_comb_honeycomb"), COMB_BLOCK = id("r81_lane_comb_honeycomb_block");
    private static final ResourceLocation HIVE_RECIPE = id("hive/r81_comb_worker_bee_hive_output");
    private static final String DEFAULT_HONEY = "r81_lane_default_honey", EFFECT_HONEY = "r81_lane_effect_honey";
    private static final String CUSTOM = "minecraft:custom_data", NEST_BATCH = "r81-nest", APIARY_BATCH = "r81-apiary";
    private static final long SERIAL = 9007199254740993L;

    private R81CombAndHoney() {}

    public static JsonObject observe(WorldServer world, EntityPlayerMP player) throws Exception {
        require(!world.isRemote && player.world == world && world.isCallingFromMinecraftThread()
                && Minecraft.getMinecraft().getIntegratedServer() == world.getMinecraftServer(), "expected the joined integrated server thread");
        require(HiveRecipes.current().ids().contains(HIVE_RECIPE), "startup-generated hive recipe was not published: " + HIVE_RECIPE);
        require(world.isDaytime() && !world.isRaining() && world.getGameRules().getBoolean("doTileDrops"),
                "hive needs ordinary daytime, clear weather and enabled tile drops");

        JsonObject proof = new JsonObject();
        proof.addProperty("bee", BEE.toString());
        proof.addProperty("generated_recipe", HIVE_RECIPE.toString());
        // Private sites in the player's loaded chunk, well above a normal overworld's terrain.
        BlockPos playerPos = player.getPosition();
        BlockPos nestPos = new BlockPos((playerPos.getX() & ~15) + 4, 246, (playerPos.getZ() & ~15) + 8);
        proof.add("hive", hive(world, nestPos));
        proof.add("apiary", apiary(world, nestPos.east(7), registeredItem(COMB)));
        Eater subject = new Eater(world);
        proof.add("honey", honey(world, subject));
        proof.add("tints", tints(world, subject));
        return proof;
    }

    private static JsonObject hive(WorldServer world, BlockPos pos) {
        BlockResourcefulNest block = PortContent.nest(NestMaterial.OAK, HiveTier.TWO);
        require(block != null && registeredBlock(block.getRegistryName()) == block && block.tier() == HiveTier.TWO, "missing registered T2 nest");
        IBlockState state = block.getDefaultState(); // North-facing exit.
        AxisAlignedBB dropsAt = new AxisAlignedBB(pos).grow(1);
        air(world, pos, pos.north());
        require(world.getEntitiesWithinAABB(EntityItem.class, dropsAt).isEmpty(), "nest site already has item entities");
        List<UUID> bees = new ArrayList<>();
        try {
            require(world.setBlockState(pos, state, 2), "could not place T2 nest");
            require(world.getTileEntity(pos) instanceof TileResourcefulNest, "T2 nest didn't create its production tile");
            TileResourcefulNest tile = (TileResourcefulNest) world.getTileEntity(pos);
            require(tile.honeyLevel() == 0, "new nest wasn't empty");
            int updates = 0;
            // T2 stores eight comb stacks but only four bees: use two genuine nectar deliveries of four.
            for (int batch = 0; batch < 2; batch++) {
                for (int i = 0; i < 4; i++) {
                    EntityBee bee = newBee(world);
                    bees.add(bee.getUniqueID());
                    require(tile.tryEnter(bee), "T2 nest rejected the registered nectar bee");
                }
                UUID last = bees.get(bees.size() - 1);
                updates += advance(tile, () -> world.getEntityFromUuid(last) != null, "T2 nest");
                require(tile.honeyLevel() == (batch == 0 ? 2 : 5), "T2 nest reached the wrong honey level after batch " + batch);
            }
            bees.forEach(bee -> released(world, bee));
            require(world.getEntitiesWithinAABB(EntityItem.class, dropsAt).isEmpty(), "nest produced loose items before harvest");
            require(block.dispenseHarvest(world, pos, world.getBlockState(pos), false) && tile.honeyLevel() == 0,
                    "production dispenser harvest didn't empty the full T2 nest");
            List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, dropsAt);
            require(drops.size() == 8, "expected eight physical T2 harvest drops, got " + drops.size());
            ItemStack first = drops.get(0).getItem();
            NBTTagCompound original = nestComponents(first);
            JsonObject sample = stackRow(first, original);
            sample.addProperty("damage", first.getItemDamage());
            sample.addProperty("repair_cost", first.getRepairCost());
            sample.addProperty("custom_repair_cost", original.getInteger("RepairCost"));
            sample.addProperty("unbreakable", first.getTagCompound().getBoolean("Unbreakable"));
            for (int i = 1; i < drops.size(); i++) {
                ItemStack other = drops.get(i).getItem();
                nestComponents(other);
                for (int j = 0; j < i; j++) independent(drops.get(j).getItem(), other);
            }
            first.setItemDamage(11);
            first.setRepairCost(8);
            original.setString("batch", "mutated");
            for (int i = 1; i < drops.size(); i++) nestComponents(drops.get(i).getItem());

            JsonObject row = new JsonObject();
            row.addProperty("block", block.getRegistryName().toString());
            row.addProperty("tier", block.tier().number());
            row.addProperty("released", bees.size());
            row.addProperty("tile_updates", updates);
            row.addProperty("drops", drops.size());
            row.addProperty("independent", true);
            row.add("sample", sample);
            return row;
        } finally {
            // Breaking a nest after a failed check can also release bees; remove our UUIDs afterwards.
            if (world.getBlockState(pos).getBlock() == block) world.setBlockToAir(pos);
            bees.forEach(bee -> remove(world, world.getEntityFromUuid(bee)));
            for (EntityItem drop : world.getEntitiesWithinAABB(EntityItem.class, dropsAt)) remove(world, drop);
        }
    }

    private static JsonObject apiary(WorldServer world, BlockPos pos, Item comb) {
        BlockApiary block = ApiaryContent.apiary(ApiaryTier.THREE);
        require(block != null && registeredBlock(block.getRegistryName()) == block, "missing registered T3 apiary");
        IBlockState state = block.getDefaultState(); // North-facing exit.
        air(world, pos, pos.up(), pos.north());
        List<UUID> bees = new ArrayList<>();
        try {
            require(world.setBlockState(pos, state, 2), "could not place T3 apiary");
            ((Block) block).onBlockPlacedBy(world, pos, state, null, new ItemStack(block));
            require(world.getTileEntity(pos) instanceof TileApiary, "T3 apiary didn't create its production tile");
            TileApiary tile = (TileApiary) world.getTileEntity(pos);
            require(tile.tier() == ApiaryTier.THREE && !tile.hasContents(), "wrong tier or preloaded apiary");
            ItemStackHandler inventory = tile.items();
            ItemStack first = ItemStack.EMPTY;
            JsonArray counts = new JsonArray();
            JsonObject sample = null;
            int updates = 0;
            for (int batch = 0; batch < 2; batch++) {
                EntityBee bee = newBee(world);
                UUID uuid = bee.getUniqueID();
                bees.add(uuid);
                require(tile.tryEnter(bee) && tile.bees().size() == 1, "T3 apiary rejected the registered nectar bee");
                require(inventory.getStackInSlot(1).isEmpty(), "apiary output wasn't empty before ticking");
                updates += advance(tile, () -> tile.bees().isEmpty(), "T3 apiary");
                released(world, uuid);
                ItemStack stored = inventory.getStackInSlot(1);
                NBTTagCompound custom = components(stored, comb, 3, APIARY_BATCH);
                if (batch == 0) sample = stackRow(stored, custom);
                ItemStack extracted = inventory.extractItem(1, stored.getCount(), false);
                components(extracted, comb, 3, APIARY_BATCH);
                require(!tile.hasContents(), "T3 apiary retained unexpected inventory after extraction");
                counts.add(extracted.getCount());
                if (batch == 0) {
                    first = extracted;
                    first.setCount(2);
                    first.getSubCompound(CUSTOM).setString("batch", "mutated");
                } else {
                    independent(first, extracted);
                    require(first.getCount() == 2 && "mutated".equals(first.getSubCompound(CUSTOM).getString("batch")),
                            "second T3 harvest rewrote the first extracted stack");
                }
            }
            JsonObject row = new JsonObject();
            row.addProperty("block", block.getRegistryName().toString());
            row.addProperty("tier", tile.tier().number());
            row.addProperty("released", bees.size());
            row.addProperty("tile_updates", updates);
            row.addProperty("slot", 1);
            row.addProperty("independent", true);
            row.add("extracted_counts", counts);
            row.add("sample", sample);
            return row;
        } finally {
            bees.forEach(bee -> remove(world, world.getEntityFromUuid(bee)));
            if (world.getBlockState(pos).getBlock() == block) world.setBlockToAir(pos); // Also removes its roof.
        }
    }

    private static JsonObject honey(WorldServer world, Eater subject) {
        HoneyContent.Variant defaults = variant(DEFAULT_HONEY), effects = variant(EFFECT_HONEY);
        JsonObject plain = drink(world, subject, defaults, 1, 1F, 40, false);
        require(subject.getActivePotionEffects().isEmpty(), "default bottle applied an effect");
        JsonObject flavored = drink(world, subject, effects, 4, 0.5F, 25, true);
        PotionEffect speed = subject.getActivePotionEffect(MobEffects.SPEED);
        require(speed != null && speed.getDuration() == 300 && speed.getAmplifier() == 0
                && !subject.isPotionActive(MobEffects.HASTE) && subject.getActivePotionEffects().size() == 1,
                "expected exact default Speed and no chance-zero Haste");
        flavored.addProperty("speed_ticks", speed.getDuration());
        flavored.addProperty("speed_amplifier", speed.getAmplifier());
        flavored.addProperty("haste_present", subject.isPotionActive(MobEffects.HASTE));
        boolean bottleOnly = effects.solid() == null && effects.fluid() == null && effects.bucket() == null
                && !ForgeRegistries.BLOCKS.containsKey(effects.id("_block")) && !ForgeRegistries.BLOCKS.containsKey(effects.id("_fluid_block"))
                && !ForgeRegistries.ITEMS.containsKey(effects.id("_bucket"));
        require(bottleOnly, "omitted honey forms were registered");
        flavored.addProperty("bottle_only", bottleOnly);

        Block solid = registeredBlock(defaults.id("_block"));
        require(solid instanceof BlockCustomHoney && solid == defaults.solid()
                && Item.getItemFromBlock(solid) == registeredItem(defaults.id("_block")), "wrong registered default honey block");
        subject.motionX = 1D;
        subject.motionZ = -1D;
        solid.onEntityWalk(world, subject.getPosition(), subject);
        float jump = ((BlockCustomHoney) solid).jumpFactor();
        require(jump == 0.5F && subject.motionX == (double) 0.4F && subject.motionZ == (double) -0.4F, "wrong default honey block motion");
        JsonObject solidRow = new JsonObject();
        solidRow.addProperty("block", solid.getRegistryName().toString());
        solidRow.addProperty("speed_factor", (float) subject.motionX);
        solidRow.addProperty("jump_factor", jump);
        plain.add("solid", solidRow);

        Fluid fluid = FluidRegistry.getFluid("resourcefulbees_" + DEFAULT_HONEY);
        FluidStack bucket = FluidUtil.getFluidContained(new ItemStack(registeredItem(defaults.id("_bucket"))));
        require(fluid != null && fluid == defaults.fluid() && fluid.getBlock() == registeredBlock(defaults.id("_fluid_block"))
                && bucket != null && bucket.getFluid() == fluid && bucket.amount == Fluid.BUCKET_VOLUME, "wrong registered default honey fluid forms");
        require(fluid.getDensity() == 1000 && fluid.getViscosity() == 1000 && fluid.getTemperature() == 300 && fluid.getLuminosity() == 1
                && fluid.getColor() == 0xFFFFFFFF && id("block/honey/custom_honey_still").equals(fluid.getStill())
                && id("block/honey/custom_honey_flow").equals(fluid.getFlowing()), "wrong registered custom-fluid defaults");
        JsonObject fluidRow = new JsonObject();
        fluidRow.addProperty("name", fluid.getName());
        fluidRow.addProperty("density", fluid.getDensity());
        fluidRow.addProperty("viscosity", fluid.getViscosity());
        fluidRow.addProperty("temperature", fluid.getTemperature());
        fluidRow.addProperty("light", fluid.getLuminosity());
        fluidRow.addProperty("bucket_mb", bucket.amount);
        plain.add("fluid", fluidRow);

        JsonObject row = new JsonObject();
        row.add("defaults", plain);
        row.add("effects", flavored);
        return row;
    }

    private static JsonObject drink(WorldServer world, Eater subject, HoneyContent.Variant variant,
                                    int hunger, float modifier, int useTicks, boolean alwaysEdible) {
        Item item = registeredItem(variant.id("_bottle"));
        require(item instanceof ItemCustomHoneyBottle && item == variant.bottle(), "wrong bottle type: " + variant.stem);
        ItemFood food = (ItemFood) item;
        ItemStack stack = new ItemStack(item, 2);
        require(stack.getMaxItemUseDuration() == useTicks && stack.getItemUseAction() == EnumAction.DRINK
                && stack.getMaxStackSize() == 16 && item.getForgeRarity(stack) == EnumRarity.COMMON
                && item.getContainerItem(stack).getItem() == Items.GLASS_BOTTLE
                && food.getHealAmount(stack) == hunger && food.getSaturationModifier(stack) == modifier,
                "wrong drink properties: " + variant.stem);
        subject.setHeldItem(EnumHand.MAIN_HAND, stack);
        subject.getFoodStats().setFoodLevel(20);
        EnumActionResult fullUse = item.onItemRightClick(world, subject, EnumHand.MAIN_HAND).getType();
        require(fullUse == (alwaysEdible ? EnumActionResult.SUCCESS : EnumActionResult.FAIL), "wrong full-hunger gate: " + variant.stem);
        subject.resetActiveHand();
        subject.getFoodStats().setFoodLevel(14);
        subject.getFoodStats().setFoodSaturationLevel(0F);
        require(item.onItemRightClick(world, subject, EnumHand.MAIN_HAND).getType() == EnumActionResult.SUCCESS, "hungry drink was refused");
        ItemStack remainder = stack.onItemUseFinish(world, subject);
        subject.resetActiveHand();
        int foodGain = subject.getFoodStats().getFoodLevel() - 14;
        float saturation = subject.getFoodStats().getSaturationLevel();
        require(foodGain == hunger && saturation == hunger * modifier * 2F && remainder.getItem() == item && remainder.getCount() == 1,
                "wrong food, saturation, or remainder after drinking: " + variant.stem);
        JsonObject row = new JsonObject();
        row.addProperty("bottle", item.getRegistryName().toString());
        row.addProperty("food_gain", foodGain);
        row.addProperty("saturation_gain", saturation);
        row.addProperty("saturation_modifier", food.getSaturationModifier(remainder));
        row.addProperty("use_ticks", remainder.getMaxItemUseDuration());
        row.addProperty("accepted_at_full", fullUse == EnumActionResult.SUCCESS);
        row.addProperty("remaining", remainder.getCount());
        return row;
    }

    private static JsonObject tints(WorldServer world, Eater subject) {
        Minecraft client = Minecraft.getMinecraft();
        ItemColors colors = client.getItemColors();
        Block combBlock = registeredBlock(COMB_BLOCK);
        Item blockItem = registeredItem(COMB_BLOCK);
        Item egg = registeredItem(BeeContent.eggId(BEE));
        ItemBeeJar jar = BeeContainers.jar();
        require(Item.getItemFromBlock(combBlock) == blockItem && BeeContent.egg(BEE) == egg
                && registeredItem(jar.getRegistryName()) == jar, "wrong registered tint targets");
        ItemStack filledJar = new ItemStack(jar);
        subject.setHeldItem(EnumHand.MAIN_HAND, filledJar);
        require(((Item) jar).itemInteractionForEntity(filledJar, subject, newBee(world), EnumHand.MAIN_HAND)
                && ItemBeeJar.hasCapturedBee(filledJar) && BEE.equals(ItemBeeJar.species(filledJar)), "registered bee could not be captured for jar tint");

        JsonObject row = new JsonObject();
        itemTint(row, colors, "comb_item", new ItemStack(registeredItem(COMB)), 0, 0x123ABC);
        itemTint(row, colors, "comb_block_item", new ItemStack(blockItem), 0, 0x123ABC);
        itemTint(row, colors, "bee_egg", new ItemStack(egg), 0, 0x155FAD);
        itemTint(row, colors, "bee_jar", filledJar, 1, 0x663399);
        itemTint(row, colors, "default_honey_bottle", new ItemStack(registeredItem(id(DEFAULT_HONEY + "_bottle"))), 0, 0xFFFFFF);
        IBlockState state = combBlock.getDefaultState();
        int blockTint = client.getBlockColors().colorMultiplier(state, null, null, 0);
        require(blockTint == 0x123ABC && client.getBlockColors().colorMultiplier(state, null, null, 1) == -1,
                "wrong registered comb block tint layers");
        row.addProperty("comb_block", rgb(blockTint));
        return row;
    }

    private static void itemTint(JsonObject row, ItemColors colors, String key, ItemStack stack, int layer, int expected) {
        int tint = colors.colorMultiplier(stack, layer);
        require(tint == expected && colors.colorMultiplier(stack, 1 - layer) == -1, "wrong registered " + key + " tint: " + rgb(tint));
        row.addProperty(key, rgb(tint));
    }

    private static NBTTagCompound nestComponents(ItemStack stack) {
        NBTTagCompound tag = components(stack, Items.IRON_PICKAXE, 1, NEST_BATCH);
        require(stack.getItemDamage() == 7 && stack.getRepairCost() == 3 && stack.getTagCompound().getBoolean("Unbreakable")
                && tag.hasKey("RepairCost", NBT.TAG_ANY_NUMERIC) && tag.getInteger("RepairCost") == 0, "wrong T2 tool components or NBT isolation");
        return tag;
    }

    private static NBTTagCompound components(ItemStack stack, Item item, int count, String batch) {
        require(!stack.isEmpty() && stack.getItem() == item && stack.getCount() == count, "wrong " + batch + " stack: " + stack);
        NBTTagCompound tag = stack.getSubCompound(CUSTOM);
        require(tag != null && batch.equals(tag.getString("batch")) && tag.hasKey("serial", NBT.TAG_LONG)
                && tag.getLong("serial") == SERIAL, "wrong " + batch + " custom data: " + tag);
        return tag;
    }

    private static void independent(ItemStack first, ItemStack second) {
        require(first != second && first.getTagCompound() != second.getTagCompound()
                && first.getSubCompound(CUSTOM) != second.getSubCompound(CUSTOM), "harvest stacks share mutable component data");
    }

    private static JsonObject stackRow(ItemStack stack, NBTTagCompound tag) {
        JsonObject row = new JsonObject();
        row.addProperty("item", stack.getItem().getRegistryName().toString());
        row.addProperty("count", stack.getCount());
        row.addProperty("batch", tag.getString("batch"));
        row.addProperty("serial", tag.getLong("serial"));
        return row;
    }

    private static int advance(ITickable tile, BooleanSupplier done, String machine) {
        require(!done.getAsBoolean(), machine + " was already complete");
        for (int i = 1; i <= 1200; i++) {
            tile.update();
            if (done.getAsBoolean()) return i;
        }
        throw new IllegalStateException("R81 comb/honey: " + machine + " did not complete its bounded tile updates");
    }

    private static EntityBee newBee(WorldServer world) {
        Entity entity = EntityList.createEntityByIDFromName(BEE, world);
        require(entity instanceof EntityResourcefulBee && BEE.equals(EntityList.getKey(entity)), "missing registered bee: " + BEE);
        EntityBee bee = (EntityBee) entity;
        bee.setHasNectar(true);
        require(bee.hasNectar(), "registered bee did not accept nectar");
        return bee;
    }

    private static void released(WorldServer world, UUID uuid) {
        Entity entity = world.getEntityFromUuid(uuid);
        require(entity instanceof EntityResourcefulBee && entity.isEntityAlive() && BEE.equals(EntityList.getKey(entity))
                && !((EntityBee) entity).hasNectar(), "nectar bee was not released with its original UUID: " + uuid);
    }

    private static void remove(WorldServer world, Entity entity) {
        if (entity != null) world.removeEntityDangerously(entity);
    }

    private static void air(WorldServer world, BlockPos... positions) {
        for (BlockPos pos : positions) require(world.isBlockLoaded(pos) && world.isAirBlock(pos), "probe needs loaded air at " + pos);
    }

    private static Block registeredBlock(ResourceLocation id) {
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block != null && id.equals(block.getRegistryName()), "missing registered block " + id);
        return block;
    }

    private static Item registeredItem(ResourceLocation id) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        require(item != null && id.equals(item.getRegistryName()), "missing registered item " + id);
        return item;
    }

    private static HoneyContent.Variant variant(String stem) {
        return HoneyContent.variants().stream().filter(v -> v.stem.equals(id(stem))).findFirst()
                .orElseThrow(() -> new IllegalStateException("R81 comb/honey: missing startup honey " + stem));
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
    private static String rgb(int value) { return String.format(Locale.ROOT, "%06x", value & 0xFFFFFF); }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("R81 comb/honey: " + message);
    }

    // Unspawned, so eating/capture test the real item behavior without editing the joined player's state.
    private static final class Eater extends EntityPlayer {
        Eater(WorldServer world) { super(world, new GameProfile(new UUID(0L, 81L), "R81CombHoney")); }
        @Override public boolean isCreative() { return false; }
        @Override public boolean isSpectator() { return false; }
    }
}
