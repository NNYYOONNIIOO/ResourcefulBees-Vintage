package com.teamresourceful.resourcefulbees.smoke.beekeepersave;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.trade.BeekeeperProfession;
import com.teamresourceful.resourcefulbees.trade.QueenBeeBannerTile;
import net.minecraft.block.BlockBanner;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.position;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.registerLoadWitness;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.require;

/** An extra Anvil chunk in the existing write/read world; no tile or drop is synthesized on read. */
final class QueenBeeBannerWitness {
    private static final int CHUNK_X = 4, CHUNK_Z = 4;
    private static final int RANK = 5;
    private static final int BLACK = EnumDyeColor.BLACK.getDyeDamage();
    private static final String NAME = "item.resourcefulbees.queen_bee_banner";
    private static final ResourceLocation GOLD_ROSE = new ResourceLocation("resourcefulbees", "gold_rose_bush");
    private static final String[] PATTERNS = {"mr", "drs", "dls", "bs", "tt", "cbo"};

    private QueenBeeBannerWitness() {}

    static void write(WorldServer world, JsonObject proof) {
        world.getChunkProvider().provideChunk(CHUNK_X, CHUNK_Z);
        JsonObject banners = new JsonObject();
        ItemStack trade = tradeBanner(world, banners);
        EntityPlayerMP player = player(world);
        JsonObject placed = new JsonObject();
        for (Lane lane : Lane.values()) {
            BlockPos support = lane.support();
            require(world.isAirBlock(lane.pos) && world.isAirBlock(support)
                    && world.setBlockState(support, Blocks.STONE.getDefaultState()), lane.key + ": cannot set up support");
            ItemStack held = lane.queen ? trade.copy() : new ItemStack(Items.BANNER, 1, BLACK);
            aim(player, lane.pos);
            player.setHeldItem(lane.hand, held);
            EnumActionResult used = held.onItemUse(player, world, support, lane.hand, lane.face, .5F, .5F, .5F);
            require(used == EnumActionResult.SUCCESS && held.isEmpty() && player.getHeldItem(lane.hand).isEmpty(),
                    lane.key + ": stock ItemStack placement did not consume the last banner");
            JsonObject row = placed(world, lane);
            row.addProperty("hand", lane.hand.name());
            row.addProperty("use", used.name());
            row.addProperty("hand_empty", player.getHeldItem(lane.hand).isEmpty());
            placed.add(lane.key, row);
        }
        banners.add("placed", placed);
        proof.add("queen_banner", banners);
    }

    static void reopen(WorldServer world, JsonObject proof) {
        require(world.getChunkProvider().getLoadedChunk(CHUNK_X, CHUNK_Z) == null, "Banner chunk was not cold");
        long tick = world.getTotalWorldTime();
        AnvilTiles load = new AnvilTiles(world);
        registerLoadWitness(load);
        try {
            // No generation or sidecar hydration if the chunk is missing.
            Chunk chunk = world.getChunkProvider().loadChunk(CHUNK_X, CHUNK_Z);
            require(chunk != null && load.observed, "No native Anvil chunk load for the four banners");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(load);
        }
        require(load.tiles.size() == Lane.values().length, "Anvil did not contain all four banner tiles");
        JsonObject restored = new JsonObject();
        for (Lane lane : Lane.values()) {
            JsonObject row = placed(world, lane);
            // Check native load payload against the actual instantiated tile before breaking any banner.
            require(row.getAsJsonObject("tile").equals(tile(load.tiles.get(lane), lane)), lane.key + ": Anvil tile disagrees");
            restored.add(lane.key, row);
        }

        require(world.getGameRules().getBoolean("doTileDrops"), "Banner drop fixture requires doTileDrops");
        JsonObject drops = new JsonObject();
        EntityPlayerMP player = player(world);
        for (Lane lane : Lane.values()) {
            AxisAlignedBB box = new AxisAlignedBB(lane.pos).grow(1D);
            require(world.getEntitiesWithinAABB(EntityItem.class, box).isEmpty(), lane.key + ": pre-existing items near banner");
            boolean removed;
            switch (lane.via) {
                case "survival_harvest":
                    aim(player, lane.pos);
                    removed = player.interactionManager.tryHarvestBlock(lane.pos);
                    break;
                case "support_loss":
                    removed = world.setBlockToAir(lane.support());
                    break;
                case "destroy":
                    removed = world.destroyBlock(lane.pos, true);
                    break;
                default:
                    throw new AssertionError(lane.via);
            }
            require(removed && world.isAirBlock(lane.pos) && world.getTileEntity(lane.pos) == null,
                    lane.key + ": removal left the banner or its tile");
            List<EntityItem> items = world.getEntitiesWithinAABB(EntityItem.class, box);
            require(items.size() == 1, lane.key + ": expected one spawned item, got " + items.size());
            JsonObject drop = new JsonObject();
            drop.addProperty("via", lane.via);
            drop.addProperty("entities", items.size());
            drop.add("stack", stack(items.get(0).getItem(), lane.queen, lane.key + " drop"));
            drops.add(lane.key, drop);
            world.removeEntity(items.get(0));
        }
        JsonObject banners = new JsonObject();
        banners.addProperty("load_tick", tick);
        banners.addProperty("anvil_tiles", load.tiles.size());
        banners.add("restored", restored);
        banners.add("drops", drops);
        proof.add("queen_banner", banners);
    }

