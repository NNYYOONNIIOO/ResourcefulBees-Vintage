package local.rb.audit.breeder;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.component.DataComponentInitializers;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.Unit;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import com.teamresourceful.resourcefulbees.common.blockentities.base.IOResourceHandler;

import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Fixed 26.3 native stack codec + NeoForge transfer, not a world or server launch. */
public final class ReferenceCases {
    private static final String REPAIR = "minecraft:repair_cost";
    private static Constructor<ItemResource> wrap;
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // In a plain Java process the official vanilla jar lacks Neo's patch that caches
        // Item.defaultResource. Use the same ItemResource payload, without the cache/loader.
        // Equality, slot capacity and the entire transaction are still the actual NeoForge code.
        wrap = ItemResource.class.getDeclaredConstructor(ItemStack.class);
        wrap.setAccessible(true);
        var recipe = JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject();
        var ops = RegistryOps.create(JsonOps.INSTANCE, initializeVanillaComponents());
        var zero = ItemStackTemplate.CODEC.parse(ops, right(recipe)).getOrThrow().create();
        var pricey = right(recipe).deepCopy();
        pricey.getAsJsonObject("components").addProperty(REPAIR, 5);
        var five = ItemStackTemplate.CODEC.parse(ops, pricey).getOrThrow().create();
        var plain = new ItemStack(Items.GLASS_BOTTLE);
        check(plain.get(DataComponents.REPAIR_COST) == 0 && zero.get(DataComponents.REPAIR_COST) == 0
                && zero.getComponentsPatch().isEmpty() && resource(plain).equals(resource(zero)), "native zero repair cost identity");
        check(five.get(DataComponents.REPAIR_COST) == 5 && !resource(plain).equals(resource(five)), "positive repair cost remains distinct");
        var child = ItemStackTemplate.CODEC.parse(ops, recipe.getAsJsonArray("outputs").get(0).getAsJsonObject().get("child")).getOrThrow().create();
        var left = ItemStackTemplate.CODEC.parse(ops, recipe.getAsJsonObject("parent1").get("returnItem")).getOrThrow().create();

        var fits = seed(62);
        check(attempt(fits, child, left, zero, true) == 2, "zero-cost return must fit on the first attempt");
        check(counts(fits).equals("3/4/2;64/64/64/64"), "zero-cost commit did not deduct exactly 2/2/1");
        Bootstrap.realStdoutPrintln("REFERENCE zero-cost-fits feeds/extra=3/4/2 outputs=64/64/64/64");

        var blocked = seed(63);
        var start = contents(blocked);
        check(attempt(blocked, child, left, plain, false) == 1 && start.equals(contents(blocked)), "partial return failed to roll back all 29 slots");
        try (var tx = Transaction.openRoot()) {
            check(blocked.extract(28, blocked.getResource(28), 64, tx) == 64, "withdrawal failed");
            tx.commit();
        }
        check(attempt(blocked, child, left, plain, true) == 2 && counts(blocked).equals("3/4/2;64/64/64/1"), "capacity recovery commit");
        Bootstrap.realStdoutPrintln("REFERENCE true-partial rollback=29/29 recovery feeds/extra=3/4/2 outputs=64/64/64/1");

