package android.media;

import android.net.Uri;
import android.os.ParcelFileDescriptor;
import io.github.jaredmdobson.concentus.OpusDecoder;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;

/**
 * Desktop Android runtime leaf: in-process audio decoder/player backed by
 * javax.sound.sampled plus pure-Java MP3, Ogg Vorbis, and Ogg Opus codecs.
 */
public class MediaPlayer {
    public interface OnSeekCompleteListener {
        void onSeekComplete(MediaPlayer mp);
    }

    public interface OnPreparedListener {
        void onPrepared(MediaPlayer mp);
    }

    public interface OnCompletionListener {
        void onCompletion(MediaPlayer mp);
    }

    public interface OnErrorListener {
        boolean onError(MediaPlayer mp, int what, int extra);
    }

    private static final String BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    // "%" last, as Uri.encode restores them in order: escapes of the address stay as they are.
    private static final String URL_CHARS = "/:?#[]@!$&'()*+,;=%";

    private final Object lock = new Object();
    private volatile OnPreparedListener preparedListener;
    private volatile OnCompletionListener completionListener;
    private volatile OnErrorListener errorListener;

    private byte[] sourceBytes;
    private String sourceUrl;
    private AudioFormat decodedFormat;
    private byte[] decodedPcm;
    private volatile boolean playing;
    private volatile boolean stopRequested;
    private Thread workerThread;
    private SourceDataLine activeLine;

    public MediaPlayer() { }

    public void setDataSource(String path) throws IOException {
        if (path == null || path.isEmpty()) {
            throw new IOException("Empty audio data source");
        }
        synchronized (lock) {
            decodedFormat = null;
            decodedPcm = null;
            if (path.startsWith("http://") || path.startsWith("https://")) {
                sourceUrl = path;
                sourceBytes = null;
            } else {
                File file = path.startsWith("file:") ? new File(URI.create(path)) : new File(path);
                if (!file.isFile()) {
                    throw new IOException("Audio file not found: " + path);
                }
                sourceUrl = null;
                sourceBytes = Files.readAllBytes(file.toPath());
            }
        }
    }

    public void setDataSource(FileDescriptor fd) throws IOException {
        if (fd == null) {
            throw new IOException("Null FileDescriptor");
        }
        File file = ParcelFileDescriptor.fileForDescriptor(fd);
        byte[] bytes;
        if (file != null && file.isFile()) {
            bytes = Files.readAllBytes(file.toPath());
        } else {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            FileInputStream fis = new FileInputStream(fd);
            int read;
            while ((read = fis.read(buf)) >= 0) {
                baos.write(buf, 0, read);
            }
            bytes = baos.toByteArray();
        }
        synchronized (lock) {
            sourceUrl = null;
            sourceBytes = bytes;
            decodedFormat = null;
            decodedPcm = null;
        }
    }

    public void setOnPreparedListener(OnPreparedListener listener) { this.preparedListener = listener; }
    public void setOnCompletionListener(OnCompletionListener listener) { this.completionListener = listener; }
    public void setOnErrorListener(OnErrorListener listener) { this.errorListener = listener; }

    public void prepareAsync() {
        stopRequested = false;
        Thread t = new Thread(() -> {
            try {
                prepare();
                if (!stopRequested) {
                    OnPreparedListener listener = preparedListener;
                    if (listener != null) listener.onPrepared(this);
                }
            } catch (Throwable err) {
                System.err.println("[desktop] MediaPlayer prepare failed: " + err);
                OnErrorListener errListener = errorListener;
                if (errListener != null && !stopRequested) {
                    errListener.onError(this, 1, 0);
                }
            }
        }, "DesktopMediaPlayer-Prepare");
        t.setDaemon(true);
        t.start();
    }

    public void prepare() throws IOException {
        String url;
        byte[] bytes;
        synchronized (lock) {
            url = sourceUrl;
            bytes = sourceBytes;
        }
        if (bytes == null && url != null) {
            bytes = downloadUrl(url);
        }
        if (bytes == null || bytes.length == 0) {
            throw new IOException("No audio bytes available");
        }
        DecodedAudio audio = decodeAudio(bytes);
        synchronized (lock) {
            decodedFormat = audio.format;
            decodedPcm = audio.pcm;
        }
    }

