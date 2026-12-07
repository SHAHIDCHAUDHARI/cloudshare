package com.fileshare.controller;

import com.fileshare.exception.ShareExpiredException;
import com.fileshare.exception.ShareNotFoundException;
import com.fileshare.model.SharedFile;
import com.fileshare.service.FilePreviewService;
import com.fileshare.service.FileService;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import org.springframework.web.util.HtmlUtils;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

@Controller
public class PageController {
    private static final String METADATA_SLOT = "<!-- SHARE_METADATA -->";
    private static final DateTimeFormatter EXPIRY_FORMAT = DateTimeFormatter
            .ofPattern("d MMM uuuu, HH:mm 'UTC'", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private final FileService files;
    private final FilePreviewService previews;
    private final String downloadPage;
    private final byte[] brandedCard;

    public PageController(FileService files, FilePreviewService previews) throws IOException {
        this.files = files;
        this.previews = previews;
        try (var stream = new ClassPathResource("static/download.html").getInputStream()) {
            downloadPage = StreamUtils.copyToString(stream, StandardCharsets.UTF_8);
        }
        try (var stream = new ClassPathResource("static/cloudshare-share-card.jpg").getInputStream()) {
            brandedCard = stream.readAllBytes();
        }
    }

    @GetMapping("/f/{token}")
    public ResponseEntity<String> downloadPage(@PathVariable String token) {
        try {
            SharedFile file = files.getActive(token);
            return page(HttpStatus.OK, shareMetadata(file));
        } catch (ShareNotFoundException ignored) {
            return page(HttpStatus.NOT_FOUND, "");
        } catch (ShareExpiredException ignored) {
            return page(HttpStatus.GONE, "");
        }
    }

    @GetMapping("/f/{token}/card/{version}.jpg")
    public ResponseEntity<byte[]> pdfCard(@PathVariable String token, @PathVariable String version) throws IOException {
        SharedFile file = files.getActive(token);
        if (!version.equals(cardVersion(file)) || !"pdf".equals(FilePreviewService.kind(file))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        byte[] image;
        try {
            image = previews.renderPdfCard(file);
        } catch (ResponseStatusException e) {
            if (e.getStatusCode() != HttpStatus.UNPROCESSABLE_ENTITY
                    && e.getStatusCode() != HttpStatus.SERVICE_UNAVAILABLE) throw e;
            image = brandedCard;
        }
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.noStore())
                .header("X-Robots-Tag", "noindex")
                .body(image);
    }

    private ResponseEntity<String> page(HttpStatus status, String metadata) {
        return ResponseEntity.status(status)
                .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .body(downloadPage.replace(METADATA_SLOT, metadata));
    }

    private String shareMetadata(SharedFile file) {
        String title = file.getOriginalName();
        String type = title.substring(title.lastIndexOf('.') + 1);
        if (!title.contains(".") || !type.matches("[A-Za-z0-9]{1,12}")) type = "File";
        else type = type.toUpperCase(Locale.ROOT);
        String description = type + " · " + displaySize(file.getFileSize())
                + " · Expires " + EXPIRY_FORMAT.format(file.getExpiresAt().atZone(ZoneId.systemDefault()));
        var context = ServletUriComponentsBuilder.fromCurrentContextPath();
        String url = context.cloneBuilder().pathSegment("f", file.getToken()).build().toUriString();
        boolean pdf = "pdf".equals(FilePreviewService.kind(file));
        String image = pdf
                ? context.pathSegment("f", file.getToken(), "card", cardVersion(file) + ".jpg").build().toUriString()
                : context.pathSegment("cloudshare-share-card.jpg").build().toUriString();
        String imageAlt = pdf ? "CloudShare PDF first-page preview" : "CloudShare file sharing";
        return """
                <meta property="og:type" content="website">
                <meta property="og:site_name" content="CloudShare">
                <meta property="og:title" content="%s">
                <meta property="og:description" content="%s">
                <meta property="og:url" content="%s">
                <meta property="og:image" content="%s">
                <meta property="og:image:type" content="image/jpeg">
                <meta property="og:image:width" content="1200">
                <meta property="og:image:height" content="630">
                <meta property="og:image:alt" content="%s">
                """.formatted(escape(title), escape(description), escape(url), escape(image), imageAlt);
    }

    private static String cardVersion(SharedFile file) {
        return UUID.nameUUIDFromBytes(file.getStorageKey().getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value, StandardCharsets.UTF_8.name());
    }

    private static String displaySize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }
}
