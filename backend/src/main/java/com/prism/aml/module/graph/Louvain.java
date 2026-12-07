package com.prism.aml.module.graph;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class Louvain {

    private static final double EPSILON = 1e-10;
    private static final int MAX_LEVELS = 16;
    private static final int MAX_SWEEPS = 32;

    int[] communities(List<Map<Integer, Double>> adjacency) {
        int[] membership = identity(adjacency.size());
        for (int level = 0; level < MAX_LEVELS; level++) {
            int[] groups = localMove(adjacency);
            int groupCount = compact(groups);
            for (int i = 0; i < membership.length; i++) {
                membership[i] = groups[membership[i]];
            }
            if (groupCount <= 1 || groupCount == adjacency.size()) {
                break;
            }
            adjacency = aggregate(adjacency, groups, groupCount);
        }
        return membership;
    }

    private int[] localMove(List<Map<Integer, Double>> adjacency) {
        int[] groups = identity(adjacency.size());
        double[] degree = adjacency.stream().mapToDouble(edges -> edges.values().stream().mapToDouble(Double::doubleValue).sum())
                .toArray();
        double[] totals = degree.clone();
        double twiceWeight = Arrays.stream(degree).sum();
        if (twiceWeight == 0) {
            return groups;
        }
        for (int sweep = 0; sweep < MAX_SWEEPS; sweep++) {
            boolean moved = false;
            for (int node = 0; node < groups.length; node++) {
                int current = groups[node];
                double nodeDegree = degree[node];
                Map<Integer, Double> incident = new HashMap<>();
                for (var edge : adjacency.get(node).entrySet()) {
                    if (edge.getKey() != node) {
                        incident.merge(groups[edge.getKey()], edge.getValue(), Double::sum);
                    }
                }
                totals[current] -= nodeDegree;
                int best = current;
                double initialGain = incident.getOrDefault(current, 0.0) - nodeDegree * totals[current] / twiceWeight;
                double bestGain = initialGain;
                for (var candidate : incident.entrySet()) {
                    int group = candidate.getKey();
                    double gain = candidate.getValue() - nodeDegree * totals[group] / twiceWeight;
                    if (gain > bestGain + EPSILON
                            || (gain > initialGain + EPSILON && Math.abs(gain - bestGain) <= EPSILON && group < best)) {
                        best = group;
                        bestGain = gain;
                    }
                }
                groups[node] = best;
                totals[best] += nodeDegree;
                moved |= best != current;
            }
            if (!moved) {
                break;
            }
        }
        return groups;
    }

    private List<Map<Integer, Double>> aggregate(List<Map<Integer, Double>> adjacency, int[] groups, int count) {
        List<Map<Integer, Double>> result = adjacency(count);
        for (int node = 0; node < groups.length; node++) {
            Map<Integer, Double> outgoing = result.get(groups[node]);
            adjacency.get(node).forEach((target, weight) -> outgoing.merge(groups[target], weight, Double::sum));
        }
        return result;
    }

    private int compact(int[] groups) {
        Map<Integer, Integer> ids = new HashMap<>();
        for (int i = 0; i < groups.length; i++) {
            int original = groups[i];
            groups[i] = ids.computeIfAbsent(original, key -> ids.size());
        }
        return ids.size();
    }

    static List<Map<Integer, Double>> adjacency(int size) {
        List<Map<Integer, Double>> result = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            result.add(new HashMap<>());
        }
        return result;
    }

    private int[] identity(int size) {
        int[] result = new int[size];
        for (int i = 0; i < size; i++) {
            result[i] = i;
        }
        return result;
    }
}
