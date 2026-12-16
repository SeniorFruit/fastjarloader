package ui;

import bench.BenchmarkRunner;

import javax.swing.table.AbstractTableModel;
import java.util.Locale;
import java.util.Map;

/** Таблица результатов: Стандарт / Наш (fast) / fast-par / Выигрыш. */
public final class MetricsTableModel extends AbstractTableModel {
    private static final String[] COLUMNS = { "Метрика", "Стандарт", "Наш", "fast-par", "Выигрыш" };

    private Object[][] data = new Object[0][COLUMNS.length];

    public void setData(Map<String, BenchmarkRunner.Summary> summaries) {
        BenchmarkRunner.Summary standard = summaries.get("standard");
        BenchmarkRunner.Summary fast = summaries.get("fast");
        BenchmarkRunner.Summary fastPar = summaries.get("fast-par");

        if (standard == null || fast == null) {
            data = new Object[0][COLUMNS.length];
            fireTableDataChanged();
            return;
        }

        String fastParMedian = fastPar == null ? "—" : format(fastPar.medianMs);
        data = new Object[][] {
                metric("Медиана времени, мс", standard.medianMs, fast.medianMs,
                        fastPar == null ? 0 : fastPar.medianMs),
                metric("P95 времени, мс", standard.p95Ms, fast.p95Ms,
                        fastPar == null ? 0 : fastPar.p95Ms),
                metric("Среднее время, мс", standard.meanMs, fast.meanMs,
                        fastPar == null ? 0 : fastPar.meanMs),
                new Object[] { "Медиана с потоками, мс", format(standard.medianMs),
                        format(fast.medianMs), fastParMedian,
                        fastPar == null ? "—" : gain(standard.medianMs, fastPar.medianMs) },
                plain("Построение индекса, мс", format(standard.indexMs), format(fast.indexMs),
                        fastPar == null ? "—" : format(fastPar.indexMs)),
                plain("Fallback, классов", (int) standard.fallbacks, (int) fast.fallbacks,
                        fastPar == null ? "—" : (int) fastPar.fallbacks),
                plain("Новых классов в prefetch", (int) standard.prefetchedClasses,
                        (int) fast.prefetchedClasses,
                        fastPar == null ? "—" : (int) fastPar.prefetchedClasses),
                plain("Источник индекса", "—", fast.indexSource,
                        fastPar == null ? "—" : fastPar.indexSource),
                plain("Прогонов", standard.runs, fast.runs,
                        fastPar == null ? "—" : fastPar.runs)
        };
        fireTableDataChanged();
    }

    @Override
    public int getRowCount() {
        return data.length;
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS[column];
    }

    @Override
    public Class<?> getColumnClass(int columnIndex) {
        return String.class;
    }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
        return data[rowIndex][columnIndex];
    }

    private static Object[] metric(String label, double standard, double ours, double fastPar) {
        return new Object[] { label, format(standard), format(ours), format(fastPar),
                gain(standard, ours) };
    }

    private static Object[] plain(String label, Object standard, Object ours, Object fastPar) {
        return new Object[] { label, standard, ours, fastPar, "—" };
    }

    private static String format(double value) {
        return String.format(Locale.US, "%.4f", value);
    }

    private static String gain(double standard, double ours) {
        if (ours <= 0) {
            return "—";
        }
        return String.format(Locale.US, "%.2fx", standard / ours);
    }
}
