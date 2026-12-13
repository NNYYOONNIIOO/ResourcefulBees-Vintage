package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.network.ColonyNetwork;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;

import javax.annotation.Nullable;
import java.util.UUID;

/** Server-side state for the Honey Dipper's controller/source/destination and route edit modes. */
public final class DipperLogistics {
    private static final String SELECTION = "DipperLogistics";
    private static final String MESSAGE = "items.resourcefulbees.honey_dipper.";

    private DipperLogistics() {}

    public static boolean hasSelection(ItemStack stack) {
        return stack.hasTagCompound() && stack.getTagCompound().hasKey(SELECTION, NBT.TAG_COMPOUND);
    }

    public static boolean clear(ItemStack stack) {
        if (!hasSelection(stack)) return false;
        NBTTagCompound root = stack.getTagCompound();
        root.removeTag(SELECTION);
        if (root.hasNoTags()) stack.setTagCompound(null);
        return true;
    }

    public static EnumActionResult use(EntityPlayerMP player, EnumHand hand, Endpoint clicked) {
        ItemStack tool = player.getHeldItem(hand);
        if (!(tool.getItem() instanceof ItemHoneyDipper)) return EnumActionResult.PASS;
        WorldServer world = player.getServerWorld();
        if (!world.isBlockLoaded(clicked.pos)) return EnumActionResult.FAIL;
        NBTTagCompound state = selection(tool);
        if (state != null && state.hasUniqueId("EditRoute")) return edit(player, tool, state, clicked);
        TileEntity tile = world.getTileEntity(clicked.pos);
        if (tile instanceof TileColonyController) {
            TileColonyController controller = (TileColonyController) tile;
            UUID selected = ItemHoneyDipper.selectedId(tool);
            if (selected != null) return recruit(player, controller, tool, world.getEntityFromUuid(selected));
            tool.setTagInfo(SELECTION, binding(controller));
            send(player, "controller_set", coordinates(clicked.pos));
            return EnumActionResult.SUCCESS;
        }
        if (state == null) return EnumActionResult.PASS;
        state.removeTag("Choice");
        TileColonyController colony = resolve(player, tool, state, false);
        if (colony == null) return EnumActionResult.SUCCESS;
        if (!colony.withinRange(clicked.pos)) return message(player, "out_of_range");
        int destinationTypes = types(world, clicked);
        if (destinationTypes == 0) return message(player, "no_capability");
        Endpoint source = endpoint(state, "Source");
        if (source == null) {
            state.setTag("Source", clicked.write());
            send(player, "source_selected", coordinates(clicked.pos));
            return EnumActionResult.SUCCESS;
        }
        if (clicked.equals(source)) return message(player, "same_endpoint");
        int sourceTypes = types(world, source);
        if (sourceTypes == 0 || !colony.withinRange(source.pos)) return message(player, "source_invalid");
        int matches = sourceTypes & destinationTypes;
        if (matches == 0) return message(player, "no_matching_capability");
        if (Integer.bitCount(matches) > 1) {
            UUID token = UUID.randomUUID();
            NBTTagCompound choice = clicked.write();
            choice.setUniqueId("Token", token);
            state.setTag("Choice", choice);
            ColonyNetwork.chooseType(player, hand, token, matches);
        } else {
            register(player, colony, state, source, clicked, Resource.values()[Integer.numberOfTrailingZeros(matches)]);
        }
        return EnumActionResult.SUCCESS;
    }

    private static EnumActionResult recruit(EntityPlayerMP player, TileColonyController controller, ItemStack tool, @Nullable Entity selected) {
        String key;
        if (!(selected instanceof EntityResourcefulBee) || !selected.isEntityAlive()) {
            key = "courier_unavailable";
        } else {
            EntityResourcefulBee bee = (EntityResourcefulBee) selected;
            if (!bee.hasCourierAbility()) key = "courier_missing_ability";
            else {
                boolean already = bee.courier().belongsTo(controller);
                boolean transferring = bee.courier().isMember() && !already;
                if (controller.couriers().recruitOrTransfer(bee)) {
                    ItemHoneyDipper.clearBee(tool);
                    send(player, already ? "courier_already_member" : transferring ? "courier_transferred" : "courier_recruited");
                    return EnumActionResult.SUCCESS;
                }
                key = "courier_recruit_failed";
            }
        }
        send(player, key);
        return EnumActionResult.FAIL;
    }

    /** The client supplies only a choice made against the actual server-observed click. */
    public static void confirm(EntityPlayerMP player, EnumHand hand, UUID token, Resource type) {
        ItemStack tool = player.getHeldItem(hand);
        if (!(tool.getItem() instanceof ItemHoneyDipper)) return;
        NBTTagCompound state = selection(tool);
        if (state == null || state.hasUniqueId("EditRoute")) return;
        NBTTagCompound choice = state.getCompoundTag("Choice");
        if (!choice.hasUniqueId("Token") || !token.equals(choice.getUniqueId("Token"))) return;
        state.removeTag("Choice");
        Endpoint from = endpoint(state, "Source"), to = endpoint(choice);
        if (from == null || to == null || from.equals(to) || !player.canPlayerEdit(to.pos, to.side, tool)) return;
        double reach = player.getEntityAttribute(EntityPlayerMP.REACH_DISTANCE).getAttributeValue() + 1;
        if (player.getDistanceSqToCenter(to.pos) > reach * reach) return;
        TileColonyController colony = resolve(player, tool, state, false);
        if (colony == null) return;
        if (!colony.withinRange(to.pos)) { send(player, "out_of_range"); return; }
        if (!colony.withinRange(from.pos) || types(player.getServerWorld(), from) == 0) { send(player, "source_invalid"); return; }
        if (!CourierTransfer.hasPort(player.getServerWorld(), from, type) || !CourierTransfer.hasPort(player.getServerWorld(), to, type)) {
            send(player, "no_matching_capability");
            return;
        }
        register(player, colony, state, from, to, type);
    }

