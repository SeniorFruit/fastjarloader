package bench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/** Консольная точка входа: генерирует модуль при необходимости и запускает замеры. */
public final class BenchmarkMain {
    private BenchmarkMain() {
    }

    public static void main(String[] args) throws Exception {
        Path jar = Paths.get(args.length > 0 ? args[0] : "test-module\\generated.jar");
        int runs = args.length > 1 ? Integer.parseInt(args[1]) : 30;

        if (!Files.exists(jar)) {
            jar = ModuleGenerator.generate(Paths.get("test-module"), 200);
        }

        System.out.println("Benchmarking jar=" + jar.toAbsolutePath() + " runs=" + runs);
        Map<String, BenchmarkRunner.Summary> summaries = BenchmarkRunner.run(jar, runs);

        System.out.println("mode\tmedian_ms\tp95_ms\tmean_ms\truns");
        for (BenchmarkRunner.Summary summary : summaries.values()) {
            System.out.println(summary.mode + "\t"
                    + String.format(java.util.Locale.US, "%.4f", summary.medianMs) + "\t"
                    + String.format(java.util.Locale.US, "%.4f", summary.p95Ms) + "\t"
                    + String.format(java.util.Locale.US, "%.4f", summary.meanMs) + "\t"
                    + summary.runs);
        }
        System.out.println("CSV=" + Paths.get("results", "metrics.csv").toAbsolutePath());
    }
}
