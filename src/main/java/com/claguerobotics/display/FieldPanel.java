package com.claguerobotics.display;

import com.claguerobotics.pathfind.geometry.Box;
import com.claguerobotics.pathfind.geometry.Circle;
import com.claguerobotics.pathfind.geometry.Field;
import com.claguerobotics.pathfind.geometry.Point;
import com.claguerobotics.pathfind.Graph;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.beans.PropertyChangeListener;
import java.beans.PropertyChangeSupport;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

/**
 * Swing renderer for a {@link Field}. Field coordinates are millimetres with
 * origin at the bottom-left, x right, y up; the panel maps them onto a y-down
 * screen canvas and auto-fits the field extent to the window.
 *
 * Interaction:
 *  - mouse move  : reports the cursor position and, when a graph is loaded, its
 *                  legality under the graph's agent radius
 *  - right click : popup menu to add a no-go rect or circle at the cursor
 *  - left drag   : moves an existing no-go zone (stay-in zones are static)
 *  - left click  : selects an existing node or adds a node, then searches for a
 *                  path between the selected start and destination
 *
 * Every zone change re-runs the graph's last generate() call via
 * {@link Graph#regenerate()} and clears the current selection/path.
 *
 * Fires a "status" property change (one-line human-readable state) after every
 * pointer interaction; a viewer can bind a label to it.
 */
public final class FieldPanel extends javax.swing.JComponent {

    private static final Color FIELD_BG = Color.WHITE;
    private static final Color GRID_COLOR = new Color(0xD8D8D8);
    private static final Color EXTENT_COLOR = Color.GRAY;
    private static final Color STAY_IN_COLOR = new Color(0x2E7D32);
    private static final Color NO_GO_COLOR = new Color(0xC62828);
    private static final Color PATH_LEGAL = new Color(0x1565C0);
    private static final Color GRAPH_EDGE_COLOR = new Color(0x455A64);
    private static final Color GRAPH_NODE_COLOR = new Color(0x00897B);
    private static final Color PATH_START_COLOR = new Color(0x2E7D32);
    private static final Color PATH_END_COLOR = new Color(0xC62828);
    private static final Color LABEL_FONT_COLOR = Color.DARK_GRAY;
    private static final Font ZONE_LABEL_FONT = new Font(Font.SANS_SERIF, Font.PLAIN, 12);

    private static final double NODE_PICK_RADIUS_PX = 12.0;
    /** Sentinel for "no zone being dragged". */
    private static final int NO_ZONE = -1;
    /** Half-size of zones added by right click, in mm (rect side = 2x this, circle radius = this). */
    private static final double NEW_ZONE_HALF_MM = 300.0;
    /** Gap between the field extent and the zones, in mm, so zones near edges stay visible. */
    private static final double AUTO_FIT_MARGIN_MM = 300.0;

    private final Field field;
    private final PropertyChangeSupport status = new PropertyChangeSupport(this);
    private final List<Graph.Node> pathNodes = new ArrayList<>();
    private Graph graph;
    private boolean showNonPathGraph = true;

    /** Center of the dragged no-go zone: index into field.getNoGoZones(), -1 when idle. */
    private int dragZoneIndex = NO_ZONE;
    private int userZoneCount;
    private Point cursorPos;
    private Graph.Node selectedStart;
    private Graph.Node selectedEnd;
    private String selectionStatus = "click a node or empty field space to select a start";
    private String lastStatus = "ready";

    /** Extent bounds in field mm (origin at bottom-left, y up). */
    private double minX, minY, extentW, extentH;

    public FieldPanel(Field field) {
        this(field, null);
    }

