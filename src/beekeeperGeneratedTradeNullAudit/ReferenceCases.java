import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.teamresourceful.resourcefulbees.api.data.honeycomb.HoneycombDefinition;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.functions.LootItemFunctions;
import net.minecraft.world.level.storage.loot.functions.SetItemCountFunction;
import net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProviders;

import java.nio.file.Files;
import java.nio.file.Path;

/** Uses the same native honeycomb codec shape as HoneycombRegistry.parseRegistryData. */
class ReferenceCases {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap(); // Only static registries. No game server or world.
        Path fixtures = Path.of(args[0]);
        check(fixtures, "Bucket Cost", 2, Items.BUCKET, 6, 4, 0.125f);
        check(fixtures, "Missing Fields", 1, Items.AIR, 8, 3, 0.05f);
        check(fixtures, "No Trade", 0, Items.AIR, 0, 0, 0.05f);
        check(fixtures, "Nullable Numbers", 1, Items.AIR, 8, 3, 0.05f);
        check(fixtures, "Nullable Secondary", 3, Items.AIR, 8, 3, 0.05f);
    }

    private static void check(Path fixtures, String name, int count, Item secondary, int uses, int xp, float discount) throws Exception {
        var input = JsonParser.parseString(Files.readString(fixtures.resolve(name + ".json")));
        var definition = HoneycombDefinition.codec(Identifier.parse("resourcefulbees:study_comb"))
                .optionalFieldOf("honeycomb").codec().parse(JsonOps.INSTANCE, input).getOrThrow().orElseThrow();
        var data = definition.tradeData();
        require(!definition.block() && data.isTradable() == (count != 0), name, "comb / trade eligibility");
        if (count == 0) {
            System.out.println("RB26_TRADE_NULL no_trade tradable=false");
            return;
        }
        // TradeCommand uses precisely this SetItemCountFunction on the decoded provider.
        var function = SetItemCountFunction.setCount(data.amount()).build();
        var modifier = LootItemFunctions.DIRECT_CODEC.encodeStart(JsonOps.INSTANCE, function).getOrThrow();
        require(modifier.equals(JsonParser.parseString("{\"type\":\"minecraft:set_count\",\"count\":" + count + "}")), name, "modifier " + modifier);
        var cost = ContextIntProviders.CODEC.encodeStart(JsonOps.INSTANCE, data.secondaryItemCost()).getOrThrow();
        require(data.secondaryItem() == secondary && cost.equals(JsonParser.parseString(
                "{\"type\":\"minecraft:uniform\",\"min\":1,\"max\":4}")), name, "additional cost " + cost);
        // All three providers tested here are context-free constants (possibly wrapped by the donor range checks).
        int actualUses = data.maxTrades().value().getIntUnsafe(null);
        int actualXp = data.xp().value().getIntUnsafe(null);
        float actualDiscount = data.reputationDiscount().value().getFloatUnsafe(null);
        require(actualUses == uses && actualXp == xp && actualDiscount == discount, name, "quote properties");
        System.out.println("RB26_TRADE_NULL " + name.toLowerCase(java.util.Locale.ROOT).replace(' ', '_')
                + " count=" + modifier.getAsJsonObject().get("count") + " secondary=" + data.secondaryItem()
                + " uses=" + actualUses + " xp=" + actualXp + " discount=" + actualDiscount);
    }

    private static void require(boolean condition, String name, String field) {
        if (!condition) throw new AssertionError(name + ": " + field);
    }
}
