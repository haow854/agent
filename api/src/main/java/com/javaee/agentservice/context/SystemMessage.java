package com.javaee.agentservice.context;

public record SystemMessage(String content) implements ChatMessage {

    public SystemMessage {
        content = content == null ? "" : content;
    }
}
