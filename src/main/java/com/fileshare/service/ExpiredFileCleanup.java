package com.fileshare.service;

import com.fileshare.repository.SharedFileRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;

@Component
public class ExpiredFileCleanup {
    private static final Logger log = LoggerFactory.getLogger(ExpiredFileCleanup.class);
    private final SharedFileRepository repository;
    private final FileService files;

    public ExpiredFileCleanup(SharedFileRepository repository, FileService files) {
        this.repository = repository;
        this.files = files;
    }

    @Scheduled(fixedRate = 3_600_000, initialDelay = 60_000)
    public void deleteExpiredFiles() {
        for (String token : repository.findExpiredTokens(LocalDateTime.now())) {
            try {
                files.remove(token);
            } catch (IOException e) {
                log.warn("Could not delete expired file {}: {}", token, e.getMessage());
            }
        }
    }
}
