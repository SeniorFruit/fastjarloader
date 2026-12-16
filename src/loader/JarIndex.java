package loader;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.jar.JarFile;

/**
 * Индекс модуля: имя класса или ресурса -> entry в jar. Умеет выбирать
 * активную версию multi-release classfile и сохранять индекс на диск.
 */
public final class JarIndex implements AutoCloseable {
    private static final String MAGIC = "FLIDX1";
    private static final String CACHE_DIR = "results" + java.io.File.separator + "index-cache";

    private final Path jar;
    private final ZipFile zip;
    private final ModuleManifest manifest;
    private final Map<String, EntryRef> classes = new HashMap<String, EntryRef>();
    private final Map<String, String> resources = new HashMap<String, String>();
    private final Map<String, byte[]> byteCache = new ConcurrentHashMap<String, byte[]>();
    private final Map<String, byte[]> resourceCache = new ConcurrentHashMap<String, byte[]>();
    private long bytesRead;
    private String cacheStatus = "built";

    private JarIndex(Path jar, ZipFile zip, ModuleManifest manifest) {
        this.jar = jar;
        this.zip = zip;
        this.manifest = manifest;
    }

    public static JarIndex build(Path jar) throws IOException {
        return build(jar, !"false".equalsIgnoreCase(System.getProperty("fastloader.cache", "true")));
    }

    public static JarIndex build(Path jar, boolean useDiskCache) throws IOException {
        Meta meta = meta(jar);
        JarFile jf = new JarFile(jar.toFile(), false);
        ModuleManifest manifest;
        try {
            manifest = ModuleManifest.read(jf);
        } finally {
            jf.close();
        }

        ZipFile zip = new ZipFile(jar.toFile());
        JarIndex index = new JarIndex(jar, zip, manifest);
        Path cache = cachePath(jar, meta.crc);
        if (useDiskCache && index.loadCache(cache, meta)) {
            index.cacheStatus = "disk";
        } else {
            index.buildFresh();
            if (useDiskCache) {
                try {
                    index.saveCache(cache, meta);
                } catch (IOException e) {
                    // Индекс на диске — оптимизация, а не требование корректности.
                }
            }
        }
        return index;
    }

    public Path jar() {
        return jar;
    }

    public boolean has(String binaryName) {
        return classes.containsKey(binaryName);
    }

    public int size() {
        return classes.size();
    }

    public int resourceCount() {
        return resources.size();
    }

    public boolean hasResource(String name) {
        return resources.containsKey(name);
    }

    public List<String> resourceNames() {
        List<String> names = new ArrayList<String>(resources.keySet());
        Collections.sort(names);
        return names;
    }

    public boolean isSigned() {
        return manifest.isSigned();
    }

    public boolean isMultiRelease() {
        return manifest.isMultiRelease();
    }

    public int runtimeVersion() {
        return manifest.runtimeVersion();
    }

    public boolean isSealed(String packageName) {
        return manifest.isSealed(packageName);
    }

    public String cacheStatus() {
        return cacheStatus;
    }

    public List<String> classPath() {
        return manifest.classPath();
    }

    /** Sequential prefetch: читаем все запрошенные классы за один проход. */
    public synchronized int prefetch(List<String> names) throws IOException {
        int before = byteCache.size();
        for (String name : names) {
            if (classes.containsKey(name) && !byteCache.containsKey(name)) {
                bytes(name);
            }
        }
        return byteCache.size() - before;
    }

