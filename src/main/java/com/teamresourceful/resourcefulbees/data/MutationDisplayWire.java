package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView.Binding;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import net.minecraft.block.Block;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.Item;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** JSON section for an effective mutation generation. No recipe loading, live state, or client classes. */
public final class MutationDisplayWire {
    private static final int MAX_NBT_BYTES = 16 * 1024;
    private static final int MAX_NBT_DEPTH = 64;

    private MutationDisplayWire() {}

    /** Encodes {@code Snapshot.effectiveRules()} in its iteration order. The enclosing view owns framing and size limits. */
    public static JsonArray encode(Map<ResourceLocation, List<RuleView>> recipes) throws IOException {
        JsonArray result = new JsonArray();
        for (Map.Entry<ResourceLocation, List<RuleView>> entry : recipes.entrySet()) {
            JsonObject recipe = new JsonObject();
            recipe.addProperty("id", entry.getKey().toString());
            JsonArray rules = new JsonArray();
            for (RuleView rule : entry.getValue()) {
                JsonObject row = new JsonObject();
                row.add("input", writeAction(rule.input));
                row.addProperty("total_weight", rule.totalWeight);
                JsonArray outputs = new JsonArray();
                for (ActionView output : rule.outputs) outputs.add(writeAction(output));
                row.add("outputs", outputs);
                rules.add(row);
            }
            recipe.add("rules", rules);
            result.add(recipe);
        }
        return result;
    }

    /**
     * Preserves every rule and output, even if this registry cannot represent its block state or item.
     * Such bindings retain their names/meta/properties, with a null local state/item. Entities stay
     * identifiers, not instances; consumers must look up the exact ActionView.registryId() before
     * previewing, not infer an entity from ActionView.id.
     */
    public static Map<ResourceLocation, List<RuleView>> decode(JsonElement section) throws IOException {
        try {
            Map<ResourceLocation, List<RuleView>> recipes = new LinkedHashMap<>();
            for (JsonElement raw : section.getAsJsonArray()) {
                JsonObject recipe = raw.getAsJsonObject();
                ResourceLocation id = id(recipe.get("id"));
                if (recipes.containsKey(id)) throw new IllegalArgumentException("Duplicate mutation display ID " + id);
                List<RuleView> rules = new ArrayList<>();
                for (JsonElement rule : recipe.getAsJsonArray("rules")) rules.add(readRule(rule.getAsJsonObject()));
                if (rules.isEmpty()) throw new IllegalArgumentException("Empty mutation display " + id);
                recipes.put(id, Collections.unmodifiableList(rules));
            }
            return Collections.unmodifiableMap(recipes);
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid mutation display: " + invalid.getMessage(), invalid);
        }
    }

    private static RuleView readRule(JsonObject row) throws IOException {
        ActionView input = readAction(row.getAsJsonObject("input"));
        double total = number(row, "total_weight", Double.MAX_VALUE);
        double sum = 0;
        List<ActionView> outputs = new ArrayList<>();
        for (JsonElement raw : row.getAsJsonArray("outputs")) {
            ActionView output = readAction(raw.getAsJsonObject());
            if (output.weight <= 0D) throw new IllegalArgumentException("Expected positive effective output weight");
            double next = sum + output.weight;
            // MutationRecipeData also rejects a positive weight that cannot advance the ordered double sum.
            if (!Double.isFinite(next) || next <= sum) throw new IllegalArgumentException("Invalid cumulative mutation output weight");
            sum = next;
            outputs.add(output);
        }
        // Verify against all wire outputs, including unavailable ones, using the server's summation order.
        if (outputs.isEmpty() || sum != total) throw new IllegalArgumentException("Invalid total mutation weight");
        return new RuleView(input, outputs, total);
    }

    private static JsonObject writeAction(ActionView action) throws IOException {
        Binding binding = action.displayBinding == null ? localBinding(action) : action.displayBinding;
        JsonObject out = new JsonObject();
        out.addProperty("type", action.type.name().toLowerCase(Locale.ROOT));
        out.addProperty("id", action.id.toString());
        out.addProperty("registry", binding.registryId.toString());
        out.addProperty("chance", action.chance);
        out.addProperty("weight", action.weight);
        switch (action.type) {
            case BLOCK:
            case FLUID:
                out.addProperty("meta", binding.meta);
                JsonObject properties = new JsonObject();
                binding.properties.forEach(properties::addProperty);
                out.add("properties", properties);
                if (action.exactState) out.addProperty("exact_state", true);
                if (action.lootTable != null) out.addProperty("loot_table", action.lootTable.toString());
                break;
            case ITEM:
                out.addProperty("count", action.itemPredicateCount);
                break;
            case ENTITY:
                if (action.brownMooshroom) out.addProperty("brown_mooshroom", true);
                NBTTagCompound tag = action.entityData();
                if (tag != null) out.addProperty("nbt", writeNbt(tag));
                break;
        }
        return out;
    }

