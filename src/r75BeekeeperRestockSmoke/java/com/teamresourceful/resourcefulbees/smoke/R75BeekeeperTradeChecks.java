package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.ContainerMerchant;
import net.minecraft.inventory.InventoryMerchant;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.client.GuiModernMerchant;
import xy177.farmersfuturedelight.common.network.PacketMerchantState;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.util.List;
import java.util.function.Predicate;

import static com.teamresourceful.resourcefulbees.smoke.R75BeekeeperRestockProbe.*;

/** R74's real client input protocol, narrowed to three paid wax sales and a normal close. */
final class R75BeekeeperTradeChecks {
    static final ResourceLocation ROSE = new ResourceLocation("resourcefulbees:gold_rose_bush");
    static final ResourceLocation WAX = new ResourceLocation("resourcefulbees:wax");
    static final ResourceLocation JAR = new ResourceLocation("resourcefulbees:bee_jar");
    private static final int PAYMENT_SLOT = 0;
    private static final int RESULT_SLOT = 2;
    private static final int INITIAL_ROSES = 32;

    // Client actions carry only primitive IDs and copies, never server entities/menus.
    private volatile Predicate<Minecraft> requested;
    private volatile Predicate<Minecraft> handled;
    private enum Stage { CLAIM, WARM_WORK, OPEN, BUY_READY, BUY, CLIENT_RANK, RETURN_PAYMENT, CLOSE }
    private Stage stage = Stage.CLAIM;
    private long enteredAt;
    final EntityVillager villager;
    final BlockPos station;
    private final Item currency;
    private final SoundTrace audio;
    private final int initialStat;
    private int roses = INITIAL_ROSES;
    private int waxRow;
    private int bill;
    private ItemStack goods;
    private FFDModernMerchantRecipe wax;
    private boolean approached;
    private JsonObject unused;
    private final JsonArray sales = new JsonArray();

    R75BeekeeperTradeChecks(WorldServer server, EntityPlayerMP player) {
        World world = server;
        require(!player.capabilities.isCreativeMode && !player.isSpectator(), "Writer must be a survival player");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(IDLE_TIME);
        BlockPos spawn = world.getSpawnPoint();
        BlockPos floor = new BlockPos((spawn.getX() & ~15) + 4, 72, (spawn.getZ() & ~15) + 7);
        station = floor.up().east(6);
        Block nest = ForgeRegistries.BLOCKS.getValue(NEST);
        require(nest != null && NEST.equals(nest.getRegistryName()), "Oak nest missing");
        List<FFDProfessionWorkstations.WorkstationMapping> mappings = FFDProfessionWorkstations.getMappings(BEEKEEPER, "beekeeper");
        require(mappings.size() == 1 && !mappings.get(0).usesOrdinaryChestFallback()
                && mappings.get(0).matches(nest.getDefaultState()), "FFD did not map the oak nest");
        for (int x = -3; x <= 10; x++) for (int z = -4; z <= 4; z++) {
            BlockPos ground = floor.add(x, 0, z);
            world.setBlockState(ground, Blocks.STONE.getDefaultState());
            if (x == -3 || x == 10 || z == -4 || z == 4) {
                world.setBlockState(ground.up(), Blocks.STONE.getDefaultState());
                world.setBlockState(ground.up(2), Blocks.STONE.getDefaultState());
            }
        }
        require(world.setBlockState(station, nest.getDefaultState()), "Could not place mapped nest");
        player.setPositionAndUpdate(floor.getX() + 0.5D, floor.getY() + 1, floor.getZ() + 2.5D);
        currency = ForgeRegistries.ITEMS.getValue(ROSE);
        require(currency != null && ROSE.equals(currency.getRegistryName()), "Gold rose currency missing");
        player.inventory.clear();
        player.inventory.setInventorySlotContents(9, new ItemStack(currency, INITIAL_ROSES));
        player.inventoryContainer.detectAndSendChanges();
        initialStat = player.getStatFile().readStat(StatList.TRADED_WITH_VILLAGER);
        villager = new EntityVillager(server);
        villager.setPosition(floor.getX() + 0.5D, floor.getY() + 1.0D, floor.getZ() + 0.5D);
        villager.enablePersistence();
        // Only seed an unemployed spawn: actual AI discovers, approaches, and binds the site.
        FFDProfessionWorkstations.markProfessionUnassigned(villager);
        require(server.spawnEntity(villager) && FFDProfessionWorkstations.isProfessionUnassigned(villager),
                "Could not spawn unemployed villager");
        audio = new SoundTrace(world, villager, station);
        world.addEventListener(audio);
        enter(world, Stage.CLAIM);
    }

    void observe(Minecraft client) {
        Predicate<Minecraft> action = requested;
        if (action != null && action != handled && client.world != null && client.player != null && action.test(client)) handled = action;
    }

