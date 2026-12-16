package bench;

import ui.MetricsTableModel;
import ui.RunChart;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/**
 * Генерирует изображения таблицы и сводки из тех же данных, что показывает UI.
 * Используется потому, что сессия сборки неинтерактивная и настоящий скриншот
 * экрана получить нельзя.
 */
public final class TableImage {
    private static final int[] X = { 16, 235, 375, 515, 655 };
    private static final String[] HEADERS = { "Метрика", "Стандарт", "Наш", "fast-par", "Выигрыш" };

    private TableImage() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, BenchmarkRunner.Summary> summaries;
        if (args.length > 0 && "--from-csv".equals(args[0])) {
            summaries = BenchmarkRunner.readSummaries(Paths.get("results", "metrics.csv"));
        } else {
            Path jar = Paths.get(args.length > 0 ? args[0] : "test-module\\generated.jar");
            summaries = BenchmarkRunner.run(jar, 30);
        }

        Path dir = Paths.get("results", "screenshots");
        Files.createDirectories(dir);
        drawTable(summaries, dir.resolve("metrics-table.png"));
        drawSummary(summaries, dir.resolve("summary.png"));
        RunChart.saveImage(java.nio.file.Paths.get("results", "metrics.csv"),
                dir.resolve("runs-chart.png"));
        System.out.println("IMAGES=" + dir.toAbsolutePath());
    }

    private static void drawTable(Map<String, BenchmarkRunner.Summary> summaries, Path file)
            throws Exception {
        MetricsTableModel model = new MetricsTableModel();
        model.setData(summaries);

        int width = 780;
        int height = 60 + model.getRowCount() * 32;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        prepare(g);

        g.setColor(new Color(35, 50, 70));
        g.fillRect(0, 0, width, 42);
        g.setColor(Color.WHITE);
        g.setFont(new Font("Dialog", Font.BOLD, 15));
        for (int c = 0; c < HEADERS.length; c++) {
            g.drawString(HEADERS[c], X[c], 28);
        }

        g.setFont(new Font("Dialog", Font.PLAIN, 14));
        for (int r = 0; r < model.getRowCount(); r++) {
            int y = 70 + r * 32;
            if (r % 2 == 0) {
                g.setColor(new Color(240, 244, 250));
                g.fillRect(0, y - 22, width, 30);
            }
            g.setColor(new Color(30, 40, 55));
            for (int c = 0; c < HEADERS.length; c++) {
                g.drawString(String.valueOf(model.getValueAt(r, c)), X[c], y);
            }
        }
        g.dispose();
        ImageIO.write(image, "png", file.toFile());
    }

    private static void drawSummary(Map<String, BenchmarkRunner.Summary> summaries, Path file)
            throws Exception {
        int width = 780;
        int height = 250;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        prepare(g);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setColor(new Color(35, 50, 70));
        g.setFont(new Font("Dialog", Font.BOLD, 17));
        g.drawString("benchmark summary", 20, 36);
        g.setFont(new Font("Monospaced", Font.PLAIN, 15));
        g.setColor(new Color(25, 35, 50));

        String header = String.format(java.util.Locale.US,
                "%-12s %12s %12s %12s", "mode", "median_ms", "p95_ms", "mean_ms");
        g.drawString(header, 20, 72);
        int y = 100;
        for (BenchmarkRunner.Summary summary : summaries.values()) {
            String line = String.format(java.util.Locale.US, "%-12s %12.4f %12.4f %12.4f",
                    summary.mode, summary.medianMs, summary.p95Ms, summary.meanMs);
            g.drawString(line, 20, y);
            y += 28;
        }
        g.dispose();
        ImageIO.write(image, "png", file.toFile());
    }

    private static void prepare(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 5000, 5000);
    }
}
