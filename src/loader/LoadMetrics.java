package loader;

/** Метрики одного замеренного прогона. Все времена в наносекундах. */
public final class LoadMetrics {
    public long totalNanos;
    public long indexNanos;
    public long readNanos;
    public long prefetchNanos;
    public long defineNanos;
    public long resolveNanos;
    public long initNanos;
    public long allocatedBytes;
    public long prefetchBytes;

    public int classesLoaded;
    public long bytesRead;

    public int cacheHits;
    public int cacheMisses;
    public int delegatedLookups;
    public int fallbacks;

    public double totalMs() {
        return totalNanos / 1_000_000.0;
    }

    public double indexMs() {
        return indexNanos / 1_000_000.0;
    }
}
