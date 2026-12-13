package com.teamresourceful.resourcefulbees.client;

import com.google.common.hash.Hashing;
import com.google.common.io.ByteStreams;
import com.teamresourceful.resourcefulbees.trade.BeekeeperProfession;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelVillager;
import net.minecraft.client.model.ModelZombieVillager;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.entity.monster.EntityZombieVillager;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.registry.VillagerRegistry;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.function.UnaryOperator;

import static com.teamresourceful.resourcefulbees.client.BeekeeperProfessionAppearance.Kind.VILLAGER;
import static com.teamresourceful.resourcefulbees.client.BeekeeperProfessionAppearance.Kind.ZOMBIE;
import static org.junit.Assert.*;

public class BeekeeperProfessionAppearanceTest {
    private static final int SIZE = 64;
    private static final Field QUADS = field(ModelBox.class, "quadList");
    private static VillagerProfession beekeeper, namesake;

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        beekeeper = profession(BeekeeperProfession.ID.toString());
        namesake = profession("appearance_test:beekeeper");
    }

    @Test public void livingLayerProjectsEveryPaintedFaceLikeThePinnedClient() throws Exception {
        ModelVillager model = new ModelVillager(0);
        model.setRotationAngles(0, 0, 0, 0, 0, 1F / 16, null);
        BeekeeperProfessionMesh mesh = new BeekeeperProfessionMesh(false);
        mesh.follow(model);
        compare(VILLAGER, mesh, "c92968933408e1f2426e9c0e3c6b3c0a3724f4f3c60f3f6848a5945c28b17479", 1668, 33,
                "38b34bc8b9946f53fa759dbeaa6c5085e5a3e15196d7e398f6b635665c0df92d");
    }

    @Test public void zombieLayerProjectsEveryPaintedFaceLikeThePinnedClient() throws Exception {
        BeekeeperProfessionMesh mesh = new BeekeeperProfessionMesh(true);
        mesh.follow(new ModelZombieVillager());
        compare(ZOMBIE, mesh, "351ac526e6df8660f596dc5fd061f03b2cdb2532580947a836706e7d752dd2c7", 1524, 27,
                "ab7fda984d0c1ccd028b749c70b70e2485aa6249a62ab1c4bd4d08c2e2ec8c99");
    }

    @Test public void copiesTheLiveHeadBodyAndArmsWithoutChangingTheParentModel() {
        ModelVillager villager = new ModelVillager(0);
        ModelZombieVillager zombie = new ModelZombieVillager();
        villager.setRotationAngles(1.2F, 0.9F, 25, -55, 18, 1F / 16, null);
        zombie.setRotationAngles(1.2F, 0.9F, 25, 32, -17, 1F / 16, new EntityZombieVillager(new TestWorld(false)));
        // These offsets/visibility flags are owned by the render model, not by the layer.
        villager.villagerBody.offsetZ = 0.25F;
        zombie.bipedLeftArm.isHidden = true;
        BeekeeperProfessionMesh livingMesh = new BeekeeperProfessionMesh(false);
        BeekeeperProfessionMesh zombieMesh = new BeekeeperProfessionMesh(true);
        livingMesh.follow(villager);
        zombieMesh.follow(zombie);
        assertPose(villager.villagerHead, livingMesh.parts[0]);
        assertPose(villager.villagerBody, livingMesh.parts[1]);
        assertPose(villager.villagerArms, livingMesh.parts[2]);
        assertPose(zombie.bipedHead, zombieMesh.parts[0]);
        assertPose(zombie.bipedBody, zombieMesh.parts[1]);
        assertPose(zombie.bipedRightArm, zombieMesh.parts[2]);
        assertPose(zombie.bipedLeftArm, zombieMesh.parts[3]);
        assertEquals(1, villager.villagerHead.childModels.size()); // still only the original nose
    }

    @Test public void onlyVisibleAdultsOfTheExactForgeProfessionUseTheOverlay() throws IllegalAccessException {
        World client = new TestWorld(true);
        EntityVillager villager = new EntityVillager(client);
        EntityZombieVillager zombie = new EntityZombieVillager(client);
        // This is an appearance predicate test, not a registry/data-manager lifecycle test.
        // Set only the per-entity Forge cache here, so JUnit does not leak registrations.
        Field livingProfession = field(EntityVillager.class, "prof");
        Field zombieProfession = field(EntityZombieVillager.class, "prof");
        livingProfession.set(villager, VillagerRegistry.FARMER);
        zombieProfession.set(zombie, VillagerRegistry.FARMER);
        assertNull(BeekeeperProfessionAppearance.kindFor(villager));
        assertNull(BeekeeperProfessionAppearance.kindFor(zombie));

        livingProfession.set(villager, beekeeper);
        zombieProfession.set(zombie, beekeeper);
        assertSame(VILLAGER, BeekeeperProfessionAppearance.kindFor(villager));
        assertSame(ZOMBIE, BeekeeperProfessionAppearance.kindFor(zombie));
        EntityVillager replacement = new EntityVillager(client) {};
        livingProfession.set(replacement, beekeeper);
        assertNull(BeekeeperProfessionAppearance.kindFor(replacement));

        villager.setGrowingAge(-24000);
        zombie.setChild(true);
        assertNull(BeekeeperProfessionAppearance.kindFor(villager));
        assertNull(BeekeeperProfessionAppearance.kindFor(zombie));
        villager.setGrowingAge(0);
        zombie.setChild(false);
        villager.setInvisible(true);
        zombie.setInvisible(true);
        assertNull(BeekeeperProfessionAppearance.kindFor(villager));
        assertNull(BeekeeperProfessionAppearance.kindFor(zombie));
        villager.setInvisible(false);
        zombie.setInvisible(false);
        livingProfession.set(villager, namesake);
        zombieProfession.set(zombie, namesake);
        assertNull(BeekeeperProfessionAppearance.kindFor(villager));
        assertNull(BeekeeperProfessionAppearance.kindFor(zombie));
    }

    private static void compare(BeekeeperProfessionAppearance.Kind kind, BeekeeperProfessionMesh mesh,
                                String assetHash, int opaque, int faceCount, String meshHash) throws Exception {
        byte[] bytes;
        try (InputStream stream = BeekeeperProfessionAppearance.class.getResourceAsStream("/assets/"
                + kind.texture.getResourceDomain() + "/" + kind.texture.getResourcePath())) {
            assertNotNull(kind.texture.toString(), stream);
            bytes = ByteStreams.toByteArray(stream);
        }
        assertEquals(assetHash, Hashing.sha256().hashBytes(bytes).toString());
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        assertEquals(SIZE, image.getWidth());
        assertEquals(SIZE, image.getHeight());
        int totalOpaque = 0;
        for (int v = 0; v < SIZE; v++) for (int u = 0; u < SIZE; u++) {
            int alpha = image.getRGB(u, v) >>> 24;
            assertTrue("Must be a binary cutout", alpha == 0 || alpha == 255);
            if (alpha == 255) totalOpaque++;
        }
        assertEquals(opaque, totalOpaque);
        BitSet used = new BitSet(SIZE * SIZE);
        List<String> faces = new ArrayList<>();
        for (ModelRenderer part : mesh.parts) capture(part, p -> p, image, used, faces);
        assertEquals("All opaque source texels must be mapped", opaque, used.cardinality());
        assertEquals(faceCount, faces.size());
        // Matches tools/CaptureBeekeeperAppearance26.java: 1/1000 of a model pixel, exact texel UV,
        // original face winding, cyclic start normalization and sorted faces. No Minecraft art in this fixture.
        Collections.sort(faces);
        assertEquals(String.join("\n", faces), meshHash,
                Hashing.sha256().hashString(String.join("\n", faces), StandardCharsets.UTF_8).toString());
    }

    private static void capture(ModelRenderer part, UnaryOperator<Vec3d> parentTransform, BufferedImage image,
                                BitSet used, List<String> faces) throws IllegalAccessException {
        UnaryOperator<Vec3d> transform = p -> {
            // ModelRenderer applies the translations then Z/Y/X rotations on the GL matrix stack.
            double cx = Math.cos(part.rotateAngleX), sx = Math.sin(part.rotateAngleX);
            double cy = Math.cos(part.rotateAngleY), sy = Math.sin(part.rotateAngleY);
            double cz = Math.cos(part.rotateAngleZ), sz = Math.sin(part.rotateAngleZ);
            double y = p.y * cx - p.z * sx, z = p.z * cx + p.y * sx;
            double x = p.x * cy + z * sy;
            z = z * cy - p.x * sy;
            return parentTransform.apply(new Vec3d(x * cz - y * sz + part.rotationPointX,
                    y * cz + x * sz + part.rotationPointY, z + part.rotationPointZ));
        };
        for (ModelBox cube : part.cubeList) for (TexturedQuad face : (TexturedQuad[]) QUADS.get(cube)) {
            List<String> vertices = new ArrayList<>(4);
            int minU = SIZE, minV = SIZE, maxU = 0, maxV = 0;
            for (PositionTextureVertex vertex : face.vertexPositions) {
                int u = Math.round(vertex.texturePositionX * SIZE), v = Math.round(vertex.texturePositionY * SIZE);
                minU = Math.min(u, minU);
                minV = Math.min(v, minV);
                maxU = Math.max(u, maxU);
                maxV = Math.max(v, maxV);
                Vec3d p = transform.apply(vertex.vector3D);
                vertices.add(Math.round(p.x * 1000) + "," + Math.round(p.y * 1000) + "," + Math.round(p.z * 1000)
                        + "," + u + "," + v);
            }
            boolean painted = false;
            for (int v = minV; v < maxV; v++) for (int u = minU; u < maxU; u++) {
                if ((image.getRGB(u, v) >>> 24) == 255) {
                    painted = true;
                    used.set(v * SIZE + u);
                }
            }
            if (painted) {
                Collections.rotate(vertices, -vertices.indexOf(Collections.min(vertices)));
                faces.add(String.join(";", vertices));
            }
        }
        if (part.childModels != null) for (ModelRenderer child : part.childModels) capture(child, transform, image, used, faces);
    }

    private static VillagerProfession profession(String id) {
        return new VillagerProfession(id, "minecraft:textures/entity/villager/villager.png",
                "minecraft:textures/entity/zombie_villager/zombie_villager.png");
    }

    private static void assertPose(ModelRenderer base, ModelRenderer overlay) {
        assertArrayEquals(new float[]{base.rotateAngleX, base.rotateAngleY, base.rotateAngleZ,
                        base.rotationPointX, base.rotationPointY, base.rotationPointZ, base.offsetX, base.offsetY, base.offsetZ},
                new float[]{overlay.rotateAngleX, overlay.rotateAngleY, overlay.rotateAngleZ,
                        overlay.rotationPointX, overlay.rotationPointY, overlay.rotationPointZ, overlay.offsetX, overlay.offsetY, overlay.offsetZ}, 0);
        assertEquals(base.showModel, overlay.showModel);
        assertEquals(base.isHidden, overlay.isHidden);
    }

    private static Field field(Class<?> owner, String name) {
        try {
            Field result = owner.getDeclaredField(name);
            result.setAccessible(true);
            return result;
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static final class TestWorld extends World {
        TestWorld(boolean remote) {
            super(null, new WorldInfo(new WorldSettings(7, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "appearance-test"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
        }

        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
