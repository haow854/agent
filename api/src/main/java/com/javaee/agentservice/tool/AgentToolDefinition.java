package com.javaee.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;

/**
 * What one tool is: its name, description, parameter record, and the policy the
 * server enforces around it.
 *
 * <p>The model is sent the description and the JSON Schema generated from
 * {@code argsType}. The two flags are the server's, and neither reaches the
 * model: {@code requiresApproval} stops the call before it happens so the user
 * can confirm it, and {@code readOnly} lets the call run alongside other reads.
 * A flag belongs here when the server has to branch <em>before</em> calling the
 * tool and cannot derive the answer from a result. A tool that merely needs the
 * user does not need a flag: it says so by returning {@code needsAnswer}.</p>
 */
@Getter
public class AgentToolDefinition {

    private final String name;
    private final String description;
    /** 参数的 record：发给模型的 Schema 从它生成，网关按它转换和校验 */
    @JsonIgnore
    private final Class<?> argsType;
    private final boolean requiresApproval;
    @JsonIgnore
    private final boolean readOnly;

    private AgentToolDefinition(Builder builder) {
        this.name = builder.name;
        this.description = builder.description;
        this.argsType = builder.argsType;
        this.requiresApproval = builder.requiresApproval;
        this.readOnly = builder.readOnly;
    }

    /** Declares a definition at the tool that owns it. */
    public static Builder tool(String name) {
        return new Builder(name);
    }

    /** Assembles a definition from the tool's own declaration. */
    public static final class Builder {

        private final String name;
        private String description = "";
        private Class<?> argsType;
        private boolean requiresApproval;
        private boolean readOnly;

        private Builder(String name) {
            this.name = name;
        }

        /** What the model is told this tool does. */
        public Builder desc(String description) {
            this.description = description;
            return this;
        }

        /** 参数是这个 record：字段上的注解就是发给模型的 Schema 和服务端的校验。 */
        public Builder args(Class<?> argsType) {
            this.argsType = argsType;
            return this;
        }

        /**
         * The run stops before this tool runs, and runs the call only once the
         * user has approved that call.
         *
         * <p>Declared by the tool rather than looked up in a policy table so that
         * adding a tool is one edit. A table would leave a new tool unlisted, and
         * unlisted would have to mean allowed.</p>
         */
        public Builder requiresApproval() {
            this.requiresApproval = true;
            return this;
        }

        /**
         * 不改动任何内容：同一轮里和其他只读调用一起执行。不标的按写处理，按模型给出的顺序
         * 一个一个执行，漏标只会慢一点。
         */
        public Builder readOnly() {
            this.readOnly = true;
            return this;
        }

        public AgentToolDefinition build() {
            return new AgentToolDefinition(this);
        }
    }
}
