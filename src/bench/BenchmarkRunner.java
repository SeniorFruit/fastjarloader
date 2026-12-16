package bench;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Запускает Worker для каждого режима и собирает CSV, отчёты и сводку. */
public final class BenchmarkRunner {
    public static final String HEADER = "mode,scenario,run,total_ms,index_ms,read_ms,"
            + "define_ms,resolve_ms,init_ms,classes,bytes,cache_hits,cache_misses,"
            + "delegated,allocated_bytes,fallbacks,prefetch_new,index_source";

    private static final String[] MODES = { "standard", "fast", "fast-par" };

    /** Сводка по режиму: медиана/p95/среднее по total_ms. */
    public static final class Summary {
        public final String mode;
        public final double medianMs;
        public final double p95Ms;
        public final double meanMs;
        public final double indexMs;
        public final double fallbacks;
        public final double prefetchedClasses;
        public final String indexSource;
        public final int runs;

        Summary(String mode, List<Double> values, List<Double> indexes,
                List<Double> fallbacks, List<Double> prefetch, List<String> sources) {
            this.mode = mode;
            this.runs = values.size();
            this.medianMs = median(values);
            this.p95Ms = percentile(values, 0.95);
            this.indexMs = indexes == null || indexes.isEmpty() ? 0 : median(indexes);
            this.fallbacks = fallbacks == null || fallbacks.isEmpty() ? 0 : median(fallbacks);
            this.prefetchedClasses = prefetch == null || prefetch.isEmpty() ? 0 : median(prefetch);
            this.indexSource = sources == null || sources.isEmpty() ? "none" : sources.get(0);
            double sum = 0;
            for (Double value : values) {
                sum += value;
            }
            this.meanMs = sum / values.size();
        }

        private static double median(List<Double> values) {
            List<Double> sorted = new ArrayList<Double>(values);
            Collections.sort(sorted);
            return sorted.get(sorted.size() / 2);
        }

        private static double percentile(List<Double> values, double fraction) {
            List<Double> sorted = new ArrayList<Double>(values);
            Collections.sort(sorted);
            int index = (int) Math.ceil(fraction * sorted.size()) - 1;
            return sorted.get(Math.max(0, index));
        }
    }

    private BenchmarkRunner() {
    }

    public static Map<String, Summary> run(Path jar, int runs) throws Exception {
        return run(jar, runs, Collections.<Path>emptyList());
    }

    public static Map<String, Summary> run(Path jar, int runs, List<Path> deps) throws Exception {
        Path results = Paths.get("results");
        Files.createDirectories(results);
        Path csv = results.resolve("metrics.csv");
        Path report = results.resolve("load-report.csv");
        Path events = results.resolve("events.log");

        List<String> allRows = new ArrayList<String>();
        allRows.add(HEADER);
        List<String> allReportRows = new ArrayList<String>();
        allReportRows.add("mode,run,class,source,bytes,read_ms,define_ms,loader");
        List<String> allEvents = new ArrayList<String>();

        for (String mode : MODES) {
            Path workerOutput = Files.createTempFile("fastloader-" + mode + "-", ".csv");
            Path workerReport = Files.createTempFile("fastloader-report-" + mode + "-", ".csv");
            Path workerEvents = Files.createTempFile("fastloader-events-" + mode + "-", ".txt");
            try {
                runWorker(mode, jar, runs, workerOutput, workerReport, workerEvents, deps);
                for (String line : Files.readAllLines(workerOutput, Charset.forName("UTF-8"))) {
                    if (!line.trim().isEmpty()) {
                        allRows.add(line);
                    }
                }
                List<String> reportLines = Files.readAllLines(workerReport, Charset.forName("UTF-8"));
                if (!reportLines.isEmpty() && reportLines.get(0).startsWith("mode,")) {
                    reportLines.remove(0);
                }
                allReportRows.addAll(reportLines);
                allEvents.addAll(Files.readAllLines(workerEvents, Charset.forName("UTF-8")));
            } finally {
                Files.deleteIfExists(workerOutput);
                Files.deleteIfExists(workerReport);
                Files.deleteIfExists(workerEvents);
            }
        }

        write(csv, allRows);
        write(report, allReportRows);
        write(events, allEvents);

        return readSummaries(csv);
    }

