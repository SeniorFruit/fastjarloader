package ui;

import javax.imageio.ImageIO;
import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** График всех прогонов из results\metrics.csv. */
public final class RunChart extends JPanel {
    private static final long serialVersionUID = 1L;

    private static final String[] MODES = { "standard", "fast", "fast-par" };
    private static final Color[] COLORS = {
            new Color(200, 70, 70), new Color(40, 100, 200), new Color(40, 150, 100)
    };

    private List<Series> series = new ArrayList<Series>();

    public RunChart() {
        setBackground(Color.WHITE);
        setPreferredSize(new java.awt.Dimension(760, 240));
    }

    public void reload(Path csv) {
        series = parse(csv);
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        draw((Graphics2D) g, getWidth(), getHeight(), series);
    }

    /** Сохраняет тот же график в PNG — удобно для отчёта и самопроверки. */
    public static void saveImage(Path csv, Path png) throws IOException {
        Path parent = png.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        int width = 900;
        int height = 340;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            draw(g, width, height, parse(csv));
        } finally {
            g.dispose();
        }
        ImageIO.write(image, "png", png.toFile());
    }

    private static List<Series> parse(Path csv) {
        List<Series> result = new ArrayList<Series>();
        for (int i = 0; i < MODES.length; i++) {
            result.add(new Series(MODES[i], COLORS[i]));
        }
        if (csv == null || !Files.isRegularFile(csv)) {
            return result;
        }
        try {
            for (String line : Files.readAllLines(csv, Charset.forName("UTF-8"))) {
                if (line.trim().isEmpty() || line.startsWith("mode,")) {
                    continue;
                }
                String[] parts = line.split(",", -1);
                if (parts.length < 4) {
                    continue;
                }
                int modeIndex = Arrays.asList(MODES).indexOf(parts[0]);
                if (modeIndex < 0) {
                    continue;
                }
                try {
                    int run = Integer.parseInt(parts[2].trim());
                    double value = Double.parseDouble(parts[3].trim());
                    if (run > 0 && Double.isFinite(value)) {
                        result.get(modeIndex).points.add(new int[] { run, run });
                        result.get(modeIndex).values.add(value);
                    }
                } catch (NumberFormatException e) {
                    // Битая строка CSV не должна ломать окно.
                }
            }
        } catch (IOException e) {
            // График не критичен: покажем пустые оси.
        }
        return result;
    }

    private static void draw(Graphics2D g, int width, int height, List<Series> series) {
        int left = 56;
        int right = 16;
        int top = 52;
        int bottom = 36;
        int plotW = Math.max(10, width - left - right);
        int plotH = Math.max(10, height - top - bottom);

        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);

        double maxY = 1.0;
        int maxRun = 1;
        for (Series s : series) {
            for (int i = 0; i < s.values.size(); i++) {
                maxY = Math.max(maxY, s.values.get(i));
                maxRun = Math.max(maxRun, s.points.get(i)[0]);
            }
        }
        maxY *= 1.10;

        g.setColor(new Color(40, 50, 65));
        g.setFont(new Font("Dialog", Font.BOLD, 12));
        g.drawString("Время загрузки пачки классов, мс", left, 18);
        drawLegend(g, left, 36, series, width);

        g.setColor(new Color(220, 226, 234));
        g.drawRect(left, top, plotW, plotH);
        g.setFont(new Font("Dialog", Font.PLAIN, 10));
        for (int i = 0; i <= 4; i++) {
            int y = top + plotH - (int) Math.round(i * plotH / 4.0);
            if (i > 0 && i < 4) {
                g.drawLine(left, y, left + plotW, y);
            }
            String label = String.format(Locale.US, "%.1f", maxY * i / 4.0);
            g.setColor(new Color(70, 80, 95));
            g.drawString(label, 6, y + 4);
            g.setColor(new Color(220, 226, 234));
        }

        g.setStroke(new BasicStroke(2f));
        for (Series s : series) {
            g.setColor(s.color);
            XY previous = null;
            for (int i = 0; i < s.values.size(); i++) {
                int run = s.points.get(i)[0];
                int x = left + (int) Math.round((run - 1) * plotW / (double) Math.max(1, maxRun - 1));
                int y = top + plotH - (int) Math.round(s.values.get(i) * plotH / maxY);
                if (previous != null) {
                    g.drawLine(previous.x, previous.y, x, y);
                }
                previous = new XY(x, y);
            }
        }

        g.setStroke(new BasicStroke(1f));
        g.setColor(new Color(70, 80, 95));
        g.setFont(new Font("Dialog", Font.PLAIN, 10));
        g.drawString("Прогон 1", left, height - 12);
        g.drawString(String.valueOf(maxRun), left + plotW - 20, height - 12);
    }

    private static void drawLegend(Graphics2D g, int x, int y, List<Series> series, int width) {
        g.setFont(new Font("Dialog", Font.PLAIN, 11));
        int cursor = x;
        for (Series s : series) {
            g.setColor(s.color);
            g.fillRect(cursor, y - 8, 12, 3);
            g.setColor(new Color(40, 50, 65));
            g.drawString(s.name, cursor + 16, y - 3);
            cursor += 16 + s.name.length() * 7 + 14;
            if (cursor > width - 70) {
                break;
            }
        }
    }

    private static final class XY {
        final int x;
        final int y;

        XY(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    private static final class Series {
        final String name;
        final Color color;
        final List<int[]> points = new ArrayList<int[]>();
        final List<Double> values = new ArrayList<Double>();

        Series(String name, Color color) {
            this.name = name;
            this.color = color;
        }
    }
}
