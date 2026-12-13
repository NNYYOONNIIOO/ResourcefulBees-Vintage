package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Prepared by the server after pack resolution; consumers must not load the server's packs/conditions on the client. */
public final class WorldResourceView {
    public static final int MAX_PACKET_BYTES = 896 * 1024;
    private static final int VERSION = 8;
    private static final int MAX_NBT_BYTES = 16384;
    private static final int HEADER_BYTES = 2 * Integer.BYTES;

    final BeeTraitData traits;
    final Map<ResourceLocation, Set<ResourceLocation>> flowerTags;
    final Map<ResourceLocation, Set<ResourceLocation>> entityTags;
    @Nullable final RecipeItemTags foodTags;
    @Nullable final RecipeItemTags craftingTags;
    final List<FlowHiveDisplay> flowHives;
    final List<HiveDisplay> hives;
    final MachineDisplays machines;
    @Nullable final BrewingRecipeView brewing;
    final Map<ResourceLocation, List<RuleView>> mutations;

    private WorldResourceView(BeeTraitData traits, Map<ResourceLocation, Set<ResourceLocation>> flowerTags,
                              Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                              List<FlowHiveDisplay> flowHives, List<HiveDisplay> hives, MachineDisplays machines,
                              Map<ResourceLocation, List<RuleView>> mutations, @Nullable RecipeItemTags foodTags,
                              @Nullable RecipeItemTags craftingTags, @Nullable BrewingRecipeView brewing) {
        this.traits = traits;
        this.flowerTags = flowerTags;
        this.entityTags = entityTags;
        this.foodTags = foodTags;
        this.craftingTags = craftingTags;
        this.flowHives = flowHives;
        this.hives = hives;
        this.machines = machines;
        this.brewing = brewing;
        this.mutations = mutations;
    }

    static byte[] encode(BeeTraitData traits, Map<ResourceLocation, Set<ResourceLocation>> flowerTags,
                         Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                         List<FlowHiveDisplay> flowHives, List<HiveDisplay> hives, MachineDisplays machines,
                         Map<ResourceLocation, List<RuleView>> mutations) throws IOException {
        return encode(traits, flowerTags, entityTags, flowHives, hives, machines, mutations, null);
    }

    static byte[] encode(BeeTraitData traits, Map<ResourceLocation, Set<ResourceLocation>> flowerTags,
                         Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                         List<FlowHiveDisplay> flowHives, List<HiveDisplay> hives, MachineDisplays machines,
                         Map<ResourceLocation, List<RuleView>> mutations,
                         @Nullable Map<ResourceLocation, List<ItemStack>> foodTags) throws IOException {
        return encode(traits, flowerTags, entityTags, flowHives, hives, machines, mutations, foodTags, null);
    }

    static byte[] encode(BeeTraitData traits, Map<ResourceLocation, Set<ResourceLocation>> flowerTags,
                         Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                         List<FlowHiveDisplay> flowHives, List<HiveDisplay> hives, MachineDisplays machines,
                         Map<ResourceLocation, List<RuleView>> mutations, @Nullable Map<ResourceLocation, List<ItemStack>> foodTags,
                         @Nullable Map<ResourceLocation, List<ItemStack>> craftingTags) throws IOException {
        return encode(traits, flowerTags, entityTags, flowHives, hives, machines, mutations, foodTags, craftingTags, null);
    }

