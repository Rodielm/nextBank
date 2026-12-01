package com.nextbank.transfer.adapter.out.messaging;

import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Test-only public bridge to the package-private {@link JsonShape}. */
public final class JsonShapeAccess {

    private JsonShapeAccess() {}

    public static Map<String, String> of(JsonNode node) {
        return JsonShape.of(node);
    }
}
