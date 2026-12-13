package local.rb112.honeyhead;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.MobEffects;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

@Mod(modid = HoneyHeadContactProbe.MOD, name = "RB Honey Head Contact Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = HoneyHeadContactProbe.MOD, value = Side.CLIENT)
public final class HoneyHeadContactProbe {
    static final String MOD = "rbhoneyheadsmoke";
    private static final boolean ENABLED = Boolean.getBoolean("resourcefulbees.smoke.honeyHeadContact");
    private static final String WORLD = "RBHoneyHeadContact", RESULT = "honey-head-contact.tsv";
    private static final ResourceLocation RAINBOW = new ResourceLocation("resourcefulbees", "rainbow_honey_fluid_block");
    private static final String[] CASES = {"exposed", "submerged", "rise", "stacked", "water"};
    private static volatile Trial trial;
    private static boolean launched, finished;
    private static long deadline;
    private static String header = "";

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !ENABLED || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!launched) {
                Path dir = mc.mcDataDir.toPath();
                Path marker = dir.resolve(".rb-honey-head-contact");
                if (!(mc.currentScreen instanceof GuiMainMenu) || !Files.isRegularFile(marker)) return;
                launched = true;
                String nonce = new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim();
                check(nonce.matches("[0-9a-f]{32}") && !FMLLaunchHandler.isDeobfuscatedEnvironment(), "Expected leased stock SRG client");
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                check(ffd != null && "1.7.1".equals(ffd.getVersion()), "Expected loaded FFD 1.7.1");
                check(!Files.exists(dir.resolve("saves").resolve(WORLD)), "Expected a fresh survival save");
                header = "rb-honey-head-contact-v1\nruntime\tsrg\tintegrated-local\tsurvival\t" + nonce + '\n';
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 4;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT));
                return;
            }
            Trial current = trial;
            if (current != null) {
                if (current.error != null) throw current.error;
                if (current.finishedRows != null) {
                    finish(mc, current.finishedRows + "PASS WITNESS native-survival-air\n");
                    return;
                }
            }
            check(System.nanoTime() < deadline, "Timed out waiting for native survival ticks");
            if (current != null || mc.player == null || mc.world == null || mc.currentScreen != null || mc.player.ticksExisted < 20) return;
            IntegratedServer server = mc.getIntegratedServer();
            check(server != null && mc.player.connection.getNetworkManager().isLocalChannel()
                    && mc.playerController.getCurrentGameType() == GameType.SURVIVAL, "Expected local integrated survival");
            trial = new Trial(server, mc.player.getUniqueID());
        } catch (Exception failure) {
            failure.printStackTrace();
            finish(mc, "FAIL: " + failure + '\n');
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void playerTick(TickEvent.PlayerTickEvent event) {
        Trial current = trial;
        if (current == null || current.finishedRows != null || current.error != null || event.side != Side.SERVER
                || !(event.player instanceof EntityPlayerMP) || !current.owner.equals(event.player.getUniqueID())) return;
        EntityPlayerMP player = (EntityPlayerMP) event.player;
        try {
            check(player.mcServer == current.server && player.dimension == 0 && !player.world.isRemote, "Wrong server player/world");
            if (event.phase == TickEvent.Phase.START) current.start(player);
            else current.end(player);
        } catch (RuntimeException failure) { current.error = failure; }
    }

    private static final class Trial {
        final IntegratedServer server;
        final UUID owner;
        final StringBuilder rows = new StringBuilder();
        volatile String finishedRows;
        volatile RuntimeException error;
        private BlockPos at;
        private Block rainbow;
        private int step;
        private long observedAt;
        private String prefix;

        Trial(IntegratedServer server, UUID owner) { this.server = server; this.owner = owner; }

        void start(EntityPlayerMP player) {
            check(prefix == null && player.interactionManager.getGameType() == GameType.SURVIVAL
                    && !player.capabilities.disableDamage && !player.isRiding() && player.isEntityAlive()
                    && !player.isPotionActive(MobEffects.WATER_BREATHING) && EnchantmentHelper.getRespirationModifier(player) == 0,
                    "Expected one unprotected survival tick");
            World world = player.world;
            if (step == 0) setup(world, new BlockPos(player));
            Block lower = step == 4 ? Blocks.WATER : rainbow;
            Block upper = step == 3 ? rainbow : Blocks.AIR;
            // Flags 2 stage the sample without a neighbor update between setup and the native tick.
            world.setBlockState(at.up(), upper.getDefaultState(), 2);
            world.setBlockState(at, lower.getDefaultState(), 2);
            double height = step == 1 ? .80D : .95D;
            Entity entity = player; // Resolve inherited MCP methods on their stock owner during SRG remapping.
            entity.setPosition(at.getX() + .5D, at.getY() + height - player.getEyeHeight(), at.getZ() + .5D);
            double eyesY = entity.posY + player.getEyeHeight();
            BlockPos eyes = new BlockPos(entity.posX, eyesY, entity.posZ);
            IBlockState state = world.getBlockState(eyes);
            IBlockState above = world.getBlockState(eyes.up());
            int level = state.getBlock().getMetaFromState(state);
            check(at.equals(eyes) && state.getBlock() == lower && level == 0 && above.getBlock() == upper,
                    "Wrong native cell or source state for " + CASES[step]);
            long now = world.getTotalWorldTime();
            if (step == 2) {
                check(now == observedAt + 1 && entity.getAir() == 299, "Rise must inherit the preceding submerged tick's air");
            } else { entity.setAir(300); }
            observedAt = now;
            prefix = "sample\t" + CASES[step] + '\t' + state.getBlock().getRegistryName() + '\t' + level + '\t'
                    + above.getBlock().getRegistryName() + '\t' + (eyesY - at.getY()) + '\t' + observedAt + '\t'
                    + entity.getAir() + '\t' + entity.isInsideOfMaterial(Material.WATER);
        }

        void end(EntityPlayerMP player) {
            check(prefix != null && player.world.getTotalWorldTime() == observedAt, "Expected paired START/END on the same native tick");
            String row = prefix + '\t' + ((Entity) player).getAir();
            rows.append(row).append('\n');
            System.out.println("[honey head] " + row);
            prefix = null;
            if (++step == CASES.length) finishedRows = rows.toString();
        }

        private void setup(World world, BlockPos spawn) {
            rainbow = ForgeRegistries.BLOCKS.getValue(RAINBOW);
            check(rainbow != null && RAINBOW.equals(rainbow.getRegistryName())
                    && rainbow instanceof net.minecraftforge.fluids.BlockFluidClassic, "Missing the bundled RB rainbow honey fluid");
            at = new BlockPos((spawn.getX() & ~15) + 5, 80, (spawn.getZ() & ~15) + 5);
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                world.setBlockState(at.add(x, -2, z), Blocks.STONE.getDefaultState(), 2);
                for (int y = -1; y <= 1; y++) world.setBlockState(at.add(x, y, z),
                        x == 0 && z == 0 ? Blocks.AIR.getDefaultState() : Blocks.STONE.getDefaultState(), 2);
            }
        }
    }

    private static void check(boolean condition, String failure) {
        if (!condition) throw new IllegalStateException(failure);
    }

    private static void finish(Minecraft mc, String body) {
        finished = true;
        try {
            Files.write(mc.mcDataDir.toPath().resolve(RESULT), (header + body).getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) { failure.printStackTrace(); }
        finally { mc.shutdown(); }
    }
}
