package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BeeTraits;
import com.teamresourceful.resourcefulbees.data.BundledDefaults.Kind;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.resources.I18n;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

final class BeepediaCatalog {
    private static final String TEXT = "gui.resourcefulbees.beepedia.";

    enum Category {
        BEES("tab.bees", "Bees"), HONEY("tab.honey", "Honey"), TRAITS("tab.traits", "Traits");
        private final String key, fallback;
        Category(String key, String fallback) { this.key = key; this.fallback = fallback; }
        String label() { return translate(key, fallback); }
    }

    enum Section {
        OVERVIEW("bee_subtab.overview", "Overview"), PRODUCTION("bee_subtab.production", "Production"),
        BREEDING("bee_subtab.breeding", "Breeding"), TRAITS("tab.traits", "Traits");
        private final String key, fallback;
        Section(String key, String fallback) { this.key = key; this.fallback = fallback; }
        String label() { return translate(key, fallback); }
    }

    private BeepediaCatalog() {}

    /** English fallback for resource packs or builds that don't yet provide these UI keys. */
    static String translate(String suffix, String fallback, Object... args) {
        String key = TEXT + suffix;
        if (I18n.hasKey(key)) return I18n.format(key, args);
        return args.length == 0 ? fallback : String.format(Locale.ROOT, fallback, args);
    }

    static List<Entry> entries(Category category) {
        List<Entry> entries = new ArrayList<>();
        switch (category) {
            case BEES:
                for (BeeDefinition bee : BeeContent.definitions()) {
                    entries.add(new Entry(category, bee.id(), beeHeading(bee.id()), ItemStack.EMPTY, bee, null, null));
                }
                break;
            case HONEY:
                for (HoneyContent.Variant honey : HoneyContent.variants()) {
                    if (honey.definition == null) continue;
                    ItemStack bottle = new ItemStack(honey.bottle());
                    if (bottle.isEmpty()) continue;
                    ResourceLocation id = honey.definition.id();
                    String name = I18n.format("honey_type." + PortContent.translationPath(id));
                    entries.add(new Entry(category, id, name, bottle, null, honey, null));
                }
                break;
            case TRAITS:
                for (ResourceLocation id : BeeTraitRuntime.traitIds(true)) {
                    Entry entry = trait(id);
                    if (entry != null) entries.add(entry);
                }
                break;
            default: throw new AssertionError(category);
        }
        return entries;
    }

    @Nullable static Entry trait(ResourceLocation id) {
        JsonObject raw = BeeTraitRuntime.trait(id, true);
        return raw == null ? null : new Entry(Category.TRAITS, id, traitName(id), traitIcon(raw.get("displayItem")), null, null, raw);
    }

    static List<Entry> beeTraits(BeeDefinition bee) {
        List<Entry> entries = new ArrayList<>();
        for (ResourceLocation id : BeeTraitRuntime.profile(bee, true).ids) {
            Entry entry = trait(id);
            if (entry != null) entries.add(entry);
        }
        return entries;
    }

    static String beeTypeName(ResourceLocation id) { return I18n.format("bee_type." + PortContent.translationPath(id)); }
    static String beeHeading(ResourceLocation id) {
        return translated("bee_type." + PortContent.translationPath(id), translated("entity." + PortContent.translationPath(id) + ".name", id.toString()));
    }
    private static String traitName(ResourceLocation id) { return I18n.format("trait_type." + PortContent.translationPath(id)); }
    private static String translated(String key, String fallback) { return I18n.hasKey(key) ? I18n.format(key) : fallback; }

    private static ItemStack traitIcon(@Nullable JsonElement name) {
        if (name == null || !name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()) return new ItemStack(Items.NETHER_STAR);
        ResourceLocation id = new ResourceLocation(name.getAsString());
        Item item = ForgeRegistries.ITEMS.getValue(id);
        if (item != null && item != Items.AIR) return new ItemStack(item);
        // Preserve the fixed 26.3 JSON while resolving the corresponding legacy or native FFD item.
        if ("minecraft".equals(id.getResourceDomain())) {
            switch (id.getResourcePath()) {
                case "red_bed": return new ItemStack(Items.BED, 1, EnumDyeColor.RED.getMetadata());
                case "cobweb": id = new ResourceLocation("minecraft", "web"); break;
                case "glistering_melon_slice": id = new ResourceLocation("minecraft", "speckled_melon"); break;
                case "sculk_catalyst":
                case "wither_rose": id = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, id.getResourcePath()); break;
                default: return new ItemStack(Items.NETHER_STAR);
            }
        }
        item = ForgeRegistries.ITEMS.getValue(id);
        return new ItemStack(item == null || item == Items.AIR ? Items.NETHER_STAR : item);
    }

    static final class Entry {
        final Category category;
        final ResourceLocation id;
        final String name;
        final ItemStack icon;
        @Nullable final BeeDefinition bee;
        @Nullable final HoneyContent.Variant honey;
        @Nullable private final JsonObject trait;

        private Entry(Category category, ResourceLocation id, String name, ItemStack icon, @Nullable BeeDefinition bee,
                      @Nullable HoneyContent.Variant honey, @Nullable JsonObject trait) {
            this.category = category;
            this.id = id;
            this.name = name;
            this.icon = icon;
            this.bee = bee;
            this.honey = honey;
            this.trait = trait;
        }

        @Nullable BeeTraits.TraitDetail traitDetail() {
            return trait == null ? null : new BeeTraits.TraitDetail(trait);
        }
    }

    static List<String> beeLore(ResourceLocation id) {
        return beeLore(id, ResourcefulBees.defaults().definition(Kind.BEE, id).orElse(null),
            key -> I18n.hasKey(key) ? I18n.format(key) : null);
    }

    static List<String> beeLore(ResourceLocation id, @Nullable JsonObject raw, Function<String, String> localized) {
        if (raw == null || !raw.has("resourcefulbees:core/v1")) return Collections.emptyList();
        JsonObject core = raw.getAsJsonObject("resourcefulbees:core/v1");
        if (!core.has("lore") || !core.get("lore").isJsonArray()) return Collections.emptyList();
        String original = authoredLore(id);
        List<String> lore = new ArrayList<>();
        for (JsonElement line : core.getAsJsonArray("lore")) {
            try {
                ITextComponent text = ITextComponent.Serializer.jsonToComponent(line.toString());
                // Only these stock literals lack a key. Preserve translations, custom text and richer components.
                if (original != null && text instanceof TextComponentString && text.getSiblings().isEmpty()
                    && original.equals(((TextComponentString) text).getText())) {
                    String value = localized.apply(TEXT + "lore." + id.getResourcePath());
                    if (value != null) text = new TextComponentString(value).setStyle(text.getStyle());
                }
                if (text != null) lore.add(text.getFormattedText());
            } catch (JsonParseException ignored) { /* Not all modern text components are understood by 1.12. */ }
        }
        return lore;
    }

    @Nullable private static String authoredLore(ResourceLocation id) {
        if (!ResourcefulBees.MOD_ID.equals(id.getResourceDomain())) return null;
        switch (id.getResourcePath()) {
            case "kitten_bee": return "Cute little baby kitty bee.";
            case "oreo_bee": return "A Delicious Bee.";
            case "starry_bee": return "Reach for the stars!";
            case "abbee_bee": return "Bunny Bun Bun.";
            default: return null;
        }
    }
}
