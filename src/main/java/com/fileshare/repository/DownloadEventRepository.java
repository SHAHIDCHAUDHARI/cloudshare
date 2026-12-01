package com.fileshare.repository;

import com.fileshare.model.DownloadEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface DownloadEventRepository extends JpaRepository<DownloadEvent, Long> {
    Page<DownloadEvent> findByFileTokenOrderByDownloadedAtDescIdDesc(String token, Pageable page);

    @Modifying
    @Query("delete from DownloadEvent event where event.file.id = :fileId")
    void deleteForFile(long fileId);
}
