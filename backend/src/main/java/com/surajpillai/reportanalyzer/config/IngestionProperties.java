package com.surajpillai.reportanalyzer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

import java.util.List;
import java.util.Set;

/**
 * Document ingestion policy: what we accept, how we chunk it, and how hard we push
 * the embedding API.
 */
@ConfigurationProperties(prefix = "app.ingestion")
public record IngestionProperties(

        /** Root directory for the raw uploaded bytes. Swap for S3/GCS in production. */
        String storageRoot,

        /** Hard upper bound on a single upload, enforced before the file is streamed to disk. */
        DataSize maxFileSize,

        /** MIME types we are willing to parse. Anything else is rejected with 415. */
        Set<String> allowedContentTypes,

        /** Target chunk size in tokens. 400-800 is the practical sweet spot for report Q&A. */
        int chunkSizeTokens,

        /** Chunks shorter than this are dropped as noise (headers, page numbers, artifacts). */
        int minChunkLengthToEmbed,

        /** How many chunks are pushed to the vector store per batch call. */
        int embeddingBatchSize
) {
    public IngestionProperties {
        if (storageRoot == null || storageRoot.isBlank()) {
            storageRoot = "./data/uploads";
        }
        if (maxFileSize == null) {
            maxFileSize = DataSize.ofMegabytes(25);
        }
        if (allowedContentTypes == null || allowedContentTypes.isEmpty()) {
            allowedContentTypes = Set.copyOf(List.of(
                    "application/pdf",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "application/msword",
                    "text/plain",
                    "text/markdown",
                    "text/csv"
            ));
        }
        if (chunkSizeTokens <= 0) {
            chunkSizeTokens = 600;
        }
        if (minChunkLengthToEmbed <= 0) {
            minChunkLengthToEmbed = 40;
        }
        if (embeddingBatchSize <= 0) {
            embeddingBatchSize = 50;
        }
    }
}
