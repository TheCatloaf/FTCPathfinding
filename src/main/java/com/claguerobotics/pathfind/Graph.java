package com.claguerobotics.pathfind;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

import com.claguerobotics.pathfind.geometry.Field;
import com.claguerobotics.pathfind.geometry.Line;
import com.claguerobotics.pathfind.geometry.Point;

public class Graph {
    public record Node(Point pos, List<Node> connected) {}

    Field field;

    int agentRadius;

    public List<Graph.Node> nodes;

    public Graph(Field field, int agentRadius) {
        if (field != null) this.field = field;
        this.agentRadius = agentRadius;
        nodes = new ArrayList<Graph.Node>();
    }

    public void generate(int count, int width, int height) {
        generateNodes(count, width, height);
        generateConnections();
    }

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

    public void generateNodes(int count, int width, int height) {
        nodes.clear();
        for (int i = 0; i < count; i++) {
            Point point = generatePoint(width, height);
            Graph.Node node = new Graph.Node(point, new ArrayList<Graph.Node>());
            nodes.add(node);
        }
    }
}
