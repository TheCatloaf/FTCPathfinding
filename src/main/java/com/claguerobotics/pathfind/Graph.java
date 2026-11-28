package com.claguerobotics.pathfind;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import com.claguerobotics.pathfind.geometry.Field;
import com.claguerobotics.pathfind.geometry.Line;
import com.claguerobotics.pathfind.geometry.Point;

public class Graph {
    /**
     * Java 8-compatible replacement for the former record: public final fields
     * plus accessor methods, so both {@code node.pos} and {@code node.pos()} work.
     */
    public static class Node {
        public final Point pos;
        public final List<Node> connected;

        public Node(Point pos, List<Node> connected) {
            this.pos = java.util.Objects.requireNonNull(pos, "pos");
            this.connected = java.util.Objects.requireNonNull(connected, "connected");
        }

        public Point pos() { return pos; }
        public List<Node> connected() { return connected; }
    }

    public enum GenerateType {GRID, RANDOM}
    private static class OpenNode {
        final Node node;
        final double pathCost;
        final double estimatedTotalCost;

        OpenNode(Node node, double pathCost, double estimatedTotalCost) {
            this.node = node;
            this.pathCost = pathCost;
            this.estimatedTotalCost = estimatedTotalCost;
        }

        Node node() { return node; }
        double pathCost() { return pathCost; }
        double estimatedTotalCost() { return estimatedTotalCost; }
    }

    Field field;

    int agentRadius;

    public List<Graph.Node> nodes;

    public int getAgentRadius() {
        return agentRadius;
    }

    public Graph(Field field, int agentRadius) {
        if (field != null) this.field = field;
        this.agentRadius = agentRadius;
        nodes = new ArrayList<Graph.Node>();
    }


    /**
     * Cost added for each node entered along a path. Penalizing waypoints
     * biases A* toward straighter paths with fewer turns; every extra hop
     * must pay for itself by shortening the total traveled distance.
     */
    private static final double WAYPOINT_COST = 1.0;

    /**
     * Finds the minimum-cost path using only the graph's existing connections.
     * A path's cost is the sum of its edge lengths plus {@link #WAYPOINT_COST}
     * for every node after the start, which favors paths with fewer nodes.
     * Returns an empty list when no path exists; a path from a node to itself
     * contains that single node.
     */
    public List<Node> aStar(Node start, Node end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("Start and end nodes must not be null");
        }

        Set<Node> graphNodes = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
        graphNodes.addAll(nodes);
        if (!graphNodes.contains(start) || !graphNodes.contains(end)) {
            throw new IllegalArgumentException("Start and end nodes must belong to this graph");
        }

        Map<Node, Node> cameFrom = new IdentityHashMap<>();
        Map<Node, Double> bestPathCost = new IdentityHashMap<>();
        Set<Node> visited = Collections.newSetFromMap(new IdentityHashMap<Node, Boolean>());
        PriorityQueue<OpenNode> open = new PriorityQueue<>(
                Comparator.comparingDouble(OpenNode::estimatedTotalCost));

        bestPathCost.put(start, 0.0);
        open.add(new OpenNode(start, 0.0, heuristic(start, end)));

        while (!open.isEmpty()) {
            OpenNode currentEntry = open.remove();
            Node current = currentEntry.node();
            Double currentBestCost = bestPathCost.get(current);
            if (currentBestCost == null
                    || Double.compare(currentEntry.pathCost(), currentBestCost) != 0) {
                continue;
            }
            if (current == end) {
                return reconstructPath(cameFrom, end);
            }
            if (!visited.add(current)) {
                continue;
            }

            for (Node neighbor : current.connected()) {
                if (!graphNodes.contains(neighbor)) {
                    throw new IllegalStateException("Graph connection references a node outside this graph");
                }
                if (visited.contains(neighbor)) {
                    continue;
                }

                double candidateCost = currentBestCost
                        + WAYPOINT_COST
                        + Math.sqrt(current.pos().distanceSquaredTo(neighbor.pos()));
                Double neighborBestCost = bestPathCost.get(neighbor);
                if (neighborBestCost == null || candidateCost < neighborBestCost) {
                    cameFrom.put(neighbor, current);
                    bestPathCost.put(neighbor, candidateCost);
                    open.add(new OpenNode(neighbor, candidateCost,
                            candidateCost + heuristic(neighbor, end)));
                }
            }
        }

