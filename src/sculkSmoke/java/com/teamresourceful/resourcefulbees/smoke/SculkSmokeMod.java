package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.tile.TileEntitySculkCatalyst;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Opt-in development mod, absent from the production JAR and other smoke modes. */
@Mod(modid = "rbsculk_smoke", name = "Resourceful Bees Sculk Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class SculkSmokeMod {
    private static final ResourceLocation BEE_ID = new ResourceLocation("resourcefulbees", "sculk_smoke_bee");
    private static final ResourceLocation TRAIT_ID = new ResourceLocation("resourcefulbees", "sculk");
    private final long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(6);
    private final AtomicReference<String> result = new AtomicReference<>();
    private volatile String worldName;
    private Pad pad; // Only the integrated server thread touches the fixture.

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft client = Minecraft.getMinecraft();
        if (result.get() == null && System.nanoTime() - deadline >= 0) {
            fail(new IllegalStateException("Timed out waiting for Sculk smoke"));
        }
        String verdict = result.get();
        if (verdict != null) {
            try {
                Files.write(Paths.get("sculk-smoke-result.txt"), (verdict + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (IOException ex) {
                FMLLog.log.error("[sculk smoke] Could not write result", ex);
            }
            MinecraftForge.EVENT_BUS.unregister(this);
            client.shutdown();
        } else if (worldName != null && client.world != null && client.currentScreen instanceof GuiIngameMenu) {
            client.displayGuiScreen(null);
        } else if (worldName == null && client.currentScreen instanceof GuiMainMenu) {
            try {
                worldName = "SculkSmoke-" + System.currentTimeMillis();
                client.gameSettings.pauseOnLostFocus = false;
                client.gameSettings.renderDistanceChunks = 4;
                client.launchIntegratedServer(worldName, worldName,
                        new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } catch (Exception ex) {
                fail(ex);
            }
        }
    }

    @SubscribeEvent
    public void worldTick(TickEvent.WorldTickEvent event) {
        if (worldName == null || result.get() != null || !(event.world instanceof WorldServer)
                || event.world.provider.getDimension() != 0 || event.world.playerEntities.isEmpty()
                || !worldName.equals(event.world.getWorldInfo().getWorldName())) return;
        WorldServer world = (WorldServer) event.world;
        try {
            if (event.phase == TickEvent.Phase.START) {
                if (pad != null) pad.holdHover();
            } else if (pad == null) {
                pad = new Pad(world, (EntityPlayerMP) world.playerEntities.get(0));
            } else if (pad.verify()) {
                result.compareAndSet(null, "PASS");
            }
        } catch (RuntimeException ex) {
            fail(ex);
        }
    }

    private void fail(Exception ex) {
        if (result.compareAndSet(null, "FAIL: " + ex.getMessage())) FMLLog.log.error("[sculk smoke] Failed", ex);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static void requireNativeBlock(String path, Block block) {
        ResourceLocation id = new ResourceLocation("farmers_future_delight", path);
        require(id.equals(block.getRegistryName()) && ForgeRegistries.BLOCKS.getValue(id) == block,
                "Missing native FFD block " + id);
    }

    private static final class Pad {
        // Encloses FFD's 8-block death-listener radius around both the bee and the conversion.
        private static final int RADIUS = 9;
        private final WorldServer world;
        private final BlockPos flower, vein, natural, polished;
        private final IBlockState obsidian = Blocks.OBSIDIAN.getDefaultState();
        private final IBlockState andesite = Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE);
        private final IBlockState polishedAndesite = andesite.withProperty(BlockStone.VARIANT, BlockStone.EnumType.ANDESITE_SMOOTH);
        private final EntityResourcefulBee bee;
        private boolean sawPollinating;
        private int ticks;

        Pad(WorldServer world, EntityPlayerMP player) {
            this.world = world;
            flower = new BlockPos(player.posX, 96, player.posZ);
            vein = flower.up();
            natural = vein.north();
            polished = vein.south();
            requireNativeBlock("sculk", FFDBlocks.SCULK);
            requireNativeBlock("sculk_vein", FFDBlocks.SCULK_VEIN);
            requireNativeBlock("sculk_catalyst", FFDBlocks.SCULK_CATALYST);
            checkArea(true);

            world.setWorldTime(1000);
            world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            require(world.setBlockState(flower, obsidian) && world.setBlockState(natural, andesite)
                    && world.setBlockState(polished, polishedAndesite), "Could not build the Sculk pad");
            player.capabilities.isFlying = true;
            player.sendPlayerAbilities();
            player.connection.setPlayerLocation(flower.getX() + 5.5, flower.getY() + 2, flower.getZ() + 0.5, 90F, 12F);

            Entity entity = EntityList.createEntityByIDFromName(BEE_ID, world);
            require(entity instanceof EntityResourcefulBee, "Smoke-only local bee was not registered: " + BEE_ID);
            bee = (EntityResourcefulBee) entity;
            require(BEE_ID.equals(bee.definition().id()) && bee.definition().traits().abilities.contains(TRAIT_ID)
                    && bee.definition().traits().sculkCharge == 10 && bee.isFlower(flower) && !bee.hasNectar(),
                    "Wrong startup definition or state for " + BEE_ID);
            bee.setNoGravity(true);
            holdHover();
            require(world.spawnEntity(bee), "Could not spawn the Sculk bee");
            FMLLog.log.info("[sculk smoke] Waiting for normal pollination at {}", flower);
        }

        void holdHover() {
            // Control flight position only. The registered bee's real goal and server AI tick normally.
            bee.setPosition(flower.getX() + 0.5, flower.getY() + 1.5, flower.getZ() + 0.5);
            bee.motionX = bee.motionY = bee.motionZ = 0;
        }

        boolean verify() {
            require(bee.isEntityAlive(), "The pollinating bee died");
            require(world.getBlockState(flower).equals(obsidian) && world.getBlockState(polished).equals(polishedAndesite),
                    "A non-replaceable vein support changed");
            if (bee.isPollinating()) {
                require(flower.equals(bee.getFlowerPos()), "The bee selected the wrong flower");
                sawPollinating = true;
            }
            IBlockState terrain = world.getBlockState(natural);
            if (!bee.hasNectar()) {
                require(terrain.equals(andesite) && world.isAirBlock(vein), "Sculk appeared before pollination completed");
            } else {
                require(sawPollinating && !bee.isPollinating(), "The bee did not finish its normal pollination goal");
                if (terrain.getBlock() == FFDBlocks.SCULK) {
                    IBlockState state = world.getBlockState(vein);
                    int faces = BlockSculkVein.bit(EnumFacing.DOWN) | BlockSculkVein.bit(EnumFacing.SOUTH);
                    require(state.getBlock() == FFDBlocks.SCULK_VEIN && BlockSculkVein.mask(state) == faces,
                            "Expected a native vein with only DOWN (obsidian) and SOUTH (polished andesite) faces, got " + state);
                    checkArea(false);
                    FMLLog.log.info("[sculk smoke] Pollination converted {} to native Sculk; vein at {}, faces {}, no catalyst",
                            natural, vein, faces);
                    return true;
                }
            }
            require(++ticks <= 640, "No native spread in 640 server ticks: pollinating seen=" + sawPollinating
                    + ", nectar=" + bee.hasNectar() + ", terrain=" + terrain);
            return false;
        }

        private void checkArea(boolean before) {
            require(world.isAreaLoaded(vein, RADIUS, false), "Catalyst exclusion area is not loaded");
            BlockPos min = vein.add(-RADIUS, -RADIUS, -RADIUS);
            BlockPos max = vein.add(RADIUS, RADIUS, RADIUS);
            for (BlockPos pos : BlockPos.getAllInBoxMutable(min, max)) {
                Block block = world.getBlockState(pos).getBlock();
                require(block != FFDBlocks.SCULK_CATALYST && (!before || block == Blocks.AIR),
                        "Unexpected block in " + (before ? "the starting air volume: " : "the catalyst exclusion area: ") + pos + " " + block);
            }
            for (TileEntity tile : world.loadedTileEntityList) {
                BlockPos pos = tile.getPos();
                require(!(tile instanceof TileEntitySculkCatalyst) || pos.getX() < min.getX() || pos.getX() > max.getX()
                        || pos.getY() < min.getY() || pos.getY() > max.getY() || pos.getZ() < min.getZ() || pos.getZ() > max.getZ(),
                        "Unexpected catalyst tile at " + pos);
            }
        }
    }
}
