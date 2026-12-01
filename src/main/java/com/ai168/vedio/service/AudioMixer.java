package com.ai168.vedio.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** 对已有画面添加时间轴声音，不覆盖原始视频。 */
@Service
public class AudioMixer {
    private static final Pattern DURATION = Pattern.compile("Duration: (\\d+):(\\d+):(\\d+(?:\\.\\d+)?)");
    private final String executable;

    public AudioMixer(@Value("${vedio.ffmpeg-path:ffmpeg}") String executable) {
        this.executable = executable;
    }

    /** 对白可变速与电话滤波，音效和配乐可循环填满窗口。 */
    public record Track(
            Path path,
            double startSeconds,
            double endSeconds,
            double volume,
            boolean telephone,
            boolean loop,
            double speed,
            String type) {
    }

    /** 从真实媒体读取时长，不使用分镜的设计秒数代替。 */
    public double duration(Path media) throws IOException, InterruptedException {
        if (!Files.isRegularFile(media)) {
            throw new IOException("待探测媒体不存在");
        }
        Path directory = Files.createTempDirectory("sound-probe-");
        try {
            String metadata = execute(List.of(executable, "-hide_banner", "-nostdin", "-i", media.toString()),
                    directory, Duration.ofSeconds(30), false);
            var matcher = DURATION.matcher(metadata);
            if (!matcher.find() || !(metadata.contains("Video:") || metadata.contains("Audio:"))) {
                throw new IOException("媒体时长或音视频流无效");
            }
            double seconds = Integer.parseInt(matcher.group(1)) * 3600.0
                    + Integer.parseInt(matcher.group(2)) * 60.0 + Double.parseDouble(matcher.group(3));
            if (!Double.isFinite(seconds) || seconds <= 0 || seconds > 86400) {
                throw new IOException("媒体时长超出支持范围");
            }
            return seconds;
        } finally {
            removeWorkDirectory(directory);
        }
    }

    /** 验证下载结果含可解码音频流，拒绝只有视频的媒体容器。 */
    public void verifyAudio(Path media) throws IOException, InterruptedException {
        if (!Files.isRegularFile(media)) {
            throw new IOException("待验证音频不存在");
        }
        Path directory = Files.createTempDirectory("sound-verify-");
        try {
            execute(List.of(executable, "-hide_banner", "-nostdin", "-i", media.toString(),
                    "-map", "0:a:0", "-t", "1", "-f", "null", "-"),
                    directory, Duration.ofSeconds(30), true);
        } finally {
            removeWorkDirectory(directory);
        }
    }

    /** 混合独立音轨；配乐在对白出现时自动压低。 */
    public void mix(Path video, List<Track> tracks, Path output) throws IOException, InterruptedException {
        double seconds = duration(video);
        if (tracks == null || tracks.size() > 64) {
            throw new IOException("单镜混音最多支持 64 条音轨");
        }
        Path destination = output.toAbsolutePath().normalize();
        if (destination.equals(video.toAbsolutePath().normalize())) {
            throw new IOException("混音输出不能覆盖原视频");
        }
        for (Track track : tracks) {
            validate(track, seconds, destination);
        }
        Files.createDirectories(destination.getParent());
        Path directory = Files.createTempDirectory(destination.getParent(), "sound-mix-");
        try {
            List<String> command = new ArrayList<>(List.of(
                    executable, "-hide_banner", "-nostdin", "-y", "-i", video.toString()));
            for (Track track : tracks) {
                if (track.loop()) {
                    command.addAll(List.of("-stream_loop", "-1"));
                }
                command.addAll(List.of("-i", track.path().toString()));
            }
            String filter = filter(tracks, seconds);
            Path script = directory.resolve("mix.txt");
            Files.writeString(script, filter, StandardCharsets.UTF_8);
            Path temporary = directory.resolve("output.mp4");
            command.addAll(List.of(
                    "-filter_complex_script", script.toString(), "-map", "0:v:0", "-map", "[out]",
                    "-c:v", "copy", "-c:a", "aac", "-ar", "44100", "-ac", "2",
                    "-t", number(seconds), "-movflags", "+faststart", temporary.toString()));
            execute(command, directory, Duration.ofMinutes(10), true);
            if (!Files.isRegularFile(temporary) || Files.size(temporary) == 0) {
                throw new IOException("混音没有生成有效文件");
            }
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            removeWorkDirectory(directory);
        }
    }

