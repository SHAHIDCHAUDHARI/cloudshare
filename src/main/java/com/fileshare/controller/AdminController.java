package com.fileshare.controller;

import com.fileshare.exception.ShareNotFoundException;
import com.fileshare.model.SharedFile;
import com.fileshare.repository.DownloadEventRepository;
import com.fileshare.repository.SharedFileRepository;
import com.fileshare.service.FileService;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/admin")
public class AdminController {
    private static final int PAGE_SIZE = 25;
    private final SharedFileRepository files;
    private final DownloadEventRepository downloads;
    private final FileService fileService;

    public AdminController(SharedFileRepository files, DownloadEventRepository downloads, FileService fileService) {
        this.files = files;
        this.downloads = downloads;
        this.fileService = fileService;
    }

    @GetMapping(value = "/login", produces = MediaType.TEXT_HTML_VALUE)
    public Resource login() {
        return new ClassPathResource("admin/login.html");
    }

    @GetMapping(value = {"", "/"}, produces = MediaType.TEXT_HTML_VALUE)
    public Resource dashboard() {
        return new ClassPathResource("admin/dashboard.html");
    }

    @GetMapping("/csrf")
    public CsrfToken csrf(CsrfToken token) {
        return token;
    }

    @GetMapping("/files")
    public Listing<AdminFile> files(@RequestParam(defaultValue = "0") int page) {
        Page<SharedFile> result = files.findAll(PageRequest.of(Math.max(0, page), PAGE_SIZE,
                Sort.by(Sort.Direction.DESC, "uploadedAt", "id")));
        ZoneId zone = ZoneId.systemDefault();
        return listing(result.map(file -> new AdminFile(file.getToken(), file.getOriginalName(), file.getContentType(),
                file.getFileSize(), file.getUploadedAt().atZone(zone).toInstant(),
                file.getExpiresAt().atZone(zone).toInstant(), file.getDownloadCount())));
    }

    @GetMapping("/files/{token}/downloads")
    public Listing<DownloadEntry> downloads(@PathVariable String token, @RequestParam(defaultValue = "0") int page) {
        if (!files.existsByToken(token)) throw new ShareNotFoundException(token);
        return listing(downloads.findByFileTokenOrderByDownloadedAtDescIdDesc(
                token, PageRequest.of(Math.max(0, page), PAGE_SIZE))
                .map(event -> new DownloadEntry(event.getVisitorId(), event.getDownloadedAt())));
    }

    @DeleteMapping("/files/{token}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String token) throws IOException {
        fileService.remove(token);
    }

    @PostMapping(value = "/files/{token}/replace", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void replace(@PathVariable String token, @RequestParam("file") MultipartFile file) throws IOException {
        fileService.replace(token, file);
    }

    private static <T> Listing<T> listing(Page<T> page) {
        return new Listing<>(page.getContent(), page.getNumber(), page.getTotalPages(), page.getTotalElements());
    }

    public record AdminFile(String token, String name, String contentType, long size, Instant uploadedAt,
                            Instant expiresAt, int downloads) {}
    public record DownloadEntry(UUID visitorId, Instant downloadedAt) {}
    public record Listing<T>(List<T> items, int page, int pages, long total) {}
}
