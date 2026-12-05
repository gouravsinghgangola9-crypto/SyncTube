package app.synctube.lan;

import android.media.AudioFormat;
import android.media.AudioTrack;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

final class SystemAudioPlayer implements AutoCloseable {
    interface Events {
        void connected();
        void ended(String message, boolean needsPairing);
    }

    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{22}\\.[A-Fa-f0-9]{64}");
    private static final int RATE = 48000;
    private static final int CHANNEL_MASK = AudioFormat.CHANNEL_OUT_STEREO;
    private static final int ENCODING = AudioFormat.ENCODING_PCM_16BIT;
    private static final int CHUNK_BYTES = RATE / 50 * 4;

    private final String host;
    private final String code;
    private final Events events;
    private final MediaOutputRouter router;
    private volatile boolean closed;
    private volatile HttpsURLConnection connection;
    private AudioTrack output;

    static boolean validCode(String code) {
        return CODE.matcher(code).matches();
    }

    SystemAudioPlayer(String host, String code, MediaOutputRouter router, Events events) {
        this.host = host;
        this.code = code;
        this.router = router;
        this.events = events;
    }

    void start() {
        new Thread(this::play, "SyncTube system audio").start();
    }

    private void play() {
        AudioTrack track = null;
        try {
            String[] credentials = code.split("\\.", 2);
            HttpsURLConnection stream = (HttpsURLConnection)
                    new URL("https", host, 3443, "/system-audio").openConnection();
            connection = stream;
            if (closed) return;
            stream.setConnectTimeout(2500);
            stream.setReadTimeout(3000);
            stream.setInstanceFollowRedirects(false);
            stream.setSSLSocketFactory(pinnedContext(credentials[1]).getSocketFactory());
            // The certificate's full fingerprint authenticates the laptop even when its IP changes.
            stream.setHostnameVerifier((hostname, session) -> host.equals(hostname));
            stream.setRequestProperty("Authorization", "Bearer " + credentials[0]);
            int status = stream.getResponseCode();
            if (status == 401) {
                events.ended("Pair with this laptop again.", true);
                return;
            }
            if (status == 409) {
                events.ended("This laptop already has a listener.", false);
                return;
            }
            if (status != 200 || !"application/x-synctube-pcm".equals(stream.getContentType())) {
                events.ended("The laptop audio stream is unavailable.", false);
                return;
            }

            track = buildTrack();

            byte[] bytes = new byte[CHUNK_BYTES];
            short[] samples = new short[bytes.length / 2];
            try (DataInputStream audio = new DataInputStream(new BufferedInputStream(stream.getInputStream()))) {
                audio.readFully(bytes);
                if (!startOutput(track)) return;
                events.connected();
                while (!closed) {
                    for (int i = 0; i < samples.length; i++) {
                        samples[i] = (short) ((bytes[2 * i] & 0xff) | (bytes[2 * i + 1] << 8));
                    }
                    int offset = 0;
                    boolean recreated = false;
                    while (!closed && offset < samples.length) {
                        int written = track.write(samples, offset, samples.length - offset, AudioTrack.WRITE_BLOCKING);
                        if (written == AudioTrack.ERROR_DEAD_OBJECT && !recreated && !closed) {
                            // Some route changes invalidate the local track. Keep
                            // reading the same HTTPS response on a replacement.
                            releaseOutput(track);
                            track = null;
                            track = buildTrack();
                            if (!startOutput(track)) return;
                            recreated = true;
                            continue;
                        }
                        if (written <= 0) throw new IOException("Android audio output stopped");
                        offset += written;
                    }
                    if (!closed) audio.readFully(bytes);
                }
            }
        } catch (SSLHandshakeException error) {
            if (!closed) events.ended("Pair with this laptop again.", true);
        } catch (IOException | GeneralSecurityException | RuntimeException error) {
            if (!closed) events.ended("Waiting for laptop audio. Run npm run audio on the laptop.", false);
        } finally {
            if (connection != null) connection.disconnect();
            if (track != null) releaseOutput(track);
        }
    }

    private static AudioTrack buildTrack() throws IOException {
        int minimum = AudioTrack.getMinBufferSize(RATE, CHANNEL_MASK, ENCODING);
        if (minimum <= 0) throw new IOException("Unsupported PCM playback format");
        return new AudioTrack.Builder()
                .setAudioAttributes(MediaOutputRouter.MEDIA)
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(RATE).setChannelMask(CHANNEL_MASK).setEncoding(ENCODING).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(minimum, CHUNK_BYTES * 2))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build();
    }

    private synchronized boolean startOutput(AudioTrack track) {
        if (closed) return false;
        router.attach(track);
        output = track;
        track.play();
        router.started(track);
        return true;
    }

    private synchronized void releaseOutput(AudioTrack track) {
        router.detach(track);
        output = null;
        track.release();
    }

    private static SSLContext pinnedContext(String fingerprint) throws GeneralSecurityException {
        byte[] expected = new byte[32];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (byte) Integer.parseInt(fingerprint.substring(2 * i, 2 * i + 2), 16);
        }
        X509TrustManager trust = new X509TrustManager() {
            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("Missing laptop certificate");
                chain[0].checkValidity();
                try {
                    byte[] actual = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                    if (!MessageDigest.isEqual(expected, actual)) {
                        throw new CertificateException("Laptop certificate differs from pairing code");
                    }
                } catch (GeneralSecurityException error) {
                    throw new CertificateException(error);
                }
            }

            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("Client certificates are unsupported");
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[] { trust }, null);
        return tls;
    }

    @Override
    public synchronized void close() {
        closed = true;
        if (output != null) router.detach(output);
    }
}
