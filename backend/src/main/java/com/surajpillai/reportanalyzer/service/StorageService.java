package com.surajpillai.reportanalyzer.service;

import org.springframework.core.io.Resource;

import java.io.InputStream;

/**
 * Blob storage abstraction.
 *
 * <p>The local filesystem implementation is correct for a single node and for local
 * development, and wrong for anything horizontally scaled: two replicas do not share a
 * volume, so an upload handled by pod A cannot be parsed by pod B. Keeping the interface
 * narrow means swapping in S3/GCS/Azure Blob is a one-class change.
 */
public interface StorageService {

    /**
     * @return an opaque storage key, stored on the document row.
     */
    String store(String ownerId, String documentId, String originalFilename, InputStream content);

    Resource load(String storageKey);

    void delete(String storageKey);
}
