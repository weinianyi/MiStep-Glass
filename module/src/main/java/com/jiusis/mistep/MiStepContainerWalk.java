package com.jiusis.mistep;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Iterative WindowContainer tree walk.
 *
 * v1.0.62: DisplayContent has no forAllChildren(Consumer, boolean) on
 * this ROM, so the exit InputSink scan died on NoSuchMethod and homed
 * nothing (inputSinkHomed=0). Callers supply children via
 * getChildCount/getChildAt (mChildren fallback) and this walk visits
 * every node once, identity-deduped and capped, children included.
 */
final class MiStepContainerWalk {
    static <T> int walk(T root, Function<T, List<T>> children,
            Consumer<T> visit, int cap) {
        if (root == null || children == null || visit == null || cap <= 0) return 0;
        Set<T> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<T> stack = new ArrayDeque<>();
        stack.push(root);
        int visited = 0;
        while (!stack.isEmpty() && visited < cap) {
            T node = stack.pop();
            if (node == null || !seen.add(node)) continue;
            visited++;
            visit.accept(node);
            List<T> kids;
            try {
                kids = children.apply(node);
            } catch (Throwable unavailable) {
                kids = null;
            }
            if (kids == null) continue;
            // Push reversed so visitation follows child order.
            for (int i = kids.size() - 1; i >= 0; i--) {
                T kid = kids.get(i);
                if (kid != null && !seen.contains(kid)) stack.push(kid);
            }
        }
        return visited;
    }
}
