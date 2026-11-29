package com.javaee.agentservice.tool;

import com.javaee.agentservice.model.AgentState;
import com.javaee.agentservice.model.AgentToolResult;

/**
 * One tool the Agent can call.
 *
 * <p>Every implementation is a Spring bean that {@link AgentToolRegistry}
 * discovers at startup, and it carries its own schema and its own policy flags.
 * Adding a tool is therefore a new class and nothing else.</p>
 *
 * @param <A> 参数的 record，写在工具类所在的文件里、类的后面，如 {@code DocumentReadArgs}
 */
public interface AgentTool<A> {

    /** Schema and policy for this tool, read once when the registry is built. */
    AgentToolDefinition definition();

    /**
     * Runs one call. The gateway has already turned the model's arguments into
     * {@code A} and checked them against the declared schema.
     */
    AgentToolResult execute(A args, AgentState state);
}
