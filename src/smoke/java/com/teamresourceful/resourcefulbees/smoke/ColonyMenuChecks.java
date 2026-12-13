package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.GuiColonyController;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.logistics.BlockColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot;
import com.teamresourceful.resourcefulbees.logistics.ContainerColonyController;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.DipperLogistics;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.Action;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork.RouteView;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Method;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.logistics.TileColonyController.RADIUS_SLOT;
import static com.teamresourceful.resourcefulbees.logistics.TileColonyController.ROUTES_SLOT;

final class ColonyMenuChecks {
    private final BlockPos base, replacement;
    private final TileColonyController colony;
    private final CourierRoute first, second;
    private ContainerColonyController opened;
    private UUID activeId, storedId;
    private EntityResourcefulBee active;
    private volatile int step = -1;
    private volatile int sent = -2;
    private int elapsed;

    ColonyMenuChecks(WorldServer world, EntityPlayerMP player, BlockPos base) {
        this.base = base;
        this.replacement = base.north(3);
        world.setBlockState(base, ColonyContent.CONTROLLER.getDefaultState().withProperty(BlockColonyController.FACING, EnumFacing.SOUTH));
        world.setBlockState(base.north().down(), Blocks.STONE.getDefaultState());
        world.setBlockState(replacement, Blocks.CHEST.getDefaultState());
        colony = (TileColonyController) world.getTileEntity(base);
        colony.upgrades().insertItem(RADIUS_SLOT, new ItemStack(ColonyContent.upgrade(RADIUS_SLOT), 2), false);
        colony.upgrades().insertItem(ROUTES_SLOT, new ItemStack(ColonyContent.upgrade(ROUTES_SLOT)), false);
        first = route(Resource.ITEM, base.east(), base.east(20));
        second = route(Resource.ENERGY, base.west(), base.west(3));
        require(colony.addRoute(first) && colony.addRoute(second), "could not configure routes");
        player.connection.setPlayerLocation(base.getX() + .5, base.getY(), base.getZ() - .5, 0, 0);
        player.inventory.currentItem = 0;
        player.inventory.setInventorySlotContents(1, ItemStack.EMPTY);
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(HoneyPotContent.DIPPER));
    }

    boolean tick(EntityPlayerMP player) {
        require(++elapsed < 200, "timed out at client/server step " + step + " (last sent " + sent + ")");
        if (sent != step || elapsed < 5) return false;
        boolean next;
        switch (step) {
            case -1:
                if (!(player.openContainer instanceof ContainerColonyController)) return false;
                opened = (ContainerColonyController) player.openContainer;
                next = true;
                break;
            case 0: // A hidden slot is not usable from Overview.
                require(held(RADIUS_SLOT) == 2 && player.inventory.getStackInSlot(1).isEmpty(), "hidden upgrade was removed");
                next = true;
                break;
            case 1: next = opened.tab() == ContainerColonyController.UPGRADES; break;
            case 2: next = held(RADIUS_SLOT) == 1 && inInventory(player, RADIUS_SLOT) == 1; break;
            case 3: // A number-key swap cannot take the last required upgrade.
                require(held(RADIUS_SLOT) == 1 && player.inventory.getStackInSlot(1).isEmpty(), "number-key swap bypassed the radius lock");
                next = true;
                break;
            case 4: next = held(ROUTES_SLOT) == 0 && inInventory(player, ROUTES_SLOT) == 1; break;
            case 5: next = opened.tab() == ContainerColonyController.COURIERS; break;
            case 6: next = opened.tab() == ContainerColonyController.ROUTES; break;
            case 7: next = !current().enabled; break;
            case 8: next = current().priority == 1; break;
            case 9: next = current().priority == 0; break;
            case 10: next = current().enabled; break;
            case 11:
            case 12:
            case 13:
            case 14:
            case 15:
                require(colony.routes().size() == 2, "route was deleted without confirmation");
                next = true;
                break;
            case 16: next = colony.routes().containsKey(first.id) && !colony.routes().containsKey(second.id); break;
            case 17: {
                require(current().priority == 0, "stale window altered the active routes");
                double x = player.posX, y = player.posY, z = player.posZ;
                player.setPosition(base.getX() + 12, y, z);
                require(!opened.canInteractWith(player), "container accepted a distant player");
                opened.action(player, Action.PRIORITY, first.id, 100);
                player.setPosition(x, y, z);
                require(current().priority == 0, "distant player altered the active routes");
                next = true;
                break;
            }
            case 18:
                next = player.openContainer != opened && DipperLogistics.hasSelection(player.getHeldItemOffhand());
                break;
            case 19:
                if (!current().destination.equals(new Endpoint(replacement, EnumFacing.UP))) return false;
                require(!DipperLogistics.hasSelection(player.getHeldItemOffhand()), "successful edit did not clear the dipper");
                FMLLog.log.info("[coal smoke] Verified colony GUI tabs, route snapshots and actions, upgrade limits, stale window and range checks");
                createCouriers(player.getServerWorld());
                next = true;
                break;
            case 20:
                if (!(player.openContainer instanceof ContainerColonyController) || player.openContainer == opened) return false;
                opened = (ContainerColonyController) player.openContainer;
                next = true;
                break;
            case 21:
                require(!colony.couriers().isManual(activeId), "scheduling request was accepted outside the Couriers tab");
                next = true;
                break;
            case 22: next = opened.tab() == ContainerColonyController.COURIERS; break;
            case 23:
            case 24: next = true; break;
            case 25:
                next = colony.couriers().isManual(activeId) && !colony.couriers().isManual(storedId);
                break;
            case 26: next = true; break;
            case 27: next = first.id.equals(colony.couriers().preferredRoute(activeId)); break;
            case 28: {
                require(colony.couriers().isManual(activeId) && first.id.equals(colony.couriers().preferredRoute(activeId)),
                        "stale window or nonexistent route changed a courier preference");
                require(colony.couriers().memberCount() == 2, "scheduling request changed membership");
                double x = player.posX, y = player.posY, z = player.posZ;
                player.setPosition(base.getX() + 12, y, z);
                opened.schedule(player, activeId, false, null);
                player.setPosition(x, y, z);
                require(colony.couriers().isManual(activeId), "distant player changed courier scheduling");
                next = true;
                break;
            }
            case 29:
                next = !colony.couriers().isManual(activeId) && colony.couriers().preferredRoute(activeId) == null;
                if (next) player.getServerWorld().removeEntityDangerously(active);
                break;
            case 30:
                FMLLog.log.info("[coal smoke] Verified live, stored and unloaded courier snapshots, cargo, manual route selection and server guards");
                player.closeScreen();
                return true;
            default: throw new IllegalStateException("Unexpected colony menu step");
        }
        if (next) { elapsed = 0; ++step; }
        return false;
    }

    void clientTick(Minecraft client) {
        int action = step;
        if (sent == action) return;
        if (action == -1 || action == 20) {
            if (client.currentScreen != null || !(client.world.getTileEntity(base) instanceof TileColonyController)
                    || client.player.getDistanceSqToCenter(base) > 9) return;
            client.playerController.processRightClickBlock(client.player, client.world, base, EnumFacing.NORTH,
                    new Vec3d(base.getX() + .5, base.getY() + .5, base.getZ()), EnumHand.MAIN_HAND);
            sent = action;
            return;
        }
        if (action == 19) {
            if (client.currentScreen != null || !DipperLogistics.hasSelection(client.player.getHeldItemOffhand())) return;
            client.playerController.processRightClickBlock(client.player, client.world, replacement, EnumFacing.UP,
                    new Vec3d(replacement.getX() + .5, replacement.getY() + 1, replacement.getZ() + .5), EnumHand.OFF_HAND);
            sent = action;
            return;
        }
        if (!(client.currentScreen instanceof GuiColonyController) || !(client.player.openContainer instanceof ContainerColonyController)) return;
        ContainerColonyController menu = (ContainerColonyController) client.player.openContainer;
        GuiColonyController screen = (GuiColonyController) client.currentScreen;
        int routeScroll = 203 - Math.min(174, screen.height - 104);
        switch (action) {
            case 0:
                if (menu.view().routes.isEmpty()) return;
                require(menu.view().radius == 40 && menu.view().maxRoutes == 4 && menu.view().maxBees == 2, "wrong tier snapshot");
                require(menu.view().routes.size() == 2, "wrong route count snapshot");
                RouteView route = menu.view().routes.get(0);
                require(route.id.equals(first.id) && route.source.equals(first.source) && route.destination.equals(first.destination), "wrong route snapshot");
                require(!menu.getSlot(RADIUS_SLOT).isEnabled(), "upgrade slot visible in Overview");
                slot(client, menu, RADIUS_SLOT, 1, ClickType.SWAP);
                break;
            case 1: click(screen, 211, 35); break; // Upgrades
            case 2:
                require(menu.getSlot(RADIUS_SLOT).isEnabled() && menu.view().requiredUpgrades(RADIUS_SLOT) == 1, "missing upgrade slot/lock in Upgrades");
                slot(client, menu, RADIUS_SLOT, 0, ClickType.QUICK_MOVE);
                break;
            case 3:
                if (menu.view().radius != 32) return;
                slot(client, menu, RADIUS_SLOT, 1, ClickType.SWAP);
                break;
            case 4: slot(client, menu, ROUTES_SLOT, 0, ClickType.QUICK_MOVE); break;
            case 5: click(screen, 155, 35); break; // Couriers
            case 6:
                require(!menu.getSlot(RADIUS_SLOT).isEnabled(), "upgrade slot visible in Couriers");
                click(screen, 99, 35); // Routes
                break;
            case 7:
                require(!menu.getSlot(RADIUS_SLOT).isEnabled(), "upgrade slot visible in Routes");
                click(screen, 100, 224); // Disable Route
                break;
            case 8:
                scroll(screen, -1200);
                click(screen, 100, 246 - routeScroll); // Priority +1
                break;
            case 9: click(screen, 100, 267 - routeScroll); break; // Priority -1
            case 10: click(screen, 100, 224 - routeScroll); break; // Enable Route
            case 11: click(screen, 100, 289 - routeScroll); break; // Delete Route
            case 12:
                scroll(screen, -1200);
                click(screen, 100, 324 - routeScroll - 35); // Cancel
                break;
            case 13: click(screen, 100, 71); break; // Open route selector
            case 14: click(screen, 100, 114); break; // Route 2 - ENERGY
            case 15: click(screen, 100, 289 - routeScroll); break; // Delete Route
            case 16:
                scroll(screen, -1200);
                click(screen, 100, 301 - routeScroll - 35); // Confirm Delete
                break;
            case 17: ColonyNetwork.action(menu.windowId + 1, Action.PRIORITY, first.id, 100); break;
            case 18:
                scroll(screen, 1200);
                click(screen, 100, 201); // Edit Destination
                break;
            case 21:
                if (menu.view().couriers.size() != 2) return;
                CourierSnapshot loaded = row(menu, activeId), stored = row(menu, storedId);
                require(loaded.location == CourierSnapshot.Location.ACTIVE && loaded.cargoAmount == 5 && !"Empty".equals(loaded.cargoName),
                        "client did not receive active cargo");
                require(stored.location == CourierSnapshot.Location.STORED && stored.cargoAmount == 0 && menu.view().stored == 1,
                        "client did not receive the stored courier");
                ColonyNetwork.schedule(menu.windowId, activeId, true, null);
                break;
            case 22: click(screen, 155, 35); break; // Couriers
            case 23: click(screen, 100, 71); break; // Open courier selector
            case 24:
                click(screen, 100, 94 + 20 * menu.view().couriers.indexOf(row(menu, activeId)));
                break;
            case 25: click(screen, 100, 178); break; // Switch to Manual
            case 26:
                if (!row(menu, activeId).manual) return;
                click(screen, 100, 213); // Open preferred route selector
                break;
            case 27:
                int popupTop = 223 + 43 <= screen.height - screen.getGuiTop() ? 223 : 160;
                click(screen, 100, popupTop + 32); // Route 1, after None (Idle)
                break;
            case 28:
                if (!first.id.equals(row(menu, activeId).preferred)) return;
                ColonyNetwork.schedule(menu.windowId + 1, activeId, false, null);
                ColonyNetwork.schedule(menu.windowId, activeId, true, UUID.randomUUID());
                ColonyNetwork.schedule(menu.windowId, UUID.randomUUID(), true, first.id);
                break;
            case 29: click(screen, 100, 178); break; // Switch to Automatic
            case 30:
                CourierSnapshot unloaded = row(menu, activeId);
                if (unloaded.location != CourierSnapshot.Location.UNLOADED) return;
                require(unloaded.cargoAmount == -1 && !unloaded.manual && unloaded.preferred == null,
                        "unloaded status or automatic scheduling was not synchronized");
                break;
            default: throw new IllegalStateException("Unexpected client menu step");
        }
        sent = action;
    }

    private void createCouriers(WorldServer world) {
        active = createCourier(world, "Menu Courier", base.east(2));
        activeId = active.getUniqueID();
        EntityResourcefulBee stored = createCourier(world, "Stored Courier", base.west(2));
        storedId = stored.getUniqueID();
        BlockPos entrance = base.offset(world.getBlockState(base).getValue(BlockColonyController.FACING));
        world.setBlockState(entrance, Blocks.STONE.getDefaultState());
        require(colony.couriers().store(stored), "could not store the fixture courier");
        world.setBlockState(first.source.pos, Blocks.CHEST.getDefaultState());
        ((TileEntityChest) world.getTileEntity(first.source.pos)).setInventorySlotContents(0, new ItemStack(Items.COAL, 5));
        active.courier().trip().pickup(world, current(), 64);
        require(active.courier().trip().cargo().amount() == 5, "could not load the menu's test cargo");
        world.setBlockToAir(first.source.pos);
    }

    private EntityResourcefulBee createCourier(WorldServer world, String name, BlockPos pos) {
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id("courier_bee"), world);
        require(bee != null, "courier entity is not registered");
        bee.setCustomNameTag(name);
        bee.setNoAI(true);
        bee.setNoGravity(true);
        bee.setPosition(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5);
        require(world.spawnEntity(bee) && colony.couriers().recruitOrTransfer(bee), "failed to recruit fixture courier");
        return bee;
    }

    private static CourierSnapshot row(ContainerColonyController menu, UUID id) {
        return menu.view().couriers.stream().filter(row -> row.id.equals(id)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing courier snapshot " + id));
    }

    private int held(int slot) { return colony.upgrades().getStackInSlot(slot).getCount(); }
    private CourierRoute current() { return colony.routes().get(first.id); }
    private static int inInventory(EntityPlayerMP player, int slot) {
        return player.inventory.mainInventory.stream().filter(stack -> stack.getItem() == ColonyContent.upgrade(slot)).mapToInt(ItemStack::getCount).sum();
    }

    private static CourierRoute route(Resource resource, BlockPos from, BlockPos to) {
        return new CourierRoute(UUID.randomUUID(), resource, new Endpoint(from, EnumFacing.UP), new Endpoint(to, EnumFacing.NORTH),
                true, 0, CourierRoute.Execution.COURIER, CourierRoute.Filter.NONE);
    }

    private static void slot(Minecraft client, ContainerColonyController menu, int slot, int button, ClickType type) {
        client.playerController.windowClick(menu.windowId, slot, button, type, client.player);
    }

    private static final Method CLICK = ReflectionHelper.findMethod(GuiScreen.class, "mouseClicked", "func_73864_a", int.class, int.class, int.class);
    private static final Method RELEASE = ReflectionHelper.findMethod(GuiScreen.class, "mouseReleased", "func_146286_b", int.class, int.class, int.class);
    private static final Method SCROLL = ReflectionHelper.findMethod(GuiColonyController.class, "scrollAt", "scrollAt", int.class, int.class, int.class);

    // The pinned controller draws its own controls; GuiScreen.buttonList is empty.
    private static void click(GuiColonyController screen, int x, int y) {
        try {
            CLICK.invoke(screen, screen.getGuiLeft() + x, screen.getGuiTop() + y, 0);
            RELEASE.invoke(screen, screen.getGuiLeft() + x, screen.getGuiTop() + y, 0);
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Could not click colony UI at " + x + "," + y, ex); }
    }

    private static void scroll(GuiColonyController screen, int delta) {
        try {
            require(Boolean.TRUE.equals(SCROLL.invoke(screen, screen.getGuiLeft() + 100, screen.getGuiTop() + 145, delta)),
                    "route details did not handle wheel input");
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Could not scroll colony UI", ex); }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("Colony controller menu: " + message);
    }
}
