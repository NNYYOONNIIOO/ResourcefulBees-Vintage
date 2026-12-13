package local.rb112.r73;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Stock Forge command, registry and survival workbench witness. No recipe is registered by this sidecar. */
public final class R73CraftingLane {
    private static final String MOD = "resourcefulbees";
    private static final String STEM = "r73_amber";
    private static final String SCHEMA = "rb-r73-native-crafting/v1";
    private static final String CRAFTING = "config/" + MOD + "/resources/data/" + MOD + "/recipe/crafting";
    private static final String HONEY_BLOCK = custom("honey_block"), HONEY_BOTTLE = custom("honey_bottle");
    private static final String HONEY_BUCKET = custom("honey_bucket"), COMB = custom("honeycomb");
    private static final String COMB_BLOCK = custom("honeycomb_block");
    private static final String BUCKET = "minecraft:bucket", BOTTLE = "minecraft:glass_bottle";
    private static final String COAL_COMB = MOD + ":coal_honeycomb";
    private static final String FFD_HONEY = "farmers_future_delight:honey_bottle";

    private static final Trial[] TRIALS = {
            generated("honey_block", part(0, HONEY_BOTTLE), part(1, HONEY_BOTTLE), part(3, HONEY_BOTTLE), part(4, HONEY_BOTTLE)),
            generated("honey_bottle", part(0, BOTTLE, 2), part(2, BOTTLE), part(4, BOTTLE), part(6, BOTTLE), part(8, HONEY_BLOCK, 2)),
            generated("bottle_to_bucket", part(0, HONEY_BOTTLE), part(2, HONEY_BOTTLE), part(4, BUCKET), part(6, HONEY_BOTTLE), part(8, HONEY_BOTTLE)),
            generated("bucket_to_bottle", part(1, BOTTLE), part(3, BOTTLE), part(4, HONEY_BUCKET), part(5, BOTTLE), part(7, BOTTLE)),
            generated("block_to_bucket", part(0, BUCKET, 2), part(7, HONEY_BLOCK)),
            generated("bucket_to_block", part(8, HONEY_BUCKET)),
            generated("honeycomb_block", part(4, COMB, 2), part(5, COMB), part(7, COMB), part(8, COMB)),
            generated("honeycomb", part(6, COMB_BLOCK, 2)),
            new Trial("bundled_coal_comb", MOD + ":crafting/coal_honeycomb_block", false,
                    part(0, COAL_COMB), part(1, COAL_COMB), part(3, COAL_COMB), part(4, COAL_COMB)),
            new Trial("bundled_honey_bucket", MOD + ":honey_bucket", false,
                    part(0, FFD_HONEY), part(2, FFD_HONEY), part(4, BUCKET), part(6, FFD_HONEY), part(8, FFD_HONEY)),
            new Trial("reject_missing_bottle", null, false, part(0, HONEY_BOTTLE), part(2, HONEY_BOTTLE), part(4, BUCKET), part(6, HONEY_BOTTLE)),
            new Trial("reject_comb_shape", null, false, part(0, COMB), part(1, COMB), part(3, COMB), part(8, COMB))
    };

    private R73CraftingLane() {}

