import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/** Use the actual 26.3 shape sweeps and height ordering on collision boxes observed in Forge. */
public class FlightStepReference {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        float maxStep = (float) DefaultAttributes.getSupplier(EntityTypes.BEE).getValue(Attributes.STEP_HEIGHT);
        Method sweep = Entity.class.getDeclaredMethod("collideWithShapes", Vec3.class, AABB.class, List.class);
        Method heights = Entity.class.getDeclaredMethod("collectCandidateStepUpHeights", AABB.class,
                List.class, float.class, float.class);
        sweep.setAccessible(true);
        heights.setAccessible(true);
        List<String> results = new ArrayList<>();
        for (String row : Files.readAllLines(Path.of(args[0]))) {
            String[] f = row.split("\t");
            if (f.length < 17 || (f.length - 11) % 6 != 0) throw new IllegalArgumentException(row);
            AABB start = box(f, 2);
            Vec3 requested = new Vec3(number(f, 8), number(f, 9), number(f, 10));
            List<AABB> geometry = new ArrayList<>();
            for (int i = 11; i < f.length; i += 6) geometry.add(box(f, i));
            Vec3 primary = (Vec3) sweep.invoke(null, requested, start, shapes(geometry, start.expandTowards(requested)));
            Vec3 result = primary;
            boolean landing = primary.y != requested.y && requested.y < 0;
            StringJoiner candidates = new StringJoiner(",");
            float selected = Float.NaN;
            // Reconstruct Entity.collide's control flow around its real static solver. The inputs
            // are only fixed block AABBs, without entities, a border, or a ticking Level.
            if ((landing || Boolean.parseBoolean(f[1])) && (primary.x != requested.x || primary.z != requested.z)) {
                AABB base = landing ? start.move(0, primary.y, 0) : start;
                AABB search = base.expandTowards(requested.x, maxStep, requested.z);
                if (!landing) search = search.expandTowards(0, -1e-5F, 0);
                List<VoxelShape> shapes = shapes(geometry, search);
                for (float height : (float[]) heights.invoke(null, base, shapes, maxStep, (float) primary.y)) {
                    candidates.add(Float.toString(height));
                    Vec3 trial = (Vec3) sweep.invoke(null, new Vec3(requested.x, height, requested.z), base, shapes);
                    if (trial.horizontalDistanceSqr() > primary.horizontalDistanceSqr()) {
                        selected = height;
                        result = trial.subtract(0, start.minY - base.minY, 0);
                        break;
                    }
                }
            }
            boolean hitX = !Mth.equal(requested.x, result.x), hitZ = !Mth.equal(requested.z, result.z);
            boolean vertical = requested.y != result.y;
            // Authoritative move flags and restitution for non-bouncy fixture blocks, before travel applies drag.
            results.add(String.join("\t", f[0], Double.toString(result.x), Double.toString(result.y),
                    Double.toString(result.z), Boolean.toString(hitX || hitZ), Boolean.toString(vertical),
                    Boolean.toString(vertical && requested.y < 0), Double.toString(hitX ? 0 : requested.x),
                    Double.toString(vertical ? 0 : requested.y), Double.toString(hitZ ? 0 : requested.z),
                    Float.toString(maxStep), Float.isNaN(selected) ? "none" : Float.toString(selected),
                    candidates.toString()));
        }
        Files.write(Path.of(args[1]), results);
    }

    private static List<VoxelShape> shapes(List<AABB> geometry, AABB search) {
        return geometry.stream().filter(search::intersects).map(Shapes::create).toList();
    }

    private static AABB box(String[] fields, int i) {
        return new AABB(number(fields, i), number(fields, i + 1), number(fields, i + 2),
                number(fields, i + 3), number(fields, i + 4), number(fields, i + 5));
    }

    private static double number(String[] fields, int i) { return Double.parseDouble(fields[i]); }
}
