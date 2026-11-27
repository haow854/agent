package com.javaee.agentservice.context;

/**
 * What one or more model calls consumed.
 *
 * <p>Cost is deliberately absent: it is a function of these counts and the
 * model's price, and baking it in would freeze a price that changes.</p>
 *
 * <p>{@code cachedPromptTokens} is a subset of {@code promptTokens}, not an
 * addition to it: a cache hit is input the provider still read, only cheaper.
 * It is kept apart because the ratio between the two is the only way to tell
 * whether a change to how the chain is assembled kept the prefix intact or
 * rewrote it — which is a property of the assembly, invisible in the total.</p>
 */
public record TokenUsage(long promptTokens,
                         long cachedPromptTokens,
                         long completionTokens) {

    public static TokenUsage zero() {
        return new TokenUsage(0L, 0L, 0L);
    }

    public TokenUsage plus(TokenUsage other) {
        return new TokenUsage(
                promptTokens + other.promptTokens(),
                cachedPromptTokens + other.cachedPromptTokens(),
                completionTokens + other.completionTokens());
    }
}
