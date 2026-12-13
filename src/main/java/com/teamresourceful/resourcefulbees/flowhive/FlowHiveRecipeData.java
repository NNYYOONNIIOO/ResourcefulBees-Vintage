package com.teamresourceful.resourcefulbees.flowhive;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Forge-representable subset of 26.3's HolderSetCodec and FluidStackTemplate.CODEC. */
final class FlowHiveRecipeData {
    static final String TYPE = ResourcefulBees.MOD_ID + ":flow_hive";
    private static final String CUSTOM_DATA = "minecraft:custom_data";
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PATH = Pattern.compile("[a-z0-9/._-]+");

    final Set<ResourceLocation> bees;
    final ResourceLocation fluid;
    final int amount;
    @Nullable final NBTTagCompound fluidTag;

    private FlowHiveRecipeData(Set<ResourceLocation> bees, ResourceLocation fluid, int amount, @Nullable NBTTagCompound fluidTag) {
        this.bees = Collections.unmodifiableSet(bees);
        this.fluid = fluid;
        this.amount = amount;
        this.fluidTag = fluidTag;
    }

    static boolean isFlowHive(@Nullable JsonObject data) {
        JsonElement type = data == null ? null : data.get("type");
        return isString(type) && TYPE.equals(type.getAsString());
    }

    static void validateType(@Nullable JsonObject data) {
        id(data == null ? null : data.get("type"), "type");
    }

    static FlowHiveRecipeData read(JsonObject data, Map<ResourceLocation, ? extends Collection<ResourceLocation>> entityTags) {
        if (!isFlowHive(data)) throw new IllegalArgumentException("Expected type " + TYPE);

        // The modern holder set can be a single ID, an explicit list (possibly empty), or a #tag.
        JsonElement selector = data.get("bees");
        Set<ResourceLocation> bees = new LinkedHashSet<>();
        if (selector != null && selector.isJsonArray()) {
            for (JsonElement entry : selector.getAsJsonArray()) bees.add(bee(entry));
        } else if (isString(selector) && selector.getAsString().startsWith("#")) {
            ResourceLocation key = id(new JsonPrimitive(selector.getAsString().substring(1)), "bees tag");
            Collection<ResourceLocation> members = entityTags.get(key);
            if (members == null) throw new IllegalArgumentException("Unresolved entity-type tag #" + key + " in bees");
            for (ResourceLocation member : members) bees.add(RecipeEntityTags.legacyId(member));
        } else {
            bees.add(bee(selector));
        }

        JsonElement output = data.get("fluid");
        ResourceLocation fluid;
        int amount;
        NBTTagCompound tag = null;
        if (output != null && output.isJsonObject()) {
            JsonObject template = output.getAsJsonObject();
            fluid = id(template.get("id"), "fluid.id");
            amount = amount(template.get("amount"));
            tag = readFluidTag(template.get("components"));
        } else {
            fluid = id(output, "fluid");
            amount = Fluid.BUCKET_VOLUME; // FluidStackTemplate's single-ID alternative.
        }
        if ("minecraft:empty".equals(fluid.toString())) throw new IllegalArgumentException("Expected a nonempty fluid");
        return new FlowHiveRecipeData(bees, fluid, amount, tag);
    }

    @Nullable private static NBTTagCompound readFluidTag(@Nullable JsonElement components) {
        if (components == null) return null;
        if (!components.isJsonObject()) throw new IllegalArgumentException("Expected an object in fluid.components");
        Set<Map.Entry<String, JsonElement>> patch = components.getAsJsonObject().entrySet();
        if (patch.isEmpty()) return null;
        if (patch.size() != 1) throw new IllegalArgumentException("fluid.components supports only one " + CUSTOM_DATA + " entry");
        Map.Entry<String, JsonElement> entry = patch.iterator().next();
        if (!CUSTOM_DATA.equals(id(new JsonPrimitive(entry.getKey()), "fluid.components").toString())) {
            throw new IllegalArgumentException("Unsupported fluid.components key " + entry.getKey());
        }
        if (!isString(entry.getValue())) {
            throw new IllegalArgumentException("Expected a 1.12-readable SNBT compound string in fluid.components " + CUSTOM_DATA);
        }
        try {
            NBTTagCompound tag = new NBTTagCompound();
            // Keep the component separate from other Forge fluid tags. Tank equality and NBT use it verbatim.
            tag.setTag(CUSTOM_DATA, JsonToNBT.getTagFromJson(entry.getValue().getAsString()));
            return tag;
        } catch (NBTException invalid) {
            throw new IllegalArgumentException("Invalid SNBT in fluid.components " + CUSTOM_DATA + ": " + invalid.getMessage(), invalid);
        }
    }

    private static ResourceLocation bee(@Nullable JsonElement value) {
        if (isString(value) && value.getAsString().startsWith("#")) {
            throw new IllegalArgumentException("Only the whole bees selector can be an entity-type tag");
        }
        return RecipeEntityTags.legacyId(id(value, "bees"));
    }

    private static ResourceLocation id(@Nullable JsonElement element, String field) {
        if (!isString(element)) throw new IllegalArgumentException("Expected an identifier in " + field);
        String value = element.getAsString();
        int separator = value.indexOf(':');
        String namespace = separator > 0 ? value.substring(0, separator) : "minecraft";
        String path = value.substring(separator + 1);
        if (!NAMESPACE.matcher(namespace).matches() || !PATH.matcher(path).matches()) {
            throw new IllegalArgumentException("Invalid identifier in " + field + ": " + value);
        }
        // The one-argument Forge 1.12 constructor loses one-letter namespaces.
        return new ResourceLocation(namespace, path);
    }

    private static boolean isString(@Nullable JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static int amount(@Nullable JsonElement value) {
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                int amount = value.getAsBigDecimal().intValueExact();
                if (amount > 0) return amount;
            } catch (ArithmeticException | NumberFormatException invalid) {
                // Do not narrow fractional/overflowed JSON numbers to a different production amount.
            }
        }
        throw new IllegalArgumentException("fluid.amount must be a positive 32-bit integer in mB");
    }
}
