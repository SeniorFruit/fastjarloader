package bench;

import loader.ClassScanner;
import loader.DependencyResolver;
import loader.FastModuleLoader;
import loader.JarIndex;
import loader.LoadMetrics;
import loader.LoadReport;
import loader.LoadResult;
import loader.StandardModuleLoader;
import loader.UnsupportedJarException;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Один режим замеров в отдельной JVM.
 * Аргументы: mode jar runs out.csv out-report.csv out-events.txt [dep1;dep2;...]
 */
public final class Worker {
    private static volatile Class<?>[] sink;

    private Worker() {
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        Path jar = Paths.get(args[1]);
        int runs = Integer.parseInt(args[2]);
        Path output = Paths.get(args[3]);
        Path reportOutput = Paths.get(args[4]);
        Path eventsOutput = Paths.get(args[5]);
        List<Path> deps = parseDeps(args.length > 6 ? args[6] : "");

        List<String> names = ClassScanner.classNames(jar);
        if (names.isEmpty()) {
            throw new IllegalStateException("No classes found in " + jar);
        }

        java.net.URLClassLoader parent = DependencyResolver.resolve(jar, deps);
        JarIndex index = null;
        long indexNanos = 0;
        String indexSource = "none";
        if (!"standard".equals(mode)) {
            long startIndex = System.nanoTime();
            index = JarIndex.build(jar);
            indexNanos = System.nanoTime() - startIndex;
            indexSource = index.cacheStatus();
        }

        List<String> rows = new ArrayList<String>();
        LoadReport lastReport = null;
        int totalIterations = runs + 3;
        try {
            for (int iteration = 1; iteration <= totalIterations; iteration++) {
                boolean warmup = iteration <= 3;
                LoadResult result = loadOnce(mode, jar, names, index, parent, indexNanos);
                sink = result.classes; // blackhole: JIT не выбрасывает загрузку
                if (!warmup) {
                    String scenario = iteration == 4 ? "cold" : "warm";
                    int run = iteration - 3;
                    rows.add(formatRow(mode, scenario, run, result.metrics, indexNanos,
                            indexSource));
                    lastReport = result.report;
                }
            }
        } finally {
            if (index != null) {
                index.close();
            }
            parent.close();
        }

        writeLines(output, rows);
        writeReport(reportOutput, mode, lastReport);
        writeEvents(eventsOutput, mode, lastReport);
        System.out.println("WORKER_DONE mode=" + mode + " rows=" + rows.size()
                + " index=" + indexSource);
    }

    private static LoadResult loadOnce(String mode, Path jar, List<String> names, JarIndex index,
                                       ClassLoader parent, long indexNanos) throws Exception {
        if ("standard".equals(mode)) {
            StandardModuleLoader loader = new StandardModuleLoader(jar, parent);
            try {
                return loader.load(jar, names, false);
            } finally {
                loader.close();
            }
        }

        boolean parallel = "fast-par".equals(mode);
        FastModuleLoader loader = new FastModuleLoader(parent, index, "", parallel);
        try {
            return loader.load(jar, names, false);
        } catch (Throwable t) {
            if (t instanceof VirtualMachineError) {
                throw (VirtualMachineError) t;
            }
            // Любая ошибка быстрого пути — честный откат к эталону.
            StandardModuleLoader fallback = new StandardModuleLoader(jar, parent);
            try {
                LoadResult result = fallback.load(jar, names, false);
                result.metrics.fallbacks = names.size();
                result.metrics.indexNanos = indexNanos;
                LoadReport report = result.report;
                if (report != null) {
                    report.addEvent("FALLBACK: " + describe(t));
                    for (int i = 0; i < report.classes.size(); i++) {
                        report.classes.set(i, new loader.ClassRecord(
                                report.classes.get(i).name, "FALLBACK",
                                report.classes.get(i).bytes, 0, 0, "URLClassLoader"));
                    }
                }
                return result;
            } finally {
                fallback.close();
            }
        }
    }

    private static String describe(Throwable t) {
        if (t instanceof UnsupportedJarException) {
            return t.getMessage();
        }
        String message = t.getMessage();
        return t.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    private static List<Path> parseDeps(String value) {
        List<Path> deps = new ArrayList<Path>();
        if (value == null || value.trim().isEmpty()) {
            return deps;
        }
        String[] parts = value.split(";");
        for (String part : parts) {
            if (!part.trim().isEmpty()) {
                deps.add(Paths.get(part.trim()));
            }
        }
        return deps;
    }

    private static String formatRow(String mode, String scenario, int run,
                                    LoadMetrics m, long indexNanos, String indexSource) {
        StringBuilder row = new StringBuilder();
        row.append(mode).append(',');
        row.append(scenario).append(',');
        row.append(run).append(',');
        row.append(ms(m.totalNanos)).append(',');
        row.append(ms(indexNanos)).append(',');
        row.append(ms(m.readNanos)).append(',');
        row.append(ms(m.defineNanos)).append(',');
        row.append(ms(m.resolveNanos)).append(',');
        row.append(ms(m.initNanos)).append(',');
        row.append(m.classesLoaded).append(',');
        row.append(m.bytesRead).append(',');
        row.append(m.cacheHits).append(',');
        row.append(m.cacheMisses).append(',');
        row.append(m.delegatedLookups).append(',');
        row.append(m.allocatedBytes).append(',');
        row.append(m.fallbacks).append(',');
        row.append(m.prefetchBytes).append(',');
        row.append(indexSource);
        return row.toString();
    }

    private static void writeReport(Path file, String mode, LoadReport report) throws Exception {
        if (report == null || report.classes.isEmpty()) {
            writeLines(file, new ArrayList<String>());
            return;
        }
        List<String> lines = new ArrayList<String>();
        lines.add("mode,run,class,source,bytes,read_ms,define_ms,loader");
        for (loader.ClassRecord record : report.sortedClasses()) {
            lines.add(mode + ",1," + record.name + ',' + record.source + ',' + record.bytes + ','
                    + cellMs(record.readNanos) + ',' + cellMs(record.defineNanos) + ',' + record.loader);
        }
        writeLines(file, lines);
    }

    private static void writeEvents(Path file, String mode, LoadReport report) throws Exception {
        List<String> lines = new ArrayList<String>();
        if (report != null) {
            for (String event : report.events) {
                lines.add("[" + mode + "] " + event);
            }
        }
        writeLines(file, lines);
    }

    private static void writeLines(Path file, List<String> lines) throws Exception {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        StringBuilder content = new StringBuilder();
        for (String line : lines) {
            content.append(line).append('\n');
        }
        Files.write(file, content.toString().getBytes(Charset.forName("UTF-8")));
    }

    private static String ms(long nanos) {
        return String.format(Locale.US, "%.4f", nanos / 1_000_000.0);
    }

    private static String cellMs(long nanos) {
        return nanos < 0 ? "n/a" : ms(nanos);
    }
}
