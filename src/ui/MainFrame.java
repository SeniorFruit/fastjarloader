package ui;

import bench.BenchmarkRunner;
import loader.EquivalenceCheck;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Окно приложения: выбор jar, замеры, отчёт по классам и проверка эквивалентности. */
public final class MainFrame extends JFrame {
    private static final long serialVersionUID = 1L;
    private static final int RUNS = 30;
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private final JTextField jarField = new JTextField("test-module\\generated.jar", 36);
    private final JTextField depsField = new JTextField("зависимостей нет", 16);
    private final JButton chooseButton = new JButton("Выбрать jar");
    private final JButton depsButton = new JButton("Зависимости…");
    private final JButton runButton = new JButton("Запустить замеры");
    private final JButton checkButton = new JButton("Проверить эквивалентность");
    private final JLabel status = new JLabel("Выберите jar и нажмите «Запустить замеры»");

    private final MetricsTableModel metricsModel = new MetricsTableModel();
    private final JTable metricsTable = new JTable(metricsModel);
    private final RunChart chart = new RunChart();

    private final LoadReportTableModel reportModel = new LoadReportTableModel();
    private final JTable reportTable = new JTable(reportModel);
    private final JComboBox<String> reportMode =
            new JComboBox<String>(new String[] { "fast", "fast-par", "standard" });
    private final JButton refreshReportButton = new JButton("Обновить отчёт");

    private final JTextArea eventsArea = new JTextArea();
    private final JTextArea checkArea = new JTextArea();
    private final List<Path> dependencies = new ArrayList<Path>();
    private final Path resultsDir = Paths.get("results");

    public MainFrame() {
        super("Быстрая загрузка загружаемого модуля Java");
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // Стандартный L&F тоже подходит.
        }

        jarField.setEditable(false);
        depsField.setEditable(false);

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        controls.add(new JLabel("Jar:"));
        controls.add(jarField);
        controls.add(chooseButton);
        controls.add(depsButton);
        controls.add(depsField);
        controls.add(runButton);
        controls.add(checkButton);

