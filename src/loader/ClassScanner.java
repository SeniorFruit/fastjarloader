package loader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Перечисляет классы в любом jar. Это общий пре-шаг для обоих режимов. */
public final class ClassScanner {
    private ClassScanner() {
    }

    public static List<String> classNames(Path jar) throws IOException {
        List<String> names = new ArrayList<String>();
        ZipFile zip = new ZipFile(jar.toFile());
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String path = entry.getName();
                if (!path.endsWith(".class")) {
                    continue;
                }
                if (path.endsWith("module-info.class") || path.startsWith("META-INF/versions/")) {
                    continue;
                }
                names.add(path.substring(0, path.length() - 6).replace('/', '.'));
            }
        } finally {
            zip.close();
        }
        Collections.sort(names);
        return names;
    }

    /** Размеры classfile по имени класса. */
    public static Map<String, Long> classSizes(Path jar) throws IOException {
        Map<String, Long> sizes = new HashMap<String, Long>();
        ZipFile zip = new ZipFile(jar.toFile());
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String path = entry.getName();
                if (!path.endsWith(".class")
                        || path.endsWith("module-info.class")
                        || path.startsWith("META-INF/versions/")) {
                    continue;
                }
                String name = path.substring(0, path.length() - 6).replace('/', '.');
                sizes.put(name, Long.valueOf(entry.getSize() >= 0 ? entry.getSize() : 0));
            }
        } finally {
            zip.close();
        }
        return sizes;
    }

    /** Суммарный размер распакованных classfile — справочная величина. */
    public static long totalClassBytes(Path jar) throws IOException {
        long total = 0;
        ZipFile zip = new ZipFile(jar.toFile());
        try {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String path = entry.getName();
                if (path.endsWith(".class")
                        && !path.endsWith("module-info.class")
                        && !path.startsWith("META-INF/versions/")
                        && entry.getSize() >= 0) {
                    total += entry.getSize();
                }
            }
        } finally {
            zip.close();
        }
        return total;
    }
}
