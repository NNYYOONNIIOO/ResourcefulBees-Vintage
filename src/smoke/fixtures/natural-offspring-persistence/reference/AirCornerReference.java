import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Runs the inherited Minecraft 26.3 sweep on the exact boxes and inputs recorded in Forge. */
public class AirCornerReference {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Method sweep = Entity.class.getDeclaredMethod("collideWithShapes", Vec3.class, AABB.class, List.class);
        sweep.setAccessible(true);
        List<String> result = new ArrayList<>();
        for (String row : Files.readAllLines(Path.of(args[0]))) {
            String[] fields = row.split("\\t");
            if (fields.length != 16) throw new IllegalArgumentException(row);
            Vec3 requested = new Vec3(number(fields, 13), number(fields, 14), number(fields, 15));
            Vec3 clipped = (Vec3) sweep.invoke(null, requested, box(fields, 1), List.of(Shapes.create(box(fields, 7))));
            result.add(fields[0] + "\t" + clipped.x + "\t" + clipped.y + "\t" + clipped.z);
        }
        Files.write(Path.of(args[1]), result);
    }

    private static AABB box(String[] values, int i) {
        return new AABB(number(values, i), number(values, i + 1), number(values, i + 2),
                number(values, i + 3), number(values, i + 4), number(values, i + 5));
    }

    private static double number(String[] fields, int i) { return Double.parseDouble(fields[i]); }
}