    /** Читает сводку из уже существующего CSV, не запуская замеры заново. */
    public static Map<String, Summary> readSummaries(Path csv) throws IOException {
        Map<String, List<Double>> values = new LinkedHashMap<String, List<Double>>();
        Map<String, List<Double>> indexes = new LinkedHashMap<String, List<Double>>();
        Map<String, List<Double>> fallbacks = new LinkedHashMap<String, List<Double>>();
        Map<String, List<Double>> prefetch = new LinkedHashMap<String, List<Double>>();
        Map<String, List<String>> sources = new LinkedHashMap<String, List<String>>();
        for (String line : Files.readAllLines(csv, Charset.forName("UTF-8"))) {
            if (line.equals(HEADER) || line.trim().isEmpty()) {
                continue;
            }
            String[] parts = line.split(",", -1);
            if (parts.length < 18) {
                continue;
            }
            if (!values.containsKey(parts[0])) {
                values.put(parts[0], new ArrayList<Double>());
                indexes.put(parts[0], new ArrayList<Double>());
                fallbacks.put(parts[0], new ArrayList<Double>());
                prefetch.put(parts[0], new ArrayList<Double>());
                sources.put(parts[0], new ArrayList<String>());
            }
            values.get(parts[0]).add(Double.parseDouble(parts[3]));
            indexes.get(parts[0]).add(Double.parseDouble(parts[4]));
            fallbacks.get(parts[0]).add(Double.parseDouble(parts[15]));
            prefetch.get(parts[0]).add(Double.parseDouble(parts[16]));
            sources.get(parts[0]).add(parts[17]);
        }

        Map<String, Summary> result = new LinkedHashMap<String, Summary>();
        for (String mode : MODES) {
            List<Double> modeValues = values.get(mode);
            if (modeValues != null && !modeValues.isEmpty()) {
                result.put(mode, new Summary(mode, modeValues, indexes.get(mode),
                        fallbacks.get(mode), prefetch.get(mode), sources.get(mode)));
            }
        }
        return result;
    }

    private static void write(Path file, List<String> lines) throws IOException {
        StringBuilder content = new StringBuilder();
        for (String line : lines) {
            content.append(line).append('\n');
        }
        Files.write(file, content.toString().getBytes(Charset.forName("UTF-8")));
    }

    private static String depsArgument(List<Path> deps) {
        List<String> values = new ArrayList<String>();
        if (deps != null) {
            for (Path dep : deps) {
                if (dep != null) {
                    values.add(dep.toString());
                }
            }
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                result.append(';');
            }
            result.append(values.get(i));
        }
        return result.toString();
    }

    private static void runWorker(String mode, Path jar, int runs, Path output, Path report,
                                  Path events, List<Path> deps) throws Exception {
        String javaHome = System.getProperty("java.home");
        String javaExecutable = javaHome + File.separator + "bin" + File.separator + "java.exe";
        List<String> command = new ArrayList<String>();
        command.add(javaExecutable);

        Properties properties = System.getProperties();
        List<String> keys = new ArrayList<String>();
        for (String key : properties.stringPropertyNames()) {
            if (key.startsWith("fastloader.")) {
                keys.add(key);
            }
        }
        Collections.sort(keys);
        for (String key : keys) {
            command.add("-D" + key + "=" + System.getProperty(key));
        }

        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add("bench.Worker");
        command.add(mode);
        command.add(jar.toString());
        command.add(Integer.toString(runs));
        command.add(output.toString());
        command.add(report.toString());
        command.add(events.toString());
        command.add(depsArgument(deps));

        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String log = drain(process.getInputStream());
        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new IOException("Worker failed for mode=" + mode + " code=" + exitCode + "\n" + log);
        }
    }

    private static String drain(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int count;
        while ((count = stream.read(chunk)) != -1) {
            buffer.write(chunk, 0, count);
        }
        return new String(buffer.toByteArray(), Charset.forName("UTF-8"));
    }
}
