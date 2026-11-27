package com.javaee.agentservice.context;

import java.util.Map;

/**
 * Provider-neutral tool definition.
 *
 * @param parameters the tool's parameters as a JSON Schema object
 */
public record ModelToolDefinition(
        String name,
        String description,
        Map<String, Object> parameters
) {
}