        return Collections.emptyList();
    }

    private double heuristic(Node from, Node to) {
        return Math.sqrt(from.pos().distanceSquaredTo(to.pos()));
    }

    private List<Node> reconstructPath(Map<Node, Node> cameFrom, Node end) {
        List<Node> path = new ArrayList<>();
        Node current = end;
        while (current != null) {
            path.add(current);
            current = cameFrom.get(current);
        }
        Collections.reverse(path);
        return path;
    }

    public Node addNode(Point position) {
        if (position == null) {
            throw new IllegalArgumentException("Node position must not be null");
        }
        Node node = new Node(position, new ArrayList<>());
        addNode(node);
        return node;
    }

    public void addNode(Node node) {
        if (node == null || node.pos() == null || node.connected() == null) {
            throw new IllegalArgumentException("Node, position, and connection list must not be null");
        }
        if (containsNodeByIdentity(node)) {
            return;
        }
        if (field == null) {
            throw new IllegalStateException("A field is required to add a connected node");
        }
        if (!field.isAllowed(node.pos(), agentRadius)) {
            throw new IllegalArgumentException("Node position is blocked by the field");
        }

        for (Node existing : nodes) {
            if (existing == null || existing.pos() == null || existing.connected() == null) {
                throw new IllegalStateException("Graph contains an invalid node");
            }
            if (field.isAllowed(new Line(node.pos(), existing.pos()), agentRadius)) {
                addConnection(node, existing);
                addConnection(existing, node);
            }
        }
        nodes.add(node);
    }

    private boolean containsNodeByIdentity(Node target) {
        for (Node node : nodes) {
            if (node == target) {
                return true;
            }
        }
        return false;
    }

    private void addConnection(Node from, Node to) {
        for (Node connected : from.connected()) {
            if (connected == to) {
                return;
            }
        }
        from.connected().add(to);
    }

    
    public void generate(GenerateType type, int count, int width, int height) {
        lastGenerateType = type;
        lastGenerateCount = count;
        lastGenerateWidth = width;
        lastGenerateHeight = height;
        switch (type) {
            case GRID: generateNodesGrid(width, height, count); break;
            case RANDOM: generateNodesRandomly(count, width, height); break;
        }
        generateConnections();
    }

    /**
     * Re-runs the most recent {@link #generate} call with the same parameters, so
     * nodes and connections reflect the field's current zones. No-op until
     * generate() has been called once.
     */
    public void regenerate() {
        if (lastGenerateType != null) {
            generate(lastGenerateType, lastGenerateCount, lastGenerateWidth, lastGenerateHeight);
        }
    }

    private GenerateType lastGenerateType;
    private int lastGenerateCount;
    private int lastGenerateWidth;
    private int lastGenerateHeight;

    private void generateConnections() {
        for (int a = 0; a < this.nodes.size(); a++) {
            for (int b = a; b < this.nodes.size(); b++) {
                Line line = new Line(nodes.get(a).pos(), nodes.get(b).pos());
                if (field.isAllowed(line, agentRadius)) {
                    this.nodes.get(a).connected.add(this.nodes.get(b));
                    this.nodes.get(b).connected.add(this.nodes.get(a));
                }
            }
        }
    }

    private Point generatePoint(int width, int height) {
        int randomX = ThreadLocalRandom.current().nextInt(0, width + 1);
        int randomY = ThreadLocalRandom.current().nextInt(0, height + 1);
        Point randomPoint = new Point(randomX, randomY);

        if (field.isAllowed(randomPoint, agentRadius)) return randomPoint;
        else return generatePoint(width, height);
    }

    public void generateNodesRandomly(int count, int width, int height) {
        nodes.clear();
        for (int i = 0; i < count; i++) {
            Point point = generatePoint(width, height);
            Graph.Node node = new Graph.Node(point, new ArrayList<Graph.Node>());
            nodes.add(node);
        }
    }

    public void generateNodesGrid(int width, int height, int amountPerSide) {
        nodes.clear();    
        double xSize = (double) width / (double) amountPerSide;
        double ySize = (double) height / (double) amountPerSide;
        for (int x = 0; x < amountPerSide; x++) {
            for (int y = 0; y < amountPerSide; y++) {
                Point point = new Point(xSize * x, ySize * y);

                if (!field.isAllowed(point, agentRadius)) continue;

                Node node = new Node(point, new ArrayList<Node>());
                nodes.add(node);
            }
        }
    }
}
