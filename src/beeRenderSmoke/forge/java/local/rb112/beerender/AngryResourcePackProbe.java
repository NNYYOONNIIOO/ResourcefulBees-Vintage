package local.rb112.beerender;

import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.ResourcePackRepository;
import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Render the same registered bee before and after changing enabled client resource packs. */
final class AngryResourcePackProbe {
    static final String ENABLE_PROPERTY = "rb112.beeRenderProbe.angryResourcePack";
    private static final String PACK = "rb-angry-variant.zip";
    private static final ResourceLocation VARIANT = new ResourceLocation(
            "resourcefulbees", "textures/entity/abbee/bee_angry.png");
    private static final String[] PHASES = {"disabled", "enabled", "removed", "reenabled"};
    private static final int TILE = 256;

    private AngryResourcePackProbe() {}

    static void capture(Minecraft mc) throws IOException {
        ResourcePackRepository repository = mc.getResourcePackRepository();
        repository.updateRepositoryEntriesAll();
        ResourcePackRepository.Entry pack = repository.getRepositoryEntriesAll().stream()
                .filter(entry -> PACK.equals(entry.getResourcePackName())).findFirst()
                .orElseThrow(() -> new AssertionError("Missing staged resource pack " + PACK));
        BeeRenderProbe.require(repository.getRepositoryEntries().isEmpty(), "The resource pack must start disabled");
        Render<EntityResourcefulBee> abbee = renderer(mc, "abbee_bee");
        Render<EntityResourcefulBee> coal = renderer(mc, "coal_bee");
        BufferedImage baselineCalm = frame(mc, abbee, "abbee_bee", 0);
        BufferedImage baselineCoal = frame(mc, coal, "coal_bee", 400);
        BeeRenderProbe.require(pixelDelta(baselineCoal, frame(mc, coal, "coal_bee", 0)) > 100,
                "The stock coal bee must show its bundled angry atlas");
        BufferedImage enabledAngry = null;
        BufferedImage sheet = new BufferedImage(2 * TILE, PHASES.length * TILE, BufferedImage.TYPE_INT_RGB);
        List<String> rows = new ArrayList<>();
        rows.add("phase\tpack_source\tcalm_delta\tangry_delta\tcoal_delta\tenabled_delta");
        Graphics2D graphics = sheet.createGraphics();
        try {
            for (int i = 0; i < PHASES.length; i++) {
                boolean enabled = (i & 1) != 0;
                if (i > 0) {
                    repository.setRepositories(enabled ? Collections.singletonList(pack) : Collections.emptyList());
                    mc.refreshResources();
                }
                String source = resourceSource(mc);
                BeeRenderProbe.require((enabled ? PACK : "-").equals(source), "Wrong resource source at " + PHASES[i]);
                BeeRenderProbe.require(abbee == renderer(mc, "abbee_bee") && coal == renderer(mc, "coal_bee"),
                        "A reload must exercise the existing renderer instances");
                BufferedImage calm = frame(mc, abbee, "abbee_bee", 0);
                BufferedImage angry = frame(mc, abbee, "abbee_bee", 400);
                if (i == 1) enabledAngry = angry;
                int calmDelta = pixelDelta(baselineCalm, calm);
                int angryDelta = pixelDelta(calm, angry);
                int coalDelta = pixelDelta(baselineCoal, frame(mc, coal, "coal_bee", 400));
                int enabledDelta = enabledAngry == null ? -1 : pixelDelta(enabledAngry, angry);
                BeeRenderProbe.require(calmDelta == 0 && coalDelta == 0 && (enabled ? angryDelta > 100 : angryDelta == 0)
                        && (!enabled || enabledDelta == 0), "Unexpected painted pixels at " + PHASES[i]);
                rows.add(String.join("\t", PHASES[i], source, Integer.toString(calmDelta), Integer.toString(angryDelta),
                        Integer.toString(coalDelta), Integer.toString(enabledDelta)));
                graphics.drawImage(calm, 0, i * TILE, TILE, TILE, null);
                graphics.drawImage(angry, TILE, i * TILE, TILE, TILE, null);
            }
        } finally {
            graphics.dispose();
        }
        Path root = mc.mcDataDir.toPath();
        Files.write(root.resolve("bee-angry-pack.tsv"), rows, StandardCharsets.UTF_8);
        BeeRenderProbe.require(ImageIO.write(sheet, "PNG", root.resolve("bee-angry-pack.png").toFile()), "No PNG writer");
    }

    private static Render<EntityResourcefulBee> renderer(Minecraft mc, String species) {
        Render<EntityResourcefulBee> renderer = mc.getRenderManager().getEntityRenderObject(BeeRenderProbe.makeBee(mc, species, false));
        BeeRenderProbe.require(renderer instanceof RenderResourcefulBee, "Missing registered renderer for " + species);
        return renderer;
    }

    private static BufferedImage frame(Minecraft mc, Render<EntityResourcefulBee> renderer, String species, int anger) {
        EntityResourcefulBee bee = BeeRenderProbe.makeBee(mc, species, false);
        bee.setAnger(anger);
        return BeeRenderProbe.capture(mc, renderer, bee, 24);
    }

    private static String resourceSource(Minecraft mc) throws IOException {
        try (IResource resource = mc.getResourceManager().getResource(VARIANT)) {
            return resource.getResourcePackName();
        } catch (java.io.FileNotFoundException missing) {
            return "-";
        }
    }

    private static int pixelDelta(BufferedImage expected, BufferedImage actual) {
        int size = BeeRenderProbe.EDGE;
        int[] first = expected.getRGB(0, 0, size, size, null, 0, size);
        int[] second = actual.getRGB(0, 0, size, size, null, 0, size);
        int different = 0;
        for (int i = 0; i < first.length; i++) if (first[i] != second[i]) different++;
        return different;
    }
}
