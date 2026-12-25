package com.jiusis.mistep;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

public final class ContainerWalkTest {
    private static final class Node {
        final String name;
        Node(String name) { this.name = name; }
    }

    public static void main(String[] args) {
        int checks = 0;
        Node display = new Node("display"), root = new Node("root");
        Node task = new Node("task"), activity = new Node("activity");
        Node sink = new Node("ActivityRecordInputSink"), window = new Node("window");
        Map<Node, List<Node>> kids = new IdentityHashMap<>();
        kids.put(display, List.of(root));
        kids.put(root, List.of(task));
        kids.put(task, List.of(activity));
        kids.put(activity, List.of(sink, window));
        // Cycle back to display must not loop or double-visit.
        kids.put(window, List.of(display));

        List<String> seen = new ArrayList<>();
        int visited = MiStepContainerWalk.walk(display,
                node -> kids.getOrDefault(node, List.of()),
                node -> seen.add(node.name), 8192);
        check(visited == 6); checks++;
        check(seen.contains("ActivityRecordInputSink")); checks++;
        check(seen.indexOf("display") < seen.indexOf("ActivityRecordInputSink")); checks++;

        // Cap and unreadable children stay bounded.
        check(MiStepContainerWalk.walk(display,
                node -> kids.getOrDefault(node, List.of()), node -> {}, 2) == 2); checks++;
        check(MiStepContainerWalk.walk(display, node -> {
            throw new IllegalStateException("unreadable");
        }, node -> {}, 8192) == 1); checks++;
        check(MiStepContainerWalk.walk(null, node -> List.of(), node -> {}, 10) == 0);
        checks++;

        System.out.println("ContainerWalk checks=" + checks + " passed");
    }
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
}
