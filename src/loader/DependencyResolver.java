package loader;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;

/**
 * Строит общего родителя для обоих загрузчиков. Учитывает Class-Path из
 * MANIFEST.MF и дополнительные jar'ы, выбранные пользователем. Сам целевой
 * jar в родителя НЕ добавляется: иначе эталон читал бы классы из родительского
 * кэша, а не через URLClassLoader.
 */
public final class DependencyResolver {
    private static final int MAX_DEPTH = 4;

    private DependencyResolver() {
    }

    public static URLClassLoader resolve(Path mainJar, List<Path> extraJars) throws IOException {
        ClassLoader parent = ClassLoader.getSystemClassLoader().getParent();
        List<URL> urls = new ArrayList<URL>();
        Set<String> visited = new LinkedHashSet<String>();

        if (mainJar != null) {
            visited.add(key(mainJar));
        }
        if (extraJars != null) {
            for (Path extra : extraJars) {
                if (extra != null && Files.isRegularFile(extra)) {
                    add(extra, urls, visited);
                }
            }
        }
        collect(mainJar, false, urls, visited, 0);
        return new URLClassLoader(urls.toArray(new URL[urls.size()]), parent);
    }

    private static void collect(Path jar, boolean includeSelf, List<URL> urls,
                                Set<String> visited, int depth) throws IOException {
        if (depth > MAX_DEPTH || jar == null || !Files.isRegularFile(jar)) {
            return;
        }
        if (includeSelf && !add(jar, urls, visited)) {
            return;
        }

        ModuleManifest manifest;
        JarFile file = new JarFile(jar.toFile(), false);
        try {
            manifest = ModuleManifest.read(file);
        } finally {
            file.close();
        }

        URL base;
        try {
            base = jar.toUri().toURL();
        } catch (MalformedURLException e) {
            return;
        }
        for (String token : manifest.classPath()) {
            URL resolved;
            try {
                resolved = new URL(base, token);
            } catch (MalformedURLException e) {
                continue;
            }
            if (!"file".equalsIgnoreCase(resolved.getProtocol())) {
                continue;
            }
            try {
                Path path = Paths.get(resolved.toURI());
                if (token.endsWith("/")) {
                    if (Files.isDirectory(path)) {
                        add(path, urls, visited);
                    }
                } else {
                    collect(path, true, urls, visited, depth + 1);
                }
            } catch (Exception e) {
                // Некорректный или отсутствующий Class-Path просто пропускаем.
            }
        }
    }

    private static boolean add(Path path, List<URL> urls, Set<String> visited) throws IOException {
        String pathKey = key(path);
        if (!visited.add(pathKey)) {
            return false;
        }
        try {
            urls.add(path.toUri().toURL());
        } catch (MalformedURLException e) {
            return false;
        }
        return true;
    }

    private static String key(Path path) throws IOException {
        try {
            return path.toRealPath().toString();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize().toString();
        }
    }
}