    boolean tick(WorldServer server, EntityPlayerMP player, JsonObject evidence) {
        World world = server;
        long now = world.getTotalWorldTime();
        if (now >= AGE_LIMIT || now - enteredAt > 1000 || !villager.isEntityAlive()) {
            throw new IllegalStateException("Writer stalled in " + stage + ": day=" + world.getWorldTime()
                    + ", distanceSq=" + villager.getDistanceSqToCenter(station) + ", approached=" + approached
                    + ", pending=" + FFDWorkstationLifecycle.getPotentialWorkstation(villager)
                    + ", claimed=" + FFDWorkstationLifecycle.getWorkstation(villager)
                    + ", sales=" + sales.size() + ", clientHandled=" + (requested == handled));
        }
        if (stage != Stage.CLAIM) require(ownsSite(server, villager, station), "Beekeeper lost the native ticket in " + stage);
        switch (stage) {
            case CLAIM:
                approached |= station.equals(FFDWorkstationLifecycle.getPotentialWorkstation(villager));
                if (!ownsSite(server, villager, station)) break;
                // FFD completes a pending claim within 2 blocks, but only continues travelling to
                // its assigned site during WORK. Switch schedules before requiring the 1.73 work radius.
                evidence.addProperty("claimed_distance_sq", villager.getDistanceSqToCenter(station));
                require(approached && audio.count == 0 && lastWorked(villager) == 0, "Missing native approach or unexpected idle work");
                waxRow = waxRow(villager.getRecipes(null));
                unused = state(villager);
                require(unused.get("xp").getAsInt() == 0 && unused.get("rank").getAsInt() == 1
                        && villager.getRecipes(null).stream().allMatch(offer -> offer.getToolUses() == 0), "Writer did not start with unused novice offers");
                evidence.add("unused", unused);
                world.setWorldTime(WORK_TIME);
                enter(world, Stage.WARM_WORK);
                break;
            case WARM_WORK:
                if (lastWorked(villager) == 0) break;
                JsonObject warm = state(villager);
                require(audio.count == 1 && lastWorked(villager) == now && modern(villager).getLong(WORK_CHECK) == now,
                        "Missing initial native work check at the nest");
                require(warm.get("offers").equals(unused.get("offers"))
                        && modern(villager).getInteger("restocksToday") == 0 && modern(villager).getLong("lastRestock") == 0,
                        "Unused offers should not consume a restock");
                evidence.add("warm", warm);
                evidence.add("warm_sound", audio.evidence());
                world.setWorldTime(IDLE_TIME);
                open(world, player);
                break;
            case OPEN:
                if (!(player.openContainer instanceof ContainerMerchant) || villager.getCustomer() != player) break;
                wax = (FFDModernMerchantRecipe) villager.getRecipes(player).get(waxRow);
                require(wax.getBaseCost().getItem() == currency && wax.getSecondItemToBuy().isEmpty()
                        && wax.getMaxTradeUses() == 12 && wax.getVillagerExperience() == 3 && wax.getToolUses() == 0,
                        "Wrong novice wax quote");
                int window = menu(player).windowId;
                int row = waxRow;
                evidence.addProperty("window", window);
                evidence.addProperty("wax_row", row);
                requested = client -> select(client, window, row);
                enter(world, Stage.BUY_READY);
                break;
            case BUY_READY:
                if (requested != handled || menu(player).getMerchantInventory().getCurrentRecipe() != wax) break;
                require(balance(player) == roses && wax.getToolUses() == sales.size(), "Wax selection changed payment or uses");
                bill = wax.getItemToBuy().getCount();
                goods = wax.getItemToSell().copy();
                require(bill >= 1 && bill <= 2 && WAX.equals(goods.getItem().getRegistryName())
                        && goods.getCount() >= 1 && goods.getCount() <= 4, "Wrong wax quote/payment");
                int buyWindow = menu(player).windowId, hotbar = sales.size();
                ItemStack quotedGoods = goods.copy();
                requested = client -> buyOnce(client, buyWindow, hotbar, quotedGoods);
                enter(world, Stage.BUY);
                break;
            case BUY:
                ItemStack received = player.inventory.getStackInSlot(sales.size());
                if (requested != handled || received.isEmpty()) break;
                require(ItemStack.areItemStacksEqual(goods, received), "Wrong wax output from result click");
                int n = sales.size() + 1;
                int before = roses;
                roses -= bill;
                int stat = player.getStatFile().readStat(StatList.TRADED_WITH_VILLAGER) - initialStat;
                int xp = FFDVillagerRestocking.getExperience(villager);
                require(balance(player) == roses && stat == n && wax.getToolUses() == n && xp == 3 * n,
                        "Wrong native payment, stat, uses, or XP on sale " + n);
                JsonObject sale = new JsonObject();
                sale.addProperty("tick", now);
                sale.addProperty("payment", bill);
                sale.addProperty("balance_before", before);
                sale.addProperty("balance_after", roses);
                sale.addProperty("wax_received", received.getCount());
                sale.addProperty("trade_stat_delta", stat);
                sale.addProperty("xp", xp);
                sale.addProperty("uses", wax.getToolUses());
                sales.add(sale);
                if (n < 3) enter(world, Stage.BUY_READY);
                else {
                    int rankWindow = menu(player).windowId;
                    requested = client -> showingOffers(client, rankWindow, 9);
                    enter(world, Stage.CLIENT_RANK);
                }
                break;
            case CLIENT_RANK:
                if (requested != handled) break;
                evidence.addProperty("gui_rank_at_nine_xp", 1);
                ItemStack remaining = menu(player).getMerchantInventory().getStackInSlot(PAYMENT_SLOT).copy();
                require(remaining.getItem() == currency && remaining.getCount() == roses, "Unexpected leftover payment");
                int paymentWindow = menu(player).windowId;
                requested = client -> returnPayment(client, paymentWindow, remaining);
                enter(world, Stage.RETURN_PAYMENT);
                break;
            case RETURN_PAYMENT:
                InventoryMerchant payment = menu(player).getMerchantInventory();
                if (requested != handled || !payment.getStackInSlot(PAYMENT_SLOT).isEmpty() || !payment.getStackInSlot(1).isEmpty()) break;
                int closeWindow = menu(player).windowId;
                requested = client -> close(client, closeWindow);
                enter(world, Stage.CLOSE);
                break;
            case CLOSE:
                if (requested != handled || player.openContainer != player.inventoryContainer || villager.isTrading()) break;
                require(balance(player) == roses && wax.getToolUses() == 3 && audio.count == 1
                        && lastWorked(villager) == audio.tick && modern(villager).getLong(WORK_CHECK) == audio.tick,
                        "Payment or work state changed during trading/close");
                evidence.add("sales", sales);
                evidence.addProperty("closed_tick", now);
                evidence.addProperty("closed_balance", roses);
                evidence.addProperty("closed_ui", true);
                return true;
        }
        return false;
    }