    public static JsonObject capture(WorldServer world, EntityPlayerMP player, String phase,
                                     JsonObject writerEvidence) throws Exception {
        boolean writing = "write".equals(phase);
        require(writing ? writerEvidence == null : "read".equals(phase) && writerEvidence != null, "phase/write evidence mismatch");
        MinecraftServer server = world.getMinecraftServer();
        require(server != null && server.isCallingFromMinecraftThread() && !world.isRemote && player.world == world
                && !player.capabilities.isCreativeMode && !world.getGameRules().getBoolean("doLimitedCrafting"),
                "expected the logical survival server with ordinary crafting enabled");
        Path profile = Paths.get(System.getProperty("rb.r73Data.profile", "")).toRealPath();
        require(Boolean.getBoolean("rb.r73Data.enabled") && phase.equals(System.getProperty("rb.r73Data.phase"))
                && Files.isSameFile(profile.resolve("config"), Loader.instance().getConfigDir().toPath()), "not the enabled test profile");
        require(player.openContainer == player.inventoryContainer && player.inventory.getItemStack().isEmpty(),
                "player already has an open container or carried stack");

        JsonObject proof = new JsonObject();
        proof.addProperty("schema", SCHEMA);
        proof.addProperty("phase", phase);
        proof.addProperty("world", world.getSaveHandler().getWorldDirectory().getName());
        proof.addProperty("player", player.getUniqueID().toString());
        proof.addProperty("world_tick", world.getTotalWorldTime());
        JsonObject fixtures = new JsonObject();
        for (String directory : new String[]{"honey", "honeycombs"}) {
            String file = "config/" + MOD + "/" + directory + "/" + STEM + ".json";
            fixtures.add(file, fingerprint(profile.resolve(file)));
        }
        proof.add("fixtures", fixtures);
        JsonObject files = generatedFiles(profile);
        JsonObject registry = generatedRegistry(!writing);
        if (writing) {
            require(files.size() == 0, "generated custom recipe already on disk before command");
            proof.add("files_before", files);
            proof.add("registry_before", registry);
        } else {
            require(proof.get("schema").equals(writerEvidence.get("schema"))
                    && "write".equals(writerEvidence.get("phase").getAsString())
                    && proof.get("world").equals(writerEvidence.get("world"))
                    && proof.get("player").equals(writerEvidence.get("player"))
                    && writerEvidence.get("world_tick").getAsLong() < world.getTotalWorldTime(),
                    "reader did not resume the writer's native world and player");
            require(fixtures.equals(writerEvidence.get("fixtures")) && files.equals(writerEvidence.get("files"))
                    && files.size() == 8, "reader did not load the same config definitions and eight generated files");
        }

        BlockPos pos = freePosition(world, player);
        IBlockState original = world.getBlockState(pos), placed = Blocks.CRAFTING_TABLE.getDefaultState();
        List<ItemStack> inventory = new ArrayList<>();
        for (int i = 0; i < player.inventory.getSizeInventory(); i++) inventory.add(player.inventory.getStackInSlot(i).copy());
        JsonObject workbench = new JsonObject();
        proof.add("workbench", workbench);
        CraftObserver observer = null;
        ContainerWorkbench table = null;
        try {
            require(world.setBlockState(pos, placed, 3) && Blocks.CRAFTING_TABLE.onBlockActivated(world, pos, placed, player,
                    EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1F, 0.5F), "could not activate a real crafting table");
            require(player.openContainer.getClass() == ContainerWorkbench.class, "native activation did not open ContainerWorkbench");
            table = (ContainerWorkbench) player.openContainer;
            require(table.getSlot(0).getClass() == SlotCrafting.class && table.windowId > 0, "not a native SlotCrafting output");
            workbench.addProperty("block", world.getBlockState(pos).getBlock().getRegistryName().toString());
            workbench.addProperty("container", table.getClass().getName());
            workbench.addProperty("result_slot", table.getSlot(0).getClass().getName());
            workbench.addProperty("window_id", table.windowId);
            workbench.add("on_open", empty(table, player));
            if (writing) {
                JsonObject before = previewCases(table, player);
                workbench.add("before_commands", empty(table, player));
                JsonArray commands = new JsonArray();
                commands.add(dispatch(server, "honey", profile, files));
                JsonObject honeyFiles = generatedFiles(profile);
                require(honeyFiles.size() == 6, "honey command did not write six custom files");
                commands.add(dispatch(server, "honeycomb", profile, honeyFiles));
                files = generatedFiles(profile);
                require(files.size() == 8, "expected six honey and two comb crafting files");
                workbench.add("after_commands", empty(table, player));
                registry = generatedRegistry(false);
                JsonObject after = previewCases(table, player);
                require(before.equals(after), "command changed the existing workbench's recipe results");
                proof.add("commands", commands);
                proof.add("before", before);
                proof.add("after", after);
            } else {
                require(CraftObserver.ACTIVE.get() == null, "another crafting witness is already active");
                observer = new CraftObserver(player, table);
                CraftObserver.ACTIVE.set(observer);
                proof.add("cases", clickCases(table, player, observer, inventory));
            }
            workbench.add("before_close", empty(table, player));
            require(inventoryUnchanged(player, inventory), "unexpected workstation transfer to the player inventory");
        } finally {
            if (observer != null) CraftObserver.ACTIVE.remove();
            try {
                if (table != null) reset(table, player);
                if (player.openContainer != player.inventoryContainer) player.closeScreen();
            } finally {
                if (!inventoryUnchanged(player, inventory)) {
                    for (int i = 0; i < inventory.size(); i++) player.inventory.setInventorySlotContents(i, inventory.get(i));
                    player.inventory.markDirty();
                }
                if (!world.getBlockState(pos).equals(original)) world.setBlockState(pos, original, 3);
            }
        }
        require(player.openContainer == player.inventoryContainer && world.getBlockState(pos).equals(original),
                "temporary workbench was not closed and restored");
        workbench.addProperty("closed_and_restored", true);
        proof.add("files", files);
        proof.add("registry", registry);
        return proof;
    }

