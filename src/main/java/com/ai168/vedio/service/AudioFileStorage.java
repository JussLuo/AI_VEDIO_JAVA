package com.ai168.vedio.service;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/** 受控的音频与混音文件存储入口。 */
@Service
public class AudioFileStorage {
    private static final Set<String> DEFAULT_HOSTS = Set.of(
            "rh-comfyui01.tos-cn-beijing.volces.com", "rh-images-1252422369.cos.ap-beijing.myqcloud.com");
    private static final long MAX_SIZE = 100L * 1024 * 1024;
    private static final Duration DEADLINE = Duration.ofMinutes(5);
    private static final ScheduledExecutorService TIMEOUTS = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "sound-download-deadline");
        thread.setDaemon(true);
        return thread;
    });
    private final Path root;
    private final HttpClient client;
    private final Set<String> hosts;

    @Autowired
    public AudioFileStorage(Environment environment) {
        this(Path.of(environment.getProperty("vedio.audio-dir", "./data/audio")), HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NEVER).build(),
                Arrays.asList(environment.getProperty("vedio.sound.download-hosts",
                        String.join(",", DEFAULT_HOSTS)).split(",")));
    }

    public AudioFileStorage(String directory) {
        this(Path.of(directory), HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER).build(), List.copyOf(DEFAULT_HOSTS));
    }

    public AudioFileStorage(Path directory, HttpClient client, List<String> hosts) {
        this.root = directory.toAbsolutePath().normalize();
        this.client = client;
        this.hosts = hosts.stream().map(String::trim).map(host -> host.toLowerCase(Locale.ROOT))
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    public Path target(String id, String extension) {
        if (id == null || !id.matches("[a-fA-F0-9]{32}")
                || !Set.of("wav", "mp3", "flac", "ogg", "m4a", "mp4").contains(extension)) {
            throw new SoundApiException("无效声音文件标识或格式", false, false);
        }
        return root.resolve(id + "." + extension);
    }

    public Path pathFor(String fileName) {
        if (fileName == null || !fileName.matches("[a-fA-F0-9]{32}\\.(wav|mp3|flac|ogg|m4a|mp4)")) {
            throw new SoundApiException("声音文件不存在", false, false);
        }
        Path path = root.resolve(fileName);
        if (!Files.isRegularFile(path)) {
            throw new SoundApiException("声音文件不存在", false, false);
        }
        return path;
    }

    public String save(String id, String url) {
        target(id, "wav");
        URI uri = trustedUri(url);
        Path temporary = null;
        long deadline = System.nanoTime() + DEADLINE.toNanos();
        try {
            Files.createDirectories(root);
            temporary = Files.createTempFile(root, id + "-", ".part");
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(DEADLINE).GET().build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream input = response.body()) {
                if (response.statusCode() != 200) {
                    int status = response.statusCode();
                    throw new SoundApiException("声音下载返回 HTTP " + status, status == 429 || status >= 500, false);
                }
                long declared = response.headers().firstValueAsLong("Content-Length").orElse(-1);
                if (declared > MAX_SIZE) {
                    throw new SoundApiException("声音文件超过 100 MiB 上限", false, false);
                }
                var timer = TIMEOUTS.schedule(() -> close(input), Math.max(1, deadline - System.nanoTime()),
                        TimeUnit.NANOSECONDS);
                try {
                    byte[] header = input.readNBytes(12);
                    String extension = extension(header);
                    long total = header.length;
                    try (var output = Files.newOutputStream(temporary)) {
                        output.write(header);
                        byte[] buffer = new byte[64 * 1024];
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            total += count;
                            if (total > MAX_SIZE) {
                                throw new SoundApiException("声音文件超过 100 MiB 上限", false, false);
                            }
                            if (System.nanoTime() > deadline) {
                                throw new SoundApiException("声音下载超时，将继续受控重试", true, false);
                            }
                            output.write(buffer, 0, count);
                        }
                    }
                    if (System.nanoTime() > deadline || declared >= 0 && declared != total) {
                        throw new SoundApiException("声音下载超时或文件不完整，将继续受控重试", true, false);
                    }
                    Path destination = target(id, extension);
                    Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
                    return destination.getFileName().toString();
                } finally {
                    timer.cancel(false);
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SoundApiException("声音下载已中断", true, false);
        } catch (IOException exception) {
            throw new SoundApiException("声音下载或保存暂时失败", true, false);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // 已成功的托管文件保持不变，下次下载使用独立临时文件。
                }
            }
        }
    }

    private URI trustedUri(String value) {
        try {
            URI uri = URI.create(value);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !hosts.contains(host)
                    || uri.getUserInfo() != null || uri.getFragment() != null
                    || uri.getPort() != -1 && uri.getPort() != 443) {
                throw new IllegalArgumentException();
            }
            return uri;
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new SoundApiException("声音结果地址不在已配置的供应商交付域名内", false, false);
        }
    }

    private String extension(byte[] header) {
        if (header.length >= 12 && ascii(header, 0, "RIFF") && ascii(header, 8, "WAVE")) {
            return "wav";
        }
        if (header.length >= 4 && ascii(header, 0, "fLaC")) {
            return "flac";
        }
        if (header.length >= 4 && ascii(header, 0, "OggS")) {
            return "ogg";
        }
        if (header.length >= 3 && (ascii(header, 0, "ID3")
                || (header[0] & 255) == 255 && (header[1] & 0xe0) == 0xe0)) {
            return "mp3";
        }
        if (header.length >= 12 && ascii(header, 4, "ftyp")) {
            return "m4a";
        }
        throw new SoundApiException("下载结果不是支持的音频文件", false, false);
    }

    private boolean ascii(byte[] bytes, int offset, String value) {
        for (int index = 0; index < value.length(); index++) {
            if (bytes[offset + index] != value.charAt(index)) {
                return false;
            }
        }
        return true;
    }

    private void close(InputStream input) {
        try {
            input.close();
        } catch (IOException ignored) {
            // 关闭阻塞流，使整体下载截止时间有效。
        }
    }
}
