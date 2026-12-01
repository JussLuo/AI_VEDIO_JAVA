package com.ai168.vedio.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** 校验真实图片格式和解码尺寸，阻止仅含标头的伪造图片。 */
public final class ImageContentValidator {
    private static final long MAX_PIXELS = 40_000_000;
    private static final int MAX_EDGE = 8192;

    private ImageContentValidator() {
    }

    public static DecodedImage inspect(byte[] bytes, boolean allowWebp) {
        String mimeType = detectType(bytes);
        if ("image/webp".equals(mimeType) && !allowWebp) {
            throw new IllegalArgumentException("生成结果仅支持真实 PNG 或 JPEG 图片");
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                if ("image/webp".equals(mimeType)) {
                    throw new IllegalArgumentException("当前环境无法解码 WebP 图片，请改用 PNG 或 JPEG");
                }
                throw new IllegalArgumentException("图片内容无效或无法解码");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_EDGE || height > MAX_EDGE
                        || (long) width * height > MAX_PIXELS) {
                    throw new IllegalArgumentException("图片解码尺寸超出允许范围");
                }
                BufferedImage image = reader.read(0);
                if (image == null) {
                    throw new IllegalArgumentException("图片内容无效或无法解码");
                }
                return new DecodedImage(mimeType, image);
            } finally {
                reader.dispose();
            }
        } catch (IOException exception) {
            throw new IllegalArgumentException("图片内容无效或无法解码");
        }
    }

    private static String detectType(byte[] bytes) {
        if (bytes.length >= 8 && bytes[0] == (byte) 0x89 && bytes[1] == 'P'
                && bytes[2] == 'N' && bytes[3] == 'G' && bytes[4] == 13
                && bytes[5] == 10 && bytes[6] == 26 && bytes[7] == 10) {
            return "image/png";
        }
        if (bytes.length >= 3 && bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xD8
                && bytes[2] == (byte) 0xFF) {
            return "image/jpeg";
        }
        if (bytes.length >= 20 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F'
                && bytes[3] == 'F' && bytes[8] == 'W' && bytes[9] == 'E'
                && bytes[10] == 'B' && bytes[11] == 'P') {
            return "image/webp";
        }
        throw new IllegalArgumentException("图片内容必须为 PNG、JPEG 或 WebP");
    }

    /** 所有已验证图片均包含经过尺寸校验的真实解码结果。 */
    public record DecodedImage(String mimeType, BufferedImage image) {
        public DecodedImage {
            if (image == null) {
                throw new IllegalArgumentException("已验证图片必须包含真实解码结果");
            }
        }
    }
}
