package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.beecon.BeeconEffect;
import com.teamresourceful.resourcefulbees.beecon.BlockBeecon;
import com.teamresourceful.resourcefulbees.beecon.ContainerBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon;
import com.teamresourceful.resourcefulbees.beecon.TileBeecon.Setting;
import com.teamresourceful.resourcefulbees.client.GuiBeecon;
import com.teamresourceful.resourcefulbees.client.RenderBeecon;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.registry.BeeconContent;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.monster.EntityPigZombie;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.potion.PotionUtils;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.IOException;
import java.lang.reflect.Method;
import java.text.NumberFormat;
import java.util.Arrays;
import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.NestProgressionChecks.craft;

final class BeeconChecks {
    private static final BlockBeecon BLOCK = BeeconContent.BEECON;
    private static final int GUI_FUEL = 9_137;
    private final HoneyContent.Variant plain = HoneyContent.variants().get(0), rainbow = HoneyChecks.rainbow();
    private final BlockPos guiPos;
    private boolean opened, completed;
    private volatile boolean clicked, clientSynced;
    private long openTick;

    BeeconChecks(WorldServer world, EntityPlayerMP player, BlockPos pos, BlockPos guiPos) {
        this.guiPos = guiPos;
        verifyBrewing(world);
        verifyMachine(world, player, pos);
        // Send the block and tile to the client before requesting its menu.
        world.setBlockState(guiPos, BLOCK.getDefaultState());
        get(world, guiPos).tank().fill(new FluidStack(rainbow.fluid(), GUI_FUEL), true);
    }

    static void models(Minecraft client) throws IOException {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        require(models.getModel(new ModelResourceLocation(BLOCK.getRegistryName(), "inventory")) != models.getMissingModel(), "Beecon item model missing");
        for (IBlockState state : BLOCK.getBlockState().getValidStates()) {
            require(Block.getStateById(Block.getStateId(state)) == state, "Beecon flags did not round-trip metadata: " + state);
            require(client.getBlockRendererDispatcher().getModelForState(state) != models.getMissingModel(), "Beecon block model missing: " + state);
        }
        require(TileEntityRendererDispatcher.instance.<TileBeecon>getRenderer(new TileBeecon()) instanceof RenderBeecon, "Beecon beam renderer missing");
        client.getResourceManager().getResource(PortContent.id("textures/gui/sprites/ender_beecon/background.png")).close();
        client.getResourceManager().getResource(CalmingContent.ICON).close();
    }