    private static Binding localBinding(ActionView action) throws IOException {
        switch (action.type) {
            case BLOCK:
            case FLUID:
                IBlockState state = action.state;
                if (state == null) break;
                Block block = state.getBlock();
                ResourceLocation blockId = ForgeRegistries.BLOCKS.getKey(block);
                if (blockId == null || ForgeRegistries.BLOCKS.getValue(blockId) != block) break;
                try {
                    Map<String, String> values = new TreeMap<>();
                    for (IProperty<?> property : state.getPropertyKeys()) values.put(property.getName(), propertyName(state, property));
                    int meta = block.getMetaFromState(state);
                    if (meta < 0 || meta > 15) throw new IllegalArgumentException("Invalid block metadata " + meta);
                    return new Binding(blockId, meta, values);
                } catch (RuntimeException invalid) {
                    throw new IOException("Cannot encode mutation state for " + blockId, invalid);
                }
            case ITEM:
                ResourceLocation itemId = action.item == null ? null : ForgeRegistries.ITEMS.getKey(action.item);
                if (itemId != null && ForgeRegistries.ITEMS.getValue(itemId) == action.item) {
                    return new Binding(itemId, -1, Collections.emptyMap());
                }
                break;
            case ENTITY:
                EntityEntry entry = ForgeRegistries.ENTITIES.getValue(action.id);
                ResourceLocation entityId = entry == null ? null : ForgeRegistries.ENTITIES.getKey(entry);
                if (entityId != null) return new Binding(entityId, -1, Collections.emptyMap());
                break;
        }
        throw new IOException("Mutation display action has no bound registry identity: " + action.id);
    }

    private static ActionView readAction(JsonObject row) throws IOException {
        ActionType type = ActionType.valueOf(text(row.get("type")).toUpperCase(Locale.ROOT));
        ResourceLocation id = id(row.get("id")), registry = id(row.get("registry"));
        double chance = number(row, "chance", 1), weight = number(row, "weight", Double.MAX_VALUE);
        Binding binding;
        switch (type) {
            case BLOCK:
            case FLUID:
                Map<String, String> properties = new LinkedHashMap<>();
                row.getAsJsonObject("properties").entrySet().forEach(e -> properties.put(e.getKey(), text(e.getValue())));
                binding = new Binding(registry, integer(row, "meta", 0, 15), properties);
                ResourceLocation loot = row.has("loot_table") ? id(row.get("loot_table")) : null;
                return new ActionView(type, id, chance, weight, resolveState(binding), flag(row, "exact_state"), loot,
                        null, -1, null, false, binding);
            case ITEM:
                binding = new Binding(registry, -1, Collections.emptyMap());
                Item item = ForgeRegistries.ITEMS.getValue(registry);
                if (item != null && !registry.equals(ForgeRegistries.ITEMS.getKey(item))) item = null;
                return new ActionView(type, id, chance, weight, null, false, null, item,
                        integer(row, "count", -1, Integer.MAX_VALUE), null, false, binding);
            case ENTITY:
                binding = new Binding(registry, -1, Collections.emptyMap());
                NBTTagCompound tag = row.has("nbt") ? readNbt(text(row.get("nbt"))) : null;
                return new ActionView(type, id, chance, weight, null, false, null, null, -1, tag,
                        flag(row, "brown_mooshroom"), binding);
            default:
                throw new IllegalArgumentException("Unsupported mutation display action " + type);
        }
    }

    @Nullable private static IBlockState resolveState(Binding binding) {
        Block block = ForgeRegistries.BLOCKS.getValue(binding.registryId);
        if (block == null || !binding.registryId.equals(ForgeRegistries.BLOCKS.getKey(block))) return null;
        try {
            IBlockState state = block.getDefaultState();
            if (state.getPropertyKeys().size() != binding.properties.size()) return null;
            // Metadata alone is lossy for some 1.12 blocks (e.g. fence connections).
            for (IProperty<?> property : state.getPropertyKeys()) {
                String value = binding.properties.get(property.getName());
                if (value == null) return null;
                state = withProperty(state, property, value);
            }
            return block.getMetaFromState(state) == binding.meta ? state : null;
        } catch (RuntimeException incompatible) {
            return null;
        }
    }

    private static <T extends Comparable<T>> String propertyName(IBlockState state, IProperty<T> property) {
        return property.getName(state.getValue(property));
    }