    private static void register(EntityPlayerMP player, TileColonyController colony, NBTTagCompound state,
                                 Endpoint from, Endpoint to, Resource resource) {
        if (colony.addRoute(new CourierRoute(UUID.randomUUID(), resource, from, to, true, 0, CourierRoute.Execution.COURIER, CourierRoute.Filter.NONE))) {
            state.removeTag("Source");
            send(player, "route_created", coordinates(to.pos));
        } else send(player, "route_rejected");
    }

    public static boolean beginEdit(EntityPlayerMP player, TileColonyController tile, UUID route, boolean source) {
        // Like 26.3, allow re-arming while an earlier update waits; queueEndpoint still rejects a second pending update.
        if (!tile.routes().containsKey(route)) return false;
        ItemStack tool = player.getHeldItemMainhand();
        if (!(tool.getItem() instanceof ItemHoneyDipper)) tool = player.getHeldItemOffhand();
        if (!(tool.getItem() instanceof ItemHoneyDipper)) {
            send(player, "edit_requires_dipper");
            return false;
        }
        ItemHoneyDipper.clearBee(tool);
        NBTTagCompound selected = binding(tile);
        selected.setUniqueId("EditRoute", route);
        selected.setBoolean("EditSource", source);
        tool.setTagInfo(SELECTION, selected);
        send(player, source ? "edit_source_selected" : "edit_destination_selected");
        return true;
    }

    private static EnumActionResult edit(EntityPlayerMP player, ItemStack tool, NBTTagCompound state, Endpoint clicked) {
        TileColonyController colony = resolve(player, tool, state, true);
        if (colony == null) return EnumActionResult.FAIL;
        CourierRoute route = colony.routes().get(state.getUniqueId("EditRoute"));
        String key;
        if (route == null) key = "edit_route_missing";
        else if (!colony.withinRange(clicked.pos)) key = "out_of_range";
        else if (!CourierTransfer.hasPort(player.getServerWorld(), clicked, route.resource)) key = "edit_no_capability";
        else if (!colony.queueEndpoint(route.id, clicked, state.getBoolean("EditSource"))) key = "edit_endpoint_rejected";
        else {
            clear(tool);
            send(player, "edit_endpoint_queued");
            return EnumActionResult.SUCCESS;
        }
        send(player, key);
        return EnumActionResult.FAIL;
    }

    private static NBTTagCompound binding(TileColonyController colony) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("Dimension", colony.getWorld().provider.getDimension());
        BlockPos pos = colony.getPos();
        tag.setIntArray("Controller", new int[] {pos.getX(), pos.getY(), pos.getZ()});
        tag.setUniqueId("Colony", colony.colonyId());
        return tag;
    }

    @Nullable private static TileColonyController resolve(EntityPlayerMP player, ItemStack tool, NBTTagCompound state, boolean edit) {
        WorldServer world = player.getServerWorld();
        if (!state.hasKey("Dimension", NBT.TAG_INT) || state.getInteger("Dimension") != world.provider.getDimension()) {
            send(player, edit ? "edit_wrong_dimension" : "wrong_dimension");
            return null;
        }
        int[] raw = state.getIntArray("Controller");
        TileEntity tile = null;
        if (raw.length == 3) {
            BlockPos pos = new BlockPos(raw[0], raw[1], raw[2]);
            if (!world.isBlockLoaded(pos)) {
                send(player, "controller_unloaded");
                return null;
            }
            tile = world.getTileEntity(pos);
        }
        if (!(tile instanceof TileColonyController) || !state.hasUniqueId("Colony")
                || !((TileColonyController) tile).colonyId().equals(state.getUniqueId("Colony"))) {
            if (!edit) clear(tool);
            send(player, edit ? "edit_controller_invalid" : "controller_invalid");
            return null;
        }
        return (TileColonyController) tile;
    }

    private static int types(WorldServer world, Endpoint at) {
        int mask = 0;
        for (Resource type : Resource.values()) if (CourierTransfer.hasPort(world, at, type)) mask |= 1 << type.ordinal();
        return mask;
    }

    @Nullable private static NBTTagCompound selection(ItemStack tool) { return hasSelection(tool) ? tool.getTagCompound().getCompoundTag(SELECTION) : null; }
    @Nullable private static Endpoint endpoint(NBTTagCompound state, String key) { return endpoint(state.getCompoundTag(key)); }
    @Nullable private static Endpoint endpoint(NBTTagCompound state) {
        try { return Endpoint.read(state); } catch (IllegalArgumentException invalid) { return null; }
    }
    private static String coordinates(BlockPos at) { return at.getX() + ", " + at.getY() + ", " + at.getZ(); }
    private static void send(EntityPlayerMP player, String message, Object... args) { player.sendMessage(new TextComponentTranslation(MESSAGE + message, args)); }
    private static EnumActionResult message(EntityPlayerMP player, String message) { send(player, message); return EnumActionResult.SUCCESS; }
}