    /**
     * @param extent explicit field bounds (min/max corners), or null to auto-fit
     *               the zones with a margin
     */
    public FieldPanel(Field field, Box extent) {
        if (field == null) {
            throw new IllegalArgumentException("Field must not be null");
        }
        this.field = field;
        Box bounds = extent != null ? extent : autoFit();
        minX = bounds.getMin().getX();
        minY = bounds.getMin().getY();
        extentW = bounds.getMax().getX() - minX;
        extentH = bounds.getMax().getY() - minY;
        if (extentW <= 0 || extentH <= 0) {
            throw new IllegalArgumentException("Field extent must have positive size");
        }
        setPreferredSize(new Dimension(820, 620));
        setFocusable(true);
        FieldPointerHandler handler = new FieldPointerHandler();
        addMouseListener(handler);
        addMouseMotionListener(handler);
    }

    /**
     * Bounds covering every zone plus {@link #AUTO_FIT_MARGIN_MM} of headroom
     * (or a default 6 x 4.5 m extent when the field has no bounded zones).
     */
    private Box autoFit() {
        double loX = Double.POSITIVE_INFINITY, loY = Double.POSITIVE_INFINITY;
        double hiX = Double.NEGATIVE_INFINITY, hiY = Double.NEGATIVE_INFINITY;
        boolean any = false;
        for (Field.Zone zone : unionZones()) {
            Box b = zoneBox(zone);
            if (b == null) {
                continue;
            }
            any = true;
            loX = Math.min(loX, b.getMin().getX());
            loY = Math.min(loY, b.getMin().getY());
            hiX = Math.max(hiX, b.getMax().getX());
            hiY = Math.max(hiY, b.getMax().getY());
        }
        if (!any) {
            return new Box(new Point(0, 0), new Point(6000, 4500));
        }
        return new Box(new Point(loX - AUTO_FIT_MARGIN_MM, loY - AUTO_FIT_MARGIN_MM),
                new Point(hiX + AUTO_FIT_MARGIN_MM, hiY + AUTO_FIT_MARGIN_MM));
    }

    /**
     * Tight {@link Box} around a zone, or null for zones we cannot bound.
     */
    private Box zoneBox(Field.Zone zone) {
        if (zone instanceof Field.RectZone) {
            return ((Field.RectZone) zone).getArea();
        }
        if (zone instanceof Field.CircularZone) {
            Circle c = ((Field.CircularZone) zone).getArea();
            Point center = c.getCenter();
            return new Box(
                    new Point(center.getX() - c.getRadius(), center.getY() - c.getRadius()),
                    new Point(center.getX() + c.getRadius(), center.getY() + c.getRadius()));
        }
        return null;
    }

    private List<Field.Zone> unionZones() {
        List<Field.Zone> all = new ArrayList<>(field.getStayInZones());
        all.addAll(field.getNoGoZones());
        return all;
    }

    public Field getField() {
        return field;
    }

    public void setGraph(Graph graph) {
        this.graph = graph;
        selectedStart = null;
        selectedEnd = null;
        pathNodes.clear();
        selectionStatus = graph == null
                ? "no graph loaded"
                : "click a node or empty field space to select a start";
        updateStatus();
        repaint();
    }

    public void setShowNonPathGraph(boolean showNonPathGraph) {
        this.showNonPathGraph = showNonPathGraph;
        repaint();
    }

    public void addStatusListener(PropertyChangeListener listener) {
        status.addPropertyChangeListener(listener);
    }

    public String getLastStatus() {
        return lastStatus;
    }

    // Coordinate mapping: field mm -> screen px, y flipped.

    /** Screen-space offsets centering the fitted field inside the component. */
    private double offsetX() {
        return (getWidth() - extentW * getScale()) / 2.0;
    }

    private double offsetY() {
        return (getHeight() - extentH * getScale()) / 2.0;
    }

    private double scaleX(double fieldX) {
        return (fieldX - minX) * getScale();
    }

    private double scaleY(double fieldY) {
        return (maxY() - fieldY) * getScale();
    }

    private double maxY() {
        return minY + extentH;
    }

