package app.synctube.lan;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

public final class AudioPlaybackService extends Service {
    static final String PAIRING_PREFERENCES = "MainActivity";
    static final String PAIRING_KEY = "audio-pairing";
    static final String PAIRED_ADDRESS = "audio-laptop-address";
    static final String PAIRED_NAME = "audio-laptop-name";

    private static final String CHANNEL = "laptop-audio";
    private static final String STOP = "app.synctube.lan.STOP_AUDIO";
    private static final int NOTIFICATION_ID = 1;
    private static final long RETRY_DELAY_MS = 2000;
    private static final long MAX_RETRY_MS = 60_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final LocalBinder binder = new LocalBinder();
    private final Runnable retry = this::connect;
    private NotificationManager notifications;
    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;
    private MediaOutputRouter outputRouter;
    private SystemAudioPlayer player;
    private Runnable observer;
    private ServerDiscovery.Laptop laptop;
    private String code;
    private String message = "Laptop audio stopped.";
    private boolean needsPairing;
    private boolean running;
    private boolean outputBlocked;
    private int playbackState = PlaybackState.STATE_STOPPED;
    private int attempt;
    private long firstFailure;

    final class LocalBinder extends Binder {
        AudioPlaybackService service() {
            return AudioPlaybackService.this;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Laptop audio", NotificationManager.IMPORTANCE_LOW));
        wakeLock = getSystemService(PowerManager.class).newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "SyncTube:LaptopAudio");
        outputRouter = new MediaOutputRouter(getSystemService(AudioManager.class), main, this::outputChanged);
        mediaSession = new MediaSession(this, "SyncTube");
        mediaSession.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Laptop audio").build());
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override
            public void onStop() {
                stopPlayback();
            }

            @Override
            public void onPause() {
                stopPlayback();
            }

            @Override
            public void onCustomAction(String action, Bundle extras) {
                if (STOP.equals(action)) stopPlayback();
            }
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) stopPlayback();
        return START_NOT_STICKY;
    }

    void observe(Runnable listener) {
        observer = listener;
    }

    ServerDiscovery.Laptop laptop() { return laptop; }
    String message() { return message; }
    boolean isRunning() { return running; }
    boolean needsPairing() { return needsPairing; }
    int playbackState() { return playbackState; }

    MediaOutputRouter.State outputState() {
        return outputRouter.state();
    }

    void selectOutput(int id) {
        outputRouter.choose(id);
    }

    void play(ServerDiscovery.Laptop selected, String credential) {
        if (running && selected.equals(laptop) && credential.equals(code)) return;
        closeConnection();
        laptop = selected;
        code = credential;
        firstFailure = 0;
        needsPairing = false;

        // Called through the local binder by a visible activity. Starting the
        // service keeps it alive after that activity unbinds.
        startForegroundService(new Intent(this, AudioPlaybackService.class));
        running = true;
        message = "Connecting to laptop audio…";
        mediaSession.setActive(true);
        setMediaState(PlaybackState.STATE_CONNECTING);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            startForeground(NOTIFICATION_ID, notification());
        }
        notifyObserver();
        connect();
    }

    void stopPlayback() {
        finishPlayback("Laptop audio stopped.", false);
    }

    void retryNow() {
        if (running && playbackState == PlaybackState.STATE_BUFFERING && player == null) {
            main.removeCallbacks(retry);
            update("Reconnecting to laptop audio…", PlaybackState.STATE_BUFFERING);
            connect();
        }
    }

    private void connect() {
        if (!running) return;
        int currentAttempt = ++attempt;
        player = new SystemAudioPlayer(laptop.address(), code, outputRouter, new SystemAudioPlayer.Events() {
            @Override
            public void connected() {
                main.post(() -> {
                    if (!running || currentAttempt != attempt) return;
                    firstFailure = 0;
                    if (!wakeLock.isHeld()) wakeLock.acquire();
                    getSharedPreferences(PAIRING_PREFERENCES, MODE_PRIVATE).edit()
                            .putString(PAIRING_KEY, code)
                            .putString(PAIRED_ADDRESS, laptop.address())
                            .putString(PAIRED_NAME, laptop.name())
                            .apply();
                    update("Playing laptop audio", PlaybackState.STATE_PLAYING);
                });
            }

            @Override
            public void ended(String error, boolean pairingRequired) {
                main.post(() -> {
                    if (!running || currentAttempt != attempt) return;
                    closeConnection();
                    if (pairingRequired) {
                        finishPlayback(error, true);
                        return;
                    }
                    long now = SystemClock.elapsedRealtime();
                    if (firstFailure == 0) firstFailure = now;
                    if (now - firstFailure >= MAX_RETRY_MS) {
                        finishPlayback(error, false);
                        return;
                    }
                    update(error, PlaybackState.STATE_BUFFERING);
                    main.postDelayed(retry, RETRY_DELAY_MS);
                });
            }
        });
        player.start();
    }

    private void finishPlayback(String text, boolean pairingRequired) {
        running = false;
        code = null;
        needsPairing = pairingRequired;
        message = text;
        closeConnection();
        setMediaState(PlaybackState.STATE_STOPPED);
        mediaSession.setActive(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        notifyObserver();
    }

    private void closeConnection() {
        main.removeCallbacks(retry);
        attempt++;
        if (player != null) {
            player.close();
            player = null;
        }
        if (wakeLock.isHeld()) wakeLock.release();
    }

    private void update(String text, int playbackState) {
        message = text;
        setMediaState(playbackState);
        notifications.notify(NOTIFICATION_ID, notification());
        notifyObserver();
    }

    private void setMediaState(int state) {
        playbackState = state;
        mediaSession.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP)
                .addCustomAction(STOP, "Stop", android.R.drawable.ic_menu_close_clear_cancel)
                .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, state == PlaybackState.STATE_PLAYING ? 1 : 0)
                .build());
    }

    private Notification notification() {
        Intent showApp = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 0, showApp, PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, AudioPlaybackService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_waveform)
                .setLargeIcon(Icon.createWithResource(this, R.drawable.ic_synctube))
                .setContentTitle("Laptop audio")
                .setContentText(outputBlocked ? "Muted until Android confirms one audio output" : message)
                .setContentIntent(open)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setOnlyAlertOnce(true)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                        "Stop", stop).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0))
                .build();
    }

    private void notifyObserver() {
        if (observer != null) observer.run();
    }

    private void outputChanged() {
        boolean blocked = outputRouter.state().blocked();
        if (blocked != outputBlocked) {
            outputBlocked = blocked;
            if (running) notifications.notify(NOTIFICATION_ID, notification());
        }
        notifyObserver();
    }

    @Override
    public void onDestroy() {
        running = false;
        closeConnection();
        outputRouter.close();
        main.removeCallbacksAndMessages(null);
        mediaSession.release();
        super.onDestroy();
    }
}
