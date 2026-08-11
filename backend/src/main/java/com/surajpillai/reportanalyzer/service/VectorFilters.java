package com.surajpillai.reportanalyzer.service;

import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.util.List;

/**
 * Builds the metadata filters that enforce tenant isolation on every vector search.
 *
 * <p>Built with {@link FilterExpressionBuilder} rather than by concatenating a filter
 * string. String concatenation of a user-controlled id into a filter DSL is injection
 * with extra steps: a crafted id containing {@code ' || owner_id != '} would widen the
 * filter to the whole collection. The programmatic builder makes that impossible.
 */
public final class VectorFilters {

    private VectorFilters() {
    }

    /** Restrict retrieval to a single document owned by a single tenant. */
    public static Filter.Expression forDocument(String ownerId, String documentId) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        return b.and(
                b.eq(DocumentMetadata.OWNER_ID, ownerId),
                b.eq(DocumentMetadata.DOCUMENT_ID, documentId)
        ).build();
    }

    /** Restrict retrieval to everything a tenant owns. */
    public static Filter.Expression forOwner(String ownerId) {
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        return b.eq(DocumentMetadata.OWNER_ID, ownerId).build();
    }

    /** Restrict retrieval to an explicit subset of a tenant's documents. */
    public static Filter.Expression forDocuments(String ownerId, List<String> documentIds) {
        if (documentIds == null || documentIds.isEmpty()) {
            return forOwner(ownerId);
        }
        FilterExpressionBuilder b = new FilterExpressionBuilder();
        return b.and(
                b.eq(DocumentMetadata.OWNER_ID, ownerId),
                b.in(DocumentMetadata.DOCUMENT_ID, List.copyOf(documentIds))
        ).build();
    }
}
