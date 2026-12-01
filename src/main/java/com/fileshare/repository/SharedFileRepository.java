package com.fileshare.repository;

import com.fileshare.model.SharedFile;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface SharedFileRepository extends JpaRepository<SharedFile, Long> {

    Optional<SharedFile> findByToken(String token);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select file from SharedFile file where file.token = :token")
    Optional<SharedFile> findByTokenForUpdate(String token);

    @Query("select file.token from SharedFile file where file.expiresAt < :time")
    List<String> findExpiredTokens(LocalDateTime time);

    boolean existsByToken(String token);
}
