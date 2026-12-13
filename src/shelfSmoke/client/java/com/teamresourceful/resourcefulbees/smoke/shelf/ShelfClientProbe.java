package com.teamresourceful.resourcefulbees.smoke.shelf;

import com.teamresourceful.resourcefulbees.registry.ShelfContent;
import com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf;
import com.teamresourceful.resourcefulbees.shelf.TileWaxedShelf;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import org.lwjgl.opengl.GL11;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.TimeUnit;

/** Client regression loaded only by client.init.gradle. No keyboard or mouse input. */
@Mod(modid = ShelfClientProbe.ID, name = "Waxed Shelf Client Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = ShelfClientProbe.ID, value = Side.CLIENT)
public final class ShelfClientProbe {
    static final String ID = "rbwaxedshelfclientprobe";
    static final BlockPos POS = new BlockPos(8, 6, 8);
    private static final EnumHand HAND = EnumHand.MAIN_HAND;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static final int SETTLE_TICKS = 20;
    private static final String WORLD = "ShelfClientSmoke";
    private static final float VIEW_PITCH = 22F;

    enum View {
        DRY_EMPTY(false, false), WET_EMPTY(true, false), WET_STOCKED(true, true), DRAINED_STOCKED(false, true);

        final boolean wet;
        final boolean stocked;

        View(boolean wet, boolean stocked) {
            this.wet = wet;
            this.stocked = stocked;
        }
    }

    private static boolean launched;
    private static boolean stopping;
    private static View view;
    private static int settledTicks;
    private static TileWaxedShelf clientTile;
    private static TileWaxedShelf serverTile;
    private static ShelfFrameEvidence evidence;
    private static volatile boolean serverDone;
    private static volatile Throwable serverFailure;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stopping) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (serverFailure != null) throw new AssertionError("Server fixture at " + view, serverFailure);
            require(System.nanoTime() - DEADLINE < 0, "Timed out at " + view + ": " + clientState(client));
            if (!launched && client.currentScreen instanceof GuiMainMenu) {
                launchWorld(client);
            } else if (launched && client.world != null && client.player != null && client.currentScreen == null) {
                if (view == null) {
                    prepare(client, View.DRY_EMPTY);
                } else if (evidence.hasFrame(view)) {
                    if (view == View.DRAINED_STOCKED) {
                        evidence.verify();
                        // Minecraft shuts down and saves the integrated world on its normal exit path.
                        // Unloading here would leave the current frame without a player or screen.
                        require(!Files.exists(client.mcDataDir.toPath().resolve("eula.txt")), "Unexpected EULA file");
                        report("PASS");
                        stopping = true;
                        client.shutdown();
                    } else {
                        prepare(client, View.values()[view.ordinal() + 1]);
                    }
                } else {
                    // Wait for normal integrated-server block/tile packets and the chunk rebuild, not a
                    // forced client-side state mutation or a direct call to the shelf's renderer.
                    settledTicks = serverDone && matches(client) ? settledTicks + 1 : 0;
                }
            } else if (client.world != null && client.player != null && view != null) {
                throw new AssertionError("Unexpected client screen: " + client.currentScreen);
            }
        } catch (Throwable error) {
            fail(client, error);
        }
    }

    @SubscribeEvent public static void frame(RenderWorldLastEvent event) {
        if (stopping || settledTicks < SETTLE_TICKS || evidence.hasFrame(view)) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (!matches(client) || !client.renderGlobal.hasNoChunkUpdates()) return;
            IBlockState state = client.world.getBlockState(POS);
            IBlockState fluid = WaterloggedBlockApi.getFluidState(client.world, POS);
            require(WaterloggedBlockApi.containsWater(client.world, POS) == view.wet, "Client visible water flag");
            if (view.wet) {
                require(fluid.getMaterial() == Material.WATER && fluid.getValue(BlockLiquid.LEVEL) == 0
                        && WaterloggedBlockApi.getSourceFluid(client.world, POS) == FluidRegistry.WATER, "Client did not see source water");
            } else {
                require(fluid.getBlock() == Blocks.AIR, "Dry client shelf exposed a fluid");
            }
            for (EnumFacing side : EnumFacing.values()) {
                require(!WaterloggedBlockApi.containsWater(client.world, POS.offset(side)), "Fixture leaked water " + side);
            }
            TileWaxedShelf tile = (TileWaxedShelf) client.world.getTileEntity(POS);
            if (clientTile == null) clientTile = tile;
            require(tile == clientTile && !tile.isInvalid(), "Wet/dry or contents change replaced the client shelf tile");
            evidence.capture(client, event, view, state);
        } catch (Throwable error) {
            fail(client, error);
        }
    }

    private static void launchWorld(Minecraft client) throws IOException {
        Path run = client.mcDataDir.toPath();
        require(!Files.exists(run.resolve("eula.txt")) && !Files.exists(run.resolve("saves").resolve(WORLD)), "Run is not fresh");
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ffd != null && "1.7.1".equals(ffd.getVersion())
                && "farmers-future-delight-9983436-dev.jar".equals(ffd.getSource().getName()), "Missing staged FFD 9983436");
        report("FFD " + ffd.getVersion() + " from " + ffd.getSource().getName() + "; renderer " + GL11.glGetString(GL11.GL_RENDERER));
        client.gameSettings.pauseOnLostFocus = false;
        client.gameSettings.hideGUI = true;
        client.gameSettings.viewBobbing = false;
        client.gameSettings.renderDistanceChunks = 3;
        evidence = new ShelfFrameEvidence(run.resolve("shelf-client-frames"));
        launched = true;
        client.launchIntegratedServer(WORLD, WORLD,
                new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT));
    }

    private static void prepare(Minecraft client, View next) {
        view = next;
        settledTicks = 0;
        serverDone = false;
        client.getIntegratedServer().addScheduledTask(() -> {
            try {
                WorldServer world = client.getIntegratedServer().getWorld(0);
                EntityPlayerMP player = world.getMinecraftServer().getPlayerList().getPlayers().get(0);
                switch (next) {
                    case DRY_EMPTY: placeFixture(world, player); break;
                    case WET_EMPTY: bucket(world, player, true); break;
                    case WET_STOCKED:
                        stock(world, player, .8125F, marker(0));
                        stock(world, player, .1875F, marker(2));
                        break;
                    case DRAINED_STOCKED: bucket(world, player, false); break;
                }
                require(world.getTileEntity(POS) == serverTile && !serverTile.isInvalid(), "Server tile was replaced");
                require(WaterloggedBlockApi.isWaterlogged(world, POS) == next.wet, "Unexpected server wet flag");
                serverDone = true;
            } catch (Throwable error) {
                serverFailure = error;
            }
        });
    }

    private static void placeFixture(WorldServer world, EntityPlayerMP player) {
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(6000);
        for (int x = -2; x <= 2; x++) for (int z = -3; z <= 2; z++) {
            world.setBlockState(POS.add(x, -1, z), Blocks.QUARTZ_BLOCK.getDefaultState());
        }
        // Invisible, non-opaque walls keep fluid in the shelf cell; no other water can
        // account for the pixels in the wet frame. Leave the top open for the bucket ray.
        for (EnumFacing side : EnumFacing.Plane.HORIZONTAL) {
            world.setBlockState(POS.offset(side), Blocks.BARRIER.getDefaultState());
        }
        world.setBlockState(POS, ShelfContent.SHELF.getDefaultState());
        serverTile = (TileWaxedShelf) world.getTileEntity(POS);
        player.capabilities.allowFlying = player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(POS.getX() + .5, viewY(player), POS.getZ() - 2.35, 0F, VIEW_PITCH);
    }

    private static void stock(WorldServer world, EntityPlayerMP player, float x, ItemStack stack) {
        // Feed the server interaction a known front hit; no input is sent to the client.
        player.setHeldItem(HAND, stack);
        require(click(world, player, EnumFacing.NORTH, x, .5F, .8125F) == EnumActionResult.SUCCESS
                && player.getHeldItemMainhand().isEmpty(), "Front shelf hit did not store the stack");
    }

    private static void bucket(WorldServer world, EntityPlayerMP player, boolean fill) {
        double x = player.posX, y = player.posY, z = player.posZ;
        float yaw = player.rotationYaw, pitch = player.rotationPitch;
        try {
            player.setPositionAndRotation(POS.getX() + .5, POS.getY() + 2.75 - player.getEyeHeight(), POS.getZ() + .9, 0F, 90F);
            player.setHeldItem(HAND, new ItemStack(fill ? Items.WATER_BUCKET : Items.BUCKET));
            EnumActionResult block = click(world, player, EnumFacing.UP, .5F, 1F, .9F);
            if (fill) {
                require(block == EnumActionResult.SUCCESS && player.getHeldItemMainhand().getItem() == Items.BUCKET,
                        "FFD filled-bucket hook did not wet the shelf");
            } else {
                require(block == EnumActionResult.PASS && player.interactionManager.processRightClick(player, world,
                        player.getHeldItemMainhand(), HAND) == EnumActionResult.SUCCESS
                        && player.getHeldItemMainhand().getItem() == Items.WATER_BUCKET, "Top empty-bucket ray did not drain the shelf");
            }
        } finally {
            player.setPositionAndRotation(x, y, z, yaw, pitch);
        }
    }

    private static double viewY(EntityPlayerMP player) { return POS.getY() + 1.70 - player.getEyeHeight(); }

    private static EnumActionResult click(WorldServer world, EntityPlayerMP player, EnumFacing face, float x, float y, float z) {
        return player.interactionManager.processRightClickBlock(player, world, player.getHeldItemMainhand(), HAND, POS, face, x, y, z);
    }

    private static boolean matches(Minecraft client) {
        IBlockState state = client.world.getBlockState(POS);
        TileEntity tile = client.world.getTileEntity(POS);
        if (!client.world.isRemote || state.getBlock() != ShelfContent.SHELF || !(tile instanceof TileWaxedShelf)
                || state.getValue(BlockWaxedShelf.FACING) != EnumFacing.NORTH || state.getValue(BlockWaxedShelf.POWERED)
                || state.getValue(BlockWaxedShelf.WATERLOGGED) != view.wet) return false;
        IItemHandler inventory = tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        require(inventory != null && inventory.getSlots() == 3, "Client shelf inventory is missing");
        for (int slot = 0; slot < 3; slot++) {
            if (!ItemStack.areItemStacksEqual(inventory.getStackInSlot(slot), view.stocked ? marker(slot) : ItemStack.EMPTY)) return false;
        }
        return true;
    }

    private static ItemStack marker(int slot) {
        if (slot == 1) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(slot == 0 ? Items.EMERALD : Items.REDSTONE, slot + 2);
        stack.setStackDisplayName(slot == 0 ? "Shelf left" : "Shelf right");
        return stack;
    }

    private static String clientState(Minecraft client) {
        return (client.world == null ? "no world" : client.world.getBlockState(POS) + ", tile " + client.world.getTileEntity(POS))
                + ", settled ticks " + settledTicks;
    }

    static void require(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }

    static void report(String message) throws IOException {
        FMLLog.log.info("[shelf client] {}", message);
        Files.write(Minecraft.getMinecraft().mcDataDir.toPath().resolve("shelf-client-result.txt"),
                (message + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static void fail(Minecraft client, Throwable error) {
        stopping = true;
        FMLLog.log.error("[shelf client] Failed at " + view, error);
        try {
            report("FAIL: " + view + ": " + error);
        } catch (IOException io) {
            FMLLog.log.error("Could not write the shelf client failure report", io);
        } finally {
            client.shutdown();
        }
    }
}
