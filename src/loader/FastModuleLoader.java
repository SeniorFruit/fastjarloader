package loader;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.LongAdder;

/**
 * Свой загрузчик: индекс вместо обхода classpath, кэш байткода, child-first
 * только для своего jar, опциональный sequential prefetch и parallel define.
 */
public final class FastModuleLoader extends ClassLoader implements ModuleLoader {
    static {
        registerAsParallelCapable();
    }

    private final JarIndex index;
    private final String prefix;
    private final boolean parallel;
    private final boolean prefetchEnabled;
    private final int threads;
    private final int prefetchThreshold;
    private final long prefetchLimitBytes;

    private final LongAdder readNanos = new LongAdder();
    private final LongAdder defineNanos = new LongAdder();
    private final LongAdder hits = new LongAdder();
    private final LongAdder misses = new LongAdder();
    private final LongAdder delegated = new LongAdder();
    private final LongAdder fallbacks = new LongAdder();
    private final ConcurrentMap<String, ClassRecord> records =
            new ConcurrentHashMap<String, ClassRecord>();

    public FastModuleLoader(ClassLoader parent, JarIndex index, String prefix, boolean parallel) {
        this(parent, index, prefix, parallel,
                !"false".equalsIgnoreCase(System.getProperty("fastloader.prefetch", "true")));
    }

