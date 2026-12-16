package loader;

/** Одна строка отчёта: откуда и как был получен конкретный класс. */
public final class ClassRecord {
    public final String name;
    public final String source;
    public final long bytes;
    public final long readNanos;
    public final long defineNanos;
    public final String loader;

    public ClassRecord(String name, String source, long bytes, long readNanos,
                       long defineNanos, String loader) {
        this.name = name;
        this.source = source;
        this.bytes = bytes;
        this.readNanos = readNanos;
        this.defineNanos = defineNanos;
        this.loader = loader;
    }
}
