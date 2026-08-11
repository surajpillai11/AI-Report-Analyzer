package com.surajpillai.reportanalyzer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Retrieval and generation tuning knobs. These are the parameters you will actually
 * spend time tuning once real reports hit the system, so they are externalised rather
 * than hard-coded into the advisor.
 */
@ConfigurationProperties(prefix = "app.rag")
public record RagProperties(

        /** Number of chunks pulled from the vector store per query. */
        int topK,

        /** Cosine similarity floor. Too high starves the model; too low poisons context. */
        double similarityThreshold,

        /** Rewrite the user's raw question into a retrieval-optimised query. Costs one extra LLM call. */
        boolean queryRewriteEnabled,

        /** If false, the model is instructed to refuse rather than answer without retrieved context. */
        boolean allowEmptyContext,

        /** Conversation turns retained in the sliding memory window. */
        int chatMemoryMaxMessages,

        /** Chunks fed to the map stage of map-reduce summarisation. */
        int summaryMaxChunks
) {
    public RagProperties {
        if (topK <= 0) {
            topK = 8;
        }
        if (similarityThreshold <= 0) {
            similarityThreshold = 0.55;
        }
        if (chatMemoryMaxMessages <= 0) {
            chatMemoryMaxMessages = 20;
        }
        if (summaryMaxChunks <= 0) {
            summaryMaxChunks = 60;
        }
    }
}