    private static ItemStack tradeBanner(WorldServer world, JsonObject proof) {
        VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BeekeeperProfession.ID);
        require(profession != null && BeekeeperProfession.ID.equals(profession.getRegistryName()), "No registered beekeeper career");
        List<EntityVillager.ITradeList> tier = profession.getCareer(0).getTrades(RANK - 1);
        require(tier != null && !tier.isEmpty(), "No registered rank-five listings");
        EntityVillager merchant = new EntityVillager(world);
        merchant.setProfession(profession);
        for (int seed = 0; seed < 256; seed++) {
            MerchantRecipeList offers = new MerchantRecipeList();
            Random random = new Random(seed);
            for (EntityVillager.ITradeList entry : tier) entry.addMerchantRecipe(merchant, offers, random);
            for (MerchantRecipe offer : offers) {
                ItemStack banner = offer.getItemToSell();
                if (banner.getItem() != Items.BANNER) continue;
                require(GOLD_ROSE.equals(offer.getItemToBuy().getItem().getRegistryName())
                        && offer.getSecondItemToBuy().getItem() == Items.BANNER
                        && offer.getSecondItemToBuy().getMetadata() == BLACK, "Wrong queen banner payment");
                proof.addProperty("trade_profession", profession.getRegistryName().toString());
                proof.addProperty("trade_rank", RANK);
                proof.addProperty("offer_seed", seed);
                proof.add("trade_item", stack(banner, true, "rank-five offer"));
                return banner;
            }
        }
        throw new AssertionError("Registered rank-five listings did not produce the queen banner");
    }

    private static EntityPlayerMP player(WorldServer world) {
        MinecraftServer server = world.getMinecraftServer();
        EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0L, 2L), "RBBannerProbe"),
                new PlayerInteractionManager(world));
        player.connection = new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player) {
            @Override public void sendPacket(Packet<?> packet) { /* Detached survival player, no client transport. */ }
        };
        player.interactionManager.setGameType(GameType.SURVIVAL);
        return player;
    }

    private static void aim(EntityPlayerMP player, BlockPos pos) {
        player.setLocationAndAngles(pos.getX() + .5D, pos.getY(), pos.getZ() - 1.5D, 0F, 0F);
    }

    private static JsonObject placed(WorldServer world, Lane lane) {
        IBlockState state = world.getBlockState(lane.pos);
        boolean wall = lane.face != EnumFacing.UP;
        require(world.getBlockState(lane.support()).getBlock() == Blocks.STONE &&
                (wall ? state.getBlock() == Blocks.WALL_BANNER && state.getValue(BlockBanner.FACING) == lane.face
                      : state.getBlock() == Blocks.STANDING_BANNER && state.getValue(BlockBanner.ROTATION) == 8),
                lane.key + ": wrong placed/banner support state");
        TileEntity live = world.getTileEntity(lane.pos);
        require(live != null && live.getClass() == (lane.queen ? QueenBeeBannerTile.class : TileEntityBanner.class),
                lane.key + ": wrong instantiated banner tile: " + live);
        JsonObject row = new JsonObject();
        row.add("pos", position(lane.pos));
        row.addProperty("block", state.getBlock().getRegistryName().toString());
        row.addProperty("meta", state.getBlock().getMetaFromState(state));
        row.add("tile", tile(live.writeToNBT(new NBTTagCompound()), lane));
        return row;
    }

    private static JsonObject tile(NBTTagCompound nbt, Lane lane) {
        require(nbt != null, lane.key + ": missing tile in Anvil data");
        String id = nbt.getString("id");
        require(id.equals(lane.queen ? "resourcefulbees:queen_bee_banner" : "minecraft:banner")
                && lane.pos.equals(new BlockPos(nbt.getInteger("x"), nbt.getInteger("y"), nbt.getInteger("z")))
                && nbt.hasKey("Base", 99) && nbt.getInteger("Base") == BLACK && !nbt.hasKey("CustomName"),
                lane.key + ": wrong banner tile NBT: " + nbt);
        JsonObject tile = new JsonObject();
        tile.addProperty("id", id);
        tile.addProperty("base", nbt.getInteger("Base"));
        tile.add("patterns", patterns(nbt.getTagList("Patterns", 10), lane.queen, lane.key + " tile"));
        return tile;
    }

    private static JsonObject stack(ItemStack banner, boolean queen, String label) {
        NBTTagCompound display = banner.getSubCompound("display");
        NBTTagCompound tag = banner.getSubCompound("BlockEntityTag");
        require(banner.getItem() == Items.BANNER && banner.getMetadata() == BLACK && banner.getCount() == 1
                && (queen ? display != null && NAME.equals(display.getString("LocName"))
                          : display == null || !display.hasKey("LocName"))
                && !banner.hasDisplayName(), label + ": wrong black banner stack: " + banner.serializeNBT());
        JsonObject row = new JsonObject();
        row.addProperty("item", banner.getItem().getRegistryName().toString());
        row.addProperty("meta", banner.getMetadata());
        row.addProperty("count", banner.getCount());
        row.addProperty("loc_name", display == null ? "" : display.getString("LocName"));
        row.add("patterns", patterns(tag == null ? new NBTTagList() : tag.getTagList("Patterns", 10), queen, label));
        return row;
    }

    private static JsonArray patterns(NBTTagList list, boolean queen, String label) {
        require(list.tagCount() == (queen ? PATTERNS.length : 0), label + ": wrong number of patterns");
        JsonArray values = new JsonArray();
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound pattern = list.getCompoundTagAt(i);
            String name = pattern.getString("Pattern");
            int color = pattern.getInteger("Color");
            require(PATTERNS[i].equals(name) && color == (i == 0 ? EnumDyeColor.LIGHT_BLUE : EnumDyeColor.YELLOW).getDyeDamage(),
                    label + ": wrong layer " + i + ": " + pattern);
            JsonArray value = new JsonArray();
            value.add(name);
            value.add(color);
            values.add(value);
        }
        return values;
    }

    private enum Lane {
        STANDING("standing_harvest", 67, EnumFacing.UP, "survival_harvest", true),
        WALL("wall_support_loss", 71, EnumFacing.EAST, "support_loss", true),
        DESTROY("standing_destroy", 75, EnumFacing.UP, "destroy", true),
        ORDINARY("ordinary_harvest", 78, EnumFacing.UP, "survival_harvest", false);

        final String key, via;
        final boolean queen;
        final BlockPos pos;
        final EnumFacing face;
        final EnumHand hand;

        Lane(String key, int x, EnumFacing face, String via, boolean queen) {
            this.key = key;
            this.pos = new BlockPos(x, 104, 72);
            this.face = face;
            this.hand = face == EnumFacing.UP ? EnumHand.MAIN_HAND : EnumHand.OFF_HAND;
            this.via = via;
            this.queen = queen;
        }

        BlockPos support() { return pos.offset(face.getOpposite()); }
    }

    public static final class AnvilTiles {
        private final WorldServer world;
        private final Map<Lane, NBTTagCompound> tiles = new EnumMap<>(Lane.class);
        private boolean observed;

        private AnvilTiles(WorldServer world) { this.world = world; }

        @SubscribeEvent public void loaded(ChunkDataEvent.Load event) {
            Chunk chunk = event.getChunk();
            if (event.getWorld() != world || chunk.x != CHUNK_X || chunk.z != CHUNK_Z) return;
            require(!observed, "Duplicate Anvil banner chunk event");
            observed = true;
            NBTTagList list = event.getData().getCompoundTag("Level").getTagList("TileEntities", 10);
            for (int i = 0; i < list.tagCount(); i++) {
                NBTTagCompound raw = list.getCompoundTagAt(i);
                BlockPos pos = new BlockPos(raw.getInteger("x"), raw.getInteger("y"), raw.getInteger("z"));
                for (Lane lane : Lane.values()) {
                    if (lane.pos.equals(pos)) require(tiles.put(lane, raw.copy()) == null, lane.key + ": duplicate saved tile");
                }
            }
        }
    }
}
