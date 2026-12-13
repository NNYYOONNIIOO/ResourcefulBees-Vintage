package com.teamresourceful.resourcefulbees.smoke;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.FarmlandWaterManager;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbhoneyboatprobe", name = "RB Honey Boat Smoke", version = "1",
        dependencies = "required-after:resourcefulbees", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = "rbhoneyboatprobe", value = Side.CLIENT)
public final class HoneyBoatProbe {
    private static final String WORLD = "RBHoneyBoatingProbe";
    private static final String PHASE = System.getProperty("resourcefulbees.smoke.honeyBoat", "");
    private static final boolean READ = PHASE.equals("read");
    private static final UUID FLOAT_ID = UUID.fromString("b7f0de72-e797-4215-99be-996350500004");
    private static final UUID SINK_ID = UUID.fromString("b7f0de72-e797-4215-99be-996350500005");
    private static final long DEADLINE = System.nanoTime() + TimeUnit.SECONDS.toNanos(170);
    private static volatile String verdict;
    private static boolean launched, closed;
    // Kept on the server thread for both actual entity ticking and synchronous status queries.
    private static final List<String> evidence = new ArrayList<>();
    private static int tick;
    private static EntityBoat floats, sinks;
    private static BlockPos floatPos, sinkPos;

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || closed) return;
        if (!READ && !PHASE.equals("write")) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - DEADLINE < 0, "Timed out");
            if (!launched && client.currentScreen instanceof GuiMainMenu) {
                launched = true;
                client.launchIntegratedServer(WORLD, WORLD, READ ? null : new WorldSettings(9963505L,
                        GameType.CREATIVE, false, false, WorldType.FLAT));
            }
            if (verdict != null) {
                if (verdict.equals("PASS") && READ) {
                    HoneyBookFlagProbe.verify(client, "honey-boating", "Supports Boats", "boating_probe", "no_boating_probe");
                }
                finish(client, verdict);
            }
            else if (client.world != null && client.currentScreen instanceof GuiIngameMenu) client.displayGuiScreen(null);
        } catch (Throwable failure) {
            FMLLog.log.error("[honey boating smoke] client failure", failure);
            finish(client, "FAIL: " + failure);
        }
    }

    @SubscribeEvent
    public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.world instanceof WorldServer)
                || event.world.provider.getDimension() != 0 || event.world.playerEntities.isEmpty() || verdict != null
                || !event.world.getWorldInfo().getWorldName().equals(WORLD)) return;
        WorldServer world = (WorldServer) event.world;
        try {
            if (tick++ == 0) {
                BlockPos spawn = world.getSpawnPoint();
                floatPos = new BlockPos(spawn.getX() + 4, 70, spawn.getZ() + 6);
                sinkPos = floatPos.east(7);
                // Entity update in 1.12.2 requires an area around the entity, not just its own chunk.
                for (int cx = (floatPos.getX() - 32) >> 4; cx <= (sinkPos.getX() + 32) >> 4; cx++) {
                    for (int cz = (floatPos.getZ() - 32) >> 4; cz <= (floatPos.getZ() + 32) >> 4; cz++) {
                        world.getChunkFromChunkCoords(cx, cz);
                    }
                }
                if (READ) reopen(world);
                else start(world);
            }
            if (!READ && tick == 61) {
                require(floats.ticksExisted >= 55 && sinks.ticksExisted >= 55, "boats were not ticked by the server");
                verifyFloatingBoats(world, "falling");
                succeed();
            }
        } catch (Throwable failure) {
            FMLLog.log.error("[honey boating smoke] integrated world failure", failure);
            verdict = "FAIL: " + failure;
        }
    }

    private static void start(WorldServer world) throws ReflectiveOperationException {
        IBlockState floating = honey("boating_probe"), sinking = honey("no_boating_probe"), builtin = honey("");
        IBlockState stream = floating.withProperty(BlockFluidBase.LEVEL, 4);
        IBlockState sinkStream = sinking.withProperty(BlockFluidBase.LEVEL, 4);
        IBlockState water = Blocks.WATER.getDefaultState(), air = Blocks.AIR.getDefaultState();
        EntityBoat oak = boat(world, floatPos, .5);
        check(world, oak, "source_surface", floating, .7, "IN_WATER");
        check(world, oak, "source_submerged", floating, .1, "UNDER_WATER");
        check(world, oak, "above_source", floating, .91, "IN_AIR");
        check(world, oak, "flowing_surface", stream, .35, "IN_WATER");
        check(world, oak, "flowing_submerged", stream, -.25, "UNDER_FLOWING_WATER");
        check(world, oak, "above_flowing", stream, .49, "IN_AIR");
        check(world, oak, "disabled_source", sinking, .1, "IN_AIR");
        check(world, oak, "disabled_flowing", sinkStream, .1, "IN_AIR");
        check(world, oak, "ordinary_honey", builtin, .1, "UNDER_WATER");
        check(world, oak, "water_surface", water, .7, "IN_WATER");
        check(world, oak, "water_submerged", water, .1, "UNDER_WATER");
        check(world, oak, "clear_air", air, .1, "IN_AIR");
        world.setBlockState(floatPos, floating, 2);
        height(oak, "source", 8 / 9F);
        world.setBlockState(floatPos, stream, 2);
        height(oak, "flowing", 4 / 9F);
        world.setBlockState(floatPos.up(), floating, 2);
        height(oak, "same_fluid_above", 1 + 8 / 9F);
        world.setBlockToAir(floatPos.up());
        makePool(world, floatPos, floating);
        makePool(world, sinkPos, sinking);
        require(floating.getMaterial() != Material.WATER && builtin.getMaterial() != Material.WATER,
                "boat support must not mutate ordinary material queries");
        require(!FarmlandWaterManager.hasBlockWaterTicket(world, floatPos.east(2)), "supportsBoating unexpectedly hydrates soil");
        floats = boat(world, floatPos, 2.2);
        sinks = boat(world, sinkPos, 2.2);
        floats.setUniqueId(FLOAT_ID);
        sinks.setUniqueId(SINK_ID);
        require(world.spawnEntity(floats) && world.spawnEntity(sinks), "Could not spawn ticking boats");
    }

    private static void reopen(WorldServer world) throws IOException, ReflectiveOperationException {
        // No placement, spawn, or reposition in the read JVM.
        Entity a = world.getEntityFromUuid(FLOAT_ID), b = world.getEntityFromUuid(SINK_ID);
        require(a instanceof EntityBoat && b instanceof EntityBoat, "Boat entities not restored from Anvil");
        floats = (EntityBoat) a;
        sinks = (EntityBoat) b;
        verifyFloatingBoats(world, "reopened");
        succeed();
    }

    private static void verifyFloatingBoats(WorldServer world, String sample) throws ReflectiveOperationException {
        require(world.getBlockState(floatPos) == honey("boating_probe") && world.getBlockState(sinkPos) == honey("no_boating_probe"),
                "Pool types or source levels changed");
        String floatStatus = status(floats), sinkStatus = status(sinks);
        require(!floats.isDead && floatStatus.equals("IN_WATER") && floats.posY > floatPos.getY() + .45
                && floats.posY < floatPos.getY() + .89, "enabled boat did not float: " + floatStatus + " at " + floats.posY);
        require(!sinks.isDead && sinkStatus.equals("ON_LAND") && Math.abs(sinks.posY - sinkPos.getY()) < .002,
                "disabled boat did not reach floor: " + sinkStatus + " at " + sinks.posY);
        evidence.add(sample + "=enabled status=" + floatStatus + " relativeY=" + (floats.posY - floatPos.getY()));
        evidence.add(sample + "=omitted status=" + sinkStatus + " relativeY=" + (sinks.posY - sinkPos.getY()));
    }

    private static IBlockState honey(String name) {
        String path = (name.isEmpty() ? "" : name + "_") + "honey_fluid_block";
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("resourcefulbees", path));
        require(block instanceof BlockFluidBase, "Missing registered honey " + path);
        return block.getDefaultState();
    }

    private static void makePool(World world, BlockPos center, IBlockState fluid) {
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            BlockPos at = center.add(dx, 0, dz);
            world.setBlockState(at.down(), Blocks.STONE.getDefaultState(), 2);
            world.setBlockState(at, Math.abs(dx) == 2 || Math.abs(dz) == 2 ? Blocks.STONE.getDefaultState() : fluid, 2);
        }
    }

    private static EntityBoat boat(World world, BlockPos at, double y) {
        return new EntityBoat(world, at.getX() + .5, at.getY() + y, at.getZ() + .5);
    }

    private static String status(EntityBoat boat) throws ReflectiveOperationException {
        Method status = ReflectionHelper.findMethod(EntityBoat.class, "getBoatStatus", "func_184449_t");
        return status.invoke(boat).toString();
    }

    private static void check(WorldServer world, EntityBoat boat, String name, IBlockState state, double y,
                              String expected) throws ReflectiveOperationException {
        world.setBlockState(floatPos, state, 2);
        require(world.getBlockState(floatPos) == state, "could not place " + name);
        boat.setPosition(floatPos.getX() + .5, floatPos.getY() + y, floatPos.getZ() + .5);
        String actual = status(boat);
        evidence.add("status=" + name + " actual=" + actual + " relativeY=" + y);
        require(actual.equals(expected), name + " resolved " + actual + " not " + expected);
    }

    private static void height(EntityBoat boat, String name, float expected) throws ReflectiveOperationException {
        boat.setPosition(floatPos.getX() + .5, floatPos.getY() + .1, floatPos.getZ() + .5);
        Field lastMotion = ReflectionHelper.findField(EntityBoat.class, "lastYd", "field_184473_aH");
        lastMotion.setDouble(boat, -1.05);
        float value = boat.getWaterLevelAbove() - floatPos.getY();
        evidence.add("height=" + name + " relative=" + value);
        require(Math.abs(value - expected) < .00002, name + " returned height " + value + " not " + expected);
    }

    private static void succeed() throws IOException {
        for (String sample : evidence) FMLLog.log.info("[honey boating smoke] {}", sample);
        Files.write(Paths.get("honey-boating-" + PHASE + "-evidence.txt"), evidence, StandardCharsets.UTF_8);
        verdict = "PASS";
    }

    private static void finish(Minecraft client, String result) {
        closed = true;
        try {
            Files.write(Paths.get("honey-boating-" + PHASE + "-result.txt"), Collections.singletonList(result), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            FMLLog.log.error("[honey boating smoke] could not write result", failure);
        } finally {
            client.shutdown();
        }
    }

    private static void require(boolean ok, String problem) {
        if (!ok) throw new IllegalStateException(problem);
    }
}
