package com.ai168.vedio.service;

import com.ai168.vedio.entity.Asset;
import com.ai168.vedio.mapper.AssetMapper;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 生成独立分镜引用或受控模型输入，始终保持原素材字节和元数据。 */
@Service
public class ImageReferencePreparer {
    private static final long MAX_SOURCE_SIZE = 20L * 1024 * 1024;
    private static final int MAX_REFERENCE_SIZE = 1024 * 1024;
    private final AssetMapper assetMapper;
    private final AssetFileStorage fileStorage;
    private final ManagedImageAssetWriter assetWriter;

    public ImageReferencePreparer(AssetMapper assetMapper, AssetFileStorage fileStorage, ManagedImageAssetWriter assetWriter) {
        this.assetMapper = assetMapper;
        this.fileStorage = fileStorage;
        this.assetWriter = assetWriter;
    }

    public Asset prepareForShot(String projectId, String shotId, String assetId) {
        if (shotId == null || shotId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "处理分镜参考图时必须指定分镜");
        }
        assetWriter.validateTarget(projectId, shotId);
        SourceImage source = load(projectId, assetId);
        if (source.bytes().length <= MAX_REFERENCE_SIZE && shotId.equals(source.asset().getShotId())) {
            return source.asset();
        }
        byte[] bytes = source.bytes();
        String mimeType = source.decoded().mimeType();
        if (bytes.length > MAX_REFERENCE_SIZE) {
            mimeType = "image/jpeg".equals(mimeType) ? "image/jpeg" : "image/png";
            bytes = compress(source.decoded().image(), mimeType);
        }
        String name = source.asset().getName();
        name = name.substring(0, Math.min(name.length(), 240)) + "（分镜引用）";
        return assetWriter.save(projectId, shotId,
                new ManagedImageAssetWriter.NewImage(null, bytes, mimeType, "IMAGE_REFERENCE", name));
    }

    public Asset requireProjectImage(String projectId, String assetId) {
        return load(projectId, assetId).asset();
    }

    public ReplicateImageClient.ImageData loadForModel(String projectId, String assetId) {
        SourceImage source = load(projectId, assetId);
        return new ReplicateImageClient.ImageData(source.bytes(), source.decoded().mimeType());
    }

    private SourceImage load(String projectId, String assetId) {
        Asset asset = assetMapper.selectById(assetId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "参考素材不存在"));
        if (!projectId.equals(asset.getProjectId())
                || !fileStorage.isManaged(projectId, asset.getFilePath())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "参考素材必须为同项目已托管的图片");
        }
        byte[] bytes = fileStorage.readBounded(projectId, asset.getFilePath(), MAX_SOURCE_SIZE);
        try {
            ImageContentValidator.DecodedImage decoded = ImageContentValidator.inspect(bytes, true);
            if (!decoded.mimeType().equals(asset.getMimeType())
                    || asset.getFileSize() == null || asset.getFileSize() != bytes.length) {
                throw new IllegalArgumentException("参考图片类型或大小与托管元数据不符");
            }
            return new SourceImage(asset, bytes, decoded);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    private byte[] compress(BufferedImage original, String mimeType) {
        BufferedImage current = original;
        for (int attempt = 0; attempt < 16; attempt++) {
            if ("image/jpeg".equals(mimeType)) {
                for (float quality : new float[] {0.82f, 0.66f, 0.50f, 0.34f, 0.18f}) {
                    byte[] bytes = encode(current, mimeType, quality);
                    if (bytes.length <= MAX_REFERENCE_SIZE) {
                        return bytes;
                    }
                }
            } else {
                byte[] bytes = encode(current, mimeType, 1.0f);
                if (bytes.length <= MAX_REFERENCE_SIZE) {
                    return bytes;
                }
            }
            current = scaleDown(current, mimeType);
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "参考图片无法压缩到 1 MiB 以内");
    }

    private BufferedImage scaleDown(BufferedImage image, String mimeType) {
        int width = Math.max(1, (int) Math.floor(image.getWidth() * 0.8));
        int height = Math.max(1, (int) Math.floor(image.getHeight() * 0.8));
        int type = "image/jpeg".equals(mimeType) ? BufferedImage.TYPE_INT_RGB : BufferedImage.TYPE_INT_ARGB;
        BufferedImage result = new BufferedImage(width, height, type);
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(image, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    private byte[] encode(BufferedImage image, String mimeType, float quality) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        String format = "image/jpeg".equals(mimeType) ? "jpeg" : "png";
        ImageWriter writer = ImageIO.getImageWritersByFormatName(format).next();
        try (var imageOutput = new MemoryCacheImageOutputStream(output)) {
            writer.setOutput(imageOutput);
            ImageWriteParam parameters = writer.getDefaultWriteParam();
            if ("jpeg".equals(format)) {
                parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                parameters.setCompressionQuality(quality);
            }
            writer.write(null, new IIOImage(image, null, null), parameters);
            imageOutput.flush();
            return output.toByteArray();
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "处理参考图片失败");
        } finally {
            writer.dispose();
        }
    }

    private record SourceImage(Asset asset, byte[] bytes, ImageContentValidator.DecodedImage decoded) {
    }
}