    static byte[] encode(BeeTraitData traits, Map<ResourceLocation, Set<ResourceLocation>> flowerTags,
                         Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                         List<FlowHiveDisplay> flowHives, List<HiveDisplay> hives, MachineDisplays machines,
                         Map<ResourceLocation, List<RuleView>> mutations, @Nullable Map<ResourceLocation, List<ItemStack>> foodTags,
                         @Nullable Map<ResourceLocation, List<ItemStack>> craftingTags, @Nullable BrewingRecipeView brewing) throws IOException {
        JsonArray recipes = new JsonArray();
        for (FlowHiveDisplay flow : flowHives) {
            FluidStack fluid = flow.output();
            JsonObject row = new JsonObject();
            row.addProperty("id", flow.id.toString());
            row.add("bees", ids(flow.bees));
            row.addProperty("fluid", fluid.getFluid().getName()); // actual Forge registry name, not the modern input JSON
            row.addProperty("amount", fluid.amount);
            // Optional v8 field; keep the same bound and lossless representation as item display NBT.
            if (fluid.tag != null) row.addProperty("fluid_tag", writeNbt(fluid.tag));
            recipes.add(row);
        }
        JsonObject view = new JsonObject();
        view.add("flower_tags", writeTags(flowerTags));
        view.add("entity_tags", writeTags(entityTags));
        // Optional v8 extension: legacy readers ignore it, and omission means bundled food for new clients.
        if (foodTags != null) view.add("bee_food_tags", ItemTagWire.encode(foodTags));
        if (craftingTags != null) view.add("crafting_item_tags", ItemTagWire.encode(craftingTags));
        view.add("flow_hives", recipes);
        JsonArray hiveRows = new JsonArray();
        for (HiveDisplay hive : hives) {
            JsonObject row = new JsonObject();
            row.addProperty("recipe", hive.recipe.toString());
            row.addProperty("bee", hive.bee.toString());
            row.addProperty("apiary", hive.apiary);
            row.addProperty("tier", hive.tier);
            row.addProperty("item", writeItem(hive.output()));
            hiveRows.add(row);
        }
        view.add("hives", hiveRows);
        view.add("machines", machines.encode());
        // An absent section is an older server; a present empty index is authoritative.
        if (brewing != null) view.add("brewing", brewing.encode());
        view.add("mutations", MutationDisplayWire.encode(mutations));
        byte[] traitBytes = traits.packet(), display = view.toString().getBytes(StandardCharsets.UTF_8);
        if (display.length > MAX_PACKET_BYTES - HEADER_BYTES - traitBytes.length) {
            throw new IOException("World resource view exceeds " + MAX_PACKET_BYTES + " bytes");
        }
        return ByteBuffer.allocate(HEADER_BYTES + traitBytes.length + display.length)
                .putInt(VERSION).putInt(traitBytes.length).put(traitBytes).put(display).array();
    }

    static WorldResourceView decode(byte[] packet) throws IOException {
        if (packet == null || packet.length <= HEADER_BYTES || packet.length > MAX_PACKET_BYTES) {
            throw new IOException("Invalid world resource view size");
        }
        ByteBuffer buffer = ByteBuffer.wrap(packet);
        if (buffer.getInt() != VERSION) throw new IOException("Unsupported world resource view version");
        int traitBytes = buffer.getInt();
        if (traitBytes <= 0 || traitBytes > BeeTraitData.MAX_PACKET_BYTES || traitBytes >= buffer.remaining()) {
            throw new IOException("Invalid trait frame size in world resource view");
        }
        byte[] traitData = new byte[traitBytes];
        buffer.get(traitData);
        BeeTraitData traits = BeeTraitData.fromPacket(traitData);
        try (Reader reader = new InputStreamReader(new ByteArrayInputStream(packet, buffer.position(), buffer.remaining()),
                StandardCharsets.UTF_8.newDecoder())) {
            JsonObject view = BundledDefaults.readObject(reader, "server world resource view");
            Map<ResourceLocation, Set<ResourceLocation>> flowerTags = readTags(view.getAsJsonObject("flower_tags"));
            Map<ResourceLocation, Set<ResourceLocation>> entityTags = readTags(view.getAsJsonObject("entity_tags"));
            List<FlowHiveDisplay> flowHives = new ArrayList<>();
            Set<ResourceLocation> seen = new HashSet<>();
            for (JsonElement raw : view.getAsJsonArray("flow_hives")) {
                JsonObject row = raw.getAsJsonObject();
                ResourceLocation id = BeeTraits.modernId(text(row.get("id")));
                if (!seen.add(id)) throw new IllegalArgumentException("Duplicate flow hive recipe " + id);
                Set<ResourceLocation> bees = readIds(row.get("bees"));
                String name = text(row.get("fluid"));
                JsonElement count = row.get("amount");
                if (count == null || !count.isJsonPrimitive() || !count.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException("Expected numeric fluid amount for " + id);
                }
                int amount = count.getAsBigDecimal().intValueExact();
                if (amount <= 0 || name.isEmpty() || name.length() > 256) {
                    throw new IllegalArgumentException("Invalid fluid output for " + id);
                }
                // Don't replace an unavailable client-side fluid with a different texture or a vanilla bucket.
                Fluid fluid = FluidRegistry.getFluid(name);
                NBTTagCompound tag = row.has("fluid_tag") ? readNbt(text(row.get("fluid_tag"))) : null;
                if (fluid != null && !bees.isEmpty()) flowHives.add(new FlowHiveDisplay(id, bees, new FluidStack(fluid, amount, tag)));
            }
            List<HiveDisplay> hives = new ArrayList<>();
            for (JsonElement raw : view.getAsJsonArray("hives")) {
                JsonObject row = raw.getAsJsonObject();
                ResourceLocation recipe = BeeTraits.modernId(text(row.get("recipe")));
                ResourceLocation bee = BeeTraits.modernId(text(row.get("bee")));
                JsonElement kind = row.get("apiary"), tierValue = row.get("tier");
                if (!kind.isJsonPrimitive() || !kind.getAsJsonPrimitive().isBoolean()
                        || !tierValue.isJsonPrimitive() || !tierValue.getAsJsonPrimitive().isNumber()) {
                    throw new IllegalArgumentException("Invalid hive display tier or kind: " + recipe);
                }
                int tier = tierValue.getAsBigDecimal().intValueExact();
                if (tier < 1 || tier > 4) throw new IllegalArgumentException("Invalid hive display tier: " + tier);
                ItemStack item = readItem(text(row.get("item")));
                if (!item.isEmpty()) hives.add(new HiveDisplay(recipe, bee, kind.getAsBoolean(), tier, item));
            }
            return new WorldResourceView(traits, flowerTags, entityTags, Collections.unmodifiableList(flowHives),
                    Collections.unmodifiableList(hives), MachineDisplays.decode(view.getAsJsonObject("machines")),
                    MutationDisplayWire.decode(view.get("mutations")), ItemTagWire.decode(view.get("bee_food_tags")),
                    ItemTagWire.decode(view.get("crafting_item_tags")),
                    view.has("brewing") ? BrewingRecipeView.decode(view.get("brewing")) : null);
        } catch (RuntimeException failure) {
            throw new IOException("Invalid server world resource view", failure);
        }
    }

