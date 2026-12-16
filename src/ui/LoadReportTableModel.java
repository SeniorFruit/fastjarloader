package ui;

import javax.swing.table.AbstractTableModel;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Таблица отчёта загрузки: откуда получен каждый класс и сколько это стоило. */
public final class LoadReportTableModel extends AbstractTableModel {
    private static final String[] COLUMNS = {
            "Режим", "Класс", "Источник", "Байты", "Чтение, мс", "Define, мс", "Загрузчик"
    };

    private final List<String[]> rows = new ArrayList<String[]>();

    public void reload(Path file, String mode) throws IOException {
        rows.clear();
        if (file == null || !Files.isRegularFile(file)) {
            fireTableDataChanged();
            return;
        }
        for (String line : Files.readAllLines(file, Charset.forName("UTF-8"))) {
            if (line.trim().isEmpty() || line.startsWith("mode,")) {
                continue;
            }
            String[] parts = line.split(",", -1);
            if (parts.length < 8 || (mode != null && !mode.equals(parts[0]))) {
                continue;
            }
            rows.add(new String[] {
                    parts[0], parts[2], parts[3], parts[4], displayMs(parts[5]),
                    displayMs(parts[6]), parts[7]
            });
        }
        fireTableDataChanged();
    }

    private static String displayMs(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "—";
        }
        String trimmed = value.trim();
        if ("n/a".equalsIgnoreCase(trimmed)) {
            return "н/д";
        }
        return trimmed;
    }

    @Override
    public int getRowCount() {
        return rows.size();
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
        return rows.get(rowIndex)[columnIndex];
    }
}
