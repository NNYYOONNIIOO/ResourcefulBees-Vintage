package com.teamresourceful.resourcefulbees.smoke.beekeepersave;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.trade.BeekeeperProfession;
import com.teamresourceful.resourcefulbees.trade.QueenBeeBannerTile;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.client.CPacketCreativeInventoryAction;
import net.minecraft.network.play.client.CPacketPlayerTryUseItemOnBlock;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Keyboard;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** A real integrated server, two LocalChannel handshakes and native client place/pick actions. */
@Mod(modid = QueenBeeBannerPickProbe.ID, name = "Queen Banner Client Pick Probe", version = "1.0",
        clientSideOnly = true, acceptableRemoteVersions = "*",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class QueenBeeBannerPickProbe {
    static final String ID = "rb_queen_banner_pick_probe";
    private static final String WORLD = "queen-banner-client-pick";
    private static final String KEY = "item.resourcefulbees.queen_bee_banner";
    private static final String QUEEN = "resourcefulbees:queen_bee_banner", VANILLA = "minecraft:banner";
    private static final String ALIAS = "PickAlias";
    private static final String[] PATTERNS = {"mr", "drs", "dls", "bs", "tt", "cbo"};
    private static final int Y = 65;
    private static final Lane[] LANES = Lane.values();

    private final String runId = System.getProperty("rb.queenBannerPick.runId", "");
    private final JsonObject report = new JsonObject();
    private final JsonArray placements = new JsonArray(), picks = new JsonArray();
    private Stage stage = Stage.MENU;
    private long deadline = afterSeconds(120);
    private volatile Wire wire;
    private Wire firstWire;
    private ItemStack trade, seed;
    private NBTTagCompound clientStack;
    private Method placeAction, pickAction;
    private ByteBuffer keys;
    private Aim aim;
    private int index, slot;
    private boolean reopened, ctrl, finished;

    @Mod.EventHandler
    public void initialize(FMLInitializationEvent event) {
        if (!runId.isEmpty()) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void connected(FMLNetworkEvent.ClientConnectedToServerEvent event) {
        NetworkManager manager = event.getManager();
        if (!manager.isLocalChannel() || !"MODDED".equals(event.getConnectionType())) return;
        if (manager.channel().pipeline().context(ID) != null) return;
        Wire observer = new Wire(manager);
        manager.channel().pipeline().addBefore("packet_handler", ID, observer);
        wire = observer;
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (System.nanoTime() - deadline >= 0) throw new AssertionError("Timeout: " + observation(mc));
            advance(mc);
        } catch (Throwable failure) {
            failure.printStackTrace(System.err);
            report.addProperty("stage", stage.name());
            report.addProperty("observed", observation(mc));
            report.addProperty("error", failure.toString());
            finish(mc, false);
        }
    }

    private void advance(Minecraft mc) throws Exception {
        if (stage == Stage.MENU) {
            if (!(mc.currentScreen instanceof GuiMainMenu)) return;
            require(runId.matches("[0-9a-f]{32}"), "Missing launcher run identity");
            require(!new File(mc.mcDataDir, "saves/" + WORLD).exists(), "Use a fresh private slot");
            require("1.8".equals(System.getProperty("java.specification.version")), "Expected Java 8");
            require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Wrong Forge version");
            ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
            require(ffd != null && "1.7.1".equals(ffd.getVersion()), "Wrong FFD version");
            String language = mc.getLanguageManager().getCurrentLanguage().getLanguageCode();
            require(language.equals(System.getProperty("rb.queenBannerPick.language")), "Wrong active language: " + language);
            report.addProperty("forge", ForgeVersion.getVersion());
            report.addProperty("ffd", ffd.getVersion());
            report.addProperty("language", language);
            mc.gameSettings.pauseOnLostFocus = false;
            mc.gameSettings.renderDistanceChunks = 3;
            placeAction = ReflectionHelper.findMethod(Minecraft.class, "rightClickMouse", "func_147121_ag");
            pickAction = ReflectionHelper.findMethod(Minecraft.class, "middleClickMouse", "func_147112_ai");
            Field field = Keyboard.class.getDeclaredField("keyDownBuffer");
            field.setAccessible(true);
            keys = (ByteBuffer) field.get(null);
            next(Stage.JOIN);
            mc.launchIntegratedServer(WORLD, WORLD,
                    new WorldSettings(9983436L, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
            return;
        }
        if (mc.world == null || mc.player == null || mc.currentScreen != null || mc.getConnection() == null
                || mc.getIntegratedServer() == null || wire == null
                || mc.getConnection().getNetworkManager() != wire.connection) return;
        require(mc.world.isRemote && mc.isSingleplayer() && mc.player.capabilities.isCreativeMode,
                "Not a creative integrated client");

        Lane lane = LANES[index];
        switch (stage) {
            case JOIN:
                if (!reopened) {
                    firstWire = wire;
                    server(mc, owner -> {
                        owner.world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
                        owner.world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
                        for (int x = 3; x <= 10; ++x) for (int z = 4; z <= 14; ++z) {
                            owner.world.setBlockState(new BlockPos(x, Y - 1, z), Blocks.STONE.getDefaultState());
                        }
                        for (Lane l : LANES) owner.world.setBlockState(l.support(), Blocks.STONE.getDefaultState());
                        return true;
                    });
                    trade = server(mc, QueenBeeBannerPickProbe::tradeStack);
                    validateStack(trade.writeToNBT(new NBTTagCompound()), Lane.QUEEN_STANDING, false, false);
                    report.addProperty("trade_stack", trade.writeToNBT(new NBTTagCompound()).toString());
                    next(Stage.PREPARE_PLACE);
                } else {
                    require(wire != firstWire, "Saved world did not establish a new local connection");
                    report.addProperty("connections", 2);
                    next(Stage.PREPARE_PICK);
                }
                break;
            case PREPARE_PLACE:
                seed = trade.copy();
                if (!lane.queen) seed.removeSubCompound("display");
                if (lane.named) seed.setStackDisplayName(ALIAS);
                wire.use = null;
                prepare(mc, lane, true, seed);
                next(Stage.PLACE);
                break;
            case PLACE:
                if (!aim.ready(mc) || !ItemStack.areItemStacksEqual(seed, mc.player.getHeldItemMainhand())
                        || !mc.world.isBlockLoaded(lane.pos, false)
                        || mc.world.getBlockState(lane.support()).getBlock() != Blocks.STONE) break;
                require(mc.world.isAirBlock(lane.pos) && !wire.live.containsKey(lane.pos), "Banner exists before right click");
                target(mc, lane.support(), lane.face);
                placeAction.invoke(mc);
                next(Stage.WAIT_PLACE);
                break;
            case WAIT_PLACE:
                NBTTagCompound update = wire.live.get(lane.pos);
                CPacketPlayerTryUseItemOnBlock use = wire.use;
                if (update == null || use == null || !clientTileReady(mc, lane)) break;
                require(use.getPos().equals(lane.support()) && use.getDirection() == lane.face
                        && use.getHand() == EnumHand.MAIN_HAND, "Wrong native right-click packet");
                validateTile(update, lane);
                NBTTagCompound placed = serverTile(mc, lane);
                require(update.equals(placed), "Type-6 tile differs from the real placed tile: " + update + " != " + placed);
                JsonObject place = new JsonObject();
                place.addProperty("lane", lane.name());
                place.addProperty("packet", "type_6");
                place.addProperty("placement_action", "CPacketPlayerTryUseItemOnBlock");
                place.addProperty("facing", use.getDirection().name());
                place.addProperty("tile_id", update.getString("id"));
                place.addProperty("tile_nbt", placed.toString());
                placements.add(place);
                if (++index < LANES.length) next(Stage.PREPARE_PLACE);
                else { index = 0; next(Stage.PREPARE_PICK); }
                break;
            case PREPARE_PICK:
                wire.pick = null;
                prepare(mc, lane, false, ItemStack.EMPTY);
                next(Stage.PICK);
                break;
            case PICK:
                if (!aim.ready(mc) || !mc.player.inventory.mainInventory.stream().allMatch(ItemStack::isEmpty)
                        || !clientTileReady(mc, lane) || packetTile(lane) == null) break;
                validateTile(packetTile(lane), lane);
                target(mc, lane.pos, null);
                invokePick(mc);
                slot = mc.player.inventory.currentItem;
                ItemStack chosen = mc.player.getHeldItemMainhand();
                clientStack = snapshotStack(chosen);
                validateStack(clientStack, lane, ctrl, false);
                if (lane.queen) {
                    String gold = "zh_cn".equals(report.get("language").getAsString())
                            ? "\u00a7r\u00a76\u8702\u540e\u65d7\u5e1c" : "\u00a7r\u00a76Queen Bee Banner";
                    require((lane.named ? ALIAS : gold).equals(chosen.getDisplayName()), "Wrong client display name: " + chosen.getDisplayName());
                }
                next(Stage.WAIT_PICK);
                break;
            case WAIT_PICK:
                CreativePick action = wire.pick;
                if (action == null) break;
                require(action.slot == 36 + slot && clientStack.equals(action.stack),
                        "Unexpected creative packet: " + action.slot + " " + action.stack + " vs " + clientStack);
                NBTTagCompound received = server(mc, owner -> {
                    ItemStack s = owner.inventory.getStackInSlot(slot);
                    return s.isEmpty() ? null : snapshotStack(s);
                });
                if (received == null) break;
                validateStack(received, lane, ctrl, true);
                NBTTagCompound expected = action.stack.copy();
                if (ctrl) {
                    NBTTagCompound tag = expected.getCompoundTag("tag").getCompoundTag("BlockEntityTag");
                    tag.setString("id", lane.tileId()); // Stock server rereads the actual tile from the packet coordinates.
                    tag.removeTag("x"); tag.removeTag("y"); tag.removeTag("z");
                }
                require(expected.equals(received), "Server slot differs from stock synchronization: " + received + " vs " + expected);
                NBTTagCompound actualTile = serverTile(mc, lane);
                require(packetTile(lane).equals(actualTile), "Packet tag differs from the current real server tile");
                recordPick(mc, lane, action, received);
                if (!ctrl) { ctrl = true; next(Stage.PREPARE_PICK); }
                else if (++index < LANES.length) { ctrl = false; next(Stage.PREPARE_PICK); }
                else if (!reopened) {
                    index = 0;
                    ctrl = false;
                    reopened = true;
                    mc.world.sendQuittingDisconnectingPacket();
                    mc.loadWorld(null);
                    mc.displayGuiScreen(new GuiMainMenu());
                    next(Stage.JOIN);
                    mc.launchIntegratedServer(WORLD, WORLD, null);
                } else {
                    require(placements.size() == 4 && picks.size() == 16, "Incomplete client witness");
                    finish(mc, true);
                }
                break;
            default:
                throw new AssertionError(stage);
        }
    }

    private void prepare(Minecraft mc, Lane lane, boolean placing, ItemStack held) throws Exception {
        aim = new Aim(lane, placing, mc.player.getEyeHeight());
        Aim camera = aim;
        server(mc, owner -> {
            owner.inventory.clear();
            if (!held.isEmpty()) owner.inventory.setInventorySlotContents(owner.inventory.currentItem, held.copy());
            owner.sendContainerToPlayer(owner.inventoryContainer);
            owner.connection.setPlayerLocation(camera.x, Y, camera.z, -180F, camera.pitch);
            return true;
        });
    }

    private static void target(Minecraft mc, BlockPos pos, EnumFacing face) {
        mc.entityRenderer.getMouseOver(1.0F);
        RayTraceResult hit = mc.objectMouseOver;
        require(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && pos.equals(hit.getBlockPos())
                && (face == null || face == hit.sideHit), "Real camera ray did not hit " + pos + "/" + face + ": " + hit);
    }

    private void invokePick(Minecraft mc) throws Exception {
        require(Keyboard.isCreated(), "No stock LWJGL keyboard context");
        byte left = keys.get(Keyboard.KEY_LCONTROL), right = keys.get(Keyboard.KEY_RCONTROL);
        try {
            // Only seed the real modifier read, not a desktop event, ray, stack, tile or pick result.
            keys.put(Keyboard.KEY_LCONTROL, ctrl ? (byte) 1 : (byte) 0);
            keys.put(Keyboard.KEY_RCONTROL, (byte) 0);
            require(GuiScreen.isCtrlKeyDown() == ctrl, "The stock modifier did not match the row");
            pickAction.invoke(mc);
        } finally {
            keys.put(Keyboard.KEY_LCONTROL, left);
            keys.put(Keyboard.KEY_RCONTROL, right);
        }
    }

    private NBTTagCompound packetTile(Lane lane) { return (reopened ? wire.full : wire.live).get(lane.pos); }

    private static boolean clientTileReady(Minecraft mc, Lane lane) {
        if (!mc.world.isBlockLoaded(lane.pos, false) || mc.world.getBlockState(lane.pos).getBlock() != lane.block()) return false;
        TileEntity tile = clientTile(mc, lane);
        return tile != null && tile.getClass() == lane.tileClass();
    }

    private static TileEntity clientTile(Minecraft mc, Lane lane) {
        return mc.world.getChunkFromBlockCoords(lane.pos).getTileEntity(lane.pos, Chunk.EnumCreateEntityType.CHECK);
    }

    private static NBTTagCompound snapshotStack(ItemStack stack) {
        // ItemStack.writeToNBT embeds its live tag; the LocalChannel passes the same packet to the server.
        return stack.writeToNBT(new NBTTagCompound()).copy();
    }

    private static NBTTagCompound serverTile(Minecraft mc, Lane lane) throws Exception {
        return server(mc, owner -> {
            TileEntity tile = owner.world.getChunkFromBlockCoords(lane.pos).getTileEntity(lane.pos, Chunk.EnumCreateEntityType.CHECK);
            require(owner.world.getBlockState(lane.pos).getBlock() == lane.block() && tile != null
                    && tile.getClass() == lane.tileClass(), "Wrong real server block/tile for " + lane);
            return tile.writeToNBT(new NBTTagCompound()).copy();
        });
    }

    private void recordPick(Minecraft mc, Lane lane, CreativePick action, NBTTagCompound received) {
        TileEntity tile = clientTile(mc, lane);
        Object renderer = TileEntityRendererDispatcher.instance.getRenderer(tile);
        require(renderer != null && renderer == TileEntityRendererDispatcher.instance.getRenderer(TileEntityBanner.class),
                "Client tile did not use the stock banner TESR");
        JsonObject row = new JsonObject();
        row.addProperty("phase", reopened ? "reopen" : "live");
        row.addProperty("lane", lane.name());
        row.addProperty("ctrl", ctrl);
        row.addProperty("slot", action.slot);
        row.addProperty("packet", reopened ? "full_chunk" : "type_6");
        row.addProperty("tile_id", packetTile(lane).getString("id"));
        row.addProperty("client_tile", tile.getClass().getName());
        row.addProperty("renderer", renderer.getClass().getName());
        row.addProperty("client_stack", clientStack.toString());
        row.addProperty("wire_stack", action.stack.toString());
        row.addProperty("server_stack", received.toString());
        row.addProperty("wire_embedded_id", blockTag(action.stack).getString("id"));
        row.addProperty("server_embedded_id", blockTag(received).getString("id"));
        picks.add(row);
    }

    private static ItemStack tradeStack(EntityPlayerMP owner) {
        VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BeekeeperProfession.ID);
        require(profession != null, "Missing live beekeeper profession");
        List<EntityVillager.ITradeList> tier = profession.getCareer(0).getTrades(4);
        require(tier != null && !tier.isEmpty(), "Missing rank-five listings");
        EntityVillager merchant = new EntityVillager(owner.world);
        merchant.setProfession(profession);
        for (int i = 0; i < 256; ++i) {
            MerchantRecipeList offers = new MerchantRecipeList();
            Random random = new Random(i);
            for (EntityVillager.ITradeList listing : tier) listing.addMerchantRecipe(merchant, offers, random);
            for (MerchantRecipe offer : offers) if (offer.getItemToSell().getItem() == Items.BANNER) return offer.getItemToSell().copy();
        }
        throw new AssertionError("No actual registered offer produced the banner");
    }

    private static NBTTagCompound blockTag(NBTTagCompound stack) {
        return stack.getCompoundTag("tag").getCompoundTag("BlockEntityTag");
    }

    private static void validateStack(NBTTagCompound stack, Lane lane, boolean ctrl, boolean server) {
        NBTTagCompound display = stack.getCompoundTag("tag").getCompoundTag("display");
        NBTTagCompound block = blockTag(stack);
        NBTTagList lore = display.getTagList("Lore", 8);
        require(VANILLA.equals(stack.getString("id")) && stack.getShort("Damage") == 0 && stack.getByte("Count") == 1,
                "Expected one black banner: " + stack);
        require(lane.queen ? KEY.equals(display.getString("LocName")) : !display.hasKey("LocName"), "Wrong display.LocName: " + stack);
        require(lane.named && (lane.queen || !ctrl) ? ALIAS.equals(display.getString("Name")) : !display.hasKey("Name"),
                "Wrong display.Name: " + stack);
        require(ctrl ? lore.tagCount() == 1 && "(+NBT)".equals(lore.getStringTagAt(0)) : !display.hasKey("Lore"),
                "Wrong display.Lore: " + stack);
        patterns(block);
        if (ctrl) {
            require((server ? lane.tileId() : VANILLA).equals(block.getString("id")) && block.hasKey("Base", 3)
                    && block.getInteger("Base") == 0, "Wrong embedded Ctrl tile: " + stack);
            require(lane.named ? ALIAS.equals(block.getString("CustomName")) : !block.hasKey("CustomName"), "Wrong embedded name: " + stack);
            require(server ? !block.hasKey("x") && !block.hasKey("y") && !block.hasKey("z") : at(block, lane.pos),
                    "Wrong embedded Ctrl tile position: " + stack);
        } else require(!block.hasKey("id"), "Plain pick unexpectedly embedded a tile ID: " + stack);
    }

    private static void validateTile(NBTTagCompound tag, Lane lane) {
        require(lane.tileId().equals(tag.getString("id")) && at(tag, lane.pos) && tag.hasKey("Base", 3)
                && tag.getInteger("Base") == 0, "Wrong actual tile tag for " + lane + ": " + tag);
        require(lane.named ? ALIAS.equals(tag.getString("CustomName")) : !tag.hasKey("CustomName"), "Wrong actual tile name: " + tag);
        patterns(tag);
    }

    private static boolean at(NBTTagCompound tag, BlockPos pos) {
        return tag.hasKey("x", 3) && tag.hasKey("y", 3) && tag.hasKey("z", 3)
                && tag.getInteger("x") == pos.getX() && tag.getInteger("y") == pos.getY() && tag.getInteger("z") == pos.getZ();
    }

    private static void patterns(NBTTagCompound tag) {
        NBTTagList list = tag.getTagList("Patterns", 10);
        require(list.tagCount() == PATTERNS.length, "Wrong pattern count: " + tag);
        for (int i = 0; i < PATTERNS.length; ++i) {
            NBTTagCompound pattern = list.getCompoundTagAt(i);
            require(PATTERNS[i].equals(pattern.getString("Pattern")) && pattern.hasKey("Color", 3)
                    && pattern.getInteger("Color") == (i == 0 ? 12 : 11), "Wrong pattern " + i + ": " + tag);
        }
    }

    private static <T> T server(Minecraft mc, Function<EntityPlayerMP, T> action) throws Exception {
        MinecraftServer server = mc.getIntegratedServer();
        FutureTask<T> task = new FutureTask<>(() -> {
            List<EntityPlayerMP> players = server.getPlayerList().getPlayers();
            require(players.size() == 1 && players.get(0).interactionManager.isCreative(), "No real integrated creative owner");
            return action.apply(players.get(0));
        });
        server.addScheduledTask(task);
        return task.get(5, TimeUnit.SECONDS);
    }

    private void finish(Minecraft mc, boolean passed) {
        finished = true;
        report.addProperty("run_id", runId);
        report.addProperty("passed", passed);
        report.add("placements", placements);
        report.add("picks", picks);
        try {
            Files.write(mc.mcDataDir.toPath().resolve("queen-banner-pick.json"),
                    (new Gson().toJson(report) + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) {
            failure.printStackTrace(System.err);
        } finally {
            mc.shutdown();
        }
    }

    private String observation(Minecraft mc) {
        Lane lane = LANES[Math.min(index, LANES.length - 1)];
        TileEntity tile = mc.world != null && mc.world.isBlockLoaded(lane.pos, false) ? clientTile(mc, lane) : null;
        return stage + "/" + (reopened ? "reopen" : "live") + "/" + lane + "/ctrl=" + ctrl
                + " screen=" + mc.currentScreen + " player=" + (mc.player == null ? "absent" : mc.player.getPositionVector())
                + " clientTile=" + (tile == null ? "absent" : tile.getClass().getName())
                + " packetTile=" + (wire == null ? "no MODDED local connection" : packetTile(lane))
                + " use=" + (wire != null && wire.use != null) + " creative=" + (wire != null && wire.pick != null);
    }

    private void next(Stage s) { stage = s; deadline = afterSeconds(s == Stage.JOIN ? 100 : 20); }
    private static long afterSeconds(int seconds) { return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); }
    private static void require(boolean condition, String text) { if (!condition) throw new AssertionError(text); }

    private enum Stage { MENU, JOIN, PREPARE_PLACE, PLACE, WAIT_PLACE, PREPARE_PICK, PICK, WAIT_PICK }

    private enum Lane {
        QUEEN_STANDING(5, 7, EnumFacing.UP, true, false), NAMED_QUEEN_WALL(8, 7, EnumFacing.SOUTH, true, true),
        ORDINARY_STANDING(5, 11, EnumFacing.UP, false, false), LITERAL_WALL(8, 11, EnumFacing.SOUTH, false, true);

        final BlockPos pos;
        final EnumFacing face;
        final boolean queen, named;
        Lane(int x, int z, EnumFacing face, boolean queen, boolean named) {
            this.pos = new BlockPos(x, Y, z); this.face = face; this.queen = queen; this.named = named;
        }
        BlockPos support() { return pos.offset(face.getOpposite()); }
        Block block() { return face == EnumFacing.UP ? Blocks.STANDING_BANNER : Blocks.WALL_BANNER; }
        String tileId() { return queen ? QUEEN : VANILLA; }
        Class<? extends TileEntityBanner> tileClass() { return queen ? QueenBeeBannerTile.class : TileEntityBanner.class; }
    }

    private static final class Aim {
        final double x, z;
        final float pitch;
        Aim(Lane lane, boolean placing, double eyeHeight) {
            x = lane.pos.getX() + .5D;
            z = lane.pos.getZ() + 2.5D;
            double hitZ = lane.pos.getZ() + (lane.face == EnumFacing.UP ? .5D : placing ? 0D : .0625D);
            double hitY = Y + (placing && lane.face == EnumFacing.UP ? 0D : .5D);
            pitch = (float) Math.toDegrees(Math.atan2(Y + eyeHeight - hitY, z - hitZ));
        }
        boolean ready(Minecraft mc) {
            return Math.abs(mc.player.posX - x) < .05D && Math.abs(mc.player.posY - Y) < .05D && Math.abs(mc.player.posZ - z) < .05D
                    && Math.abs(MathHelper.wrapDegrees(mc.player.rotationYaw + 180F)) < .05F
                    && Math.abs(mc.player.rotationPitch - pitch) < .05F;
        }
    }

    private static final class CreativePick {
        final int slot;
        final NBTTagCompound stack;
        CreativePick(CPacketCreativeInventoryAction action) {
            slot = action.getSlotId();
            stack = snapshotStack(action.getStack());
        }
    }

    private static final class Wire extends ChannelDuplexHandler {
        final NetworkManager connection;
        final Map<BlockPos, NBTTagCompound> live = new ConcurrentHashMap<>(), full = new ConcurrentHashMap<>();
        volatile CPacketPlayerTryUseItemOnBlock use;
        volatile CreativePick pick;
        Wire(NetworkManager connection) { this.connection = connection; }

        @Override public void channelRead(ChannelHandlerContext ctx, Object message) {
            if (message instanceof SPacketUpdateTileEntity) {
                SPacketUpdateTileEntity packet = (SPacketUpdateTileEntity) message;
                if (packet.getTileEntityType() == 6 && packet.getNbtCompound() != null) {
                    for (Lane lane : LANES) if (lane.pos.equals(packet.getPos())) live.put(lane.pos, packet.getNbtCompound().copy());
                }
            } else if (message instanceof SPacketChunkData) {
                SPacketChunkData packet = (SPacketChunkData) message;
                if (packet.isFullChunk() && packet.getChunkX() == 0 && packet.getChunkZ() == 0
                        && (packet.getExtractedSize() & (1 << (Y >> 4))) != 0) {
                    for (NBTTagCompound tag : packet.getTileEntityTags()) {
                        for (Lane lane : LANES) if (at(tag, lane.pos)) full.put(lane.pos, tag.copy());
                    }
                }
            }
            ctx.fireChannelRead(message);
        }

        @Override public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) {
            if (message instanceof CPacketPlayerTryUseItemOnBlock) use = (CPacketPlayerTryUseItemOnBlock) message;
            if (message instanceof CPacketCreativeInventoryAction) pick = new CreativePick((CPacketCreativeInventoryAction) message);
            ctx.write(message, promise);
        }
    }
}
