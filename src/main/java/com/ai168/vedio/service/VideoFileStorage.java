package com.ai168.vedio.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VideoFileStorage {
    private static final long MAX_VIDEO_SIZE = 100L * 1024 * 1024;
    private static final Set<String> RUNNING_HUB_HOSTS = Set.of(
            "rh-comfyui01.tos-cn-beijing.volces.com",
            "rh-images-1252422369.cos.ap-beijing.myqcloud.com");
    private final Path root;
    private final HttpClient httpClient;

    public VideoFileStorage(@Value("${vedio.video-dir:./data/videos}") String videoDirectory) {
        this.root = Paths.get(videoDirectory).toAbsolutePath().normalize();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public String save(String taskId, String outputUrl) {
        return save(taskId, outputUrl, "replicate");
    }

    /** 按任务供应商保存视频，白名单仅包含已核实的交付域名。 */
    public String save(String taskId, String outputUrl, String provider) {
        if (taskId == null || !taskId.matches("[a-fA-F0-9]{32}")) {
            throw new VideoApiException("无效任务标识", false);
        }
        URI uri;
        try {
            uri = URI.create(outputUrl);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new VideoApiException("视频下载地址无效", false);
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean trusted = switch (provider == null ? "" : provider) {
            case "replicate" -> host.equals("replicate.delivery") || host.endsWith(".replicate.delivery");
            case "runninghub" -> RUNNING_HUB_HOSTS.contains(host);
            default -> false;
        };
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !trusted || uri.getUserInfo() != null
                || uri.getPort() != -1 && uri.getPort() != 443 || uri.getFragment() != null) {
            throw new VideoApiException("视频下载地址无效", false);
        }
        Path target = root.resolve(taskId + ".mp4");
        Path temporary = root.resolve(taskId + ".part");
        try {
            Files.createDirectories(root);
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofMinutes(5))
                    .GET()
                    .build();
            HttpResponse<InputStream> response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                response.body().close();
                int status = response.statusCode();
                throw new VideoApiException("视频下载返回HTTP " + status, status == 429 || status >= 500);
            }
            try (InputStream input = response.body(); OutputStream output = Files.newOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                long total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_VIDEO_SIZE) {
                        throw new VideoApiException("视频文件过大", false);
                    }
                    try {
                        output.write(buffer, 0, count);
                    } catch (IOException exception) {
                        throw new VideoApiException("保存视频失败", false);
                    }
                }
            }
            try {
                Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException exception) {
                throw new VideoApiException("保存视频失败", false);
            }
            return target.getFileName().toString();
        } catch (FileSystemException exception) {
            throw new VideoApiException("保存视频失败", false);
        } catch (IOException exception) {
            throw new VideoApiException("视频下载暂时失败", true);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new VideoApiException("下载视频已中断", true);
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
            }
        }
    }

    public byte[] read(String fileName) {
        try {
            return Files.readAllBytes(pathFor(fileName));
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "视频不存在");
        }
    }

    public Path pathFor(String fileName) {
        if (fileName == null || !fileName.matches("[a-fA-F0-9]{32}\\.mp4")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "视频不存在");
        }
        Path path = root.resolve(fileName);
        if (!Files.isRegularFile(path)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "视频不存在");
        }
        return path;
    }
}
