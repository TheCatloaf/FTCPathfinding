package com.claguerobotics.display;

import com.claguerobotics.pathfind.BioBuzzZones;
import com.claguerobotics.pathfind.Graph;
import com.claguerobotics.pathfind.geometry.Field;

import javax.swing.BorderFactory;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.geom.AffineTransform;

/**
 * Standalone AWT/Swing window showing a {@link Field}: no-go zones in red,
 * stay-in zones in dashed green, a footprint preview under the mouse wheel,
 * and click-to-place path segments checked against the field legality rules.
 *
 * Run with: mvn -q compile exec:java -Dexec.mainClass=com.claguerobotics.pathfind.display.FieldViewer
 */
public final class FieldViewer {

    public static void main(String[] args) {
        Graph graph = new Graph(BioBuzzZones.FIELD, 250);
        graph.generate(500, 3657,3657);
        show(BioBuzzZones.FIELD, graph);
    }

    /**
     * Opens the field viewer and overlays the supplied graph without modifying it.
     */
    public static void show(Field field, Graph graph) {
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("Field viewer");
            frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);

            FieldPanel panel = new FieldPanel(field);
            panel.setGraph(graph);
            JLabel status = new JLabel(panel.getLastStatus(), SwingConstants.CENTER);
            status.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
            status.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
            panel.addStatusListener(evt -> status.setText((String) evt.getNewValue()));

            JPanel root = new JPanel(new BorderLayout());
            root.add(panel, BorderLayout.CENTER);
            root.add(status, BorderLayout.SOUTH);
            frame.setContentPane(root);
            frame.setSize(sizeForWindow());
            frame.setLocation(windowPosition());
            frame.setVisible(true);
        });
    }

    /**
     * ~70% of the screen. Toolkit reports physical pixels while frame sizes are
     * logical, so divide by the HiDPI default transform.
     */
    private static java.awt.Point windowPosition() {
        GraphicsConfiguration gc = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getDefaultScreenDevice().getDefaultConfiguration();
        AffineTransform scale = gc.getDefaultTransform();
        double sx = Math.max(1.0, scale.getScaleX());
        double sy = Math.max(1.0, scale.getScaleY());
        int logicalW = (int) (Toolkit.getDefaultToolkit().getScreenSize().width / sx);
        int logicalH = (int) (Toolkit.getDefaultToolkit().getScreenSize().height / sy);
        Dimension size = sizeForWindow();
        return new java.awt.Point(Math.max(0, (logicalW - size.width) / 2),
                Math.max(0, (logicalH - size.height) / 2));
    }

    private static Dimension sizeForWindow() {
        GraphicsConfiguration gc = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getDefaultScreenDevice().getDefaultConfiguration();
        AffineTransform scale = gc.getDefaultTransform();
        double logicalScale = Math.max(1.0, scale.getScaleX());
        int logicalW = (int) (Toolkit.getDefaultToolkit().getScreenSize().width / logicalScale);
        int logicalH = (int) (Toolkit.getDefaultToolkit().getScreenSize().height
                / Math.max(1.0, scale.getScaleY()));
        return new Dimension((int) (logicalW * 0.7), (int) (logicalH * 0.7));
    }
}
