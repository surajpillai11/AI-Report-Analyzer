package com.surajpillai.reportanalyzer.service;

/**
 * Canonical vector-store metadata keys.
 *
 * <p>These strings are a contract between the ingestion writer and the retrieval filter.
 * Typing them inline in two places is how tenant isolation silently breaks - a filter on
 * {@code "ownerId"} against documents written with {@code "owner_id"} matches nothing,
 * fails open into an unfiltered search, and leaks another tenant's report.
 */
public final class DocumentMetadata {

    public static final String OWNER_ID = "owner_id";
    public static final String DOCUMENT_ID = "document_id";
    public static final String FILENAME = "filename";
    public static final String CONTENT_TYPE = "content_type";
    public static final String CHUNK_INDEX = "chunk_index";
    public static final String INGESTED_AT = "ingested_at";

    private DocumentMetadata() {
    }
}
