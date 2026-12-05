package app.synctube.lan;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService discovery = Executors.newSingleThreadExecutor();
    private final Runnable retry = this::search;
    private final ServiceConnection audioConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            audioService = ((AudioPlaybackService.LocalBinder) binder).service();
            audioService.observe(MainActivity.this::renderAudioStatus);
            if (selectedLaptop == null && player == null && audioService.isRunning()) {
                openSystemAudio(audioService.laptop(), false);
            } else if (selectedLaptop == null) {
                search();
            } else {
                renderAudioStatus();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            audioService = null;
            renderAudioStatus();
        }
    };

    private SyncTubeViews ui;
    private LinearLayout root;
    private LinearLayout finderCards;
    private TextView finderStatus;
    private Button discoveryHelp;
    private Button finderYoutube;
    private ImageButton refreshButton;
    private List<ServerDiscovery.Laptop> nearby = Collections.emptyList();
    private boolean autoConnect;
    private WebView player;
    private AlertDialog laptopPicker;
    private AlertDialog outputPicker;
    private AudioPlaybackService audioService;
    private boolean audioBound;
    private ServerDiscovery.Laptop selectedLaptop;
    private String pairingCode;
    private TextView screenTitle;
    private LinearLayout pairingPanel;
    private LinearLayout playbackPanel;
    private TextView pairingError;
    private TextView audioStatus;
    private TextView playbackHint;
    private EditText pairingInput;
    private Button pairButton;
    private Button playbackButton;
    private Button outputButton;
    private TextView outputStatus;
    private boolean active;
    private boolean searching;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        ui = new SyncTubeViews(this);
        root = ui.column();
        root.setBackgroundColor(ui.color(R.color.app_background));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            }
            return insets;
        });
        setContentView(root);
        showFinder(true);
    }

    @Override
    protected void onStart() {
        super.onStart();
        active = true;
        audioBound = bindService(new Intent(this, AudioPlaybackService.class), audioConnection, BIND_AUTO_CREATE);
    }

    @Override
    protected void onStop() {
        active = false;
        main.removeCallbacks(retry);
        if (outputPicker != null) outputPicker.dismiss();
        if (audioService != null) audioService.observe(null);
        if (audioBound) unbindService(audioConnection);
        audioService = null;
        audioBound = false;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        discovery.shutdownNow();
        if (laptopPicker != null) laptopPicker.dismiss();
        closePlayer();
        super.onDestroy();
    }

    private SharedPreferences pairingPreferences() {
        return getSharedPreferences(AudioPlaybackService.PAIRING_PREFERENCES, MODE_PRIVATE);
    }

    private void showFinder(boolean connectAutomatically) {
        selectedLaptop = null;
        pairingCode = null;
        autoConnect = connectAutomatically;
        nearby = Collections.emptyList();
        closePlayer();
        root.removeAllViews();
        LinearLayout content = ui.page(root);

        LinearLayout heading = ui.row();
        TextView title = ui.text("Nearby laptops", 27, R.color.app_text, true);
        heading.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        refreshButton = ui.refresh();
        refreshButton.setOnClickListener(view -> search());
        heading.addView(refreshButton, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)));
        ui.add(content, heading, 0);
        ui.add(content, ui.text("Connect both devices to the same Wi-Fi or hotspot.",
                15, R.color.app_secondary, false), 4);

        finderCards = ui.column();
        ui.add(content, finderCards, 16);
        finderStatus = ui.text("Searching for laptops…", 16, R.color.app_secondary, true);
        ui.add(content, finderStatus, 12);

        discoveryHelp = ui.action("How it works", false);
        discoveryHelp.setOnClickListener(view -> new AlertDialog.Builder(this)
                .setTitle("Connect your laptop")
                .setMessage("Start npm run audio on your laptop and put both devices on the same Wi-Fi or hotspot. "
                        + "Open a second terminal and run npm run audio:pair the first time you connect.")
                .setPositiveButton("Done", null)
                .show());
        discoveryHelp.setVisibility(View.GONE);
        ui.add(content, discoveryHelp, 16);

        finderYoutube = ui.action("YouTube player", false);
        finderYoutube.setOnClickListener(view -> chooseYouTubeLaptop());
        finderYoutube.setVisibility(View.GONE);
        ui.add(content, finderYoutube, 20);
    }

    private void search() {
        if (!active || audioService == null || searching || player != null || selectedLaptop != null) return;
        main.removeCallbacks(retry);
        searching = true;
        refreshButton.setEnabled(false);
        refreshButton.setAlpha(0.55f);
        finderStatus.setVisibility(View.VISIBLE);
        finderStatus.setText("Searching for laptops…");
        discovery.execute(() -> {
            List<ServerDiscovery.Laptop> hosts;
            try {
                hosts = ServerDiscovery.findServers(ServerDiscovery.PORT);
            } catch (IOException error) {
                hosts = Collections.emptyList();
            }
            List<ServerDiscovery.Laptop> results = hosts;
            main.post(() -> finishSearch(results));
        });
    }

    private void finishSearch(List<ServerDiscovery.Laptop> hosts) {
        searching = false;
        if (!active || isFinishing() || isDestroyed() || selectedLaptop != null || player != null) return;
        refreshButton.setEnabled(true);
        refreshButton.setAlpha(1f);
        nearby = hosts;
        finderCards.removeAllViews();
        discoveryHelp.setVisibility(hosts.isEmpty() ? View.VISIBLE : View.GONE);
        finderYoutube.setVisibility(hosts.isEmpty() ? View.GONE : View.VISIBLE);
        if (hosts.isEmpty()) {
            finderStatus.setText("No nearby laptops found. Make sure npm run audio is running on your laptop.");
            main.postDelayed(retry, 3500);
            return;
        }
        finderStatus.setVisibility(View.GONE);
        if (autoConnect) {
            ServerDiscovery.Laptop paired = pairedLaptop(hosts);
            if (paired != null) {
                openSystemAudio(paired, true);
                return;
            }
        }
        for (ServerDiscovery.Laptop laptop : hosts) {
            TextView address = ui.text(laptop.address(), 14, R.color.app_secondary, false);
            ui.add(finderCards, ui.laptopCard(laptop.title(), address,
                    () -> openSystemAudio(laptop, true)), 8);
        }
    }

    private ServerDiscovery.Laptop pairedLaptop(List<ServerDiscovery.Laptop> hosts) {
        SharedPreferences saved = pairingPreferences();
        if (!SystemAudioPlayer.validCode(saved.getString(AudioPlaybackService.PAIRING_KEY, ""))) return null;
        String address = saved.getString(AudioPlaybackService.PAIRED_ADDRESS, "");
        String name = saved.getString(AudioPlaybackService.PAIRED_NAME, "");
        ServerDiscovery.Laptop namedMatch = null;
        int matchingNames = 0;
        for (ServerDiscovery.Laptop laptop : hosts) {
            if (laptop.address().equals(address)
                    && (name.isEmpty() || laptop.name().isEmpty() || name.equals(laptop.name()))) return laptop;
            if (!name.isEmpty() && name.equals(laptop.name())) {
                namedMatch = laptop;
                matchingNames++;
            }
        }
        if (matchingNames == 1) return namedMatch;
        // Older apps and relays did not save and advertise names. TLS still
        // verifies the paired laptop when its address has changed.
        if (hosts.size() == 1 && (address.isEmpty() || name.isEmpty() || hosts.get(0).name().isEmpty())) {
            return hosts.get(0);
        }
        return null;
    }

    private void chooseYouTubeLaptop() {
        List<ServerDiscovery.Laptop> choices = nearby;
        if (choices.size() == 1) {
            openPlayer(choices.get(0).address());
        } else if (!choices.isEmpty()) {
            String[] labels = choices.stream()
                    .map(laptop -> laptop.title() + " · " + laptop.address()).toArray(String[]::new);
            laptopPicker = new AlertDialog.Builder(this)
                    .setTitle("Choose a laptop")
                    .setItems(labels, (dialog, index) -> openPlayer(choices.get(index).address()))
                    .setNegativeButton("Cancel", null)
                    .create();
            laptopPicker.setOnDismissListener(dialog -> laptopPicker = null);
            laptopPicker.show();
        }
    }

    private void openSystemAudio(ServerDiscovery.Laptop laptop, boolean autoplay) {
        main.removeCallbacks(retry);
        root.removeAllViews();
        selectedLaptop = laptop;
        SharedPreferences saved = pairingPreferences();
        String lastAddress = saved.getString(AudioPlaybackService.PAIRED_ADDRESS, "");
        String lastName = saved.getString(AudioPlaybackService.PAIRED_NAME, "");
        boolean matchesPairing = lastAddress.isEmpty() || lastName.isEmpty()
                || laptop.name().isEmpty() || lastName.equals(laptop.name());
        pairingCode = matchesPairing ? saved.getString(AudioPlaybackService.PAIRING_KEY, "") : "";
        LinearLayout content = ui.page(root);
        screenTitle = ui.text("", 27, R.color.app_text, true);
        ui.add(content, screenTitle, 0);
        buildPairingPanel(content);
        buildPlaybackPanel(content);

        Button find = ui.action("Find another laptop", false);
        find.setOnClickListener(view -> {
            if (audioService != null && audioService.isRunning()) audioService.stopPlayback();
            showFinder(false);
            search();
        });
        ui.add(content, find, 12);

        Button youtube = ui.action("YouTube player", false);
        youtube.setOnClickListener(view -> {
            if (audioService != null && audioService.isRunning()) audioService.stopPlayback();
            openPlayer(laptop.address());
        });
        ui.add(content, youtube, 12);
        renderAudioStatus();
        if (autoplay && SystemAudioPlayer.validCode(pairingCode)) startAudio();
    }

    private void buildPairingPanel(LinearLayout content) {
        pairingPanel = ui.column();
        ui.add(content, pairingPanel, 12);
        ui.add(pairingPanel, ui.text("On your laptop, run:", 15, R.color.app_secondary, false), 0);

        TextView command = ui.text("npm run audio:pair", 16, R.color.app_text, false);
        command.setTypeface(Typeface.MONOSPACE);
        command.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        command.setBackground(ui.surface(R.color.app_surface, 0));
        command.setTextIsSelectable(true);
        ui.add(pairingPanel, command, 8);

        pairingInput = new EditText(this);
        pairingInput.setSingleLine();
        pairingInput.setHint("Paste pairing code");
        pairingInput.setTextColor(ui.color(R.color.app_text));
        pairingInput.setHintTextColor(ui.color(R.color.app_secondary));
        pairingInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        pairingInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        pairingInput.setSaveEnabled(false);
        pairingInput.setMinHeight(ui.dp(52));
        pairingInput.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
        pairingInput.setBackground(ui.surface(R.color.app_background, R.color.app_border));
        ui.add(pairingPanel, pairingInput, 20);

        pairingError = ui.text("", 14, R.color.app_error, false);
        pairingError.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        pairingError.setVisibility(View.GONE);
        ui.add(pairingPanel, pairingError, 6);

        pairButton = ui.action("Pair and play", true);
        pairButton.setOnClickListener(view -> {
            String code = pairingInput.getText().toString().trim();
            if (!SystemAudioPlayer.validCode(code)) {
                showPairingError("Paste the full pairing code, including both parts.");
                return;
            }
            pairingCode = code;
            showPairingError("");
            android.view.inputmethod.InputMethodManager keyboard =
                    getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(pairingInput.getWindowToken(), 0);
            startAudio();
            if (audioService != null && audioService.isRunning()) pairingInput.setText("");
        });
        ui.add(pairingPanel, pairButton, 16);
    }

    private void showPairingError(String error) {
        pairingError.setText(error);
        pairingError.setVisibility(error.isEmpty() ? View.GONE : View.VISIBLE);
        pairingInput.setBackground(ui.surface(R.color.app_background,
                error.isEmpty() ? R.color.app_border : R.color.app_error));
    }

    private void buildPlaybackPanel(LinearLayout content) {
        playbackPanel = ui.column();
        ui.add(content, playbackPanel, 20);
        audioStatus = ui.text("", 15, R.color.app_secondary, true);
        audioStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.add(playbackPanel, ui.laptopCard(selectedLaptop.title(), audioStatus, null), 0);
        playbackHint = ui.text("", 15, R.color.app_secondary, false);
        ui.add(playbackPanel, playbackHint, 12);

        playbackButton = ui.action("Play laptop audio", true);
        playbackButton.setOnClickListener(view -> {
            if (audioService == null) return;
            if (audioService.playbackState() == PlaybackState.STATE_BUFFERING) audioService.retryNow();
            else if (audioService.isRunning()) audioService.stopPlayback();
            else startAudio();
        });
        ui.add(playbackPanel, playbackButton, 20);

        outputButton = ui.action("Audio output", false);
        outputButton.setOnClickListener(view -> showOutputPicker());
        ui.add(playbackPanel, outputButton, 12);
        outputStatus = ui.text("", 14, R.color.app_secondary, false);
        outputStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        ui.add(playbackPanel, outputStatus, 6);
    }

    private void showOutputPicker() {
        if (audioService == null) return;
        MediaOutputRouter.State state = audioService.outputState();
        List<AudioOutputSelection.Device> devices = state.available();
        String[] labels = new String[devices.size() + 1];
        labels[0] = "Automatic";
        int checked = 0;
        for (int i = 0; i < devices.size(); i++) {
            AudioOutputSelection.Device device = devices.get(i);
            labels[i + 1] = device.label();
            if (device.id() == state.choice()) checked = i + 1;
        }
        outputPicker = new AlertDialog.Builder(this)
                .setTitle("Audio output")
                .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                    if (audioService != null) {
                        int id = index == 0 ? AudioOutputSelection.AUTOMATIC : devices.get(index - 1).id();
                        audioService.selectOutput(id);
                    }
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .create();
        outputPicker.setOnDismissListener(dialog -> outputPicker = null);
        outputPicker.show();
    }

    private void renderOutputStatus(MediaOutputRouter.State state) {
        outputButton.setEnabled(state != null && !state.available().isEmpty());
        String status = "";
        if (state != null) {
            if (state.active() != null) {
                status = "Playing through " + state.active().label();
            } else if (state.blocked()) {
                status = "Audio is muted. Android could not confirm the selected output alone.";
            } else if (state.waiting() && state.requested() != null) {
                status = "Switching to " + state.requested().label() + "…";
            } else if (state.requested() != null) {
                status = "Selected: " + state.requested().label();
            }
        }
        outputStatus.setText(status);
        outputStatus.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void renderAudioStatus() {
        if (selectedLaptop == null) return;
        boolean current = audioService != null && audioService.laptop() != null
                && selectedLaptop.address().equals(audioService.laptop().address());
        boolean running = current && audioService.isRunning();
        boolean rejected = current && audioService.needsPairing();
        if (rejected) pairingCode = "";
        boolean pairingRequired = !running && !SystemAudioPlayer.validCode(pairingCode);
        screenTitle.setText(pairingRequired ? "Pair with your laptop" : "Laptop audio");
        pairingPanel.setVisibility(pairingRequired ? View.VISIBLE : View.GONE);
        playbackPanel.setVisibility(pairingRequired ? View.GONE : View.VISIBLE);
        pairButton.setEnabled(audioService != null);
        if (pairingRequired) {
            if (rejected) showPairingError("Invalid pairing code. Get the current code from this laptop and try again.");
            return;
        }

        MediaOutputRouter.State output = audioService == null ? null : audioService.outputState();
        int state = current ? audioService.playbackState() : PlaybackState.STATE_STOPPED;
        String detail = current ? audioService.message() : "";
        switch (state) {
            case PlaybackState.STATE_PLAYING ->
                    showPlayback(output != null && output.active() != null ? "●  Playing" : "●  Connected",
                            R.color.app_accent,
                            "Audio continues when you lock your phone.", "Stop audio");
            case PlaybackState.STATE_BUFFERING ->
                    showPlayback("●  Reconnecting…", R.color.app_waiting, detail, "Retry now");
            case PlaybackState.STATE_CONNECTING ->
                    showPlayback("Connecting…", R.color.app_secondary, "", "Cancel");
            default ->
                    showPlayback("Stopped", R.color.app_secondary,
                            "Laptop audio stopped.".equals(detail) ? "" : detail, "Play laptop audio");
        }
        playbackButton.setEnabled(audioService != null);
        renderOutputStatus(output);
    }

    private void showPlayback(String status, int color, String detail, String action) {
        audioStatus.setText(status);
        audioStatus.setTextColor(ui.color(color));
        playbackHint.setText(detail);
        playbackHint.setVisibility(detail.isEmpty() ? View.GONE : View.VISIBLE);
        playbackButton.setText(action);
    }

    private void startAudio() {
        if (active && audioService != null && SystemAudioPlayer.validCode(pairingCode)) {
            try {
                audioService.play(selectedLaptop, pairingCode);
            } catch (IllegalStateException error) {
                renderAudioStatus();
                if (pairingPanel.getVisibility() == View.VISIBLE) showPairingError("Tap Pair and play to try again.");
                else showPlayback("Stopped", R.color.app_secondary, "Could not start audio. Try again.", "Play laptop audio");
            }
        }
    }

    private void openPlayer(String host) {
        main.removeCallbacks(retry);
        selectedLaptop = null;
        pairingCode = null;
        root.removeAllViews();
        ui.header(root);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Button disconnect = ui.action("Find a laptop", false);
        disconnect.setOnClickListener(view -> {
            showFinder(false);
            search();
        });
        root.addView(disconnect);

        player = new WebView(this);
        player.getSettings().setJavaScriptEnabled(true);
        player.getSettings().setDomStorageEnabled(true);
        player.getSettings().setMediaPlaybackRequiresUserGesture(false);
        player.getSettings().setAllowFileAccess(false);
        player.getSettings().setAllowContentAccess(false);
        player.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (request.isForMainFrame()) {
                    return !"http".equals(uri.getScheme()) || !host.equals(uri.getHost())
                            || uri.getPort() != ServerDiscovery.PORT;
                }
                return !"https".equals(uri.getScheme()) && !"about".equals(uri.getScheme());
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) rediscoverAfterError(view);
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            WebResourceResponse response) {
                if (request.isForMainFrame()) rediscoverAfterError(view);
            }
        });
        root.addView(player, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        player.loadUrl("http://" + host + ":" + ServerDiscovery.PORT + "/?client=android");
    }

    private void rediscoverAfterError(WebView failedPlayer) {
        main.post(() -> {
            if (failedPlayer == player && !isFinishing() && !isDestroyed()) {
                showFinder(false);
                finderStatus.setText("Connection lost. Looking for your laptop again…");
                if (active) main.postDelayed(retry, 1500);
            }
        });
    }

    private void closePlayer() {
        if (player == null) return;
        WebView closing = player;
        player = null;
        root.removeView(closing);
        closing.stopLoading();
        closing.destroy();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
