package loader;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** Разбор MANIFEST.MF: зависимости, multi-release, подпись и sealed-пакеты. */
public final class ModuleManifest {
    private final boolean multiRelease;
    private final boolean signed;
    private final int runtimeVersion;
    private final boolean sealedGlobal;
    private final Map<String, Boolean> sealedByPackage;
    private final List<String> classPath;

    private ModuleManifest(boolean multiRelease, boolean signed, int runtimeVersion,
                           boolean sealedGlobal, Map<String, Boolean> sealedByPackage,
                           List<String> classPath) {
        this.multiRelease = multiRelease;
        this.signed = signed;
        this.runtimeVersion = runtimeVersion;
        this.sealedGlobal = sealedGlobal;
        this.sealedByPackage = sealedByPackage;
        this.classPath = classPath;
    }

    public static ModuleManifest read(JarFile jar) throws IOException {
        Manifest manifest = jar.getManifest();
        Attributes main = manifest == null ? null : manifest.getMainAttributes();

        boolean multiRelease = flag(main == null ? null : main.getValue("Multi-Release"));
        boolean signed = false;
        Map<String, Boolean> sealed = new HashMap<String, Boolean>();

        Enumeration<JarEntry> entries = jar.entries();
        while (entries.hasMoreElements()) {
            JarEntry entry = entries.nextElement();
            String path = entry.getName();
            String upper = path.toUpperCase(Locale.US);
            if (path.startsWith("META-INF/")
                    && (upper.endsWith(".SF") || upper.endsWith(".RSA")
                    || upper.endsWith(".DSA") || upper.endsWith(".EC")
                    || upper.startsWith("META-INF/SIG-"))) {
                signed = true;
            }
        }

        boolean sealedGlobal = false;
        if (manifest != null) {
            for (Map.Entry<String, Attributes> item : manifest.getEntries().entrySet()) {
                String name = item.getKey();
                Attributes attrs = item.getValue();
                String sealedValue = attrs.getValue(Attributes.Name.SEALED);
                if (sealedValue != null && name.endsWith("/")) {
                    sealed.put(toPackageName(name), flag(sealedValue));
                }
            }
            if (main != null) {
                sealedGlobal = flag(main.getValue(Attributes.Name.SEALED));
                String spec = main.getValue(Attributes.Name.SPECIFICATION_TITLE);
                if (spec != null) {
                    // Спецификация нужна только как признак формального пакета.
                    sealed.putIfAbsent("", Boolean.valueOf(false));
                }
            }
        }

        List<String> classPath = new ArrayList<String>();
        String rawClassPath = main == null ? null : main.getValue(Attributes.Name.CLASS_PATH);
        if (rawClassPath != null) {
            String[] parts = rawClassPath.trim().split("\\s+");
            Collections.addAll(classPath, parts);
        }

        return new ModuleManifest(multiRelease, signed, detectRuntimeVersion(),
                sealedGlobal, sealed, classPath);
    }

    public boolean isMultiRelease() {
        return multiRelease;
    }

    public boolean isSigned() {
        return signed;
    }

    public int runtimeVersion() {
        return runtimeVersion;
    }

    public boolean isSealed(String packageName) {
        Boolean local = sealedByPackage.get(packageName);
        return local == null ? sealedGlobal : local.booleanValue();
    }

    public List<String> classPath() {
        return Collections.unmodifiableList(classPath);
    }

    public boolean hasSealingRules() {
        return sealedGlobal || !sealedByPackage.isEmpty();
    }

    private static boolean flag(String value) {
        return value != null && "true".equalsIgnoreCase(value.trim());
    }

    private static String toPackageName(String entryName) {
        String result = entryName;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result.replace('/', '.');
    }

    private static int detectRuntimeVersion() {
        String value = System.getProperty("java.specification.version", "8");
        String[] parts = value.split("\\.");
        try {
            if (parts.length > 0 && "1".equals(parts[0]) && parts.length > 1) {
                return Integer.parseInt(parts[1]);
            }
            return Integer.parseInt(parts[0]);
        } catch (NumberFormatException e) {
            return 8;
        }
    }
}