    public byte[] bytes(String binaryName) throws IOException {
        byte[] cached = byteCache.get(binaryName);
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            cached = byteCache.get(binaryName);
            if (cached != null) {
                return cached;
            }
            EntryRef ref = classes.get(binaryName);
            if (ref == null) {
                throw new IOException("No such class entry: " + binaryName);
            }
            byte[] bytes = readEntry(ref.entryName);
            byteCache.put(binaryName, bytes);
            bytesRead += bytes.length;
            return bytes;
        }
    }

    public byte[] resourceBytes(String name) throws IOException {
        byte[] cached = resourceCache.get(name);
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            cached = resourceCache.get(name);
            if (cached != null) {
                return cached;
            }
            String entryName = resources.get(name);
            if (entryName == null) {
                return null;
            }
            byte[] bytes = readEntry(entryName);
            resourceCache.put(name, bytes);
            bytesRead += bytes.length;
            return bytes;
        }
    }

    public synchronized long bytesRead() {
        return bytesRead;
    }

    @Override
    public void close() throws IOException {
        zip.close();
    }

    private byte[] readEntry(String entryName) throws IOException {
        ZipEntry entry = zip.getEntry(entryName);
        if (entry == null) {
            throw new IOException("Entry disappeared from jar: " + entryName);
        }
        long declared = entry.getSize();
        if (declared >= 0 && declared <= Integer.MAX_VALUE) {
            byte[] result = new byte[(int) declared];
            InputStream in = new BufferedInputStream(zip.getInputStream(entry));
            try {
                int offset = 0;
                while (offset < result.length) {
                    int count = in.read(result, offset, result.length - offset);
                    if (count < 0) {
                        break;
                    }
                    offset += count;
                }
                return offset == result.length ? result : Arrays.copyOf(result, offset);
            } finally {
                in.close();
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream in = zip.getInputStream(entry);
        try {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
        } finally {
            in.close();
        }
        return out.toByteArray();
    }

    private void buildFresh() throws IOException {
        Enumeration<? extends ZipEntry> all = zip.entries();
        while (all.hasMoreElements()) {
            ZipEntry entry = all.nextElement();
            String path = entry.getName();
            if (path.endsWith(".class")) {
                if (path.endsWith("module-info.class") || path.startsWith("META-INF/versions/")) {
                    continue;
                }
                String binaryName = toBinaryName(path);
                EntryRef ref = activeEntry(binaryName, path);
                classes.put(binaryName, ref);
            } else {
                resources.put(path, path);
            }
        }
    }

    private EntryRef activeEntry(String binaryName, String basePath) {
        if (manifest.isMultiRelease() && manifest.runtimeVersion() >= 9) {
            for (int version = manifest.runtimeVersion(); version >= 9; version--) {
                String path = "META-INF/versions/" + version + "/" + basePath;
                if (zip.getEntry(path) != null) {
                    return new EntryRef(path, version);
                }
            }
        }
        return new EntryRef(basePath, 8);
    }

    private boolean loadCache(Path cache, Meta meta) {
        if (!Files.isRegularFile(cache)) {
            return false;
        }
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(cache)));
            try {
                if (!MAGIC.equals(in.readUTF())) {
                    return false;
                }
                if (in.readLong() != meta.size || in.readLong() != meta.mtime
                        || in.readLong() != meta.crc || in.readInt() != meta.runtimeVersion) {
                    return false;
                }
                classes.clear();
                resources.clear();
                int classCount = in.readInt();
                for (int i = 0; i < classCount; i++) {
                    classes.put(in.readUTF(), new EntryRef(in.readUTF(), in.readInt()));
                }
                int resourceCount = in.readInt();
                for (int i = 0; i < resourceCount; i++) {
                    resources.put(in.readUTF(), in.readUTF());
                }
                return true;
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return false;
        }
    }

    private void saveCache(Path cache, Meta meta) throws IOException {
        Files.createDirectories(cache.getParent());
        DataOutputStream out = new DataOutputStream(Files.newOutputStream(cache));
        try {
            out.writeUTF(MAGIC);
            out.writeLong(meta.size);
            out.writeLong(meta.mtime);
            out.writeLong(meta.crc);
            out.writeInt(meta.runtimeVersion);
            out.writeInt(classes.size());
            for (Map.Entry<String, EntryRef> item : classes.entrySet()) {
                out.writeUTF(item.getKey());
                out.writeUTF(item.getValue().entryName);
                out.writeInt(item.getValue().version);
            }
            out.writeInt(resources.size());
            for (Map.Entry<String, String> item : resources.entrySet()) {
                out.writeUTF(item.getKey());
                out.writeUTF(item.getValue());
            }
        } finally {
            out.close();
        }
    }

    private static String toBinaryName(String path) {
        return path.substring(0, path.length() - 6).replace('/', '.');
    }

    private static Path cachePath(Path jar, long crc) {
        String name = jar.getFileName().toString().replaceAll("[^A-Za-z0-9._-]", "_");
        return Paths.get(CACHE_DIR, name + "-" + Long.toHexString(crc) + ".idx");
    }

    private static Meta meta(Path jar) throws IOException {
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[16384];
        InputStream in = new BufferedInputStream(Files.newInputStream(jar));
        try {
            int count;
            while ((count = in.read(buffer)) != -1) {
                crc.update(buffer, 0, count);
            }
        } finally {
            in.close();
        }
        return new Meta(Files.size(jar), Files.getLastModifiedTime(jar).toMillis(), crc.getValue(),
                parseRuntimeVersion());
    }

    private static int parseRuntimeVersion() {
        String value = System.getProperty("java.specification.version", "8");
        String[] parts = value.split("\\.");
        try {
            if (parts.length > 1 && "1".equals(parts[0])) {
                return Integer.parseInt(parts[1]);
            }
            return Integer.parseInt(parts[0]);
        } catch (NumberFormatException e) {
            return 8;
        }
    }

    private static final class Meta {
        final long size;
        final long mtime;
        final long crc;
        final int runtimeVersion;

        Meta(long size, long mtime, long crc, int runtimeVersion) {
            this.size = size;
            this.mtime = mtime;
            this.crc = crc;
            this.runtimeVersion = runtimeVersion;
        }
    }

    private static final class EntryRef {
        final String entryName;
        final int version;

        EntryRef(String entryName, int version) {
            this.entryName = entryName;
            this.version = version;
        }
    }
}
