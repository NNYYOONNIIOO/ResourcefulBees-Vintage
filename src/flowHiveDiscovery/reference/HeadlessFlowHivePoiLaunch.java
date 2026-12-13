package local.rb26.discovery;

import java.nio.file.Files;
import java.nio.file.Path;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.startup.Entrypoint;
import net.neoforged.fml.startup.JUnitGameBootstrapper;

/** Boot FML headlessly, then invoke the test harness rather than either game main. */
public final class HeadlessFlowHivePoiLaunch extends Entrypoint {
    public static void main(String[] args) throws Exception {
        if (!Boolean.getBoolean("java.awt.headless") || args.length != 2 || !"--gameDir".equals(args[0])) {
            throw new IllegalArgumentException("Use the private Flow Hive runner");
        }
        Path game = Path.of(args[1]).toRealPath();
        if (!game.equals(Path.of("").toRealPath()) || !Files.isRegularFile(game.resolve(".rb26-flowhive-discovery"))
                || Files.exists(game.resolve("eula.txt")) || Files.exists(game.resolve("server.properties"))) {
            throw new IllegalArgumentException("Expected a marked disposable profile with no dedicated server settings");
        }
        // Physical distribution selects listeners; it does not instantiate DedicatedServer or call its main.
        // Client distribution activates model-manager tag listeners that need a graphical client.
        try (var startup = startup(args, true, Dist.DEDICATED_SERVER, false)) {
            var loader = startup.loader();
            var gameLoader = loader.getCurrentClassLoader();
            var junit = (JUnitGameBootstrapper) Class.forName("net.neoforged.neoforge.junit.JUnitMain", true, gameLoader)
                    .getConstructor().newInstance();
            junit.bootstrap(loader);
            Class<?> probe = Class.forName("local.rb26.discovery.FlowHivePoiProbe", true, gameLoader);
            if (probe.getClassLoader() != gameLoader) throw new IllegalStateException("Missing transformed probe");
            probe.getMethod("run", Path.class).invoke(null, game);
        }
    }
}
