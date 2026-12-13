import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.advancements.predicates.NbtPredicate;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Offline oracle. Only initializes 26.3's built-in registries; never opens a world or calls a game entrypoint. */
public final class R76CodecReference {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var ops = RegistryOps.create(JsonOps.INSTANCE, RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        JsonObject recipe = JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject();
        var outputs = recipe.getAsJsonArray("itemOutputs");
        int[] expected = {5, 2, 0};
        check(outputs.size() == expected.length, "exact number of pools");
        JsonObject template = null;
        for (int i = 0; i < expected.length; i++) {
            template = outputs.get(i).getAsJsonObject().getAsJsonArray("pool").get(0).getAsJsonObject().getAsJsonObject("item");
            ItemStackTemplate actual = ItemStackTemplate.CODEC.parse(ops, template).getOrThrow();
            // Holder prototypes are bound by the world loader, not by static registry bootstrap.
            var added = actual.components().split().added();
            var name = added.get(DataComponents.CUSTOM_NAME);
            int cost = added.getOrDefault(DataComponents.REPAIR_COST, -1);
            check(actual.item().value() == (i < 2 ? Items.CHARCOAL : Items.IRON_INGOT) && actual.count() == 2
                    && (i < 2 ? name != null && "R76 Tempered Charcoal".equals(name.getString()) : name == null)
                    && cost == expected[i], "item template " + i);
            Bootstrap.realStdoutPrintln("item " + (i + 1) + " custom_name=" + (name == null ? "-" : name.getString()) + " repair_cost=" + cost);
        }
        JsonObject rejects = template.deepCopy();
        rejects.getAsJsonObject("components").addProperty("minecraft:repair_cost", 2147483648L);
        check(ItemStackTemplate.CODEC.parse(ops, rejects).error().isPresent(), "must reject numeric value narrowed to a negative Int");

        CompoundTag widths = decode(JsonParser.parseString("{\"b\":1.0,\"s\":128,\"i\":32768,\"l\":2147483648,\"f\":0.25,\"d\":0.1}")).tag();
        List<String> keys = List.of("b", "s", "i", "l", "f", "d");
        for (int i = 0; i < keys.size(); ++i) {
            var actual = widths.get(keys.get(i));
            check(actual != null && actual.getId() == i + 1, "wrong reference numeric width for " + keys.get(i));
            Bootstrap.realStdoutPrintln(keys.get(i) + " " + actual.getClass().getSimpleName() + " " + actual);
        }
        CompoundTag item = decode(new JsonPrimitive("{Count:2b,RepairCost:5}")).tag();
        check(decode(JsonParser.parseString("{\"Count\":2.0}")).matches(item)
                && decode(new JsonPrimitive("{RepairCost:5}")).matches(item)
                && !decode(JsonParser.parseString("{\"RepairCost\":5.0}")).matches(item), "wrong reference type-sensitive compound match");
        Bootstrap.realStdoutPrintln("PASS_REFERENCE_26_3 R76 item template and NBT widths");
    }

    private static NbtPredicate decode(JsonElement json) { return NbtPredicate.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow(); }
    private static void check(boolean ok, String detail) { if (!ok) throw new IllegalStateException(detail); }
}