        var distinct = seed(62);
        var unchanged = contents(distinct);
        check(attempt(distinct, child, left, five, false) == 0 && unchanged.equals(contents(distinct)), "positive repair cost merged or charged");
        Bootstrap.realStdoutPrintln("REFERENCE positive-cost rolls back slots=29/29");
        componentEdges(ops, right(recipe), plain);
    }

    private static void componentEdges(RegistryOps<JsonElement> ops, JsonObject template, ItemStack plain) {
        var removal = template.deepCopy();
        removal.getAsJsonObject("components").remove(REPAIR);
        removal.getAsJsonObject("components").add("!" + REPAIR, new JsonObject());
        var absent = ItemStackTemplate.CODEC.parse(ops, removal).getOrThrow().create();
        check(absent.get(DataComponents.REPAIR_COST) == null
                && absent.getComponentsPatch().split().removed().contains(DataComponents.REPAIR_COST)
                && !resource(plain).equals(resource(absent)), "native explicit removal is not a zero value");

        var decorated = template.deepCopy();
        decorated.addProperty("id", "minecraft:iron_pickaxe");
        var components = decorated.getAsJsonObject("components");
        components.add("minecraft:unbreakable", new JsonObject());
        components.addProperty("minecraft:damage", 7);
        var custom = new JsonObject();
        custom.addProperty("RepairCost", 17);
        custom.addProperty("label", "stay");
        components.add("minecraft:custom_data", custom);
        var withZero = ItemStackTemplate.CODEC.parse(ops, decorated).getOrThrow().create();
        components.remove(REPAIR);
        var atDefault = ItemStackTemplate.CODEC.parse(ops, decorated).getOrThrow().create();
        var pickaxe = new ItemStack(Items.IRON_PICKAXE);
        var nested = withZero.get(DataComponents.CUSTOM_DATA).copyTag();
        check(pickaxe.get(DataComponents.REPAIR_COST) == 0 && pickaxe.get(DataComponents.UNBREAKABLE) == null
                && withZero.get(DataComponents.REPAIR_COST) == 0 && withZero.get(DataComponents.DAMAGE) == 7
                && withZero.get(DataComponents.UNBREAKABLE) == Unit.INSTANCE
                && nested.getIntOr("RepairCost", -1) == 17 && nested.getStringOr("label", "").equals("stay")
                && resource(atDefault).equals(resource(withZero)), "native coexisting components changed");
        // A unit already present in an item prototype is folded, just like the scalar default.
        var glider = template.deepCopy();
        glider.addProperty("id", "minecraft:elytra");
        glider.getAsJsonObject("components").add("minecraft:glider", new JsonObject());
        var defaultElytra = new ItemStack(Items.ELYTRA);
        var explicitElytra = ItemStackTemplate.CODEC.parse(ops, glider).getOrThrow().create();
        check(defaultElytra.get(DataComponents.GLIDER) == Unit.INSTANCE
                && explicitElytra.get(DataComponents.GLIDER) == Unit.INSTANCE
                && explicitElytra.get(DataComponents.REPAIR_COST) == 0
                && explicitElytra.getComponentsPatch().isEmpty()
                && resource(defaultElytra).equals(resource(explicitElytra)), "native unit prototype identity");
        Bootstrap.realStdoutPrintln("REFERENCE components zero=default removal=distinct unbreakable=present glider=default wear/custom_data=kept");
    }

    private static HolderLookup.Provider initializeVanillaComponents() {
        // The source's asResourceManager() exposes CLIENT_RESOURCES, not the vanilla datapack.
        // Load the native server tags and registries without opening a level or fabricating defaults.
        try (var pack = new MultiPackResourceManager(PackType.SERVER_DATA,
                List.of(ServerPacksSource.createVanillaPackSource().fullResources()))) {
            var builtins = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
            var tags = TagLoader.loadTagsForExistingRegistries(pack, builtins);
            var lookups = new ArrayList<HolderLookup.RegistryLookup<?>>(TagLoader.buildUpdatedLookups(builtins, tags));
            var loaded = RegistryDataLoader.load(pack, lookups, RegistryDataLoader.WORLD_REGISTRIES, Runnable::run).join();
            loaded.listRegistries().forEach(lookups::add);
            var holderLookup = HolderLookup.Provider.create(lookups.stream());
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(holderLookup).forEach(DataComponentInitializers.PendingComponents::apply);
            return holderLookup;
        }
    }

    private static JsonObject right(JsonObject data) {
        return data.getAsJsonObject("parent2").getAsJsonObject("returnItem");
    }

    private static int attempt(IOResourceHandler inventory, ItemStack child, ItemStack left, ItemStack right, boolean commit) {
        // The transfer order of the frozen BreederBlockEntity.tryProcessBreed. No tile ticker is claimed here.
        try (var tx = Transaction.openRoot()) {
            check(inventory.insertOutput(resource(child), 1, tx) == 1, "child did not stage");
            for (int[] take : new int[][] {{5, 1}, {2, 2}, {4, 2}}) {
                check(inventory.extract(take[0], inventory.getResource(take[0]), take[1], tx) == take[1], "input did not stage");
            }
            check(inventory.insertOutput(resource(left), 2, tx) == 2, "left return did not stage");
            int moved = inventory.insertOutput(resource(right), 2, tx);
            check((moved == 2) == commit, "wrong transaction capacity");
            if (moved == 2) tx.commit();
            return moved;
        }
    }

    private static IOResourceHandler seed(int bottles) {
        var inv = new IOResourceHandler(29, 11) {
            @Override public ItemResource getResourceFrom(ItemStack stack) { return resource(stack); }
        };
        set(inv, 1, new ItemStack(Items.COAL));
        set(inv, 2, new ItemStack(Items.PAPER, 5));
        set(inv, 3, new ItemStack(Items.CLAY_BALL));
        set(inv, 4, new ItemStack(Items.FLINT, 6));
        set(inv, 5, new ItemStack(Items.PRISMARINE_SHARD, 3));
        set(inv, 11, new ItemStack(Items.DIAMOND, 63));
        set(inv, 12, new ItemStack(Items.IRON_INGOT, 62));
        set(inv, 13, new ItemStack(Items.GLASS_BOTTLE, bottles));
        for (int slot = 14; slot < 29; slot++) set(inv, slot, new ItemStack(Items.COBBLESTONE, 64));
        return inv;
    }

    private static ItemResource resource(ItemStack stack) {
        if (stack.isEmpty()) return ItemResource.EMPTY;
        try {
            return wrap.newInstance(stack.copyWithCount(1));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot wrap the pinned NeoForge resource", e);
        }
    }

    private static void set(IOResourceHandler inv, int index, ItemStack stack) {
        inv.set(index, resource(stack), stack.getCount());
    }

    private record Slot(ItemResource resource, int count) { }

    private static List<Slot> contents(IOResourceHandler inv) {
        var list = new ArrayList<Slot>(29);
        for (int i = 0; i < 29; i++) list.add(new Slot(inv.getResource(i), inv.getAmountAsInt(i)));
        return list;
    }

    private static String counts(IOResourceHandler i) {
        return i.getAmountAsInt(2) + "/" + i.getAmountAsInt(4) + "/" + i.getAmountAsInt(5) + ";"
                + i.getAmountAsInt(11) + "/" + i.getAmountAsInt(12) + "/" + i.getAmountAsInt(13) + "/" + i.getAmountAsInt(28);
    }

    private static void check(boolean ok, String problem) {
        if (!ok) throw new AssertionError(problem);
    }
}
