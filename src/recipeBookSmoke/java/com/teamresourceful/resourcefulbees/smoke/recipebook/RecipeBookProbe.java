package com.teamresourceful.resourcefulbees.smoke.recipebook;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.block.BlockWorkbench;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.play.server.SPacketRecipeBook;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@Mod(modid = RecipeBookProbe.MOD, name = "RB Recipe Book Pickup Probe", version = "1",
        dependencies = "required-after:resourcefulbees", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = RecipeBookProbe.MOD, value = Side.CLIENT)
public final class RecipeBookProbe {
    static final String MOD = "rbrecipebooksmoke";
    private static final String WORLD = "RBRecipeBookPickup";
    private static final String SCHEMA = "rb-recipe-book-pickup-v1";
    private static final String RESULT = "recipe-book-result.tsv";
    private static final boolean ENABLED = Boolean.getBoolean("resourcefulbees.smoke.recipeBookPickup");
    private static final ResourceLocation TARGET = new ResourceLocation("resourcefulbees:honey_bucket_to_bottles");
    private static final ResourceLocation BUCKET = new ResourceLocation("resourcefulbees:honey_bucket");
    private static final ResourceLocation BOTTLE = new ResourceLocation("farmers_future_delight:honey_bottle");
    private static final ResourceLocation UNLOCK = new ResourceLocation("resourcefulbees:recipes/upstream_minecraft/misc/honey_bottle");
    private static final int OBSERVE_TICKS = 60;
    private static final PacketTap TAP = new PacketTap();
    private static int stage;
    private static long deadline;
    private static Future<?> tapInstalled;
    // State below is server-thread owned except the fields explicitly published to clientTick.
    private static Trial trial;
    private static volatile ServerProof proof;
    private static volatile Throwable serverFailure;

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || stage == 5 || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        Path root = mc.mcDataDir.toPath();
        if (!Files.isRegularFile(root.resolve(".rb-recipe-book-pickup"))) return;
        try {
            if (serverFailure != null) throw new IllegalStateException("Server operation failed", serverFailure);
            if (stage != 0) check(System.nanoTime() < deadline, "Timed out at client stage " + stage);
            if (stage == 0 && mc.currentScreen instanceof GuiMainMenu) {
                check(!FMLLaunchHandler.isDeobfuscatedEnvironment(), "Stock SRG required");
                check(!Files.exists(root.resolve("saves").resolve(WORLD)), "Expected a fresh world");
                mc.gameSettings.pauseOnLostFocus = false;
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
                stage = 1;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(98174325L, GameType.SURVIVAL,
                        false, false, WorldType.FLAT));
            } else if (stage == 1 && mc.world != null && mc.player != null && mc.player.ticksExisted > 20) {
                NetworkManager connection = mc.player.connection.getNetworkManager();
                check(mc.getIntegratedServer() != null && connection.isLocalChannel(), "Not a real integrated connection");
                tapInstalled = connection.channel().eventLoop().submit(() -> {
                    connection.channel().pipeline().addBefore("packet_handler", MOD, TAP);
                });
                stage = 2;
            } else if (stage == 2 && tapInstalled.isDone()) {
                tapInstalled.get();
                check(!mc.player.isCreative() && !mc.player.isSpectator(), "Client is not in survival");
                check(!mc.player.getRecipeBook().isUnlocked(recipe()) && TAP.adds.get() == 0 && TAP.other.get() == 0,
                        "Client recipe was already unlocked or received before the drop");
                IntegratedServer server = mc.getIntegratedServer();
                UUID playerId = mc.player.getUniqueID();
                stage = 3;
                server.addScheduledTask(() -> {
                    try {
                        trial = new Trial(server.getPlayerList().getPlayerByUUID(playerId));
                    } catch (Throwable failure) {
                        serverFailure = failure;
                    }
                });
            } else if (stage == 3 && proof != null && mc.player.openContainer instanceof ContainerWorkbench
                    && mc.player.openContainer.windowId == proof.windowId) {
                // This native result packet is sent after the pickup observation window and the recipe-book packet.
                // Seeing it applied fences the earlier packets on the same local connection, also for the red control.
                ItemStack result = mc.player.openContainer.getSlot(0).getStack();
                if (result.isEmpty()) return;
                check(result.getItem() == item(BOTTLE) && result.getCount() == 4, "Wrong native client result slot: " + result);
                boolean unlocked = mc.player.getRecipeBook().isUnlocked(recipe());
                int adds = TAP.adds.get();
                int other = TAP.other.get();
                check(unlocked == proof.unlocked && adds == (unlocked ? 1 : 0) && other == 0,
                        "Client/server/ADD disagreement: " + unlocked + "/" + proof.unlocked + "/" + adds + "/" + other);
                String state = unlocked ? "unlocked" : "locked";
                String lines = SCHEMA + "\n"
                        + "runtime\tsrg\tintegrated-local\tsurvival\n"
                        + "before\t" + TARGET + "\tlocked\tlocked\t" + proof.before + "\n"
                        + "pickup\t" + proof.drop + "\t" + BUCKET + "\t1\t" + proof.observedTicks + "\n"
                        + "book\t" + TARGET + "\t" + state + "\t" + state + "\t" + adds + "\t" + other + "\t" + proof.after + "\n"
                        + "workbench\t" + TARGET + "\t" + BOTTLE + "\t4\t" + BOTTLE + "\t4\t" + proof.windowId + "\n"
                        + "PASS WITNESS " + state + "\n";
                finish(mc, lines);
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            finish(mc, "FAIL stage=" + stage + " server-proof=" + (proof != null) + " adds=" + TAP.adds.get()
                    + " other=" + TAP.other.get() + ": " + failure + "\n");
        }
    }

    @SubscribeEvent
    public static void picked(PlayerEvent.ItemPickupEvent event) {
        Trial active = trial;
        if (active == null || event.player != active.player || event.getOriginalEntity() != active.drop) return;
        try {
            ItemStack stack = event.getStack();
            check(active.pickedAt == -1 && !event.player.world.isRemote && stack.getItem() == active.bucket
                    && stack.getCount() == 1, "Wrong vanilla pickup witness");
            active.pickedAt = active.world.getTotalWorldTime();
        } catch (Throwable failure) {
            serverFailure = failure;
        }
    }

    @SubscribeEvent
    public static void serverTick(TickEvent.ServerTickEvent event) {
        Trial active = trial;
        if (event.phase != TickEvent.Phase.END || active == null || proof != null || serverFailure != null) return;
        if (active.pickedAt < 0 || active.world.getTotalWorldTime() - active.pickedAt < OBSERVE_TICKS) return;
        try {
            proof = active.verifyAndOpenWorkbench();
        } catch (Throwable failure) {
            serverFailure = failure;
        }
    }

    private static final class Trial {
        final EntityPlayerMP player;
        final WorldServer world;
        final Item bucket;
        final EntityItem drop;
        final Advancement unlock;
        final String before;
        long pickedAt = -1;

        Trial(EntityPlayerMP player) {
            check(player != null && player.interactionManager.getGameType() == GameType.SURVIVAL,
                    "No fresh integrated survival player");
            this.player = player;
            world = player.getServerWorld();
            bucket = item(BUCKET);
            check(player.inventory.isEmpty() && player.openContainer == player.inventoryContainer
                    && !player.getRecipeBook().isUnlocked(recipe()), "Server did not start with a clean locked book/inventory");
            check(!world.getGameRules().getBoolean("doLimitedCrafting"), "Expected stock unrestricted crafting");
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            unlock = world.getAdvancementManager().getAdvancement(UNLOCK);
            if (unlock != null) {
                AdvancementProgress progress = player.getAdvancements().getProgress(unlock);
                check(!progress.isDone() && !progress.getCriterionProgress("has_honey_bucket").isObtained()
                        && !progress.getCriterionProgress("has_the_recipe").isObtained(), "Progress already present");
            }
            before = unlock == null ? "absent" : "pending";
            drop = new EntityItem(world, player.posX, player.posY + 0.05, player.posZ, new ItemStack(bucket));
            drop.motionX = drop.motionY = drop.motionZ = 0;
            drop.setNoPickupDelay();
            check(world.spawnEntity(drop), "EntityItem refused to spawn");
            // No manual collision or inventory injection. Player ticks perform the proximity pickup.
        }

        ServerProof verifyAndOpenWorkbench() {
            check(drop.isDead, "Picked EntityItem was not consumed");
            int slot = -1;
            for (int i = 0; i < player.inventory.mainInventory.size(); i++) {
                ItemStack stack = player.inventory.getStackInSlot(i);
                if (stack.getItem() != bucket) continue;
                check(slot < 0 && stack.getCount() == 1, "Expected exactly one naturally picked bucket");
                slot = i;
            }
            check(slot >= 0, "Picked bucket not in normal player inventory");
            IRecipe target = recipe();
            boolean unlocked = player.getRecipeBook().isUnlocked(target);
            String after = "absent";
            if (unlock != null) {
                AdvancementProgress progress = player.getAdvancements().getProgress(unlock);
                check(unlocked && progress.isDone() && progress.getCriterionProgress("has_honey_bucket").isObtained(),
                        "Present advancement was not completed by the inventory criterion");
                after = "inventory";
            } else check(!unlocked, "Recipe unlocked without its hidden advancement");

            BlockPos table = new BlockPos(player).east();
            check(world.setBlockState(table, Blocks.CRAFTING_TABLE.getDefaultState()), "Could not place native crafting table");
            player.displayGui(new BlockWorkbench.InterfaceCraftingTable(world, table));
            check(player.openContainer instanceof ContainerWorkbench, "Vanilla crafting window did not open");
            ContainerWorkbench bench = (ContainerWorkbench) player.openContainer;
            bench.getSlot(1).putStack(player.inventory.removeStackFromSlot(slot));
            for (int i = 2; i <= 5; i++) bench.getSlot(i).putStack(new ItemStack(Items.GLASS_BOTTLE));
            ItemStack output = bench.getSlot(0).getStack();
            check(bench.craftResult.getRecipeUsed() == target && output.getItem() == item(BOTTLE) && output.getCount() == 4,
                    "Native workbench did not calculate four bottles with the exact Resourceful Bees recipe");
            // Do not take the result (which could cause a second, crafting-based unlock).
            return new ServerProof(drop.getUniqueID(), world.getTotalWorldTime() - pickedAt, before, after,
                    unlocked, bench.windowId);
        }
    }

    private static final class ServerProof {
        final UUID drop;
        final long observedTicks;
        final String before, after;
        final boolean unlocked;
        final int windowId;

        ServerProof(UUID drop, long observedTicks, String before, String after, boolean unlocked, int windowId) {
            this.drop = drop;
            this.observedTicks = observedTicks;
            this.before = before;
            this.after = after;
            this.unlocked = unlocked;
            this.windowId = windowId;
        }
    }

    private static final class PacketTap extends ChannelInboundHandlerAdapter {
        final AtomicInteger adds = new AtomicInteger();
        final AtomicInteger other = new AtomicInteger();

        @Override public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
            if (message instanceof SPacketRecipeBook) {
                SPacketRecipeBook packet = (SPacketRecipeBook) message;
                for (IRecipe recipe : packet.getRecipes()) {
                    if (TARGET.equals(recipe.getRegistryName())) {
                        (packet.getState() == SPacketRecipeBook.State.ADD ? adds : other).incrementAndGet();
                    }
                }
            }
            // Read only. NetworkManager and NetHandlerPlayClient still own all dispatch and state changes.
            super.channelRead(context, message);
        }
    }

    private static IRecipe recipe() {
        IRecipe recipe = CraftingManager.getRecipe(TARGET);
        check(recipe != null && TARGET.equals(recipe.getRegistryName()) && !recipe.isDynamic(), "Missing exact recipe " + TARGET);
        return recipe;
    }

    private static Item item(ResourceLocation id) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        check(item != null && id.equals(item.getRegistryName()), "Missing exact item " + id);
        return item;
    }

    private static void check(boolean predicate, String detail) {
        if (!predicate) throw new IllegalStateException(detail);
    }

    private static void finish(Minecraft mc, String result) {
        stage = 5;
        try {
            System.out.print(result);
            Files.write(mc.mcDataDir.toPath().resolve(RESULT), result.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (Exception error) {
            error.printStackTrace();
        } finally {
            mc.shutdown();
        }
    }
}
