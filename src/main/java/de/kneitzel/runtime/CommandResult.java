package de.kneitzel.runtime;

/**
 * Captures the observed outcome and bounded output of a remote command.
 *
 * @param outcome classification of remote command completion
 * @param exitCode remote process exit status when known
 * @param output captured command output or diagnostic text
 */
public record CommandResult(Outcome outcome, int exitCode, String output) {
    /** Distinguishes a confirmed exit status from an interrupted or unconfirmed result. */
    public enum Outcome {
        /** The remote command reported a successful exit. */
        SUCCEEDED,
        /** Execution reported a definite failure. */
        FAILED,
        /** Completion could not be confirmed by the client. */
        UNCONFIRMED
    }

    /**
     * Tests whether execution reported a successful exit.
     *
     * @return whether the remote exit was successful
     */
    public boolean succeeded() {
        return outcome == Outcome.SUCCEEDED;
    }

    /**
     * Constructs a definite failure with a diagnostic.
     *
     * @param message diagnostic or progress text shown to the operator
     * @return command result with a definite failure
     */
    public static CommandResult failed(String message) {
        return new CommandResult(Outcome.FAILED, -1, message);
    }

    /**
     * Constructs a result whose remote completion could not be confirmed.
     *
     * @param message diagnostic or progress text shown to the operator
     * @return command result with unknown completion status
     */
    public static CommandResult unconfirmed(String message) {
        return new CommandResult(Outcome.UNCONFIRMED, -1, message);
    }
}
