package com.surajpillai.reportanalyzer.service;

import com.surajpillai.reportanalyzer.config.IngestionProperties;
import com.surajpillai.reportanalyzer.exception.ApiExceptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

@Service
public class LocalFileSystemStorageService implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(LocalFileSystemStorageService.class);

    private final Path root;

    public LocalFileSystemStorageService(IngestionProperties properties) {
        this.root = Path.of(properties.storageRoot()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.root);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot create storage root " + this.root, e);
        }
        log.info("Document storage root: {}", this.root);
    }

    @Override
    public String store(String ownerId, String documentId, String originalFilename, InputStream content) {
        // The extension is preserved only as a hint. Tika sniffs real content later, so a
        // renamed .exe cannot smuggle itself through by claiming to be a .pdf.
        String extension = StringUtils.getFilenameExtension(originalFilename);
        String safeName = documentId + (extension == null ? "" : "." + sanitizeExtension(extension));

        Path ownerDir = resolveInsideRoot(ownerId);
        Path target = resolveInsideRoot(ownerId + "/" + safeName);
        try {
            Files.createDirectories(ownerDir);
            Files.copy(content, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new ApiExceptions.IngestionException("Failed to persist uploaded file", e);
        }
        return ownerId + "/" + safeName;
    }

    @Override
    public Resource load(String storageKey) {
        Path path = resolveInsideRoot(storageKey);
        if (!Files.isReadable(path)) {
            throw new ApiExceptions.NotFoundException("Stored file is missing: " + storageKey);
        }
        return new FileSystemResource(path);
    }

    @Override
    public void delete(String storageKey) {
        try {
            Files.deleteIfExists(resolveInsideRoot(storageKey));
        } catch (IOException e) {
            log.warn("Could not delete stored file {}: {}", storageKey, e.getMessage());
        }
    }

    /**
     * Path-traversal guard. Any key that resolves outside the configured root is rejected,
     * which neutralises {@code ../../etc/passwd} style keys regardless of how they got in.
     */
    private Path resolveInsideRoot(String relative) {
        Path resolved = root.resolve(relative).normalize();
        if (!resolved.startsWith(root)) {
            throw new ApiExceptions.BadRequestException("Illegal storage key");
        }
        return resolved;
    }

    private String sanitizeExtension(String extension) {
        String cleaned = extension.replaceAll("[^A-Za-z0-9]", "");
        return cleaned.length() > 10 ? cleaned.substring(0, 10) : cleaned;
    }
}
