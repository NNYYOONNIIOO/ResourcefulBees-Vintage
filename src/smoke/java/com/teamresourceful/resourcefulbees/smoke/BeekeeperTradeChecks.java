package com.teamresourceful.resourcefulbees.smoke;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.ContainerMerchant;
import net.minecraft.inventory.InventoryMerchant;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.client.GuiModernMerchant;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.network.PacketMerchantState;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** Called only by an opt-in smoke driver; never claims a job or completes a sale on behalf of FFD. */
final class BeekeeperTradeChecks {
    static final String MODE = "resourcefulbees.smoke.beekeeperTrades";
    private static final String WORLD = "ResourcefulBeesBeekeeperTrades";
    private static final String STATION_CONFIG = "config/farmers_future_delight/workstations/profession_workstations.json";
    private static final ResourceLocation PROFESSION = id("beekeeper");
    private static final ResourceLocation NEST = id("nest/oak/1");
    private static final ResourceLocation ROSE = id("gold_rose_bush");
    private static final ResourceLocation WAX = id("wax");
    private static final ResourceLocation JAR = id("bee_jar");
    private static final Set<ResourceLocation> TIER_TWO = new HashSet<>(Arrays.asList(
            id("scraper"), id("smoker"), id("honey_dipper"), id("bee_box")));
    private static final long IDLE_TIME = 1000;
    private static final long WORK_TIME = 4000;
    private static final int PAYMENT_SLOT = 0;
    private static final int RESULT_SLOT = 2;

    private enum Phase { FIND_STATION, OPEN, FUND, BUY, RETURN_PAYMENT, CLOSE, BEFORE_WORK, RESTOCK, PROMOTION,
        CLIENT_OFFERS, CLOSE_PROMOTED, WORK_PARITY }

    // Everything except these two handoffs lives on one game thread. Tasks capture only ids and quote copies.
    private final ResourceLocation stationId;
    private final boolean stopAfterFirstSale;
    private final boolean checkWorkParity;
    private BeekeeperWorkChecks work;
    private volatile Predicate<Minecraft> requested;
    private volatile Predicate<Minecraft> handled;
    private Phase phase;
    private long enteredAt;
    private EntityVillager villager;
    private BlockPos station;
    private boolean sawPendingStation;
    private NBTTagCompound firstQuote;
    private NBTTagCompound secondQuote;
    private FFDModernMerchantRecipe wax;
    private ItemStack goods;
    private Item currency;
    private int roses = 32;
    private int bill;
    private int sales;
    private int initialTradeStat;
    private int demandBeforeWork;

    BeekeeperTradeChecks() {
        this(NEST, false);
    }

    BeekeeperTradeChecks(ResourceLocation stationId, boolean stopAfterFirstSale) {
        this(stationId, stopAfterFirstSale, false);
    }

    BeekeeperTradeChecks(ResourceLocation stationId, boolean stopAfterFirstSale, boolean checkWorkParity) {
        this.stationId = stationId;
        this.stopAfterFirstSale = stopAfterFirstSale;
        this.checkWorkParity = checkWorkParity;
    }

