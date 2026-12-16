package loader;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Проверяет, что быстрый загрузчик получает то же содержимое классов, что и эталон. */
public final class EquivalenceCheck {
    private EquivalenceCheck() {
    }

    public static final class Result {
        public boolean equivalent;
        public int compared;
        public String note = "";
        public final List<String> lines = new ArrayList<String>();

        public String summary() {
            return "EQUIVALENT=" + equivalent + " compared=" + compared
                    + (note.isEmpty() ? "" : " note=" + note);
        }
    }

    public static Result check(Path jar, List<Path> deps) throws Exception {
        Result result = new Result();
        List<String> names = ClassScanner.classNames(jar);
        if (names.isEmpty()) {
            result.note = "NO_CLASSES";
            return result;
        }

        URLClassLoaderHolder parent = new URLClassLoaderHolder(DependencyResolver.resolve(jar, deps));
        StandardModuleLoader standard = null;
        FastModuleLoader fast = null;
        JarIndex index = null;
        try {
            standard = new StandardModuleLoader(jar, parent.loader());
            LoadResult expected = standard.load(jar, names, false);

            index = JarIndex.build(jar);
            fast = new FastModuleLoader(parent.loader(), index, "", false, false);
            LoadResult actual = fast.load(jar, names, false);

            result.compared = names.size();
            int mismatches = 0;
            for (int i = 0; i < names.size(); i++) {
                String a = signature(expected.classes[i]);
                String b = signature(actual.classes[i]);
                if (!a.equals(b)) {
                    mismatches++;
                    if (result.lines.size() < 10) {
                        result.lines.add("MISMATCH " + names.get(i));
                    }
                }
            }
            result.equivalent = mismatches == 0;
            result.lines.add(0, "identityDifferent=" + (expected.classes[0] != actual.classes[0]));
            result.lines.add(0, "loaders=URLClassLoader vs FastModuleLoader");
            if (!result.equivalent) {
                result.note = "mismatches=" + mismatches;
            }
        } catch (UnsupportedJarException e) {
            result.note = "SKIPPED_FALLBACK: " + e.getMessage();
            result.equivalent = false;
            result.lines.add(result.note);
        } finally {
            if (fast != null) {
                fast.close();
            }
            if (index != null) {
                index.close();
            }
            if (standard != null) {
                standard.close();
            }
            parent.close();
        }
        return result;
    }

    public static void save(Result result, Path file) throws Exception {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        List<String> lines = new ArrayList<String>();
        lines.add(result.summary());
        lines.addAll(result.lines);
        Files.write(file, lines, Charset.forName("UTF-8"));
    }

    private static String signature(Class<?> type) {
        StringBuilder out = new StringBuilder();
        out.append("class ").append(type.getName());
        out.append(" modifiers=").append(Modifier.toString(type.getModifiers()));
        out.append(" super=").append(name(type.getSuperclass()));
        out.append(" interfaces=").append(names(type.getInterfaces()));

        Field[] fields = type.getDeclaredFields();
        List<String> fieldNames = new ArrayList<String>();
        for (Field field : fields) {
            fieldNames.add(field.toString());
        }
        Collections.sort(fieldNames);
        out.append(" fields=").append(fieldNames);

        Method[] methods = type.getDeclaredMethods();
        List<String> methodNames = new ArrayList<String>();
        for (Method method : methods) {
            methodNames.add(method.toString());
        }
        Collections.sort(methodNames);
        out.append(" methods=").append(methodNames);
        return out.toString();
    }

    private static String name(Class<?> type) {
        return type == null ? "null" : type.getName();
    }

    private static String names(Class<?>[] types) {
        List<String> result = new ArrayList<String>();
        for (Class<?> type : types) {
            result.add(name(type));
        }
        Collections.sort(result);
        return result.toString();
    }

    public static void main(String[] args) throws Exception {
        Path jar = Paths.get(args.length > 0 ? args[0] : "test-module\\generated.jar");
        List<Path> deps = new ArrayList<Path>();
        for (int i = 1; i < args.length; i++) {
            deps.add(Paths.get(args[i]));
        }
        Result result = check(jar, deps);
        save(result, Paths.get("results", "equivalence.txt"));
        System.out.println(result.summary());
    }

    /** Маленькая обёртка, чтобы закрыть URLClassLoader в finally без Java 9 API. */
    private static final class URLClassLoaderHolder {
        private final java.net.URLClassLoader loader;

        URLClassLoaderHolder(java.net.URLClassLoader loader) {
            this.loader = loader;
        }

        java.net.URLClassLoader loader() {
            return loader;
        }

        void close() throws Exception {
            loader.close();
        }
    }
}