        metricsTable.setPreferredScrollableViewportSize(new Dimension(760, 200));
        metricsTable.setFillsViewportHeight(true);
        metricsTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] widths = { 210, 110, 110, 110, 100 };
        for (int i = 0; i < widths.length; i++) {
            metricsTable.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        }

        JSplitPane comparison = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(metricsTable), chart);
        comparison.setResizeWeight(0.45);
        JPanel comparisonPanel = new JPanel(new BorderLayout(6, 6));
        comparisonPanel.add(controls, BorderLayout.NORTH);
        comparisonPanel.add(comparison, BorderLayout.CENTER);

        JPanel reportControls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        reportControls.add(new JLabel("Режим:"));
        reportControls.add(reportMode);
        reportControls.add(refreshReportButton);
        reportControls.add(new JLabel("  Для fast/fast-par видны INDEX/PARENT/байты/время; для standard внутренние этапы URLClassLoader недоступны (н/д)."));
        reportTable.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        int[] reportWidths = { 90, 230, 140, 90, 100, 100, 170 };
        for (int i = 0; i < reportWidths.length; i++) {
            reportTable.getColumnModel().getColumn(i).setPreferredWidth(reportWidths[i]);
        }
        JPanel reportPanel = new JPanel(new BorderLayout(6, 6));
        reportPanel.add(reportControls, BorderLayout.NORTH);
        reportPanel.add(new JScrollPane(reportTable), BorderLayout.CENTER);

        configureArea(eventsArea);
        configureArea(checkArea);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Сравнение", comparisonPanel);
        tabs.addTab("Модуль", reportPanel);
        tabs.addTab("Журнал", new JScrollPane(eventsArea));
        tabs.addTab("Проверка", new JScrollPane(checkArea));

        setLayout(new BorderLayout(8, 8));
        add(tabs, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        ((JPanel) getContentPane()).setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        chooseButton.addActionListener(event -> chooseJar());
        depsButton.addActionListener(event -> chooseDependencies());
        runButton.addActionListener(event -> runBenchmark());
        checkButton.addActionListener(event -> runCheckOnly());
        refreshReportButton.addActionListener(event -> reloadReport());
        reportMode.addActionListener(event -> reloadReport());

        refreshViews();
        pack();
        setSize(1000, 760);
        setLocationRelativeTo(null);
    }

    private void chooseJar() {
        JFileChooser chooser = new JFileChooser(".");
        chooser.setFileFilter(new FileNameExtensionFilter("Jar-архивы (*.jar)", "jar"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            jarField.setText(chooser.getSelectedFile().getAbsolutePath());
            status.setText("Выбран: " + chooser.getSelectedFile().getName());
        }
    }

    private void chooseDependencies() {
        JFileChooser chooser = new JFileChooser(".");
        chooser.setMultiSelectionEnabled(true);
        chooser.setFileFilter(new FileNameExtensionFilter("Jar-архивы (*.jar)", "jar"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        for (java.io.File file : chooser.getSelectedFiles()) {
            Path path = file.toPath();
            boolean exists = false;
            for (Path current : dependencies) {
                if (current.toAbsolutePath().normalize().equals(
                        path.toAbsolutePath().normalize())) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                dependencies.add(path);
            }
        }
        depsField.setText("зависимостей: " + dependencies.size());
        status.setText("Добавлено зависимостей: " + dependencies.size());
    }

    private Path jarPath() {
        String text = jarField.getText().trim();
        if (text.isEmpty()) {
            status.setText("Укажите путь к jar");
            return null;
        }
        Path jar = Paths.get(text);
        if (!Files.isRegularFile(jar)) {
            status.setText("Файл не найден: " + jar);
            return null;
        }
        return jar;
    }

    private void runBenchmark() {
        final Path jar = jarPath();
        if (jar == null) {
            return;
        }
        setBusy(true, "Выполняется " + RUNS + " прогонов каждого режима и проверка...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final Map<String, BenchmarkRunner.Summary> summaries =
                            BenchmarkRunner.run(jar, RUNS, dependencies);
                    final EquivalenceCheck.Result equivalent =
                            EquivalenceCheck.check(jar, dependencies);
                    EquivalenceCheck.save(equivalent, resultsDir.resolve("equivalence.txt"));
                    RunChart.saveImage(resultsDir.resolve("metrics.csv"),
                            resultsDir.resolve("screenshots").resolve("runs-chart.png"));
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            metricsModel.setData(summaries);
                            refreshViews();
                            status.setText("Готово. " + equivalent.summary()
                                    + ". CSV: results\\metrics.csv");
                            setBusy(false, null);
                        }
                    });
                } catch (final Exception e) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            status.setText("Ошибка: " + describe(e));
                            setBusy(false, null);
                        }
                    });
                }
            }
        }, "benchmark-worker").start();
    }

    private void runCheckOnly() {
        final Path jar = jarPath();
        if (jar == null) {
            return;
        }
        setBusy(true, "Проверяется эквивалентность загрузчиков...");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final EquivalenceCheck.Result result = EquivalenceCheck.check(jar, dependencies);
                    EquivalenceCheck.save(result, resultsDir.resolve("equivalence.txt"));
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            refreshViews();
                            status.setText(result.summary());
                            setBusy(false, null);
                        }
                    });
                } catch (final Exception e) {
                    SwingUtilities.invokeLater(new Runnable() {
                        @Override
                        public void run() {
                            status.setText("Ошибка проверки: " + describe(e));
                            setBusy(false, null);
                        }
                    });
                }
            }
        }, "equivalence-worker").start();
    }

    private void setBusy(boolean busy, String message) {
        runButton.setEnabled(!busy);
        checkButton.setEnabled(!busy);
        chooseButton.setEnabled(!busy);
        depsButton.setEnabled(!busy);
        refreshReportButton.setEnabled(!busy);
        if (message != null) {
            status.setText(message);
        }
    }

    private void refreshViews() {
        chart.reload(resultsDir.resolve("metrics.csv"));
        reloadReport();
        eventsArea.setText(readText(resultsDir.resolve("events.log")));
        checkArea.setText(readText(resultsDir.resolve("equivalence.txt")));
    }

    private void reloadReport() {
        try {
            reportModel.reload(resultsDir.resolve("load-report.csv"),
                    String.valueOf(reportMode.getSelectedItem()));
        } catch (Exception e) {
            status.setText("Не удалось прочитать load-report.csv: " + describe(e));
        }
    }

    private static void configureArea(JTextArea area) {
        area.setEditable(false);
        area.setLineWrap(false);
        area.setFont(new java.awt.Font("Monospaced", java.awt.Font.PLAIN, 12));
    }

    private static String readText(Path file) {
        if (!Files.isRegularFile(file)) {
            return "Файл ещё не создан: " + file;
        }
        try {
            return new String(Files.readAllBytes(file), UTF8);
        } catch (Exception e) {
            return "Не удалось прочитать " + file + ": " + describe(e);
        }
    }

    private static String describe(Exception e) {
        String message = e.getMessage();
        return e.getClass().getSimpleName() + (message == null ? "" : ": " + message);
    }

    public static void main(String[] args) {
        if (args.length > 0 && "--auto".equals(args[0])) {
            try {
                Path jar = Paths.get(args.length > 1 ? args[1] : "test-module\\generated.jar");
                Map<String, BenchmarkRunner.Summary> summaries = BenchmarkRunner.run(jar, 5);
                MetricsTableModel autoModel = new MetricsTableModel();
                autoModel.setData(summaries);
                System.out.println("AUTO_OK rows=" + autoModel.getRowCount()
                        + " standard=" + autoModel.getValueAt(0, 1)
                        + " ours=" + autoModel.getValueAt(0, 2)
                        + " fastPar=" + autoModel.getValueAt(0, 3)
                        + " gain=" + autoModel.getValueAt(0, 4));
            } catch (Exception e) {
                System.out.println("AUTO_FAILED " + describe(e));
            }
            return;
        }
        if (args.length > 0 && "--smoke-bench".equals(args[0])) {
            try {
                Map<String, BenchmarkRunner.Summary> summaries =
                        BenchmarkRunner.run(Paths.get("test-module\\generated.jar"), 3);
                System.out.println("SMOKE_BENCH_OK modes=" + summaries.keySet());
            } catch (Exception e) {
                System.out.println("SMOKE_BENCH_FAILED " + describe(e));
            }
            return;
        }
        if (args.length > 0 && "--check".equals(args[0])) {
            try {
                Path jar = Paths.get(args.length > 1 ? args[1] : "test-module\\generated.jar");
                EquivalenceCheck.Result result = EquivalenceCheck.check(jar,
                        java.util.Collections.<Path>emptyList());
                EquivalenceCheck.save(result, Paths.get("results", "equivalence.txt"));
                System.out.println(result.summary());
            } catch (Exception e) {
                System.out.println("CHECK_FAILED " + describe(e));
            }
            return;
        }
        if (args.length > 0 && "--smoke".equals(args[0])) {
            MainFrame frame = new MainFrame();
            frame.pack();
            frame.dispose();
            System.out.println("SMOKE_OK");
            return;
        }
        SwingUtilities.invokeLater(new Runnable() {
            @Override
            public void run() {
                new MainFrame().setVisible(true);
            }
        });
    }
}