    private void verifyBrewing(WorldServer world) {
        ItemStack awkward = PotionUtils.addPotionToItemStack(new ItemStack(Items.POTIONITEM), PotionTypes.AWKWARD);
        for (ItemStack bottle : new ItemStack[]{FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE), new ItemStack(rainbow.bottle())}) {
            ItemStack output = BrewingRecipeRegistry.getOutput(awkward, bottle);
            List<PotionEffect> effects = PotionUtils.getEffectsFromStack(output);
            require(output.getItem() == Items.POTIONITEM && PotionUtils.getPotionFromItem(output) == CalmingContent.NORMAL && effects.size() == 1
                    && effects.get(0).getPotion() == CalmingContent.CALMING && effects.get(0).getDuration() == 6000, "Original Calming brewing recipe failed");
        }
        require(CalmingContent.LONG.getEffects().get(0).getDuration() == 12000
                && BrewingRecipeRegistry.getOutput(awkward, new ItemStack(Items.GLASS_BOTTLE)).isEmpty(), "Wrong long Calming duration or reagent");
        EntityPigZombie pig = new EntityPigZombie(world);
        NBTTagCompound anger = pig.writeToNBT(new NBTTagCompound());
        anger.setShort("Anger", (short) 100);
        pig.readFromNBT(anger);
        require(pig.isAngry(), "Pig zombie fixture is not angry");
        require(CalmingContent.CALMING.isReady(120, 0) && !CalmingContent.CALMING.isReady(119, 0), "Calming should run every five ticks");
        CalmingContent.CALMING.performEffect(pig, 0);
        require(!pig.isAngry(), "Calming did not clear legacy persistent anger");
    }

    private void verifyMachine(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        ItemStack purpur = new ItemStack(Blocks.PURPUR_BLOCK), beacon = new ItemStack(Blocks.BEACON);
        craft(world, "ender_beecon", new ItemStack(BLOCK), purpur, purpur, purpur,
                new ItemStack(Blocks.STAINED_GLASS_PANE, 1, 5), new ItemStack(Items.ENDER_EYE), new ItemStack(Blocks.GLASS_PANE), purpur, beacon, purpur);
        IBlockState base = BLOCK.getDefaultState();
        world.setBlockState(pos, base);
        TileBeecon tile = get(world, pos);
        long oldTime = world.getTotalWorldTime();
        ItemStack held = player.getHeldItemMainhand();
        GameType game = player.interactionManager.getGameType();
        player.setGameType(GameType.SURVIVAL);
        try {
            require(tile.range() == 10 && !tile.targetsPlayers() && !tile.active() && base.getValue(BlockBeecon.BEAM) && base.getValue(BlockBeecon.SOUND),
                    "Beecon defaults differ");
            for (EnumFacing face : EnumFacing.values()) require(tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, face) == tile.tank(), "Missing Beecon capability on " + face);
            require(tile.tank().getCapacity() == 64000 && tile.tank().fill(new FluidStack(FluidRegistry.WATER, 1000), true) == 0, "Wrong Beecon capacity or fuel filter");
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.STICK));
            require(activate(world, player, pos) && !world.getBlockState(pos).getValue(BlockBeecon.BEAM), "Stick did not toggle beam");
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Blocks.WOOL, 1, 2));
            require(activate(world, player, pos) && !world.getBlockState(pos).getValue(BlockBeecon.SOUND), "Coloured wool did not toggle sound");
            IBlockState wet = WaterloggedBlockApi.withWaterlogged(world.getBlockState(pos), true);
            world.setBlockState(pos, wet);
            require(WaterloggedBlockApi.isWaterlogged(world, pos) && !wet.getValue(BlockBeecon.BEAM) && !wet.getValue(BlockBeecon.SOUND)
                    && get(world, pos) == tile, "FFD waterlogging lost a flag or replaced the Beecon tile");
            world.setBlockState(pos, WaterloggedBlockApi.withWaterlogged(wet, false));
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(plain.bucket()));
            require(activate(world, player, pos) && tile.tank().getFluidAmount() == 1000 && player.getHeldItemMainhand().getItem() == Items.BUCKET, "Beecon rejected honey bucket");
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.GLASS_BOTTLE));
            require(activate(world, player, pos) && tile.tank().getFluidAmount() == 750
                    && player.getHeldItemMainhand().getItem() == FFDItems.HONEY_BOTTLE, "Beecon glass bottle extraction disagrees");
            require(activate(world, player, pos) && tile.tank().getFluidAmount() == 1000 && player.getHeldItemMainhand().getItem() == Items.GLASS_BOTTLE, "Beecon honey bottle filling disagrees");

            world.setBlockState(pos.down(), HoneyPotContent.POT.getDefaultState());
            TileHoneyPot below = (TileHoneyPot) world.getTileEntity(pos.down());
            below.tank().fill(new FluidStack(rainbow.fluid(), 500), true);
            world.setTotalWorldTime(81);
            tile.update();
            require(tile.tank().getFluidAmount() == 1000 && below.tank().getFluidAmount() == 500, "Beecon lost incompatible fluid while pulling");
            below.tank().drain(500, true);
            below.tank().fill(new FluidStack(plain.fluid(), 500), true);
            tile.update();
            require(tile.tank().getFluidAmount() == 1250 && below.tank().getFluidAmount() == 250, "Beecon must pull exactly 250 mB per tick via the top side");
            world.setBlockToAir(pos.down());
            ContainerBeecon menu = new ContainerBeecon(player.inventory, tile);
            BeeconEffect calm = tile.availableEffects().get(0);
            require(tile.availableEffects().size() == 1 && calm.potion == CalmingContent.CALMING && calm.cost == 10F, "Wrong effects on ordinary honey");
            verifyPulse(world, player, tile, menu, calm);
            menu.change(player, Setting.RANGE, 256, 0);
            require(tile.range() == 50 && tile.drainAmount() == 18, "Range clamp or consumption rounding differs");
            menu.change(player, Setting.EFFECT_ON, Potion.getIdFromPotion(MobEffects.INSTANT_DAMAGE), 7);
            require(tile.drainAmount() == 18, "Beecon accepted an effect not in the fuel's data");
            tile.tank().drain(TileBeecon.CAPACITY, true);
            tile.tank().fill(new FluidStack(rainbow.fluid(), 12_000), true);
            require(tile.selected(calm) && tile.availableEffects().size() == 6, "Fuel replacement lost a selection or the rainbow data");
            BeeconEffect strength = tile.availableEffects().stream().filter(effect -> effect.potion == MobEffects.STRENGTH).findFirst().orElse(null);
            require(strength != null && strength.cost == 87F, "Rainbow Honey strength cost differs");
            select(player, menu, strength);
            menu.change(player, Setting.TARGET, 1, 0);
            require(tile.range() == 50 && tile.targetsPlayers() && tile.drainAmount() == 162, "Multi-effect sum changed");
            world.setTotalWorldTime(160);
            player.removePotionEffect(MobEffects.STRENGTH);
            tile.update();
            require(player.getActivePotionEffect(MobEffects.STRENGTH) != null && player.getActivePotionEffect(MobEffects.STRENGTH).getDuration() == 120,
                    "Player targeting did not cast the selected effect across height");
            TileEntity nbt = TileEntity.create(world, tile.writeToNBT(new NBTTagCompound()));
            require(nbt instanceof TileBeecon, "Beecon tile ID missing from NBT");
            TileBeecon replay = (TileBeecon) nbt;
            require(replay.active() && replay.selected(calm) && replay.selected(strength) && replay.range() == 50 && replay.targetsPlayers()
                    && FluidStack.areFluidStackTagsEqual(replay.tank().getFluid(), tile.tank().getFluid())
                    && replay.tank().getFluidAmount() == tile.tank().getFluidAmount() && replay.tank().getFluid().getFluid() == rainbow.fluid(), "Beecon NBT lost settings or fuel");
            List<ItemStack> drops = BLOCK.getDrops(world, pos, world.getBlockState(pos), 0);
            require(drops.size() == 1 && drops.get(0).getItem() == Item.getItemFromBlock(BLOCK) && !drops.get(0).hasTagCompound(), "Beecon loot copied components missing from the pinned loot table");
        } finally {
            world.setTotalWorldTime(oldTime);
            player.removePotionEffect(CalmingContent.CALMING);
            player.removePotionEffect(MobEffects.STRENGTH);
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            player.setGameType(game);
            world.setBlockToAir(pos);
            world.setBlockToAir(pos.down());
        }
        FMLLog.log.info("[coal smoke] Verified Beecon map, bucket/bottles, 64 B capacity, lower tank, cost/range, both target modes, disruption, NBT and Calming brewing");
    }

    private void verifyPulse(WorldServer world, EntityPlayerMP player, TileBeecon tile, ContainerBeecon menu, BeeconEffect calm) {
        BlockPos pos = tile.getPos();
        EntityBee nativeBee = bee(world, new ResourceLocation("farmers_future_delight", "bee"), pos.up(50));
        EntityResourcefulBee near = (EntityResourcefulBee) bee(world, PortContent.id("coal_bee"), pos.up(45));
        EntityResourcefulBee far = (EntityResourcefulBee) bee(world, PortContent.id("ender_bee"), pos.east(13));
        try {
            world.setTotalWorldTime(80);
            tile.update();
            require(near.hasDisruptorInRange() && !far.hasDisruptorInRange() && !near.isPotionActive(calm.potion) && tile.tank().getFluidAmount() == 1250,
                    "Inactive Beecon should disrupt only in column range without draining");
            select(player, menu, calm);
            require(tile.active() && tile.drainAmount() == 4, "Default honey Calming should drain 4 mB/t at range 10");
            world.setTotalWorldTime(81);
            tile.update();
            require(tile.tank().getFluidAmount() == 1246 && !near.isPotionActive(calm.potion), "Beecon cast between 80-tick pulses");
            world.setTotalWorldTime(160);
            tile.update();
            require(tile.tank().getFluidAmount() == 1242 && nativeBee.isPotionActive(calm.potion) && near.isPotionActive(calm.potion) && !far.isPotionActive(calm.potion),
                    "Beecon did not cast to both bee types inside the range");
            CalmingContent.CALMING.performEffect(nativeBee, 0);
            require(nativeBee.getAnger() == 0 && nativeBee.getAttackTarget() == null, "Calming failed to stop FFD bee anger");
            near.removePotionEffect(calm.potion);
            tile.tank().drain(tile.tank().getFluidAmount() - 3, true);
            tile.update();
            require(!tile.active() && tile.tank().getFluidAmount() == 3 && !near.isPotionActive(calm.potion), "Beecon partially consumed fuel or cast without enough honey");
        } finally {
            nativeBee.setDead(); near.setDead(); far.setDead();
        }
    }

    private static EntityBee bee(WorldServer world, ResourceLocation id, BlockPos pos) {
        EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(id, world);
        require(bee != null, "Missing Beecon bee: " + id);
        bee.setNoAI(true);
        bee.setAnger(120);
        bee.setPosition(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        require(world.spawnEntity(bee), "Could not spawn Beecon bee: " + id);
        return bee;
    }

    private static void select(EntityPlayerMP player, ContainerBeecon menu, BeeconEffect effect) {
        menu.change(player, Setting.EFFECT_ON, Potion.getIdFromPotion(effect.potion), effect.cost);
    }

    void tick(WorldServer world, EntityPlayerMP player, boolean ready) {
        if (completed || !ready) return;
        if (!opened) {
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            require(activate(world, player, guiPos) && player.openContainer instanceof ContainerBeecon, "Beecon did not open from a real block interaction");
            opened = true;
            openTick = world.getTotalWorldTime();
        } else if (clientSynced) {
            TileBeecon tile = get(world, guiPos);
            IBlockState state = world.getBlockState(guiPos);
            require(tile.targetsPlayers() && tile.range() == 50 && tile.active() && !state.getValue(BlockBeecon.BEAM)
                    && !state.getValue(BlockBeecon.SOUND) && tile.tank().getFluidAmount() < GUI_FUEL, "Beecon controls were not applied on the server");
            player.closeScreen();
            player.removePotionEffect(tile.availableEffects().get(0).potion);
            world.setBlockToAir(guiPos);
            completed = true;
            FMLLog.log.info("[coal smoke] Verified original Beecon GUI art, all settings sent by client clicks, fuel drain and client state updates");
        } else if (world.getTotalWorldTime() - openTick >= 160) {
            TileBeecon tile = get(world, guiPos);
            throw new IllegalStateException("Beecon controls did not sync: clicked=" + clicked + ", container=" + player.openContainer.getClass().getSimpleName()
                    + ", range=" + tile.range() + ", target=" + tile.targetsPlayers() + ", active=" + tile.active() + ", fuel=" + tile.tank().getFluidAmount());
        }
    }

    void clientTick(Minecraft client) {
        if (!(client.currentScreen instanceof GuiBeecon) || !(client.player.openContainer instanceof ContainerBeecon)) return;
        GuiBeecon gui = (GuiBeecon) client.currentScreen;
        ContainerBeecon menu = (ContainerBeecon) client.player.openContainer;
        TileBeecon tile = menu.tile();
        if (!guiPos.equals(tile.getPos()) || tile.availableEffects().size() != 6) return;
        require(menu.inventorySlots.size() == 36, "Beecon menu gained extra storage slots");
        if (!clicked) {
            try {
                Method click = GuiBeecon.class.getDeclaredMethod("mouseClicked", int.class, int.class, int.class);
                click.setAccessible(true);
                Method release = GuiBeecon.class.getDeclaredMethod("mouseReleased", int.class, int.class, int.class);
                release.setAccessible(true);
                int left = (gui.width - 180) / 2, top = (gui.height - 199) / 2;
                verifyGuiTooltips(client, gui, left, top);
                for (int[] xy : new int[][]{{43, 22}, {81, 22}, {96, 22}, {111, 22}, {119, 77}}) {
                    click.invoke(gui, left + xy[0], top + xy[1], 0);
                    release.invoke(gui, left + xy[0], top + xy[1], 0);
                }
                clicked = true;
            } catch (ReflectiveOperationException e) { throw new IllegalStateException("Could not click the Beecon widgets", e); }
        } else {
            IBlockState state = client.world.getBlockState(guiPos);
            if (tile.range() == 50 && tile.targetsPlayers() && tile.active() && tile.selected(tile.availableEffects().get(0))
                    && tile.tank().getFluidAmount() < GUI_FUEL && !state.getValue(BlockBeecon.BEAM) && !state.getValue(BlockBeecon.SOUND)) clientSynced = true;
        }
    }

    private static void verifyGuiTooltips(Minecraft client, GuiBeecon gui, int left, int top) throws ReflectiveOperationException {
        String language = client.getLanguageManager().getCurrentLanguage().getLanguageCode();
        boolean zh = "zh_cn".equals(language);
        if (!zh && !"en_us".equals(language)) return;

        Method tooltip = GuiBeecon.class.getDeclaredMethod("tooltipAt", int.class, int.class, boolean.class);
        tooltip.setAccessible(true);
        NumberFormat number = NumberFormat.getNumberInstance();
        String fuelName = zh ? "彩虹蜂蜜" : "Rainbow Honey";
        Object tank = tooltip.invoke(gui, left + 24, top + 50, false);
        Object shiftTank = tooltip.invoke(gui, left + 24, top + 50, true);
        Object effect = tooltip.invoke(gui, left + 43, top + 22, false);
        require(Arrays.asList(fuelName, number.format(9.137D) + (zh ? " 桶" : " Buckets")).equals(tank),
                "Wrong " + language + " Beecon tank tooltip: " + tank);
        require(Arrays.asList(fuelName, number.format(GUI_FUEL) + " mB").equals(shiftTank),
                "Wrong " + language + " Beecon Shift tank tooltip: " + shiftTank);
        require((zh ? Arrays.asList("速度", "消耗：15.0mb/t") : Arrays.asList("Speed", "Drains: 15.0mb/t")).equals(effect),
                "Wrong " + language + " Beecon effect tooltip: " + effect);
        FMLLog.log.info("[coal smoke] Beecon {} tooltips: tank={}, shift={}, effect={}", language, tank, shiftTank, effect);
    }

    boolean isComplete() { return completed; }

    private static TileBeecon get(WorldServer world, BlockPos pos) { return (TileBeecon) world.getTileEntity(pos); }

    private static boolean activate(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        return BLOCK.onBlockActivated(world, pos, world.getBlockState(pos), player, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F);
    }
}
