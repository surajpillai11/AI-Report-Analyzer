package com.surajpillai.reportanalyzer.domain;

/**
 * Ingestion state machine. Exposed to the UI so a long-running parse of a 300-page
 * report is observable instead of looking like a hung request.
 *
 * <pre>
 * UPLOADED -> EXTRACTING -> CHUNKING -> EMBEDDING -> READY
 *                    \___________\___________\____-> FAILED
 * </pre>
 */
public enum DocumentStatus {
    UPLOADED,
    EXTRACTING,
    CHUNKING,
    EMBEDDING,
    READY,
    FAILED;

    public boolean isTerminal() {
        return this == READY || this == FAILED;
    }
}
