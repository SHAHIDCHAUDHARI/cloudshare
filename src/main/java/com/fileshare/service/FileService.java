package com.fileshare.service;

import com.fileshare.exception.InvalidRequestException;
import com.fileshare.exception.ShareExpiredException;
import com.fileshare.exception.ShareNotFoundException;
import com.fileshare.model.SharedFile;
import com.fileshare.repository.SharedFileRepository;
import com.fileshare.storage.StorageService;
import com.fileshare.repository.DownloadEventRepository;
import com.fileshare.model.DownloadEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

@Service
public class FileService {

    private static final Logger log = LoggerFactory.getLogger(FileService.class);
    private static final String ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int TOKEN_LENGTH = 8;
    private static final int MAX_EXPIRY_HOURS = 168; // 7 days

    private final SharedFileRepository repository;
    private final DownloadEventRepository downloads;
    private final StorageService storage;
    private final SecureRandom random = new SecureRandom();

    public FileService(SharedFileRepository repository, DownloadEventRepository downloads, StorageService storage) {
        this.repository = repository;
        this.downloads = downloads;
        this.storage = storage;
    }

    /** Saves the file bytes in storage and its details in the database. */
    public SharedFile upload(MultipartFile file, int expiryHours) throws IOException {
        validateFile(file);
        if (expiryHours < 1 || expiryHours > MAX_EXPIRY_HOURS) {
            throw new InvalidRequestException("Expiry must be between 1 hour and 7 days.");
        }

        String storageKey = UUID.randomUUID().toString();
        storage.store(storageKey, file.getBytes(), file.getContentType());

        SharedFile sf = new SharedFile();
        sf.setToken(generateToken());
        setStoredFile(sf, file, storageKey);
        sf.setUploadedAt(LocalDateTime.now());
        sf.setExpiresAt(LocalDateTime.now().plusHours(expiryHours));
        return repository.save(sf);
    }

    @Transactional(rollbackFor = IOException.class)
    public void replace(String token, MultipartFile file) throws IOException {
        validateFile(file);
        SharedFile share = requireActive(repository.findByTokenForUpdate(token)
                .orElseThrow(() -> new ShareNotFoundException(token)));
        String previousKey = share.getStorageKey();
        String replacementKey = UUID.randomUUID().toString();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) deleteUnusedObject(previousKey);
                if (status == STATUS_ROLLED_BACK) deleteUnusedObject(replacementKey);
            }
        });

        storage.store(replacementKey, file.getBytes(), file.getContentType());
        requireActive(share);
        setStoredFile(share, file, replacementKey);
    }

    private void deleteUnusedObject(String key) {
        try {
            storage.delete(key);
        } catch (IOException e) {
            log.warn("Could not remove superseded or incomplete storage object {}", key, e);
        }
    }

    private static void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new InvalidRequestException("Please choose a file to upload.");
        }
    }

    private void setStoredFile(SharedFile share, MultipartFile file, String storageKey) {
        share.setOriginalName(cleanName(file.getOriginalFilename()));
        share.setContentType(file.getContentType());
        share.setFileSize(file.getSize());
        share.setStorageKey(storageKey);
    }

    /** Returns the file details if the link exists and has not expired. */
    public SharedFile getActive(String token) {
        SharedFile sf = repository.findByToken(token).orElseThrow(() -> new ShareNotFoundException(token));
        return requireActive(sf);
    }

    private SharedFile requireActive(SharedFile sf) {
        if (sf.isExpired()) {
            throw new ShareExpiredException();
        }
        return sf;
    }

    public record Download(SharedFile file, byte[] data) {}

    /** Records a download once the file bytes are available. */
    @Transactional(rollbackFor = IOException.class)
    public Download download(String token, UUID visitorId) throws IOException {
        SharedFile sf = requireActive(repository.findByTokenForUpdate(token)
                .orElseThrow(() -> new ShareNotFoundException(token)));
        byte[] data = storage.load(sf.getStorageKey());
        sf.setDownloadCount(sf.getDownloadCount() + 1);
        downloads.save(new DownloadEvent(sf, visitorId, Instant.now()));
        return new Download(sf, data);
    }

    @Transactional(rollbackFor = IOException.class)
    public void remove(String token) throws IOException {
        SharedFile sf = repository.findByTokenForUpdate(token).orElse(null);
        if (sf == null) return;
        storage.delete(sf.getStorageKey());
        downloads.deleteForFile(sf.getId());
        repository.delete(sf);
    }

    private String generateToken() {
        String token;
        do {
            StringBuilder sb = new StringBuilder(TOKEN_LENGTH);
            for (int i = 0; i < TOKEN_LENGTH; i++) {
                sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
            }
            token = sb.toString();
        } while (repository.existsByToken(token));
        return token;
    }

    private String cleanName(String name) {
        if (name == null || name.isBlank()) {
            return "file";
        }
        // keep only the file name part, drop any folder path sent by the browser
        return name.replaceAll(".*[\\\\/]", "");
    }
}
