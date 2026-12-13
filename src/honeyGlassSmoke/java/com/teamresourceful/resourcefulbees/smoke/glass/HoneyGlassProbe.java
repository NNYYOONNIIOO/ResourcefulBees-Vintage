package com.teamresourceful.resourcefulbees.smoke.glass;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import net.minecraft.block.Block;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.BlockFlags;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.File;
import java.lang.reflect.Field;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A dedicated-side WorldServer with honey glass gameplay and no server init()/EULA/client. */
public final class HoneyGlassProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final BlockPos ORIGIN = new BlockPos(8, 96, 8);
    private final WorldServer world;
    private final FakePlayer player;
    private final List<String> evidence = new ArrayList<>();

    private HoneyGlassProbe(WorldServer world) {
        this.world = world;
        world.setSpawnPoint(ORIGIN);
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        for (int x = -1; x <= 4; x++) for (int z = -1; z <= 2; z++) world.getChunkProvider().provideChunk(x, z);
        player = new FakePlayer(world, new GameProfile(new UUID(0L, 9963505L), "RBGlassProbe"));
    }

    public static void main(String[] args) {
        int code = 1;
        try {
            requireNoDedicatedBoot();
            List<String> evidence = boot();
            requireNoDedicatedBoot();
            require(evidence.size() == 31, "Incomplete test matrix: " + evidence.size());
            String sentinel = "PASS RB112 HONEY GLASS: " + evidence.size() + " cases; movement, placement, loot and recipes";
            evidence.add(sentinel);
            Files.write(Paths.get("honey-glass-result.txt"), evidence, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            FMLLog.log.info(sentinel);
            code = 0;
        } catch (Throwable failure) {
            FMLLog.log.error("[honey glass] FAIL", failure);
        }
        FML.exitJava(code, false);
    }

    private static List<String> boot() throws Exception {
        Bootstrap.register();
        File dir = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, "honey-glass-smoke");
        DedicatedServer server = new DedicatedServer(dir, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(dir, "probe-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("No dedicated boot"); }
        };
        field(DedicatedServer.class, server, "settings", "field_71340_o", new PropertyManager(new File(dir, "probe-only.properties")));
        field(MinecraftServer.class, server, "serverThread", "field_175590_aa", Thread.currentThread());
        server.setPlayerList(new DedicatedPlayerList(server));
        FML.onServerStart(server);
        FML.onServerStarted();
        ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
        require(ffd != null && "1.7.1".equals(ffd.getVersion()), "Wrong FFD input");
        FMLLog.log.info("[honey glass] FFD source: {}", ffd.getSource().getAbsolutePath());
        require(FML.handleServerAboutToStart(server), "Forge rejected probe world setup");
        String name = "honey-glass-world";
        WorldSettings flat = new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        WorldServer world = new WorldServer(server, new AnvilSaveHandler(dir, name, false, server.getDataFixer()),
                new WorldInfo(flat, name), 0, new Profiler());
        world.init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected probe world start");
        FML.handleServerStarted();
        try {
            HoneyGlassProbe probe = new HoneyGlassProbe(world);
            probe.exercise();
            return probe.evidence;
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private void exercise() {
        int i = 0;
        for (String type : new String[] {"honey_glass", "honey_glass_player"}) {
            boolean beesPass = "honey_glass".equals(type);
            ResourceLocation id = id(type);
            Block block = ForgeRegistries.BLOCKS.getValue(id);
            require(block != null && id.equals(block.getRegistryName()) && Item.getItemFromBlock(block) == ForgeRegistries.ITEMS.getValue(id),
                    "Missing honey glass registry entry " + id);
            BlockPos pos = ORIGIN.add(i++ * 12, 0, 0);
            IBlockState state = block.getDefaultState();
            place(pos, state);
            Entity bee = create("farmers_future_delight:bee"), coal = create("resourcefulbees:coal_bee"), pig = create("minecraft:pig");
            collision(pos, player, "player", !beesPass);
            collision(pos, bee, "vanilla_equivalent_bee", beesPass);
            collision(pos, coal, "coal_bee", beesPass);
            collision(pos, pig, "pig", false);
            collision(pos, new EntityItem(world, 0, 0, 0, new ItemStack(Items.GOLD_INGOT)), "dropped_item", false);
            collision(pos, create("minecraft:minecart"), "minecart", false);
            Vec3d from = center(pos.west()), to = center(pos.east());
            RayTraceResult hit = world.rayTraceBlocks(from, to, false, false, false);
            require(hit != null && hit.getBlockPos().equals(pos) && !state.isOpaqueCube() && !state.isFullCube(), "Selection/occlusion failed: " + id);
            require(!world.getCollisionBoxes(null, new AxisAlignedBB(pos).shrink(.01)).isEmpty(), "Context-free cube missing: " + id);
            require(!state.causesSuffocation(), "Glass must not cause suffocation: " + id);
            for (EnumFacing face : EnumFacing.values()) {
                require(world.isSideSolid(pos, face) && state.getBlockFaceShape(world, pos, face) == BlockFaceShape.SOLID,
                        "Missing full support face " + face + " on " + id);
            }
            record("shape " + type + " context_free=full outline=full opaque=false suffocates=false sturdy_faces=6");
            for (EntityLiving subject : new EntityLiving[] {(EntityLiving) bee, (EntityLiving) coal, (EntityLiving) pig, null}) {
                PathNodeType actual = block.getAiPathNodeType(state, world, pos, subject);
                PathNodeType expected = beesPass && (subject == bee || subject == coal) ? PathNodeType.OPEN : PathNodeType.BLOCKED;
                require(actual == expected, "Wrong path type: " + id + " " + subject + " " + actual);
                record("path " + type + " " + (subject == null ? "null" : EntityList.getKey(subject)) + "=" + actual);
            }
            BlockPos target = pos.south(5);
            place(target.down(), Blocks.STONE.getDefaultState());
            pig.setPosition(target.getX() + .5, target.getY(), target.getZ() + .5);
            require(world.spawnEntity(pig), "Could not spawn block placement obstruction");
            ItemStack held = new ItemStack(block);
            player.setPosition(target.getX() - 1.5, target.getY(), target.getZ() + .5);
            player.setHeldItem(EnumHand.MAIN_HAND, held);
            boolean accepted = held.onItemUse(player, world, target.down(), EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F)
                    == EnumActionResult.SUCCESS;
            require(accepted != beesPass && held.getCount() == (accepted ? 0 : 1) && (world.getBlockState(target) == state) == accepted,
                    "Unexpected real placement with overlap: " + id + " " + accepted + " " + held);
            pig.setDead();
            record("placement " + type + " overlap=true accepted=" + accepted);
            for (boolean silk : new boolean[] {false, true}) {
                ItemStack tool = new ItemStack(Items.DIAMOND_PICKAXE);
                if (silk) tool.addEnchantment(Enchantments.SILK_TOUCH, 1);
                AxisAlignedBB box = new AxisAlignedBB(pos).grow(1.0);
                block.harvestBlock(world, player, pos, state, null, tool);
                require(world.getEntitiesWithinAABB(EntityItem.class, box).isEmpty(), "Unexpected harvest drop: " + id + " silk=" + silk);
                record("loot " + type + " silk=" + silk + " drops=0");
            }
        }
        recipes();
    }

    private void recipes() {
        ItemStack honey = new ItemStack(ForgeRegistries.ITEMS.getValue(new ResourceLocation("farmers_future_delight", "honey_block")));
        require(!honey.isEmpty(), "The real FFD honey block is required");
        IRecipe craft = recipe("honey_glass"), switchToPlayer = recipe("honey_glass_player"), reverse = recipe("honey_glass_inverse");
        InventoryCrafting grid = grid();
        Item beeGlass = ForgeRegistries.ITEMS.getValue(id("honey_glass")), playerGlass = ForgeRegistries.ITEMS.getValue(id("honey_glass_player"));
        ItemStack rainbow = new ItemStack(ForgeRegistries.ITEMS.getValue(id("rainbow_honey_block")));
        Item tinted = ForgeRegistries.ITEMS.getValue(new ResourceLocation("farmers_future_delight", "tinted_glass"));
        List<ItemStack> allowed = new ArrayList<>();
        allowed.add(new ItemStack(Blocks.GLASS));
        for (int meta = 0; meta < 16; meta++) allowed.add(new ItemStack(Blocks.STAINED_GLASS, 1, meta));
        require(tinted != null && tinted != Items.AIR, "Missing FFD tinted glass witness");
        allowed.add(new ItemStack(tinted));
        for (ItemStack glass : allowed) {
            mix(grid, honey, glass);
            require(craft.matches(grid, world) && craft.getCraftingResult(grid).getItem() == beeGlass
                    && craft.getCraftingResult(grid).getCount() == 4, "Glass tag or output mismatch: " + glass);
        }
        mix(grid, honey, new ItemStack(Blocks.GLASS_PANE));
        require(!craft.matches(grid, world), "Glass pane unexpectedly passed the glass-block tag");
        mix(grid, honey, new ItemStack(Blocks.STAINED_GLASS, 1, 16));
        require(!craft.matches(grid, world), "Invalid stained-glass metadata unexpectedly passed the tag");
        require(!rainbow.isEmpty(), "Missing rainbow negative witness");
        mix(grid, rainbow, new ItemStack(Blocks.GLASS));
        require(!craft.matches(grid, world), "Rainbow honey block unexpectedly passed the honey tag");
        record("recipe honey_glass 4 output clear/stained16/tinted=true pane/bad_meta/rainbow=false");
        grid.clear();
        grid.setInventorySlotContents(1, new ItemStack(beeGlass));
        require(switchToPlayer.matches(grid, world) && switchToPlayer.getCraftingResult(grid).getItem() == playerGlass
                && switchToPlayer.getCraftingResult(grid).getCount() == 1, "Bee-to-player conversion failed");
        record("recipe honey_glass_player exact output");
        grid.setInventorySlotContents(1, new ItemStack(playerGlass));
        require(reverse.matches(grid, world) && reverse.getCraftingResult(grid).getItem() == beeGlass
                && reverse.getCraftingResult(grid).getCount() == 1, "Player-to-bee conversion failed");
        record("recipe honey_glass_inverse exact output");
        for (String name : new String[]{"honey_glass", "honey_glass_player", "honey_glass_inverse"}) {
            require(world.getAdvancementManager().getAdvancement(id("recipes/building_blocks/" + name)) != null,
                    "Missing original hidden recipe unlock " + name);
        }
    }

    private void collision(BlockPos pos, Entity entity, String label, boolean pass) {
        double x = pos.getX() - 1;
        entity.setPosition(x, pos.getY() + 0.05, pos.getZ() + 0.5);
        entity.move(MoverType.SELF, 1.75, 0.0, 0.0);
        double shift = entity.posX - x;
        require(pass ? Math.abs(shift - 1.75) < .000001 : shift >= 0.0 && shift < 1.0,
                "Mismatch " + world.getBlockState(pos) + " " + label + " actual shift=" + shift);
        record("collision " + world.getBlockState(pos).getBlock().getRegistryName() + " " + label + " pass=" + pass + " shift=" + shift);
    }

    private Entity create(String type) {
        Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(type), world);
        require(entity != null, "Missing entity: " + type);
        return entity;
    }

    private static void mix(InventoryCrafting grid, ItemStack honey, ItemStack glass) {
        grid.clear();
        grid.setInventorySlotContents(0, honey.copy());
        grid.setInventorySlotContents(1, glass.copy());
        grid.setInventorySlotContents(2, glass.copy());
        grid.setInventorySlotContents(3, honey.copy());
    }

    private static InventoryCrafting grid() {
        return new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return true; }
        }, 2, 2);
    }

    private static IRecipe recipe(String name) {
        IRecipe recipe = ForgeRegistries.RECIPES.getValue(id(name));
        require(recipe != null && id(name).equals(recipe.getRegistryName()), "Recipe did not load: " + name);
        return recipe;
    }

    private void place(BlockPos pos, IBlockState state) {
        require(world.setBlockState(pos, state, BlockFlags.DEFAULT) && world.getBlockState(pos) == state, "Fixture block write failed at " + pos);
    }

    private void record(String line) {
        evidence.add("case " + line);
        FMLLog.log.info("[honey glass] {}", line);
    }

    private static Vec3d center(BlockPos pos) { return new Vec3d(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5); }
    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
    private static void requireNoDedicatedBoot() {
        require(!Files.exists(Paths.get("eula.txt")) && !Files.exists(Paths.get("server.properties")), "Wrong run directory");
    }
    private static void field(Class<?> owner, Object instance, String mcp, String srg, Object value) throws ReflectiveOperationException {
        Field field;
        try { field = owner.getDeclaredField(mcp); } catch (NoSuchFieldException ignored) { field = owner.getDeclaredField(srg); }
        field.setAccessible(true);
        field.set(instance, value);
    }
    private static void require(boolean ok, String error) { if (!ok) throw new AssertionError(error); }
}
