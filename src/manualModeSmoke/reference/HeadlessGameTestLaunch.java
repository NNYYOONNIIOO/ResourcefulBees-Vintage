package local.rb26.manualmode;

import java.nio.file.Files;
import java.nio.file.Path;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.startup.Entrypoint;
import net.neoforged.fml.startup.JUnitGameBootstrapper;

/** FML/GameTest bootstrap adapted from the pinned breeder-feed probe; never calls a game main. */
public final class HeadlessGameTestLaunch extends Entrypoint {
    public static void main(String[] args) throws Exception {
        if (!Boolean.getBoolean("java.awt.headless") || args.length != 2 || !args[0].equals("--gameDir")) {
            throw new IllegalArgumentException("Use run.py with a disposable profile");
        }
        Path profile = Path.of(args[1]).toRealPath();
        if (!profile.equals(Path.of("").toRealPath()) || !Files.isRegularFile(profile.resolve(".rb26-manual-mode-probe"))
                || Files.exists(profile.resolve("eula.txt")) || Files.exists(profile.resolve("server.properties"))
                || Files.exists(profile.resolve("test-worlds"))) {
            throw new IllegalArgumentException("Refusing to use an existing world or server profile");
        }
        if (!Files.readString(profile.resolve("config/resourceful-config-web.json")).strip()
                .equals("{\"enabled\":false,\"validator\":{\"type\":\"false\"}}")) {
            throw new IllegalArgumentException("Resourceful Config Web must be disabled before game bootstrap");
        }
        // This is the loader dist only. ManualModeProbe starts GameTestServer, not DedicatedServer.
        try (var startup = startup(args, true, Dist.DEDICATED_SERVER, false)) {
            var loader = startup.loader();
            var gameLoader = loader.getCurrentClassLoader();
            var junit = (JUnitGameBootstrapper) Class.forName("net.neoforged.neoforge.junit.JUnitMain", true, gameLoader)
                    .getConstructor().newInstance();
            junit.bootstrap(loader);
            Class<?> probe = Class.forName("local.rb26.manualmode.ManualModeProbe", true, gameLoader);
            if (probe.getClassLoader() != gameLoader) {
                throw new IllegalStateException("Expected the transformed test mod");
            }
            probe.getMethod("run", Path.class).invoke(null, profile);
        }
    }
}