    private Point toField(int screenX, int screenY) {
        double scale = getScale();
        if (scale <= 0) {
            return null;
        }
        double x = minX + (screenX - offsetX()) / scale;
        double y = maxY() - (screenY - offsetY()) / scale;
        if (x < minX || x > minX + extentW || y < minY || y > maxY()) {
            return null;
        }
        return new Point(x, y);
    }

    private double getScale() {
        double w = getWidth();
        double h = getHeight();
        if (w <= 0 || h <= 0) {
            return 0;
        }
        return Math.min(w / extentW, h / extentH);
    }

    @Override
    protected void paintComponent(Graphics g0) {
        super.paintComponent(g0);
        Graphics2D g = (Graphics2D) g0;
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        double usedW = extentW * getScale();
        double usedH = extentH * getScale();

        // Center the fitted field inside the component.
        g.translate(offsetX(), offsetY());

        g.setColor(FIELD_BG);
        g.fill(new Rectangle2D.Double(0, 0, usedW, usedH));

        drawGrid(g);
        drawExtent(g);

        for (Field.Zone zone : field.getStayInZones()) {
            drawZone(g, zone, STAY_IN_COLOR, "stay-in", true);
        }
        for (Field.Zone zone : field.getNoGoZones()) {
            drawZone(g, zone, NO_GO_COLOR, "no-go", false);
        }

        drawGraph(g);
        drawPath(g);

        g.translate(-offsetX(), -offsetY());
    }

    private void drawExtent(Graphics2D g) {
        g.setColor(EXTENT_COLOR);
        g.setStroke(new BasicStroke(2));
        g.draw(new Rectangle2D.Double(0, 0, extentW * getScale(), extentH * getScale()));
    }

    private void drawGrid(Graphics2D g) {
        double scale = getScale();
        g.setColor(GRID_COLOR);
        g.setStroke(new BasicStroke(1));
        double step = gridStep();
        for (double gx = minX + step; gx < minX + extentW; gx += step) {
            double sx = scaleX(gx);
            g.drawLine((int) sx, 0, (int) sx, (int) (extentH * scale));
        }
        for (double gy = minY + step; gy < maxY(); gy += step) {
            double sy = scaleY(gy);
            g.drawLine(0, (int) sy, (int) (extentW * scale), (int) sy);
        }
    }

    /** A ~1 m grid step chosen so the extent shows between 3 and 30 gridlines per axis. */
    private double gridStep() {
        double rough = Math.max(extentW, extentH) / 15.0;
        double pow = 1;
        while (pow < rough) {
            pow *= 10;
        }
        if (pow / 2 >= rough) {
            pow /= 2;
        }
        return pow;
    }