    public void start() {
        AudioFormat fmt;
        byte[] pcm;
        synchronized (lock) {
            fmt = decodedFormat;
            pcm = decodedPcm;
            stopPlaybackLocked();
            if (fmt == null || pcm == null) {
                return;
            }
            stopRequested = false;
            playing = true;
            Thread t = new Thread(() -> runPlayback(fmt, pcm), "DesktopMediaPlayer-Play");
            t.setDaemon(true);
            workerThread = t;
            t.start();
        }
    }

    public void pause() {
        synchronized (lock) {
            stopPlaybackLocked();
        }
    }

    public void stop() {
        synchronized (lock) {
            stopPlaybackLocked();
        }
    }

    public void reset() {
        synchronized (lock) {
            stopPlaybackLocked();
            sourceBytes = null;
            sourceUrl = null;
            decodedFormat = null;
            decodedPcm = null;
        }
    }

    public void release() {
        reset();
        preparedListener = null;
        completionListener = null;
        errorListener = null;
    }

    public boolean isPlaying() {
        return playing;
    }

    private void stopPlaybackLocked() {
        stopRequested = true;
        playing = false;
        SourceDataLine line = activeLine;
        activeLine = null;
        if (line != null) {
            try { line.stop(); } catch (Throwable ignored) { }
            try { line.flush(); } catch (Throwable ignored) { }
            try { line.close(); } catch (Throwable ignored) { }
        }
        workerThread = null;
    }

