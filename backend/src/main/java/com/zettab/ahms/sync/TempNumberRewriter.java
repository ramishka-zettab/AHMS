package com.zettab.ahms.sync;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Swaps temporary numbers for permanent ones inside a change payload. Only a string value that equals a temporary
 * number exactly is replaced: never part of a longer text, never a field name. The payload that comes in is not
 * touched; a changed copy comes out, and the same object comes back when nothing changed.
 */
final class TempNumberRewriter {

    private TempNumberRewriter() {
    }

    /**
     * Every string value in the payload, at any depth, that could be a temporary number. PostgreSQL cannot hold a NUL
     * character, so such a value is left out: looking it up would fail on every retry and block the computer's queue.
     */
    static Set<String> stringValues(JsonNode payload) {
        Set<String> found = new HashSet<>();
        collect(payload, found);
        return found;
    }

    /** The payload with every value found in {@code permanentByTemp} replaced by its permanent number. */
    static JsonNode rewrite(JsonNode payload, Map<String, String> permanentByTemp) {
        if (permanentByTemp.isEmpty()) {
            return payload;
        }
        return replace(payload, permanentByTemp);
    }

    private static void collect(JsonNode node, Set<String> found) {
        if (node.isString() && node.asString().indexOf('\u0000') < 0) {
            found.add(node.asString());
        } else if (node.isArray()) {
            for (JsonNode element : node) {
                collect(element, found);
            }
        } else if (node.isObject()) {
            for (JsonNode value : node.values()) {
                collect(value, found);
            }
        }
    }

    private static JsonNode replace(JsonNode node, Map<String, String> permanentByTemp) {
        if (node.isString()) {
            String permanent = permanentByTemp.get(node.asString());
            return permanent == null ? node : JsonNodeFactory.instance.stringNode(permanent);
        }
        if (node.isArray()) {
            ArrayNode copy = JsonNodeFactory.instance.arrayNode();
            boolean changed = false;
            for (JsonNode element : node) {
                JsonNode next = replace(element, permanentByTemp);
                changed |= next != element;
                copy.add(next);
            }
            return changed ? copy : node;
        }
        if (node.isObject()) {
            ObjectNode copy = JsonNodeFactory.instance.objectNode();
            boolean changed = false;
            for (Map.Entry<String, JsonNode> field : node.properties()) {
                JsonNode next = replace(field.getValue(), permanentByTemp);
                changed |= next != field.getValue();
                copy.set(field.getKey(), next);
            }
            return changed ? copy : node;
        }
        return node;
    }
}