    private void open(World world, EntityPlayerMP player) {
        BlockPos feet = new BlockPos(villager.posX, station.getY(), villager.posZ);
        for (EnumFacing side : EnumFacing.HORIZONTALS) {
            BlockPos pos = feet.offset(side, 2);
            if (world.isAirBlock(pos) && world.isAirBlock(pos.up()) && !world.isAirBlock(pos.down())) {
                player.setPositionAndUpdate(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
                int target = villager.getEntityId();
                requested = client -> interact(client, target);
                enter(world, Stage.OPEN);
                return;
            }
        }
        throw new IllegalStateException("No player floor space near the oak nest");
    }

    private int balance(EntityPlayerMP player) {
        int owned = 0;
        for (ItemStack stack : player.inventory.mainInventory) if (stack.getItem() == currency) owned += stack.getCount();
        if (player.openContainer instanceof ContainerMerchant) {
            InventoryMerchant input = menu(player).getMerchantInventory();
            for (int i = 0; i < 2; i++) if (input.getStackInSlot(i).getItem() == currency) owned += input.getStackInSlot(i).getCount();
        }
        return owned;
    }

    private ContainerMerchant menu(EntityPlayerMP player) {
        require(player.openContainer instanceof ContainerMerchant && villager.getCustomer() == player, "Lost actual merchant window");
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
        if (!showingOffers(client, window, 0)) return false;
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

    private static boolean showingOffers(Minecraft client, int window, int xp) {
        if (!merchantWindow(client, window)) return false;
        // Read the state already consumed by the actual GUI; no packet injection or fake merchant.
        PacketMerchantState packet = ObfuscationReflectionHelper.getPrivateValue(GuiModernMerchant.class,
                (GuiModernMerchant) client.currentScreen, "state");
        if (packet == null || packet.getWindowId() != window || packet.getOffers().getTagList("Recipes", 10).tagCount() != 2) return false;
        require(packet.showsProgress() && packet.getLevel() == 1,
                "FFD merchant GUI did not receive novice progress: rank " + packet.getLevel() + ", XP " + packet.getExperience());
        return packet.getExperience() == xp;
    }

    private static boolean merchantWindow(Minecraft client, int window) {
        return client.currentScreen instanceof GuiModernMerchant && client.player.openContainer instanceof ContainerMerchant
                && client.player.openContainer.windowId == window;
    }

    private void enter(World world, Stage next) {
        stage = next;
        enteredAt = world.getTotalWorldTime();
    }

    static int waxRow(List<MerchantRecipe> offers) {
        require(offers.size() == 2 && offers.stream().allMatch(offer -> offer instanceof FFDModernMerchantRecipe),
                "Expected two novice FFD offers");
        int row = WAX.equals(offers.get(0).getItemToSell().getItem().getRegistryName()) ? 0 : 1;
        require(WAX.equals(offers.get(row).getItemToSell().getItem().getRegistryName())
                && JAR.equals(offers.get(1 - row).getItemToSell().getItem().getRegistryName()), "Novice wax or bee jar quote missing");
        return row;
    }
}
