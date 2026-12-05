package app.synctube.lan;

import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRouting;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Routes the foreground service's single media track independently of its network stream. */
final class MediaOutputRouter implements AutoCloseable {
    static final AudioAttributes MEDIA = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();

    record State(List<AudioOutputSelection.Device> available, int choice, AudioOutputSelection.Device requested,
                 AudioOutputSelection.Device active, boolean waiting, boolean blocked) {}

    private static final int CHECK_INTERVAL_MS = 100;
    private static final int ROUTING_TIMEOUT_MS = 2500;

    private final AudioManager audio;
    private final Handler main;
    private final Runnable observer;
    private final AudioOutputSelection selection = new AudioOutputSelection();
    private final Map<Integer, AudioDeviceInfo> devices = new HashMap<>();
    private final Runnable verify = this::verifyRoute;
    private List<AudioOutputSelection.Device> available = Collections.emptyList();
    private AudioOutputSelection.Device active;
    private AudioTrack track;
    private long deadline;
    private boolean started;
    private boolean blocked;
    private boolean closed;
    private final AudioRouting.OnRoutingChangedListener routingChanged = this::onRoutingChanged;
    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            refreshDevices();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            refreshDevices();
        }
    };

    MediaOutputRouter(AudioManager audio, Handler main, Runnable observer) {
        this.audio = audio;
        this.main = main;
        this.observer = observer;
        audio.registerAudioDeviceCallback(deviceCallback, main);
        refreshDevices();
    }

    synchronized State state() {
        return new State(available, selection.choice(), selection.target(), active,
                started && active == null && !blocked, blocked);
    }

    synchronized void choose(int id) {
        selection.choose(id, available);
        applyPreference();
        publish();
    }

    synchronized void attach(AudioTrack newTrack) {
        newTrack.setVolume(0f);
        if (closed) return;
        if (track != null) detach(track);
        track = newTrack;
        track.addOnRoutingChangedListener(routingChanged, main);
        applyPreference();
    }

    synchronized void started(AudioTrack newTrack) {
        if (track != newTrack) return;
        started = true;
        deadline = SystemClock.elapsedRealtime() + ROUTING_TIMEOUT_MS;
        verifyRoute();
    }

    synchronized void detach(AudioTrack oldTrack) {
        if (track != oldTrack) return;
        mute();
        oldTrack.removeOnRoutingChangedListener(routingChanged);
        track = null;
        started = false;
        blocked = false;
        main.removeCallbacks(verify);
        publish();
    }

    private synchronized void refreshDevices() {
        if (closed) return;
        AudioOutputSelection.Device previous = selection.target();
        List<AudioOutputSelection.Device> list = new ArrayList<>();
        devices.clear();
        AudioDeviceInfo speaker = null;
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = device.getType();
            if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    || (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE && speaker == null)) {
                speaker = device;
            } else if (isBluetoothMedia(type)) {
                devices.put(device.getId(), device);
                String label = device.getProductName().toString().trim();
                list.add(new AudioOutputSelection.Device(device.getId(),
                        label.isEmpty() ? "Bluetooth audio" : label, true));
            }
        }
        if (speaker != null) {
            devices.put(speaker.getId(), speaker);
            list.add(0, new AudioOutputSelection.Device(speaker.getId(), "Phone speaker", false));
        }
        available = Collections.unmodifiableList(list);
        selection.update(available);
        if (!java.util.Objects.equals(previous, selection.target())) applyPreference();
        else if (started) verifyRoute();
        publish();
    }

    private static boolean isBluetoothMedia(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET
                || type == AudioDeviceInfo.TYPE_BLE_SPEAKER || type == AudioDeviceInfo.TYPE_HEARING_AID;
    }

    private void applyPreference() {
        if (track == null) return;
        mute();
        blocked = false;
        deadline = SystemClock.elapsedRealtime() + ROUTING_TIMEOUT_MS;
        AudioOutputSelection.Device requested = selection.target();
        if (requested != null) track.setPreferredDevice(devices.get(requested.id()));
        verifyRoute();
    }

    private synchronized void onRoutingChanged(AudioRouting source) {
        if (source != track || !started) return;
        mute();
        deadline = SystemClock.elapsedRealtime() + ROUTING_TIMEOUT_MS;
        verifyRoute();
        publish();
    }

    private synchronized void verifyRoute() {
        main.removeCallbacks(verify);
        if (!started) return;
        AudioOutputSelection.Device requested = selection.target();
        if (requested != null && routedExclusivelyTo(requested)) {
            if (active == null) track.setVolume(1f);
            boolean changed = !requested.equals(active) || blocked;
            active = requested;
            blocked = false;
            if (changed) publish();
            return;
        }
        boolean wasAudible = active != null;
        boolean previouslyBlocked = blocked;
        mute();
        blocked = requested == null || SystemClock.elapsedRealtime() >= deadline;
        if (!blocked) main.postDelayed(verify, CHECK_INTERVAL_MS);
        if (wasAudible || blocked != previouslyBlocked) publish();
    }

    private boolean routedExclusivelyTo(AudioOutputSelection.Device requested) {
        if (Build.VERSION.SDK_INT >= 36) {
            List<AudioDeviceInfo> routes = track.getRoutedDevices();
            return routes.size() == 1 && matches(requested, routes.get(0), routes.size());
        }
        // Android 13–15 can flag a duplicated media policy, even though the
        // track itself can report only one device on these versions.
        if (Build.VERSION.SDK_INT >= 33 && audio.getAudioDevicesForAttributes(MEDIA).size() > 1) return false;
        AudioDeviceInfo route = track.getRoutedDevice();
        return route != null && matches(requested, route, 1);
    }

    private static boolean matches(AudioOutputSelection.Device requested, AudioDeviceInfo route, int routeCount) {
        int routedId = route.getId();
        if (!requested.bluetooth() && route.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE) {
            routedId = requested.id();
        }
        return AudioOutputSelection.confirmsExclusiveRoute(requested.id(), routedId, routeCount);
    }

    private void mute() {
        track.setVolume(0f);
        active = null;
    }

    private void publish() {
        if (closed) return;
        main.removeCallbacks(observer);
        main.post(observer);
    }

    @Override
    public synchronized void close() {
        closed = true;
        audio.unregisterAudioDeviceCallback(deviceCallback);
        if (track != null) detach(track);
        main.removeCallbacks(observer);
    }
}
