package loader;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Эталон: стандартный URLClassLoader с классическим parent-first. */
public final class StandardModuleLoader implements ModuleLoader {
    private final URLClassLoader delegate;
    private final long classBytes;

    public StandardModuleLoader(Path jar) throws IOException {
        this(jar, ClassLoader.getSystemClassLoader().getParent());
    }

    public StandardModuleLoader(Path jar, ClassLoader parent) throws IOException {
        this.delegate = new URLClassLoader(new URL[] { jar.toUri().toURL() }, parent);
        this.classBytes = ClassScanner.totalClassBytes(jar);
    }

    @Override
    public String name() {
        return "standard";
    }

    @Override
    public LoadResult load(Path jar, List<String> classNames, boolean initialize) throws Exception {
        LoadMetrics metrics = new LoadMetrics();
        LoadReport report = new LoadReport(name(), "none");
        report.addEvent("URLClassLoader: parent-first, URL в родителе: "
                + delegate.getURLs().length);
        report.addEvent("Per-class read/define недоступны: URLClassLoader скрывает внутренние этапы");
        Map<String, Long> sizes = ClassScanner.classSizes(jar);

        long allocStart = AllocMeter.current();
        long start = System.nanoTime();
        Class<?>[] classes = new Class<?>[classNames.size()];
        for (int i = 0; i < classes.length; i++) {
            String name = classNames.get(i);
            classes[i] = Class.forName(name, initialize, delegate);
            Long size = sizes.get(name);
            report.addClass(new ClassRecord(name, "URLClassLoader",
                    size == null ? 0L : size.longValue(), -1L, -1L,
                    "URLClassLoader"));
        }
        metrics.totalNanos = System.nanoTime() - start;
        metrics.allocatedBytes = Math.max(0, AllocMeter.current() - allocStart);
        metrics.classesLoaded = classes.length;
        metrics.delegatedLookups = classes.length;
        metrics.bytesRead = classBytes;
        report.addEvent("Загружено классов: " + classes.length);

        return new LoadResult(classes, metrics, report);
    }

    @Override
    public void close() throws IOException {
        delegate.close();
    }

    public URL[] urls() {
        return delegate.getURLs();
    }
}
