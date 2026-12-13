package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelVillager;
import net.minecraft.client.model.ModelZombieVillager;

/** Only the painted surfaces of the 26.3 profession overlay, in the original 64x64 UV space. */
final class BeekeeperProfessionMesh extends ModelBase {
    final ModelRenderer[] parts;
    private final ModelRenderer head, jacket, rightArm, leftArm;

    BeekeeperProfessionMesh(boolean zombie) {
        textureWidth = textureHeight = 64;
        head = new ModelRenderer(this);
        ModelRenderer hat = new ModelRenderer(this, 32, 0);
        hat.addBox(-4, -10, -4, 8, 10, 8, zombie ? 0.5F : 0.51F);
        ModelRenderer brim = new ModelRenderer(this, 30, 47);
        brim.addBox(-8, -8, -6, 16, 16, 1);
        brim.rotateAngleX = -(float) Math.PI / 2;
        head.addChild(hat);
        hat.addChild(brim);

        jacket = new ModelRenderer(this, 0, 38);
        // The stock 1.12 robe is 18 pixels tall; using it would miss the last two texel rows.
        jacket.addBox(-4, 0, -3, 8, 20, 6, zombie ? 0.05F : 0.5F);
        rightArm = new ModelRenderer(this, 44, 22);
        if (zombie) {
            // 1.12's zombie sleeves have a different V origin. Keep the overlay at its authored origin.
            rightArm.addBox(-3, -2, -2, 4, 12, 4);
            leftArm = new ModelRenderer(this, 44, 22);
            leftArm.mirror = true;
            leftArm.addBox(-1, -2, -2, 4, 12, 4);
            parts = new ModelRenderer[]{head, jacket, rightArm, leftArm};
        } else {
            // Both shoulders and the forearms move as one folded-arm part; the left shoulder is mirrored.
            rightArm.addBox(-8, -2, -2, 4, 8, 4);
            rightArm.mirror = true;
            rightArm.addBox(4, -2, -2, 4, 8, 4);
            rightArm.mirror = false;
            rightArm.setTextureOffset(40, 38).addBox(-4, 2, -2, 8, 4, 4);
            leftArm = null;
            parts = new ModelRenderer[]{head, jacket, rightArm};
        }
    }

    void follow(ModelVillager model) {
        follow(model.villagerHead, head);
        follow(model.villagerBody, jacket);
        follow(model.villagerArms, rightArm);
    }

    void follow(ModelZombieVillager model) {
        follow(model.bipedHead, head);
        follow(model.bipedBody, jacket);
        follow(model.bipedRightArm, rightArm);
        follow(model.bipedLeftArm, leftArm);
    }

    private static void follow(ModelRenderer from, ModelRenderer to) {
        copyModelAngles(from, to);
        to.offsetX = from.offsetX;
        to.offsetY = from.offsetY;
        to.offsetZ = from.offsetZ;
        to.showModel = from.showModel;
        to.isHidden = from.isHidden;
    }

    void draw(float scale) {
        for (ModelRenderer part : parts) part.render(scale);
    }
}
