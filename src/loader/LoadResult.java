package loader;

/** Результат загрузки: классы для blackhole, метрики и подробный отчёт. */
public final class LoadResult {
    public final Class<?>[] classes;
    public final LoadMetrics metrics;
    public final LoadReport report;

    public LoadResult(Class<?>[] classes, LoadMetrics metrics) {
        this(classes, metrics, null);
    }

    public LoadResult(Class<?>[] classes, LoadMetrics metrics, LoadReport report) {
        this.classes = classes;
        this.metrics = metrics;
        this.report = report;
    }
}
