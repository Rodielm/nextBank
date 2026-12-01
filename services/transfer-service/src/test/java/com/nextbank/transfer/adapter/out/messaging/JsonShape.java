package com.nextbank.transfer.adapter.out.messaging;

import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;

/** Describes the STRUCTURE of a JSON document (field paths and value types), ignoring the values. */
final class JsonShape {

    private JsonShape() {}

    static Map<String, String> of(JsonNode node) {
        Map<String, String> shape = new TreeMap<>();
        walk("$", node, shape);
        return shape;
    }

    private static void walk(String path, JsonNode node, Map<String, String> out) {
        if (node.isObject()) {
            out.put(path, "object");
            node.properties().forEach(e -> walk(path + "." + e.getKey(), e.getValue(), out));
        } else if (node.isArray()) {
            out.put(path, "array");
            node.forEach(item -> walk(path + "[]", item, out));
        } else if (node.isString()) {
            out.put(path, "string");
        } else if (node.isNumber()) {
            out.put(path, "number");
        } else if (node.isBoolean()) {
            out.put(path, "boolean");
        } else {
            out.put(path, "null");
        }
    }
}
