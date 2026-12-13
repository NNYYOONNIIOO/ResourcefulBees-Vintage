package com.teamresourceful.resourcefulbees.trade;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;

/** Carries the queen banner's translation key through placement and the vanilla drop paths. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class QueenBeeBannerTile extends TileEntityBanner {
    static final String NAME_KEY = "item.resourcefulbees.queen_bee_banner";
    private static final String ID = ResourcefulBees.MOD_ID + ":queen_bee_banner";
    private static final String VANILLA_ID = "minecraft:banner";
    private boolean hasRemoteName;

    static boolean hasPickMarker(NBTTagCompound tag) {
        // Both vanilla banner sync paths already send the server's registered tile ID.
        return tag != null && ID.equals(tag.getString("id"));
    }

    static boolean isTagAt(NBTTagCompound tag, BlockPos at) {
        return tag.hasKey("x", 3) && tag.hasKey("y", 3) && tag.hasKey("z", 3)
                && tag.getInteger("x") == at.getX() && tag.getInteger("y") == at.getY() && tag.getInteger("z") == at.getZ();
    }

    @SubscribeEvent
    public static void registerTile(RegistryEvent.Register<Block> event) {
        GameRegistry.registerTileEntity(QueenBeeBannerTile.class, new ResourceLocation(ID));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlace(BlockEvent.PlaceEvent event) {
        World world = event.getWorld();
        if (world.isRemote || event.isCanceled()) return;
        Block block = event.getPlacedBlock().getBlock();
        if (block != Blocks.STANDING_BANNER && block != Blocks.WALL_BANNER) return;

        // Forge restores the hand stack for this event after ItemBanner fills the tile.
        ItemStack held = event.getPlayer().getHeldItem(event.getHand());
        if (held.getItem() != Items.BANNER) return;
        NBTTagCompound display = held.getSubCompound("display");
        if (display == null || !NAME_KEY.equals(display.getString("LocName"))) return;

        BlockPos pos = event.getPos();
        if (world.getBlockState(pos).getBlock() != block) return;
        TileEntity previous = world.getTileEntity(pos);
        if (previous == null || previous.getClass() != TileEntityBanner.class) return;

        TileEntity banner = new QueenBeeBannerTile();
        banner.setWorld(world);
        banner.readFromNBT(previous.writeToNBT(new NBTTagCompound()));
        world.setTileEntity(pos, banner);
        // setTileEntity replaces the chunk entry. The old non-ticking tile also needs list cleanup.
        world.markTileEntityForRemoval(previous);
    }

    @Override
    public boolean shouldRefresh(World world, BlockPos pos, IBlockState oldState, IBlockState newState) {
        return oldState.getBlock() != newState.getBlock();
    }

    @Override
    public void readFromNBT(NBTTagCompound tag) {
        if (world != null && world.isRemote) {
            // Same-block replacements can reuse this tile. A later stock tag is not a queen banner.
            hasRemoteName = hasPickMarker(tag) && isTagAt(tag, pos);
            if (hasCustomName() && !tag.hasKey("CustomName", 8)) {
                tag = tag.copy();
                tag.setString("CustomName", ""); // Vanilla only updates its field when the key is present.
            }
        }
        super.readFromNBT(tag);
    }

    @Override
    public NBTTagCompound writeToNBT(NBTTagCompound tag) {
        NBTTagCompound result = super.writeToNBT(tag);
        // Ctrl-pick embeds the client tile's NBT in the item. Only the server tile owns the marker.
        if (world != null && world.isRemote) result.setString("id", VANILLA_ID);
        return result;
    }

    @Override
    public ItemStack getItem() {
        ItemStack stack = super.getItem();
        if (world == null || !world.isRemote) return stack.setTranslatableName(NAME_KEY);
        if (hasRemoteName) {
            stack.setTranslatableName(NAME_KEY);
            stack.setTagCompound(new PickDisplayTag(stack.getTagCompound()));
        }
        return stack;
    }

    private static final class PickDisplayTag extends NBTTagCompound {
        PickDisplayTag(NBTTagCompound tag) {
            super.merge(tag);
        }

        @Override
        public void setTag(String key, NBTBase value) {
            // Minecraft.storeTEInStack writes BlockEntityTag, then replaces display with only this lore.
            // Keep both names in that one case; ordinary writes and serialized NBT use vanilla semantics.
            if ("display".equals(key) && value instanceof NBTTagCompound
                    && VANILLA_ID.equals(super.getCompoundTag("BlockEntityTag").getString("id"))) {
                NBTTagCompound incoming = (NBTTagCompound) value;
                NBTTagList lore = incoming.getTagList("Lore", 8);
                NBTTagCompound names = super.getCompoundTag("display");
                if (incoming.getSize() == 1 && lore.tagCount() == 1 && "(+NBT)".equals(lore.getStringTagAt(0))
                        && NAME_KEY.equals(names.getString("LocName"))) {
                    NBTTagCompound merged = names.copy();
                    merged.setTag("Lore", lore);
                    super.setTag(key, merged);
                    return;
                }
            }
            super.setTag(key, value);
        }
    }
}