    private void runPlayback(AudioFormat fmt, byte[] pcm) {
        SourceDataLine line = null;
        try {
            AudioFormat playFmt = fmt;
            byte[] playBytes = pcm;
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, playFmt);
            if (!AudioSystem.isLineSupported(info) && fmt.getChannels() == 1) {
                playFmt = new AudioFormat(
                        fmt.getSampleRate(),
                        16,
                        2,
                        true,
                        false
                );
                playBytes = monoToStereo16Le(pcm);
                info = new DataLine.Info(SourceDataLine.class, playFmt);
            }
            line = (SourceDataLine) AudioSystem.getLine(info);
            synchronized (lock) {
                if (stopRequested) {
                    line.close();
                    return;
                }
                activeLine = line;
            }
            line.open(playFmt);
            line.start();
            int offset = 0;
            while (!stopRequested && offset < playBytes.length) {
                int chunk = Math.min(4096, playBytes.length - offset);
                int written = line.write(playBytes, offset, chunk);
                if (written <= 0) break;
                offset += written;
            }
            if (!stopRequested) {
                line.drain();
            }
            synchronized (lock) {
                if (activeLine == line) {
                    activeLine = null;
                }
                playing = false;
            }
            line.close();
            if (!stopRequested) {
                OnCompletionListener listener = completionListener;
                if (listener != null) listener.onCompletion(this);
            }
        } catch (Throwable err) {
            synchronized (lock) {
                if (activeLine == line) activeLine = null;
                playing = false;
            }
            if (line != null) {
                try { line.close(); } catch (Throwable ignored) { }
            }
            if (!stopRequested) {
                System.err.println("[desktop] MediaPlayer playback failed: " + err);
                OnErrorListener listener = errorListener;
                if (listener != null) listener.onError(this, 1, 0);
            }
        }
    }

    private static byte[] downloadUrl(String url) throws IOException {
        // Android accepts backslashes and unescaped characters, URI does not.
        HttpURLConnection conn = (HttpURLConnection) URI.create(Uri.encode(url, URL_CHARS)).toURL().openConnection();
        conn.setRequestProperty("User-Agent", BROWSER_UA);
        conn.setInstanceFollowRedirects(true);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " for " + url);
            }
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    baos.write(buf, 0, n);
                }
                return baos.toByteArray();
            }
        } finally {
            conn.disconnect();
        }
    }

    private static final class DecodedAudio {
        final AudioFormat format;
        final byte[] pcm;

        DecodedAudio(AudioFormat format, byte[] pcm) {
            this.format = format;
            this.pcm = pcm;
        }
    }

    private static DecodedAudio decodeAudio(byte[] bytes) throws IOException {
        if (isOggOpus(bytes)) {
            return decodeOggOpus(bytes);
        }
        try (AudioInputStream raw = AudioSystem.getAudioInputStream(
                new BufferedInputStream(new ByteArrayInputStream(bytes)))) {
            AudioFormat base = raw.getFormat();
            float sampleRate = base.getSampleRate() > 0f ? base.getSampleRate() : 44100f;
            int channels = base.getChannels() > 0 ? base.getChannels() : 1;
            AudioFormat target = new AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    sampleRate,
                    16,
                    channels,
                    channels * 2,
                    sampleRate,
                    false
            );
            try (AudioInputStream pcmStream = AudioSystem.getAudioInputStream(target, raw);
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = pcmStream.read(buf)) >= 0) {
                    out.write(buf, 0, n);
                }
                return new DecodedAudio(target, out.toByteArray());
            }
        } catch (Exception ex) {
            throw new IOException("Unsupported audio format", ex);
        }
    }

    private static boolean isOggOpus(byte[] bytes) {
        if (bytes.length < 36) return false;
        if (bytes[0] != 'O' || bytes[1] != 'g' || bytes[2] != 'g' || bytes[3] != 'S') return false;
        int limit = Math.min(bytes.length - 8, 128);
        for (int i = 26; i <= limit; i++) {
            if (bytes[i] == 'O' && bytes[i + 1] == 'p' && bytes[i + 2] == 'u'
                    && bytes[i + 3] == 's' && bytes[i + 4] == 'H' && bytes[i + 5] == 'e'
                    && bytes[i + 6] == 'a' && bytes[i + 7] == 'd') {
                return true;
            }
        }
        return false;
    }

    private static DecodedAudio decodeOggOpus(byte[] ogg) throws IOException {
        try {
            int pos = 0;
            int packetIndex = 0;
            int channels = 1;
            OpusDecoder decoder = null;
            ByteArrayOutputStream packetBuf = new ByteArrayOutputStream();
            ByteArrayOutputStream pcmOut = new ByteArrayOutputStream();
            byte[] framePcm = new byte[5760 * 2 * 2];

            while (pos + 27 <= ogg.length) {
                if (ogg[pos] != 'O' || ogg[pos + 1] != 'g'
                        || ogg[pos + 2] != 'g' || ogg[pos + 3] != 'S') {
                    break;
                }
                int segCount = ogg[pos + 26] & 0xFF;
                int headerSize = 27 + segCount;
                if (pos + headerSize > ogg.length) break;

                int dataOffset = pos + headerSize;
                for (int s = 0; s < segCount; s++) {
                    int segLen = ogg[pos + 27 + s] & 0xFF;
                    if (dataOffset + segLen > ogg.length) break;
                    if (segLen > 0) {
                        packetBuf.write(ogg, dataOffset, segLen);
                    }
                    dataOffset += segLen;
                    if (segLen < 255) {
                        byte[] pkt = packetBuf.toByteArray();
                        packetBuf.reset();
                        if (packetIndex == 0) {
                            if (pkt.length >= 10) {
                                int ch = pkt[9] & 0xFF;
                                channels = (ch >= 1 && ch <= 2) ? ch : 1;
                            }
                            decoder = new OpusDecoder(48000, channels);
                        } else if (packetIndex >= 2 && decoder != null && pkt.length > 0) {
                            int samples = decoder.decode(pkt, 0, pkt.length, framePcm, 0, 5760, false);
                            if (samples > 0) {
                                pcmOut.write(framePcm, 0, samples * channels * 2);
                            }
                        }
                        packetIndex++;
                    }
                }
                pos = dataOffset;
            }
            AudioFormat fmt = new AudioFormat(48000f, 16, channels, true, false);
            return new DecodedAudio(fmt, pcmOut.toByteArray());
        } catch (Exception ex) {
            throw new IOException("Failed to decode Ogg Opus stream", ex);
        }
    }

    private static byte[] monoToStereo16Le(byte[] mono) {
        byte[] stereo = new byte[mono.length * 2];
        for (int i = 0; i + 1 < mono.length; i += 2) {
            byte lo = mono[i];
            byte hi = mono[i + 1];
            int out = i * 2;
            stereo[out] = lo;
            stereo[out + 1] = hi;
            stereo[out + 2] = lo;
            stereo[out + 3] = hi;
        }
        return stereo;
    }
}