    private void drawZone(Graphics2D g, Field.Zone zone, Color color, String kind, boolean dashed) {
        Box box = zoneBox(zone);
        if (box == null) {
            return;
        }
        double x = scaleX(box.getMin().getX());
        double y = scaleY(box.getMax().getY());
        double w = (box.getMax().getX() - box.getMin().getX()) * getScale();
        double h = (box.getMax().getY() - box.getMin().getY()) * getScale();

        boolean circular = zone instanceof Field.CircularZone;
        java.awt.Shape shape = circular
                ? new Ellipse2D.Double(x, y, w, h)
                : new Rectangle2D.Double(x, y, w, h);

        g.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 40));
        g.fill(shape);
        g.setColor(color);
        g.setStroke(dashed
                ? dashedStroke()
                : new BasicStroke(2));
        g.draw(shape);

        String label = zone.getName() + " (" + kind + ")";
        g.setColor(LABEL_FONT_COLOR);
        g.setFont(ZONE_LABEL_FONT);
        int labelW = g.getFontMetrics().stringWidth(label);
        double labelX = Math.min(x + 4, Math.max(x, x + w - labelW - 4));
        double labelY = Math.min(y + 14, Math.max(y + 12, y + h - 2));
        g.drawString(label, (float) labelX, (float) labelY);
    }

    private Stroke dashedStroke() {
        float scale = (float) getScale();
        float dash = Math.max(4f, 400f * scale * 0.5f);
        float gap = dash;
        return new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                new float[]{dash, gap}, 0f);
    }

    private void drawGraph(Graphics2D g) {
        if (graph == null || !showNonPathGraph) {
            return;
        }

        g.setColor(GRAPH_EDGE_COLOR);
        g.setStroke(new BasicStroke(2));
        for (Graph.Node node : graph.nodes) {
            int x1 = (int) scaleX(node.pos().getX());
            int y1 = (int) scaleY(node.pos().getY());
            for (Graph.Node connected : node.connected()) {
                int x2 = (int) scaleX(connected.pos().getX());
                int y2 = (int) scaleY(connected.pos().getY());
                g.drawLine(x1, y1, x2, y2);
            }
        }

        int diameter = 10;
        int radius = diameter / 2;
        for (Graph.Node node : graph.nodes) {
            int x = (int) scaleX(node.pos().getX()) - radius;
            int y = (int) scaleY(node.pos().getY()) - radius;
            g.setColor(GRAPH_NODE_COLOR);
            g.fillOval(x, y, diameter, diameter);
            g.setColor(Color.WHITE);
            g.drawOval(x, y, diameter, diameter);
        }
    }

    private void drawPath(Graphics2D g) {
        if (pathNodes.size() > 1) {
            g.setColor(PATH_LEGAL);
            g.setStroke(new BasicStroke(4, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (int i = 0; i + 1 < pathNodes.size(); i++) {
                Point a = pathNodes.get(i).pos();
                Point b = pathNodes.get(i + 1).pos();
                g.drawLine((int) scaleX(a.getX()), (int) scaleY(a.getY()),
                        (int) scaleX(b.getX()), (int) scaleY(b.getY()));
            }
            for (int i = 1; i + 1 < pathNodes.size(); i++) {
                drawNodeMarker(g, pathNodes.get(i), PATH_LEGAL, 12);
            }
        }

        if (selectedStart != null) {
            drawNodeMarker(g, selectedStart, PATH_START_COLOR, 16);
        }
        if (selectedEnd != null) {
            drawNodeMarker(g, selectedEnd, PATH_END_COLOR, 16);
        }
    }

    private void drawNodeMarker(Graphics2D g, Graph.Node node, Color color, int diameter) {
        int radius = diameter / 2;
        int x = (int) scaleX(node.pos().getX()) - radius;
        int y = (int) scaleY(node.pos().getY()) - radius;
        g.setColor(color);
        g.fillOval(x, y, diameter, diameter);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2));
        g.drawOval(x, y, diameter, diameter);
    }

    private void updateStatus() {
        StringBuilder text = new StringBuilder();
        text.append(field.getName());
        if (cursorPos != null) {
            if (graph != null) {
                String reason = field.reasonBlocked(cursorPos, graph.getAgentRadius());
                text.append(String.format(Locale.ROOT,
                        " — cursor (%.2f m, %.2f m): %s",
                        cursorPos.getX() / 1000.0, cursorPos.getY() / 1000.0,
                        reason == null ? "legal" : "BLOCKED — " + reason));
            } else {
                text.append(String.format(Locale.ROOT, " — cursor (%.2f m, %.2f m)",
                        cursorPos.getX() / 1000.0, cursorPos.getY() / 1000.0));
            }
        }
        text.append(" — ").append(selectionStatus);

        String old = lastStatus;
        lastStatus = text.toString();
        status.firePropertyChange("status", old, lastStatus);
    }

    private Graph.Node findNodeAt(int screenX, int screenY) {
        if (graph == null) {
            return null;
        }

        Graph.Node nearest = null;
        double nearestDistanceSquared = NODE_PICK_RADIUS_PX * NODE_PICK_RADIUS_PX;
        for (Graph.Node node : graph.nodes) {
            double dx = offsetX() + scaleX(node.pos().getX()) - screenX;
            double dy = offsetY() + scaleY(node.pos().getY()) - screenY;
            double distanceSquared = dx * dx + dy * dy;
            if (distanceSquared <= nearestDistanceSquared) {
                nearest = node;
                nearestDistanceSquared = distanceSquared;
            }
        }
        return nearest;
    }

    private void selectOrCreateNode(Point position, int screenX, int screenY) {
        if (graph == null) {
            selectionStatus = "no graph loaded";
            updateStatus();
            return;
        }

        Graph.Node selected = findNodeAt(screenX, screenY);
        if (selected == null) {
            try {
                selected = graph.addNode(position);
            } catch (IllegalArgumentException ex) {
                selectionStatus = ex.getMessage();
                updateStatus();
                repaint();
                return;
            }
        }

        if (selectedStart == null || selectedEnd != null) {
            selectedStart = selected;
            selectedEnd = null;
            pathNodes.clear();
            selectionStatus = "start selected; choose a destination";
        } else {
            selectedEnd = selected;
            pathNodes.clear();
            pathNodes.addAll(graph.aStar(selectedStart, selectedEnd));
            selectionStatus = pathNodes.isEmpty()
                    ? "no path found; click to choose a new start"
                    : String.format(Locale.ROOT, "path found (%d nodes)", pathNodes.size());
        }
        updateStatus();
        repaint();
    }

    // Zone editing: right click adds a no-go rect or circle, left drag moves any
    // existing no-go zone. Stay-in zones are never touched. Every change re-runs
    // the graph's last generate() call so nodes/connections match the new zones.

    /** Index of the topmost no-go zone containing the field point, or NO_ZONE. */
    private int noGoZoneAt(Point p) {
        List<Field.Zone> zones = field.getNoGoZones();
        for (int i = zones.size() - 1; i >= 0; i--) {
            if (zoneContains(zones.get(i), p)) {
                return i;
            }
        }
        return NO_ZONE;
    }

    private boolean zoneContains(Field.Zone zone, Point p) {
        if (zone instanceof Field.CircularZone) {
            Circle c = ((Field.CircularZone) zone).getArea();
            return Math.sqrt(p.distanceSquaredTo(c.getCenter())) <= c.getRadius();
        }
        if (zone instanceof Field.RectZone) {
            Box box = ((Field.RectZone) zone).getArea();
            return p.getX() >= box.getMin().getX() && p.getX() <= box.getMax().getX()
                    && p.getY() >= box.getMin().getY() && p.getY() <= box.getMax().getY();
        }
        return false;
    }

    private void addNoGoZone(Point center, boolean circular) {
        String name = (circular ? "user circle " : "user rect ") + (++userZoneCount);
        Field.Zone zone = circular
                ? new Field.CircularZone(name, new Circle(clampToExtent(center, NEW_ZONE_HALF_MM, NEW_ZONE_HALF_MM), NEW_ZONE_HALF_MM))
                : new Field.RectZone(name, halfBox(clampToExtent(center, NEW_ZONE_HALF_MM, NEW_ZONE_HALF_MM), NEW_ZONE_HALF_MM, NEW_ZONE_HALF_MM));
        field.getNoGoZones().add(zone);
        afterFieldChanged("added " + name);
        repaint();
    }

    /** Replaces the dragged zone with one of the same size centered on the cursor. */
    private void moveNoGoZone(Point center) {
        List<Field.Zone> zones = field.getNoGoZones();
        if (dragZoneIndex == NO_ZONE || dragZoneIndex >= zones.size()) {
            return;
        }
        Field.Zone zone = zones.get(dragZoneIndex);
        Field.Zone moved;
        if (zone instanceof Field.CircularZone) {
            Circle c = ((Field.CircularZone) zone).getArea();
            Point clamped = clampToExtent(center, c.getRadius(), c.getRadius());
            moved = new Field.CircularZone(((Field.CircularZone) zone).getName(), new Circle(clamped, c.getRadius()));
        } else if (zone instanceof Field.RectZone) {
            Box box = ((Field.RectZone) zone).getArea();
            double halfW = Math.max(0, (box.getMax().getX() - box.getMin().getX()) / 2.0);
            double halfH = Math.max(0, (box.getMax().getY() - box.getMin().getY()) / 2.0);
            Point clamped = clampToExtent(center, halfW, halfH);
            moved = new Field.RectZone(((Field.RectZone) zone).getName(), halfBox(clamped, halfW, halfH));
        } else {
            return;
        }
        zones.set(dragZoneIndex, moved);
        if (graph != null) {
            graph.regenerate();
        }
        repaint();
    }

    private Point clampToExtent(Point p, double halfW, double halfH) {
        double x = Math.max(Math.min(minX + extentW - halfW, p.getX()), minX + halfW);
        double y = Math.max(Math.min(maxY() - halfH, p.getY()), minY + halfH);
        if (x != p.getX() || y != p.getY()) {
            return new Point(x, y);
        }
        return p;
    }

    private Box halfBox(Point center, double halfW, double halfH) {
        return new Box(new Point(center.getX() - halfW, center.getY() - halfH),
                new Point(center.getX() + halfW, center.getY() + halfH));
    }

    /** Clears selection/path and rebuilds the graph after a zone change. */
    private void afterFieldChanged(String change) {
        selectedStart = null;
        selectedEnd = null;
        pathNodes.clear();
        if (graph != null) {
            graph.regenerate();
            selectionStatus = change + "; graph regenerated";
        } else {
            selectionStatus = change + " (no graph to regenerate)";
        }
        updateStatus();
    }

    private void showAddZonePopup(MouseEvent e) {
        if (!e.isPopupTrigger()) {
            return;
        }
        Point position = toField(e.getX(), e.getY());
        if (position == null) {
            return;
        }
        JPopupMenu menu = new JPopupMenu();
        JMenuItem rect = new JMenuItem("Add no-go rect here");
        rect.addActionListener(action -> addNoGoZone(position, false));
        JMenuItem circle = new JMenuItem("Add no-go circle here");
        circle.addActionListener(action -> addNoGoZone(position, true));
        menu.add(rect);
        menu.add(circle);
        menu.show(this, e.getX(), e.getY());
    }

    private final class FieldPointerHandler extends MouseAdapter {
        @Override
        public void mouseMoved(MouseEvent e) {
            cursorPos = toField(e.getX(), e.getY());
            updateStatus();
            repaint();
        }

        @Override
        public void mouseExited(MouseEvent e) {
            cursorPos = null;
            updateStatus();
            repaint();
        }

        @Override
        public void mousePressed(MouseEvent e) {
            if (!SwingUtilities.isLeftMouseButton(e)) {
                return;
            }
            Point position = toField(e.getX(), e.getY());
            int zoneIndex = position == null ? NO_ZONE : noGoZoneAt(position);
            if (zoneIndex != NO_ZONE) {
                dragZoneIndex = zoneIndex;
                selectedStart = null;
                selectedEnd = null;
                pathNodes.clear();
                updateStatus();
            }
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            cursorPos = toField(e.getX(), e.getY());
            if (dragZoneIndex != NO_ZONE && cursorPos != null) {
                moveNoGoZone(cursorPos);
            }
            updateStatus();
            repaint();
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            if (e.isPopupTrigger()) {
                showAddZonePopup(e);
                return;
            }
            if (dragZoneIndex != NO_ZONE) {
                afterFieldChanged("zone moved");
                repaint();
            }
            dragZoneIndex = NO_ZONE;
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            if (e.getButton() != MouseEvent.BUTTON1) {
                return;
            }
            Point position = toField(e.getX(), e.getY());
            if (position == null) {
                return;
            }
            if (noGoZoneAt(position) != NO_ZONE) {
                selectionStatus = "no-go zone; right-click to add zones, drag to move";
                updateStatus();
                repaint();
                return;
            }
            selectOrCreateNode(position, e.getX(), e.getY());
        }
    }
}
