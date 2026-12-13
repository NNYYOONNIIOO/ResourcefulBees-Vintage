package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.inventory.EntityEquipmentSlot;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.client.LegacyGeometry.*;

/** Uses the source geometry for each visible piece, driven by the normal 1.12 biped pose. */
public final class LegacyBeekeeperModel extends ModelBiped {
    private static final Map<EntityEquipmentSlot, LegacyBeekeeperModel> MODELS = new EnumMap<>(EntityEquipmentSlot.class);

    public static ModelBiped forSlot(EntityEquipmentSlot slot) { return MODELS.computeIfAbsent(slot, LegacyBeekeeperModel::new); }

    private LegacyBeekeeperModel(EntityEquipmentSlot slot) {
        super(0F);
        JsonObject geometry = read(ResourcefulBees.MOD_ID, "geckolib/models/armor/beekeeper_suit.geo.json")
                .getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject desc = geometry.getAsJsonObject("description");
        textureWidth = desc.get("texture_width").getAsInt();
        textureHeight = desc.get("texture_height").getAsInt();
        Map<String, ModelRenderer> roots = new LinkedHashMap<>();
        roots.put("bipedHead", bipedHead = new ModelRenderer(this));
        roots.put("bipedBody", bipedBody = new ModelRenderer(this));
        roots.put("bipedRightArm", bipedRightArm = new ModelRenderer(this));
        roots.put("bipedLeftArm", bipedLeftArm = new ModelRenderer(this));
        roots.put("bipedLeftLeg", bipedLeftLeg = new ModelRenderer(this));
        roots.put("bipedRightLeg", bipedRightLeg = new ModelRenderer(this));
        bipedHeadwear = new ModelRenderer(this);
        Map<String, float[]> rootPivots = new LinkedHashMap<>();
        for (JsonElement element : geometry.getAsJsonArray("bones")) {
            JsonObject bone = element.getAsJsonObject();
            String name = bone.get("name").getAsString();
            float[] pivot = vector(bone, "pivot", new float[3]);
            if (!bone.has("parent")) {
                rootPivots.put(name, pivot);
                atPivot(roots.get(name), pivot, new float[]{0F, 24F, 0F});
            } else if (shown(name, slot)) {
                String parent = bone.get("parent").getAsString();
                ModelRenderer part = new ModelRenderer(this, name);
                roots.get(parent).addChild(part);
                atPivot(part, pivot, rootPivots.get(parent));
                float[] angles = vector(bone, "rotation", new float[3]);
                setAngles(part, angles[0], angles[1], angles[2]);
                for (JsonElement box : bone.getAsJsonArray("cubes")) addCube(this, part, pivot, bone, box.getAsJsonObject());
            }
        }
    }

    private static boolean shown(String name, EntityEquipmentSlot slot) {
        switch (slot) {
            case HEAD: return name.equals("armorHead");
            case CHEST: return name.equals("armorBody") || name.endsWith("Arm");
            case LEGS: return name.endsWith("Leg");
            case FEET: return name.endsWith("Boot");
            default: return false;
        }
    }
}