    public FastModuleLoader(ClassLoader parent, JarIndex index, String prefix, boolean parallel,
                            boolean prefetchEnabled) {
        super(parent);
        this.index = index;
        this.prefix = prefix;
        this.parallel = parallel;
        this.prefetchEnabled = prefetchEnabled;
        this.threads = Math.max(1, Integer.getInteger("fastloader.threads", 2));
        this.prefetchThreshold = Math.max(1, Integer.getInteger("fastloader.prefetch.threshold", 32));
        this.prefetchLimitBytes = Math.max(0L,
                Long.getLong("fastloader.prefetch.limitMb", 256L) * 1024L * 1024L);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        if (index.has(name)) {
            // Для классов JDK сохраняем parent-first эталона: если такой класс уже
            // есть у платформенного родителя, defining собственной копии изменил бы
            // семантику загрузки.
            if (isPlatformName(name)) {
                try {
                    Class<?> fromParent = Class.forName(name, false, getParent());
                    delegated.increment();
                    records.put(name, new ClassRecord(name, "PARENT", 0, 0, 0,
                            "FastModuleLoader"));
                    return fromParent;
                } catch (ClassNotFoundException ignored) {
                    // Родитель не знает класс — defining из нашего индекса.
                }
            }
            synchronized (getClassLoadingLock(name)) {
                hits.increment();
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    records.put(name, new ClassRecord(name, "INDEX-CACHED", 0, 0, 0,
                            "FastModuleLoader"));
                } else {
                    loaded = findClass(name);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }
        if (name.startsWith(prefix)) {
            misses.increment();
        }
        delegated.increment();
        records.put(name, new ClassRecord(name, "PARENT", 0, 0, 0, "FastModuleLoader"));
        return super.loadClass(name, resolve);
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        long startRead = System.nanoTime();
        byte[] bytes;
        try {
            bytes = index.bytes(name);
        } catch (Exception e) {
            fallbacks.increment();
            throw new ClassNotFoundException(name, e);
        }
        long startDefine = System.nanoTime();

        definePackageIfNeeded(name);
        Class<?> result = defineClass(name, bytes, 0, bytes.length);
        long done = System.nanoTime();

        long read = Math.max(0, startDefine - startRead);
        long define = Math.max(0, done - startDefine);
        readNanos.add(read);
        defineNanos.add(define);
        records.put(name, new ClassRecord(name, "INDEX", bytes.length, read, define,
                "FastModuleLoader"));
        return result;
    }

    @Override
    public String name() {
        return parallel ? "fast-par" : "fast";
    }

    @Override
    public URL getResource(String name) {
        URL own = findResource(name);
        return own != null ? own : (getParent() == null ? null : getParent().getResource(name));
    }

    @Override
    public URL findResource(String name) {
        if (!index.hasResource(name)) {
            return null;
        }
        try {
            return new URL("jar:" + index.jar().toUri().toURL() + "!/" + name);
        } catch (MalformedURLException e) {
            return null;
        }
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        List<URL> urls = new ArrayList<URL>();
        URL own = findResource(name);
        if (own != null) {
            urls.add(own);
        }
        if (getParent() != null) {
            Enumeration<URL> parentUrls = getParent().getResources(name);
            while (parentUrls.hasMoreElements()) {
                URL url = parentUrls.nextElement();
                if (!urls.contains(url)) {
                    urls.add(url);
                }
            }
        }
        return Collections.enumeration(urls);
    }

    @Override
    public Enumeration<URL> findResources(String name) throws IOException {
        URL own = findResource(name);
        return Collections.enumeration(own == null ? Collections.<URL>emptyList()
                : Collections.singletonList(own));
    }

    @Override
    public LoadResult load(Path jar, List<String> classNames, boolean initialize) throws Exception {
        if (index.isSigned()) {
            fallbacks.increment();
            throw new UnsupportedJarException("Подписанный jar требует стандартной проверки подписей");
        }

        resetCounters();
        long bytesAtStart = index.bytesRead();
        LoadMetrics metrics = new LoadMetrics();
        LoadReport report = new LoadReport(name(), index.cacheStatus());
        report.addEvent("Индекс: " + index.size() + " классов, " + index.resourceCount()
                + " ресурсов, источник=" + index.cacheStatus());
        if (index.isMultiRelease()) {
            report.addEvent("Multi-release: активная версия " + index.runtimeVersion());
        }
        if (!index.classPath().isEmpty()) {
            report.addEvent("Class-Path из manifest: " + index.classPath());
        }

        long totalBytes = ClassScanner.totalClassBytes(jar);
        boolean doPrefetch = prefetchEnabled
                && classNames.size() >= prefetchThreshold
                && totalBytes <= prefetchLimitBytes;
        if (!prefetchEnabled) {
            report.addEvent("Prefetch выключен (-Dfastloader.prefetch=false)");
        } else if (!doPrefetch) {
            report.addEvent("Prefetch пропущен: классов=" + classNames.size()
                    + " порог=" + prefetchThreshold + " байт=" + totalBytes);
        }

        long allocStart = AllocMeter.current();
        long start = System.nanoTime();
        long prefetchNanos = 0;
        int prefetched = 0;
        if (doPrefetch) {
            long p0 = System.nanoTime();
            prefetched = index.prefetch(classNames);
            prefetchNanos = System.nanoTime() - p0;
            report.addEvent("Sequential prefetch: " + prefetched + " классов за "
                    + String.format(Locale.US, "%.4f мс", prefetchNanos / 1_000_000.0));
        }

        Class<?>[] classes = new Class<?>[classNames.size()];
        if (parallel) {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Future<Class<?>>> futures = new ArrayList<Future<Class<?>>>();
                for (final String className : classNames) {
                    futures.add(pool.submit(new Callable<Class<?>>() {
                        @Override
                        public Class<?> call() throws Exception {
                            return Class.forName(className, initialize, FastModuleLoader.this);
                        }
                    }));
                }
                for (int i = 0; i < futures.size(); i++) {
                    classes[i] = futures.get(i).get();
                }
            } finally {
                pool.shutdown();
            }
        } else {
            for (int i = 0; i < classes.length; i++) {
                classes[i] = Class.forName(classNames.get(i), initialize, this);
            }
        }

        metrics.totalNanos = System.nanoTime() - start;
        metrics.allocatedBytes = Math.max(0, AllocMeter.current() - allocStart);
        metrics.readNanos = readNanos.sum() + prefetchNanos;
        metrics.prefetchNanos = prefetchNanos;
        metrics.prefetchBytes = prefetched;
        metrics.defineNanos = defineNanos.sum();
        metrics.cacheHits = (int) hits.sum();
        metrics.cacheMisses = (int) misses.sum();
        metrics.delegatedLookups = (int) delegated.sum();
        metrics.fallbacks = (int) fallbacks.sum();
        metrics.classesLoaded = classes.length;
        // В CSV указываем полный объём байткода пачки (как и у эталона),
        // а число реально прочитанных за этот прогон байт храним отдельно.
        metrics.bytesRead = Math.max(totalBytes, index.bytesRead() - bytesAtStart);
        report.addEvent("Загружено классов: " + classes.length
                + ", из индекса: " + metrics.cacheHits
                + ", от родителя: " + metrics.delegatedLookups);
        if (!AllocMeter.supported()) {
            report.addEvent("ThreadMXBean недоступен: allocated_bytes = 0");
        } else if (parallel) {
            report.addEvent("allocated_bytes измерен для потока UI: работа потоков пула не учтена");
        }
        for (ClassRecord record : records.values()) {
            report.addClass(record);
        }
        return new LoadResult(classes, metrics, report);
    }

    @Override
    public void close() {
        // Индекс живёт дольше одного загрузчика и закрывается в Worker.
    }

    private static boolean isPlatformName(String name) {
        return name.startsWith("java.") || name.startsWith("javax.")
                || name.startsWith("jdk.") || name.startsWith("sun.")
                || name.startsWith("com.sun.");
    }

    private void resetCounters() {
        readNanos.reset();
        defineNanos.reset();
        hits.reset();
        misses.reset();
        delegated.reset();
        fallbacks.reset();
        records.clear();
    }

    private void definePackageIfNeeded(String className) {
        int dot = className.lastIndexOf('.');
        if (dot < 0) {
            return;
        }
        final String packageName = className.substring(0, dot);
        synchronized (("package:" + packageName).intern()) {
            if (getPackage(packageName) == null) {
                URL sealBase = null;
                if (index.isSealed(packageName)) {
                    try {
                        sealBase = index.jar().toUri().toURL();
                    } catch (MalformedURLException e) {
                        sealBase = null;
                    }
                }
                definePackage(packageName, null, null, null, null, null, null, sealBase);
            }
        }
    }
}
