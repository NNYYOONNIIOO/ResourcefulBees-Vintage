package local.rb26.hivebreak;

import java.nio.file.Files;
import java.nio.file.Path;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.startup.Entrypoint;
import net.neoforged.fml.startup.JUnitGameBootstrapper;

/** Load FML and the GameTest server, never the dedicated-server main. */
public final class HeadlessLaunch extends Entrypoint {
    public static void main(String[] args) throws Exception {
        if (!Boolean.getBoolean("java.awt.headless") || args.length != 2 || !"--gameDir".equals(args[0])) {
            throw new IllegalArgumentException("Use the Hive Break reference runner");
        }
        Path game = Path.of(args[1]).toRealPath();
        if (!game.equals(Path.of("").toRealPath()) || !Files.isRegularFile(game.resolve(".rb26-hive-break-probe"))
                || Files.exists(game.resolve("eula.txt")) || Files.exists(game.resolve("server.properties"))) {
            throw new IllegalArgumentException("Expected a disposable GameTest profile");
        }
        try (var startup = startup(args, true, Dist.DEDICATED_SERVER, false)) {
            var loader = startup.loader();
            var gameLoader = loader.getCurrentClassLoader();
            var junit = (JUnitGameBootstrapper) Class.forName("net.neoforged.neoforge.junit.JUnitMain", true, gameLoader)
                    .getConstructor().newInstance();
            junit.bootstrap(loader);
            var probe = Class.forName("local.rb26.hivebreak.HiveBreakReference", true, gameLoader);
            if (probe.getClassLoader() != gameLoader) throw new IllegalStateException("Expected transformed probe");
            probe.getMethod("run", Path.class).invoke(null, game);
        }
    }
}
