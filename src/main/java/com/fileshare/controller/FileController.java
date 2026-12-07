package com.fileshare.controller;

import com.fileshare.model.SharedFile;
import com.fileshare.service.FilePreviewService;
import com.fileshare.service.FileService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@RestController
@RequestMapping("/api")
public class FileController {
    private static final String VISITOR_COOKIE = "cloudshare_visitor";

    private final FileService fileService;
    private final FilePreviewService previews;
    private final boolean secureCookies;

    public FileController(FileService fileService, FilePreviewService previews,
                          @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookies) {
        this.fileService = fileService;
        this.previews = previews;
        this.secureCookies = secureCookies;
    }

    // Instant is sent as UTC with a trailing "Z", so every browser converts it to its own local time correctly
    public record UploadResponse(String token, String link, String fileName, long size, Instant expiresAt) {}

    public record FileInfo(String fileName, long size, Instant uploadedAt, Instant expiresAt, int downloads,
                           String previewKind) {}

    private static Instant utc(LocalDateTime t) {
        return t.atZone(ZoneId.systemDefault()).toInstant();
    }

    @PostMapping("/upload")
    public UploadResponse upload(@RequestParam("file") MultipartFile file,
                                 @RequestParam(value = "expiryHours", defaultValue = "24") int expiryHours) throws IOException {
        SharedFile sf = fileService.upload(file, expiryHours);
        String link = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/f/").path(sf.getToken()).toUriString();
        return new UploadResponse(sf.getToken(), link, sf.getOriginalName(), sf.getFileSize(), utc(sf.getExpiresAt()));
    }

    @GetMapping("/files/{token}")
    public ResponseEntity<FileInfo> info(@PathVariable String token) {
        SharedFile sf = fileService.getActive(token);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                new FileInfo(sf.getOriginalName(), sf.getFileSize(), utc(sf.getUploadedAt()),
                        utc(sf.getExpiresAt()), sf.getDownloadCount(), FilePreviewService.kind(sf)));
    }

    @GetMapping("/files/{token}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable String token) throws IOException {
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .body(previews.render(token));
    }

    @GetMapping("/files/{token}/download")
    public ResponseEntity<byte[]> download(@PathVariable String token,
                                           @CookieValue(name = VISITOR_COOKIE, required = false) String visitor,
                                           HttpServletRequest request) throws IOException {
        if ("HEAD".equals(request.getMethod())) {
            SharedFile sf = fileService.getActive(token);
            return downloadHeaders(sf).build();
        }

        UUID visitorId = visitorId(visitor);
        FileService.Download download = fileService.download(token, visitorId);
        ResponseCookie cookie = ResponseCookie.from(VISITOR_COOKIE, visitorId.toString())
                .path("/api/files").maxAge(Duration.ofDays(7)).sameSite("Lax")
                .httpOnly(true).secure(secureCookies || request.isSecure()).build();
        return downloadHeaders(download.file())
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(download.data());
    }

    private ResponseEntity.BodyBuilder downloadHeaders(SharedFile sf) {
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(sf.getOriginalName(), StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(sf.getFileSize());
    }

    private UUID visitorId(String visitor) {
        if (visitor != null && visitor.length() == 36) {
            try {
                return UUID.fromString(visitor);
            } catch (IllegalArgumentException ignored) {
                // Replace invalid browser cookies with a new identifier.
            }
        }
        return UUID.randomUUID();
    }
}
