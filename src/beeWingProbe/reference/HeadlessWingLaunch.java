package local.rb26.wings;

import java.io.File;
import java.nio.file.Path;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.startup.Entrypoint;

/** Starts only the NeoForge client-side class loader, not Minecraft.main or the graphics stack. */
public final class HeadlessWingLaunch extends Entrypoint {
    public static void main(String[] args) throws Exception {
        if (!Boolean.getBoolean("java.awt.headless") || args.length != 1) {
            throw new IllegalArgumentException("Use run-reference.py in fresh scratch");
        }
        String mod = new File(args[0]).getCanonicalPath();
        String[] loaderArgs = {"--gameDir", Path.of("").toRealPath().toString()};
        try (var startup = startup(loaderArgs, true, Dist.CLIENT, false)) {
            var loader = startup.loader().getCurrentClassLoader();
            Class<?> probe = Class.forName("local.rb26.wings.PinnedBeeWingProbe", true, loader);
            if (probe.getClassLoader() != loader) throw new IllegalStateException("Expected the transformed probe");
            probe.getMethod("run", String.class).invoke(null, mod);
        }
    }
}