    private void validate(Track track, double seconds, Path output) throws IOException {
        if (track == null || track.path() == null || !Files.isRegularFile(track.path())
                || output.equals(track.path().toAbsolutePath().normalize())
                || !Double.isFinite(track.startSeconds()) || !Double.isFinite(track.endSeconds())
                || track.startSeconds() < 0 || track.endSeconds() <= track.startSeconds()
                || track.endSeconds() > seconds + 0.1
                || !Double.isFinite(track.volume()) || track.volume() < 0 || track.volume() > 2
                || !Double.isFinite(track.speed()) || track.speed() < 0.5 || track.speed() > 2
                || !List.of("DIALOGUE", "EFFECT", "MUSIC").contains(track.type())) {
            throw new IOException("音轨文件、时间窗口、音量或语速无效");
        }
    }

    private String filter(List<Track> tracks, double duration) {
        List<String> filters = new ArrayList<>();
        List<String> dialogue = new ArrayList<>();
        List<String> music = new ArrayList<>();
        List<String> effects = new ArrayList<>();
        for (int index = 0; index < tracks.size(); index++) {
            Track track = tracks.get(index);
            String name = "a" + index;
            String chain = "[" + (index + 1) + ":a:0]aresample=44100,"
                    + "aformat=channel_layouts=stereo,atempo=" + number(track.speed())
                    + ",atrim=duration=" + number(track.endSeconds() - track.startSeconds())
                    + ",asetpts=PTS-STARTPTS,volume=" + number(track.volume());
            if (track.telephone()) {
                chain += ",highpass=f=300,lowpass=f=3400";
            }
            if ("MUSIC".equals(track.type())) {
                double window = track.endSeconds() - track.startSeconds();
                chain += ",afade=t=in:d=" + number(Math.min(0.4, window / 4))
                        + ",afade=t=out:st=" + number(Math.max(0, window - 0.4))
                        + ":d=" + number(Math.min(0.4, window / 4));
            }
            long delay = Math.round(track.startSeconds() * 1000);
            chain += ",adelay=" + delay + "|" + delay + ",apad,atrim=duration="
                    + number(duration) + "[" + name + "]";
            filters.add(chain);
            switch (track.type()) {
                case "DIALOGUE" -> dialogue.add(name);
                case "MUSIC" -> music.add(name);
                default -> effects.add(name);
            }
        }
        List<String> mixed = new ArrayList<>(effects);
        String voice = combine(dialogue, "voice", filters);
        String score = combine(music, "score", filters);
        if (voice != null && score != null) {
            filters.add("[" + voice + "]asplit=2[voice_main][voice_side]");
            // 旧版侧链滤镜无法推断分流后的声道布局，两个入口都明确使用双声道。
            filters.add("[voice_side]aformat=channel_layouts=stereo[side_stereo]");
            filters.add("[" + score + "]aformat=channel_layouts=stereo[score_stereo]");
            filters.add("[score_stereo][side_stereo]sidechaincompress="
                    + "threshold=0.02:ratio=8:attack=20:release=400[ducked]");
            mixed.add("voice_main");
            mixed.add("ducked");
        } else {
            if (voice != null) {
                mixed.add(voice);
            }
            if (score != null) {
                mixed.add(score);
            }
        }
        if (mixed.isEmpty()) {
            filters.add("anullsrc=r=44100:cl=stereo,atrim=duration=" + number(duration) + "[out]");
        } else {
            String source = combine(mixed, "combined", filters);
            filters.add("[" + source + "]alimiter=limit=0.95:level=false,apad,atrim=duration="
                    + number(duration) + "[out]");
        }
        return String.join(";\n", filters);
    }

    private String combine(List<String> sources, String name, List<String> filters) {
        if (sources.isEmpty()) {
            return null;
        }
        if (sources.size() == 1) {
            return sources.getFirst();
        }
        StringBuilder inputs = new StringBuilder();
        sources.forEach(source -> inputs.append('[').append(source).append(']'));
        // 兼容不支持 normalize 参数的 FFmpeg；各输入已补齐同一时长，补偿默认归一化音量。
        filters.add(inputs + "amix=inputs=" + sources.size() + ":duration=longest,volume="
                + sources.size() + "[" + name + "]");
        return name;
    }

    private String execute(List<String> command, Path directory, Duration timeout, boolean requireSuccess)
            throws IOException, InterruptedException {
        Path log = directory.resolve("ffmpeg.log");
        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        try {
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IOException("音频处理超时");
            }
            if (requireSuccess && process.exitValue() != 0) {
                throw new IOException("FFmpeg 声音处理失败，请核对媒体文件和音轨参数");
            }
            try (var input = Files.newInputStream(log)) {
                return new String(input.readNBytes(1024 * 1024), StandardCharsets.UTF_8);
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private String number(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }

    private void removeWorkDirectory(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