    private static JsonObject dispatch(MinecraftServer server, String kind, Path profile, JsonObject before) throws Exception {
        String command = "/resourcefulbees generate recipe " + kind;
        int successes = server.getCommandManager().executeCommand(server, command);
        require(successes == 1, command + " did not succeed as the logical server sender");
        JsonObject after = generatedFiles(profile);
        for (Map.Entry<String, JsonElement> file : before.entrySet()) {
            require(file.getValue().equals(after.get(file.getKey())), command + " changed prior file " + file.getKey());
        }
        JsonArray created = new JsonArray();
        for (Map.Entry<String, JsonElement> file : after.entrySet()) {
            if (!before.has(file.getKey())) created.add(file.getKey());
        }
        JsonObject row = new JsonObject();
        row.addProperty("command", command);
        row.addProperty("sender", "minecraft_server");
        row.addProperty("success_count", successes);
        row.add("new_files", created);
        return row;
    }

    private static JsonObject generatedFiles(Path profile) throws Exception {
        Path directory = profile.resolve(CRAFTING);
        JsonObject result = new JsonObject();
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return result;
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) && directory.toRealPath().equals(directory),
                "expected the crafting exports in the owned profile");
        try (Stream<Path> files = Files.walk(directory)) {
            for (Path path : files.filter(file -> file.getFileName().toString().startsWith(STEM + "_")
                    && file.getFileName().toString().endsWith(".json")).sorted().collect(Collectors.toList())) {
                result.add(profile.relativize(path).toString().replace('\\', '/'), fingerprint(path));
            }
        }
        return result;
    }

    private static JsonObject fingerprint(Path path) throws Exception {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && path.toRealPath().equals(path), "not a local file: " + path);
        long size = Files.size(path);
        if (size < 1L || size > 4096L) throw new IOException("Unexpected fixture or recipe file size: " + path);
        byte[] bytes = Files.readAllBytes(path);
        require(bytes.length == size, "file changed during the snapshot: " + path);
        StringBuilder hex = new StringBuilder(64);
        for (byte value : MessageDigest.getInstance("SHA-256").digest(bytes)) {
            hex.append(Character.forDigit((value & 0xff) >>> 4, 16)).append(Character.forDigit(value & 0xf, 16));
        }
        JsonObject hash = new JsonObject();
        hash.addProperty("size", bytes.length);
        hash.addProperty("sha256", hex.toString());
        hash.addProperty("bytes_b64", Base64.getEncoder().encodeToString(bytes));
        return hash;
    }

    private static JsonObject generatedRegistry(boolean present) {
        JsonObject result = new JsonObject();
        for (Trial trial : TRIALS) {
            if (!trial.generated) continue;
            ResourceLocation id = new ResourceLocation(trial.recipe);
            boolean found = ForgeRegistries.RECIPES.containsKey(id);
            require(found == present, "generated registry entry " + id + " should be " + (present ? "present" : "absent"));
            result.addProperty(trial.recipe, found);
        }
        return result;
    }

    private static JsonObject previewCases(ContainerWorkbench table, EntityPlayerMP player) {
        JsonObject rows = new JsonObject();
        for (Trial trial : TRIALS) {
            fill(table, player, trial);
            JsonObject row = snapshot(table, player);
            expectRecipe(row, trial.generated ? null : trial.recipe, trial.name);
            rows.add(trial.name, row);
            reset(table, player);
        }
        return rows;
    }

    private static JsonObject clickCases(ContainerWorkbench table, EntityPlayerMP player, CraftObserver observer,
                                         List<ItemStack> inventory) {
        JsonObject rows = new JsonObject();
        for (Trial trial : TRIALS) {
            fill(table, player, trial);
            JsonObject row = new JsonObject();
            JsonObject filled = snapshot(table, player);
            expectRecipe(filled, trial.recipe, trial.name);
            row.add("filled", filled);
            observer.events = new JsonArray();
            row.add("clicked", stack(table.slotClick(0, 0, ClickType.PICKUP, player)));
            row.add("craft_events", observer.events);
            JsonObject after = snapshot(table, player);
            row.add("after", after);
            require(observer.events.size() == (trial.recipe == null ? 0 : 1), trial.name + ": unexpected native craft event count");
            require(after.get("cursor").equals(filled.get("result")), trial.name + ": did not take exactly the previewed output");
            boolean unchanged = inventoryUnchanged(player, inventory);
            row.addProperty("inventory_unchanged", unchanged);
            require(unchanged, trial.name + ": items unexpectedly moved to the player inventory");
            rows.add(trial.name, row);
            reset(table, player);
        }
        return rows;
    }

    private static void expectRecipe(JsonObject state, String id, String name) {
        String actual = state.get("recipe").getAsString();
        require((id == null ? "" : id).equals(actual),
                name + ": wrong native result recipe: " + actual);
    }

    private static void fill(ContainerWorkbench table, EntityPlayerMP player, Trial trial) {
        empty(table, player);
        for (Part input : trial.inputs) {
            ResourceLocation id = new ResourceLocation(input.item);
            Item item = ForgeRegistries.ITEMS.getValue(id);
            require(item != null && id.equals(item.getRegistryName()), "missing fixture ingredient " + id);
            table.getSlot(input.slot + 1).putStack(new ItemStack(item, input.count));
        }
    }

    private static JsonObject empty(ContainerWorkbench table, EntityPlayerMP player) {
        JsonObject state = snapshot(table, player);
        require(state.getAsJsonObject("cursor").size() == 0 && state.getAsJsonObject("result").size() == 0 && table.craftMatrix.isEmpty(),
                "workbench did not start/end empty");
        return state;
    }

    private static JsonObject snapshot(ContainerWorkbench table, EntityPlayerMP player) {
        require(player.openContainer == table && table.canInteractWith(player), "original crafting table is no longer open and usable");
        JsonObject state = new JsonObject();
        JsonArray grid = new JsonArray();
        for (int i = 0; i < 9; i++) grid.add(stack(table.getSlot(i + 1).getStack()));
        state.add("grid", grid);
        ItemStack result = table.getSlot(0).getStack();
        state.add("result", stack(result));
        state.add("cursor", stack(player.inventory.getItemStack()));
        // The vanilla result inventory may retain the last recipe reference after its result empties.
        if (result.isEmpty()) state.addProperty("recipe", "");
        else {
            IRecipe recipe = table.craftResult.getRecipeUsed();
            require(recipe != null && recipe.getRegistryName() != null, "native result has no registered recipe");
            state.addProperty("recipe", recipe.getRegistryName().toString());
        }
        return state;
    }

    private static JsonObject stack(ItemStack stack) {
        JsonObject result = new JsonObject();
        // Explicit empty objects survive receipt serialization without serializeNulls().
        if (stack.isEmpty()) return result;
        result.addProperty("id", stack.getItem().getRegistryName().toString());
        result.addProperty("count", stack.getCount());
        result.addProperty("meta", stack.getMetadata());
        result.addProperty("tagged", stack.hasTagCompound());
        return result;
    }

    private static void reset(ContainerWorkbench table, EntityPlayerMP player) {
        // Remove only probe ingredients/results, before native close can return them to the survivor.
        player.inventory.setItemStack(ItemStack.EMPTY);
        table.craftMatrix.clear();
        table.onCraftMatrixChanged(table.craftMatrix);
    }

    private static boolean inventoryUnchanged(EntityPlayerMP player, List<ItemStack> initial) {
        for (int i = 0; i < initial.size(); i++) {
            if (!ItemStack.areItemStacksEqual(initial.get(i), player.inventory.getStackInSlot(i))) return false;
        }
        return true;
    }

    private static BlockPos freePosition(WorldServer world, EntityPlayerMP player) {
        for (int y = 0; y <= 2; y++) {
            for (EnumFacing facing : EnumFacing.Plane.HORIZONTAL) {
                BlockPos pos = player.getPosition().offset(facing, 2).up(y);
                if (world.isBlockLoaded(pos) && world.getBlockState(pos).getBlock() == Blocks.AIR) return pos;
            }
        }
        throw new IllegalStateException("[R73 crafting] no free workstation position near the player");
    }

    private static String custom(String suffix) { return MOD + ":" + STEM + "_" + suffix; }
    private static Trial generated(String name, Part... inputs) {
        return new Trial(name, MOD + ":crafting/" + STEM + "_" + name, true, inputs);
    }
    private static Part part(int slot, String item) { return part(slot, item, 1); }
    private static Part part(int slot, String item, int count) { return new Part(slot, item, count); }
    private static void require(boolean okay, String message) {
        if (!okay) throw new IllegalStateException("[R73 crafting] " + message);
    }

    private static final class Trial {
        final String name, recipe;
        final boolean generated;
        final Part[] inputs;

        Trial(String name, String recipe, boolean generated, Part... inputs) {
            this.name = name;
            this.recipe = recipe;
            this.generated = generated;
            this.inputs = inputs;
        }
    }

    private static final class Part {
        final int slot, count;
        final String item;

        Part(int slot, String item, int count) {
            this.slot = slot;
            this.item = item;
            this.count = count;
        }
    }

    @Mod.EventBusSubscriber(modid = "rbr73dataprobe")
    public static final class CraftObserver {
        private static final ThreadLocal<CraftObserver> ACTIVE = new ThreadLocal<>();
        private final EntityPlayerMP player;
        private final ContainerWorkbench table;
        private JsonArray events = new JsonArray();

        private CraftObserver(EntityPlayerMP player, ContainerWorkbench table) {
            this.player = player;
            this.table = table;
        }

        @SubscribeEvent public static void crafted(PlayerEvent.ItemCraftedEvent event) {
            CraftObserver observer = ACTIVE.get();
            if (observer != null && event.player == observer.player && event.craftMatrix == observer.table.craftMatrix) {
                observer.events.add(stack(event.crafting));
            }
        }
    }
}
