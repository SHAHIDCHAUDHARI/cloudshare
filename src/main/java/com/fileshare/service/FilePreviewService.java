package com.fileshare.service;

import com.fileshare.model.SharedFile;
import com.fileshare.storage.StorageService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.Semaphore;

@Service
public class FilePreviewService {
    private static final long MAX_PREVIEW_BYTES = 10L * 1024 * 1024;
    private static final int MAX_PIXELS = 40_000_000;
    private static final int MAX_EDGE = 1100;

    private final FileService files;
    private final StorageService storage;
    private final Semaphore rendering = new Semaphore(1);

    public FilePreviewService(FileService files, StorageService storage) {
        this.files = files;
        this.storage = storage;
    }

    public static String kind(SharedFile file) {
        if (file.getFileSize() > MAX_PREVIEW_BYTES) return null;
        String name = file.getOriginalName();
        int extension = name.lastIndexOf('.');
        if (extension < 0) return null;
        return switch (name.substring(extension + 1).toLowerCase(Locale.ROOT)) {
            case "pdf" -> "pdf";
            case "png", "jpg", "jpeg", "gif" -> "image";
            default -> null;
        };
    }

    public byte[] render(String token) throws IOException {
        SharedFile file = files.getActive(token);
        String format = kind(file);
        if (format == null) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
        }
        if (!rendering.tryAcquire()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        try {
            byte[] original;
            try {
                original = storage.load(file.getStorageKey());
            } catch (IOException e) {
                checkCurrentVersion(file);
                throw e;
            }
            BufferedImage preview;
            try {
                preview = format.equals("pdf") ? pdfPreview(original) : imagePreview(original);
            } catch (IOException | IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Preview unavailable");
            }
            try {
                var output = new ByteArrayOutputStream();
                ImageIO.write(preview, "png", output);
                checkCurrentVersion(file);
                return output.toByteArray();
            } finally {
                preview.flush();
            }
        } finally {
            rendering.release();
        }
    }

    private void checkCurrentVersion(SharedFile file) {
        SharedFile current = files.getActive(file.getToken());
        if (!current.getStorageKey().equals(file.getStorageKey())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    private static BufferedImage pdfPreview(byte[] data) throws IOException {
        try (var document = Loader.loadPDF(data)) {
            if (document.getNumberOfPages() == 0) throw new IOException("PDF has no pages");
            PDRectangle crop = document.getPage(0).getCropBox();
            float edge = Math.max(crop.getWidth(), crop.getHeight());
            if (!Float.isFinite(edge) || crop.getWidth() <= 0 || crop.getHeight() <= 0) {
                throw new IOException("Invalid PDF page size");
            }
            var renderer = new PDFRenderer(document);
            renderer.setSubsamplingAllowed(true);
            return renderer.renderImage(0, Math.min(2, (float) MAX_EDGE / edge));
        }
    }

    private static BufferedImage imagePreview(byte[] data) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Unsupported image");
            ImageReader reader = readers.next();
            try {
                if (!switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                    case "jpeg", "png", "gif" -> true;
                    default -> false;
                }) throw new IOException("Unsupported image");
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1 || (long) width * height > MAX_PIXELS) {
                    throw new IOException("Invalid image dimensions");
                }
                int subsampling = Math.max(1, Math.max(width, height) / MAX_EDGE);
                ImageReadParam params = reader.getDefaultReadParam();
                params.setSourceSubsampling(subsampling, subsampling, 0, 0);
                return resize(reader.read(0, params));
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage resize(BufferedImage image) {
        int edge = Math.max(image.getWidth(), image.getHeight());
        if (edge <= MAX_EDGE) return image;
        double scale = (double) MAX_EDGE / edge;
        var resized = new BufferedImage(Math.max(1, (int) (image.getWidth() * scale)),
                Math.max(1, (int) (image.getHeight() * scale)), BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(image, 0, 0, resized.getWidth(), resized.getHeight(), null);
        } finally {
            graphics.dispose();
            image.flush();
        }
        return resized;
    }
}
