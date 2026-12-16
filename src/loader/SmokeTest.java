package loader;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/** Быстрая проверка контрольных точек 14.3 и 14.4. */
public final class SmokeTest {
    public static void main(String[] args) throws Exception {
        Path jar = Paths.get(args.length > 0 ? args[0] : "test-module\\generated.jar");
        List<String> names = ClassScanner.classNames(jar);
        if (names.isEmpty()) {
            throw new IllegalStateException("No classes in jar: " + jar);
        }
        System.out.println("classes=" + names.size()
                + " first=" + names.get(0)
                + " last=" + names.get(names.size() - 1));

        StandardModuleLoader standard = new StandardModuleLoader(jar);
        LoadResult standardResult = standard.load(jar, names, false);
        Class<?> firstStandard = standardResult.classes[0];
        System.out.println("standard=" + firstStandard.getName()
                + " loader=" + firstStandard.getClassLoader().getClass().getSimpleName());
        standard.close();

        JarIndex index = JarIndex.build(jar);
        System.out.println("indexSize=" + index.size());
        ClassLoader parent = ClassLoader.getSystemClassLoader().getParent();
        FastModuleLoader fast = new FastModuleLoader(parent, index, "gen.mod.", false);
        LoadResult fastResult = fast.load(jar, names, false);
        Class<?> firstFast = fastResult.classes[0];
        System.out.println("fast=" + firstFast.getName()
                + " loader=" + firstFast.getClassLoader().getClass().getSimpleName());
        System.out.println("identityDifferent=" + (firstStandard != firstFast));
        System.out.println("fastHits=" + fastResult.metrics.cacheHits
                + " fastDelegated=" + fastResult.metrics.delegatedLookups);
        fast.close();
        index.close();
        System.out.println("SMOKE_OK");
    }
}
