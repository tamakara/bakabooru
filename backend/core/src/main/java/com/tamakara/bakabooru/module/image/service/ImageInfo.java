package com.tamakara.bakabooru.module.image.service;

import lombok.Getter;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;

@Getter
public class ImageInfo {

    private final int width;
    private final int height;
    private final long size;
    private final String format;
    private final String extension;
    private final boolean animated;

    public ImageInfo(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("图片文件不存在或不可读");
        }
        this.size = Files.size(file);

        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            if (in == null) {
                throw new IllegalArgumentException("无法读取图片文件流");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("不支持的图片格式");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in);
                this.format = reader.getFormatName().toLowerCase();
                this.extension = switch (this.format) {
                    case "jpeg" -> "jpg";
                    case "wbmp" -> "bmp";
                    default -> this.format;
                };
                this.width = reader.getWidth(0);
                this.height = reader.getHeight(0);
                int frames = 1;
                try {
                    if ("gif".equals(this.format) || "webp".equals(this.format)) {
                        frames = reader.getNumImages(true);
                    }
                } catch (Exception ignored) {
                    // Treat as single frame when frame count cannot be read
                }
                this.animated = frames > 1;
            } finally {
                reader.dispose();
            }
        }

        if (this.width <= 0 || this.height <= 0) {
            throw new IllegalArgumentException("图片尺寸无效");
        }
    }
}