    void launch(Minecraft client) {
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ffd != null && "1.7.1".equals(ffd.getVersion()) && FFDConfig.modernVillagerSystem,
                "Requires FFD 1.7.1 (9983436) with modernVillagerSystem enabled");
        require(Files.isRegularFile(client.mcDataDir.toPath().resolve(STATION_CONFIG)), "FFD did not finish loading its workstation configuration");
        require(!Files.exists(client.mcDataDir.toPath().resolve("saves").resolve(WORLD)), "Use a fresh beekeeper smoke run directory");
        client.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT));
    }

    void observe(Minecraft client) {
        Predicate<Minecraft> task = requested;
        if (task != null && task != handled && client.world != null && client.player != null && task.test(client)) handled = task;
    }

    boolean tick(WorldServer world, EntityPlayerMP player) {
        if (phase == null) setUp(world, player);
        require(villager.isEntityAlive(), "Lost the fixture villager in " + phase);
        require(phase == Phase.WORK_PARITY || world.getTotalWorldTime() - enteredAt <= 1000,
                "Timed out in " + phase + " after " + sales + " sales (site=" + FFDWorkstationLifecycle.getWorkstation(villager)
                        + ", pending=" + FFDWorkstationLifecycle.getPotentialWorkstation(villager) + ")");
        switch (phase) {
            case FIND_STATION:
                if (work != null) work.checkUnreachableFree();
                sawPendingStation |= station.equals(FFDWorkstationLifecycle.getPotentialWorkstation(villager));
                if (!station.equals(FFDWorkstationLifecycle.getWorkstation(villager))) break;
                require(sawPendingStation && villager.getDistanceSqToCenter(station) < 4.0D,
                        "Villager did not discover and approach the nest");
                assertAssigned(world);
                if (work != null) work.initialClaim();
                FMLLog.log.info("[beekeeper trade smoke] Found, approached and claimed {} at {}", stationId, station);
                open(world, player);
                break;
            case OPEN:
                if (!(player.openContainer instanceof ContainerMerchant) || villager.getCustomer() != player) break;
                assertAssigned(world);
                selectWax(world, player);
                break;
            case FUND:
                InventoryMerchant inventory = menu(player).getMerchantInventory();
                if (inventory.getCurrentRecipe() != wax) break;
                require(balance(player) == roses, "FFD selection did not preserve the player's payment balance");
                bill = wax.getItemToBuy().getCount();
                goods = wax.getItemToSell().copy();
                int window = player.openContainer.windowId;
                int hotbar = sales;
                ItemStack quote = goods.copy();
                requested = client -> buyOnce(client, window, hotbar, quote);
                enter(world, Phase.BUY);
                break;
            case BUY:
                ItemStack received = player.inventory.getStackInSlot(sales);
                if (received.isEmpty()) break;
                require(ItemStack.areItemStacksEqual(goods, received), "Wrong wax stack delivered to the player");
                roses -= bill;
                require(balance(player) == roses, "Wrong number of gold roses consumed on sale " + (sales + 1));
                sales++;
                require(player.getStatFile().readStat(StatList.TRADED_WITH_VILLAGER) == initialTradeStat + sales,
                        "Expected exactly one native transaction per result click");
                require(FFDVillagerRestocking.getExperience(villager) == 3 * sales && wax.getToolUses() == (sales == 4 ? 1 : sales),
                        "Wrong merchant XP or uses after sale " + sales);
                if (stopAfterFirstSale) {
                    assertAssigned(world);
                    assertRank(1, 3);
                    FMLLog.log.info("[beekeeper trade smoke] Verified one paid sale at {} with native stat, payment, goods, uses and XP", stationId);
                    return true;
                }
                if (sales < 3) {
                    enter(world, Phase.FUND);
                } else if (sales == 3) {
                    assertRank(1, 9);
                    int paymentWindow = player.openContainer.windowId;
                    ItemStack remaining = menu(player).getMerchantInventory().getStackInSlot(PAYMENT_SLOT).copy();
                    require(!remaining.isEmpty() && remaining.getItem() == currency, "Missing leftover payment after three sales");
                    requested = client -> returnPayment(client, paymentWindow, remaining);
                    enter(world, Phase.RETURN_PAYMENT);
                } else {
                    enter(world, Phase.PROMOTION);
                }
                break;
            case RETURN_PAYMENT:
                if (!menu(player).getMerchantInventory().getStackInSlot(PAYMENT_SLOT).isEmpty()) break;
                require(balance(player) == roses, "Shift-clicking the payment did not restore the player's balance");
                int closeWindow = player.openContainer.windowId;
                requested = client -> close(client, closeWindow);
                enter(world, Phase.CLOSE);
                break;
            case CLOSE:
                if (player.openContainer != player.inventoryContainer || villager.isTrading()) break;
                require(balance(player) == roses, "Closing the empty menu changed the player's balance");
                enter(world, Phase.BEFORE_WORK);
                break;
            case BEFORE_WORK:
                require(wax.getToolUses() == 3, "Offer refilled outside the work window");
                if (world.getTotalWorldTime() - enteredAt < 40) break;
                demandBeforeWork = wax.getDemand();
                if (work != null) work.beforeWork();
                world.setWorldTime(WORK_TIME);
                enter(world, Phase.RESTOCK);
                break;
            case RESTOCK:
                if (wax.getToolUses() != 0) break;
                assertAssigned(world);
                require(villager.getEntityData().getLong(FFDVillagerRestocking.LAST_WORKED_TAG) > enteredAt,
                        "Refill did not come from a scheduled work tick at the nest");
                require(wax.getDemand() == demandBeforeWork + 6 - wax.getMaxTradeUses(), "Unexpected demand after refill");
                assertRank(1, 9);
                MerchantRecipeList refilled = villager.getRecipes(null);
                require(refilled.size() == 2, "A below-threshold restock added offers");
                assertOriginalQuotes(refilled);
                if (work != null) work.firstWork();
                FMLLog.log.info("[beekeeper trade smoke] Three paid sales; the work tick refilled at 9 XP without advancing the tier");
                world.setWorldTime(IDLE_TIME);
                open(world, player);
                break;
            case PROMOTION:
                if (FFDVillagerRestocking.getLevel(villager) < 2) break;
                assertRank(2, 12);
                MerchantRecipeList promoted = villager.getRecipes(player);
                require(promoted.size() == 4, "The fourth sale did not add exactly two offers");
                assertOriginalQuotes(promoted);
                ResourceLocation a = sold(promoted.get(2));
                ResourceLocation b = sold(promoted.get(3));
                require(TIER_TWO.contains(a) && TIER_TWO.contains(b) && !a.equals(b), "Expected two distinct bundled tier-two offers");
                int promotedWindow = menu(player).windowId;
                requested = client -> showingOffers(client, promotedWindow, 4);
                enter(world, Phase.CLIENT_OFFERS);
                break;
            case CLIENT_OFFERS:
                if (requested != handled) break;
                FMLLog.log.info("[beekeeper trade smoke] Fourth paid sale promoted at 12 XP; client received all four offers");
                if (work == null) return true;
                int promotedMenu = menu(player).windowId;
                requested = client -> close(client, promotedMenu);
                enter(world, Phase.CLOSE_PROMOTED);
                break;
            case CLOSE_PROMOTED:
                if (villager.isTrading() || player.openContainer instanceof ContainerMerchant) break;
                work.startReplacement();
                enter(world, Phase.WORK_PARITY);
                break;
            case WORK_PARITY:
                if (!work.tick()) break;
                assertRank(2, 12);
                MerchantRecipeList retained = villager.getRecipes(null);
                require(retained.size() == 4, "Worksite replacement dropped promoted trades");
                assertOriginalQuotes(retained);
                return true;
        }
        return false;
    }

    private void setUp(WorldServer world, EntityPlayerMP player) {
        require(WORLD.equals(world.getWorldInfo().getWorldName()) && !player.capabilities.isCreativeMode && !player.isSpectator(),
                "Only run against the fresh survival smoke save");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(IDLE_TIME);
        BlockPos floor = new BlockPos(player.posX, 72, player.posZ);
        station = floor.up().east(6);
        Block site = ForgeRegistries.BLOCKS.getValue(stationId);
        require(site != null && stationId.equals(site.getRegistryName()), "Missing workstation " + stationId);
        List<FFDProfessionWorkstations.WorkstationMapping> mappings = FFDProfessionWorkstations.getMappings(PROFESSION, "beekeeper");
        require(mappings.size() == 1 && !mappings.get(0).usesOrdinaryChestFallback()
                        && mappings.get(0).matches(site.getDefaultState()),
                "The FFD beekeeper mapping does not accept " + stationId);
        for (int x = -3; x <= 10; x++) for (int z = -4; z <= 4; z++) {
            BlockPos ground = floor.add(x, 0, z);
            world.setBlockState(ground, Blocks.STONE.getDefaultState());
            if (x == -3 || x == 10 || z == -4 || z == 4) {
                world.setBlockState(ground.up(), Blocks.STONE.getDefaultState());
                world.setBlockState(ground.up(2), Blocks.STONE.getDefaultState());
            }
        }
        world.setBlockState(station, site.getDefaultState());
        require(world.getBlockState(station).getBlock() == site, "Failed to place the mapped worksite");
        player.setPositionAndUpdate(floor.getX() + 0.5D, floor.getY() + 1, floor.getZ() + 2.5D);
        currency = ForgeRegistries.ITEMS.getValue(ROSE);
        require(currency != null && currency != Items.AIR && ROSE.equals(currency.getRegistryName()), "Missing gold rose currency");
        player.inventory.clear();
        player.inventory.setInventorySlotContents(9, new ItemStack(currency, roses));
        player.inventoryContainer.detectAndSendChanges();
        initialTradeStat = player.getStatFile().readStat(StatList.TRADED_WITH_VILLAGER);
        villager = new EntityVillager(world);
        villager.setPosition(floor.getX() + 0.5D, floor.getY() + 1, floor.getZ() + 0.5D);
        // Deterministic equivalent of an unemployed spawn; all later job search and binding is live FFD AI.
        FFDProfessionWorkstations.markProfessionUnassigned(villager);
        if (checkWorkParity) work = new BeekeeperWorkChecks(world, villager, floor, station);
        require(world.spawnEntity(villager) && FFDProfessionWorkstations.isProfessionUnassigned(villager), "Could not spawn an unemployed villager");
        enter(world, Phase.FIND_STATION);
    }

    private void open(WorldServer world, EntityPlayerMP player) {
        BlockPos feet = new BlockPos(villager.posX, station.getY(), villager.posZ);
        for (EnumFacing side : EnumFacing.HORIZONTALS) {
            BlockPos pos = feet.offset(side, 2);
            if (world.isAirBlock(pos) && world.isAirBlock(pos.up()) && !world.isAirBlock(pos.down())) {
                player.setPositionAndUpdate(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
                int target = villager.getEntityId();
                requested = client -> interact(client, target);
                enter(world, Phase.OPEN);
                return;
            }
        }
        throw new IllegalStateException("No floor space for the player near the claimed nest");
    }

    private void selectWax(WorldServer world, EntityPlayerMP player) {
        assertRank(1, 3 * sales);
        MerchantRecipeList offers = villager.getRecipes(player);
        require(offers.size() == 2, "Expected exactly two novice offers in the opened menu");
        int index = WAX.equals(sold(offers.get(0))) ? 0 : 1;
        require(offers.get(index) instanceof FFDModernMerchantRecipe && WAX.equals(sold(offers.get(index)))
                        && JAR.equals(sold(offers.get(1 - index))), "Missing bundled novice wax or bee jar offer");
        wax = (FFDModernMerchantRecipe) offers.get(index);
        int baseCost = wax.getBaseCost().getCount();
        int output = wax.getItemToSell().getCount();
        require(wax.getBaseCost().getItem() == currency && baseCost >= 1 && baseCost <= 2
                        && wax.getSecondItemToBuy().isEmpty() && wax.getMaxTradeUses() == 12 && wax.getVillagerExperience() == 3
                        && output >= 1 && output <= 4 && wax.getToolUses() == 0, "Wrong original novice wax quote");
        if (sales == 0) {
            firstQuote = quote(offers.get(0));
            secondQuote = quote(offers.get(1));
        } else {
            assertOriginalQuotes(offers);
        }
        int window = player.openContainer.windowId;
        requested = client -> select(client, window, index);
        enter(world, Phase.FUND);
    }

    private void assertAssigned(WorldServer world) {
        FFDWorkstationData claims = FFDWorkstationData.get(world);
        require(PROFESSION.equals(villager.getProfessionForge().getRegistryName())
                        && "beekeeper".equals(FFDProfessionWorkstations.getCareerName(villager))
                        && !FFDProfessionWorkstations.isProfessionUnassigned(villager)
                        && station.equals(FFDWorkstationLifecycle.getWorkstation(villager))
                        && claims.isClaimed(station) && !claims.isClaimedByOther(station, villager.getUniqueID()),
                "The villager does not own the mapped workstation as a beekeeper");
    }

    private void assertRank(int rank, int xp) {
        require(FFDVillagerRestocking.getExperience(villager) == xp && FFDVillagerRestocking.getLevel(villager) == rank
                        && villager.writeToNBT(new NBTTagCompound()).getInteger("CareerLevel") == rank,
                "Expected server-side rank " + rank + " at " + xp + " XP");
    }

    private void assertOriginalQuotes(MerchantRecipeList offers) {
        require(firstQuote.equals(quote(offers.get(0))) && secondQuote.equals(quote(offers.get(1))), "Novice offers were rerolled");
    }

    private static NBTTagCompound quote(MerchantRecipe recipe) {
        NBTTagCompound tag = recipe.writeToTags();
        tag.removeTag("uses");
        tag.getCompoundTag(FFDModernMerchantRecipe.DATA_TAG).removeTag("demand");
        return tag;
    }

    private int balance(EntityPlayerMP player) {
        int owned = 0;
        for (ItemStack stack : player.inventory.mainInventory) if (stack.getItem() == currency) owned += stack.getCount();
        if (player.openContainer instanceof ContainerMerchant) {
            InventoryMerchant payment = menu(player).getMerchantInventory();
            for (int i = 0; i < 2; i++) if (payment.getStackInSlot(i).getItem() == currency) owned += payment.getStackInSlot(i).getCount();
        }
        return owned;
    }

    private ContainerMerchant menu(EntityPlayerMP player) {
        require(player.openContainer instanceof ContainerMerchant && villager.getCustomer() == player, "The client lost its merchant window");
        return (ContainerMerchant) player.openContainer;
    }

    private static boolean interact(Minecraft client, int id) {
        Entity target = client.world.getEntityByID(id);
        if (!(target instanceof EntityVillager) || client.player.getDistanceSq(target) >= 9.0D
                || client.player.openContainer != client.player.inventoryContainer) return false;
        client.playerController.interactWithEntity(client.player, target, EnumHand.MAIN_HAND);
        return true;
    }

    private static boolean select(Minecraft client, int window, int index) {
        if (!showingOffers(client, window, 2)) return false;
        GuiModernMerchant screen = (GuiModernMerchant) client.currentScreen;
        // Exercise the real FFD merchant row click. Setting just the container index leaves the
        // screen's selection at zero; the state packet after a sale then resets the client recipe.
        // Row rectangles in this pinned two-offer screen start at local (5, 18) with a 20 px stride.
        try {
            ReflectionHelper.findMethod(GuiModernMerchant.class, "mouseClicked", "func_73864_a",
                    int.class, int.class, int.class).invoke(screen, screen.getGuiLeft() + 50,
                    screen.getGuiTop() + 28 + 20 * index, 0);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Could not click the pinned FFD merchant offer", failure);
        }
        Integer selected = ObfuscationReflectionHelper.getPrivateValue(GuiModernMerchant.class, screen, "selection");
        require(selected == index, "The real FFD GUI did not select the wax row " + index);
        FMLLog.log.info("[beekeeper trade input] Selected wax row {} (zero-based)", index);
        return true;
    }

    private static boolean buyOnce(Minecraft client, int window, int hotbar, ItemStack quote) {
        if (!merchantWindow(client, window) || !ItemStack.areItemStacksEqual(client.player.openContainer.getSlot(RESULT_SLOT).getStack(), quote)
                || !client.player.inventory.getStackInSlot(hotbar).isEmpty()) return false;
        // A number-key click moves one result directly to an empty hotbar slot, unlike repeatable shift-click.
        client.playerController.windowClick(window, RESULT_SLOT, hotbar, ClickType.SWAP, client.player);
        return true;
    }

    private static boolean returnPayment(Minecraft client, int window, ItemStack remaining) {
        if (!merchantWindow(client, window)
                || !ItemStack.areItemStacksEqual(client.player.openContainer.getSlot(PAYMENT_SLOT).getStack(), remaining)) return false;
        // 1.12.2 drops occupied payment slots on close; a normal input shift-click puts the roses back in inventory.
        client.playerController.windowClick(window, PAYMENT_SLOT, 0, ClickType.QUICK_MOVE, client.player);
        return true;
    }

    private static boolean close(Minecraft client, int window) {
        if (!merchantWindow(client, window)) return false;
        client.player.closeScreen();
        return true;
    }

    private static boolean showingOffers(Minecraft client, int window, int size) {
        if (!merchantWindow(client, window)) return false;
        // Read the state already consumed by the actual GUI; no packet injection or fake merchant.
        PacketMerchantState packet = ObfuscationReflectionHelper.getPrivateValue(GuiModernMerchant.class,
                (GuiModernMerchant) client.currentScreen, "state");
        return packet != null && packet.getWindowId() == window && packet.getOffers().getTagList("Recipes", 10).tagCount() == size;
    }

    private static boolean merchantWindow(Minecraft client, int window) {
        return client.currentScreen instanceof GuiModernMerchant && client.player.openContainer instanceof ContainerMerchant
                && client.player.openContainer.windowId == window;
    }

    private void enter(WorldServer world, Phase next) {
        phase = next;
        enteredAt = world.getTotalWorldTime();
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
    private static ResourceLocation sold(MerchantRecipe recipe) { return recipe.getItemToSell().getItem().getRegistryName(); }
    private static void require(boolean condition, String detail) { if (!condition) throw new IllegalStateException(detail); }
}