    static String writeItem(ItemStack item) throws IOException {
        NBTTagCompound tag = item.writeToNBT(new NBTTagCompound());
        tag.setInteger("DisplayCount", item.getCount()); // 1.12's NBT Count field stores only a byte.
        return writeNbt(tag);
    }

    static ItemStack readItem(String encoded) throws IOException { return readItem(encoded, 0); }

    static ItemStack readItem(String encoded, int requiredCount) throws IOException {
        NBTTagCompound tag = readNbt(encoded);
        int count = tag.getInteger("DisplayCount");
        if (count <= 0 || (requiredCount != 0 && count != requiredCount)) throw new IOException("Invalid display item count");
        tag.setByte("Count", (byte) 1);
        ItemStack item = new ItemStack(tag);
        if (!item.isEmpty()) item.setCount(count);
        return item;
    }

    static String writeNbt(NBTTagCompound tag) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.write(tag, new DataOutputStream(bytes));
        if (bytes.size() > MAX_NBT_BYTES) throw new IOException("Display stack NBT is too large");
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    static NBTTagCompound readNbt(String encoded) throws IOException {
        if (encoded.length() > (MAX_NBT_BYTES + 2) / 3 * 4) throw new IOException("Display stack NBT is too large");
        byte[] bytes = Base64.getDecoder().decode(encoded);
        if (bytes.length > MAX_NBT_BYTES) throw new IOException("Display stack NBT is too large");
        ByteArrayInputStream source = new ByteArrayInputStream(bytes);
        NBTTagCompound tag = CompressedStreamTools.read(new DataInputStream(source), new NBTSizeTracker(MAX_NBT_BYTES * 8L));
        if (source.available() != 0) throw new IOException("Trailing bytes in display stack NBT");
        return tag;
    }

    private static JsonObject writeTags(Map<ResourceLocation, Set<ResourceLocation>> tags) {
        JsonObject result = new JsonObject();
        tags.forEach((id, members) -> result.add(id.toString(), ids(members)));
        return result;
    }

    private static Map<ResourceLocation, Set<ResourceLocation>> readTags(JsonObject data) {
        Map<ResourceLocation, Set<ResourceLocation>> tags = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> tag : data.entrySet()) {
            if (tags.putIfAbsent(BeeTraits.modernId(tag.getKey()), readIds(tag.getValue())) != null) {
                throw new IllegalArgumentException("Duplicate view tag " + tag.getKey());
            }
        }
        return Collections.unmodifiableMap(tags);
    }

    private static JsonArray ids(Set<ResourceLocation> values) {
        JsonArray out = new JsonArray();
        values.forEach(id -> out.add(id.toString()));
        return out;
    }

    private static Set<ResourceLocation> readIds(JsonElement raw) {
        Set<ResourceLocation> ids = new LinkedHashSet<>();
        for (JsonElement entry : raw.getAsJsonArray()) ids.add(BeeTraits.modernId(text(entry)));
        return Collections.unmodifiableSet(ids);
    }

    static int integer(JsonObject object, String key, int minimum) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected integer in display field " + key);
        }
        int count = value.getAsBigDecimal().intValueExact();
        if (count < minimum) throw new IllegalArgumentException("Invalid display field " + key + ": " + count);
        return count;
    }

    static String text(JsonElement raw) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected string in world resource view");
        }
        return raw.getAsString();
    }
}