    private static <T extends Comparable<T>> IBlockState withProperty(IBlockState state, IProperty<T> property, String value) {
        return state.withProperty(property, property.parseValue(value).get());
    }

    // Same uncompressed/Base64 representation as WorldResourceView's item NBT, with structural validation.
    static String writeNbt(NBTTagCompound tag) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.write(tag, new DataOutputStream(bytes));
        if (bytes.size() > MAX_NBT_BYTES) throw new IOException("Mutation display NBT is too large");
        byte[] data = bytes.toByteArray();
        checkNbt(data);
        return Base64.getEncoder().encodeToString(data);
    }

    static NBTTagCompound readNbt(String encoded) throws IOException {
        if (encoded.length() > (MAX_NBT_BYTES + 2) / 3 * 4) throw new IOException("Mutation display NBT is too large");
        try {
            byte[] bytes = Base64.getDecoder().decode(encoded);
            if (bytes.length > MAX_NBT_BYTES) throw new IOException("Mutation display NBT is too large");
            checkNbt(bytes);
            return CompressedStreamTools.read(new DataInputStream(new ByteArrayInputStream(bytes)), new NBTSizeTracker(64L * MAX_NBT_BYTES));
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid mutation display NBT", invalid);
        }
    }

    // In 1.12, some NBT array size checks multiply an untrusted int before widening. Preflight
    // lengths against actual bytes before the vanilla reader can allocate any tag arrays/lists.
    private static void checkNbt(byte[] data) throws IOException {
        ByteBuffer source = ByteBuffer.wrap(data);
        try {
            if (source.get() != 10) throw new IOException("Expected mutation NBT compound");
            skip(source, Short.toUnsignedInt(source.getShort()));
            tagPayload(source, 10, 0);
            if (source.hasRemaining()) throw new IOException("Trailing mutation display NBT data");
        } catch (BufferUnderflowException truncated) {
            throw new IOException("Truncated mutation display NBT", truncated);
        }
    }

    private static void tagPayload(ByteBuffer source, int type, int depth) throws IOException {
        if (depth > MAX_NBT_DEPTH) throw new IOException("Mutation display NBT is too deep");
        switch (type) {
            case 1: skip(source, 1); break;
            case 2: skip(source, 2); break;
            case 3: case 5: skip(source, 4); break;
            case 4: case 6: skip(source, 8); break;
            case 7: skip(source, source.getInt()); break;
            case 8: skip(source, Short.toUnsignedInt(source.getShort())); break;
            case 9:
                int element = source.get();
                int count = source.getInt();
                if (count < 0 || count > source.remaining() || element < 0 || element > 12 || (element == 0 && count != 0)) {
                    throw new IOException("Invalid mutation display NBT list");
                }
                for (int i = 0; i < count; i++) tagPayload(source, element, depth + 1);
                break;
            case 10:
                for (int child; (child = source.get()) != 0;) {
                    skip(source, Short.toUnsignedInt(source.getShort()));
                    tagPayload(source, child, depth + 1);
                }
                break;
            case 11: skip(source, 4L * source.getInt()); break;
            case 12: skip(source, 8L * source.getInt()); break;
            default: throw new IOException("Unknown mutation display NBT tag " + type);
        }
    }

    private static void skip(ByteBuffer source, long bytes) throws IOException {
        if (bytes < 0 || bytes > source.remaining()) throw new IOException("Invalid mutation display NBT length");
        source.position(source.position() + (int) bytes);
    }

    private static ResourceLocation id(JsonElement raw) {
        String value = text(raw);
        ResourceLocation id = BeeTraits.modernId(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Expected namespaced display ID: " + value);
        return id;
    }

    private static String text(@Nullable JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected mutation display string");
        }
        return value.getAsString();
    }

    private static JsonElement numeric(JsonObject row, String key) {
        JsonElement value = row.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected numeric field " + key);
        }
        return value;
    }

    private static int integer(JsonObject row, String key, int min, int max) {
        int value = numeric(row, key).getAsBigDecimal().intValueExact();
        if (value < min || value > max) throw new IllegalArgumentException("Invalid integer field " + key);
        return value;
    }

    private static double number(JsonObject row, String key, double max) {
        double value = numeric(row, key).getAsDouble();
        if (!(value >= 0 && value <= max)) throw new IllegalArgumentException("Invalid numeric field " + key);
        return value;
    }

    private static boolean flag(JsonObject row, String key) {
        if (!row.has(key)) return false;
        JsonElement value = row.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Expected boolean field " + key);
        }
        return value.getAsBoolean();
    }
}
