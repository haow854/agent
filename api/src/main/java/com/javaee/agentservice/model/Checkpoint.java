package com.javaee.agentservice.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * The durable form of one Agent task: a frozen {@link AgentState} plus what the
 * store needs to write it safely.
 *
 * <p>This is the only persistent record of a task. There is no separate task
 * state key — the snapshot is the state.</p>
 *
 * <p>What it holds is bounded by construction. The message chain stays in the
 * session history and is never copied in; the calls a paused task waits on are
 * the last assistant entry's calls minus the responses that follow it, so they
 * are derived rather than stored. Rewriting the whole snapshot every round is
 * affordable only because of that.</p>
 */
public record Checkpoint(
        /**
         * Shape of this record when it was written. A checkpoint outlives the
         * deploy that wrote it, so a reader has to know which shape it is
         * looking at before it can migrate one.
         */
        int schemaVersion,

        /**
         * Bumped by every write. Doubles as the compare-and-set version: a write
         * lands only on the version its author read, so a change made in
         * between — a cancellation, a deletion — is never overwritten.
         */
        long seq,

        long updatedAt,

        AgentState state
) {

    public static final int SCHEMA_VERSION = 1;

    public Checkpoint {
        state.validate();
        // Freeze it. The runner keeps mutating the instance it passed in.
        state = state.copy();
    }

    /** Opening checkpoint, written once the run's first messages are in the stream. */
    public static Checkpoint initial(AgentState state, long now) {
        return new Checkpoint(SCHEMA_VERSION, 0L, now, state);
    }

    /** Next version of this task. The caller has already advanced {@code state}. */
    public Checkpoint next(AgentState state, long now) {
        return new Checkpoint(SCHEMA_VERSION, seq + 1, now, state);
    }

    /** Not a component: annotated so it is not mistaken for a persisted field. */
    @JsonIgnore
    public String taskId() {
        return state.getTaskId();
    }
}
