package dev.keyur.lanbotlab;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class MainActivity extends Activity {
    private static final int CAPTURE_REQUEST = 11;
    private static final int NOTIFICATION_REQUEST = 12;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView targetStatus, projectionStatus, gesturesStatus;
    private Button captureButton, openButton;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            drawStatus();
            handler.postDelayed(this, 400);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(18), dp(22), dp(22));
        scroll.addView(body);
        body.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets safe = insets.getInsets(
                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            body.setPadding(dp(22) + safe.left, dp(18) + safe.top,
                dp(22) + safe.right, dp(22) + safe.bottom);
            return insets;
        });
        setContentView(scroll);
        TextView title = text("LAN Bot Lab", 30, "#F1F6F3");
        title.setTypeface(null, Typeface.BOLD);
        body.addView(title);
        body.addView(text("Android 16 · v0.2.2 · vision probe + hold tests", 14, "#A6B7BF"));
        addSpace(body, 22);
        card(body, "1   Game", "Select the installed classic game. Use only an agreed private LAN match.");
        targetStatus = text("", 15, "#E2F1EB"); body.addView(targetStatus);
        button(body, "Choose Mini Militia", v -> pickGame(), false);
        addSpace(body, 18);
        card(body, "2   Touch control", "Enable the optional accessibility service. It does not read window contents.");
        gesturesStatus = text("", 15, "#E2F1EB"); body.addView(gesturesStatus);
        button(body, "Open accessibility settings",
            v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)), false);
        addSpace(body, 18);
        card(body, "3   Screen capture", "Grant whole-screen capture. Pixels are sampled in memory only; nothing is recorded or uploaded.");
        projectionStatus = text("", 15, "#E2F1EB"); body.addView(projectionStatus);
        captureButton = button(body, "Start screen capture", v -> requestProjection(), true);
        button(body, "Stop capture", v -> stopService(new Intent(this, CaptureService.class)), false);
        addSpace(body, 18);
        card(body, "4   In-game diagnostic", "Open the game and enter a private practice match. The bottom panel displays the vision diagnostic. Tap Vision to toggle it. To retest touches, tap Calibrate and mark each joystick center and its full-deflection point.");
        openButton = button(body, "Open selected game", v -> openGame(), true);
        body.addView(text("Vision highlights candidate labels: cyan = strict, amber = unverified probe. The panel reports HUD and red-bar diagnostics. It never drives the joysticks. Move, Aim and Both hold are manual 1.5-second hold tests in the calibrated direction, not autonomous commands.", 14, "#A6B7BF"));
        addSpace(body, 12);
        drawStatus();
    }
    @Override protected void onResume() {
        super.onResume(); handler.removeCallbacks(refresh); handler.post(refresh);
    }
    @Override protected void onPause() {
        handler.removeCallbacks(refresh); super.onPause();
    }
    private void drawStatus() {
        if (targetStatus == null) return;
        targetStatus.setText(State.targetLabel(this));
        projectionStatus.setText(State.frameReport());
        gesturesStatus.setText(TouchService.connected ? State.touchStatus : "Disabled");
        captureButton.setEnabled(!State.capturing);
        openButton.setEnabled(State.capturing && TouchService.connected && !State.target(this).isEmpty());
    }
    private void pickGame() {
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, String> matches = new LinkedHashMap<>();
        for (ResolveInfo info : getPackageManager().queryIntentActivities(query, 0)) {
            String pkg = info.activityInfo.packageName;
            String label = info.loadLabel(getPackageManager()).toString();
            String q = (pkg + " " + label).toLowerCase(Locale.ROOT).replace(" ", "");
            if (q.contains("minimilitia") || q.contains("doodlearmy") || pkg.equals("com.appsomniacs.da2"))
                matches.put(pkg, label);
        }
        if (matches.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Game not detected")
                .setMessage("No matching Mini Militia launcher was found. Keep your existing game installed and tell us its exact app name and package.")
                .setPositiveButton("OK", null).show();
            return;
        }
        ArrayList<String> packages = new ArrayList<>(matches.keySet());
        String[] names = new String[packages.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = matches.get(packages.get(i)) + "\n" + packages.get(i);
        new AlertDialog.Builder(this).setTitle("Choose the original installed game")
            .setItems(names, (d, i) -> {
                String pkg = packages.get(i); State.select(this, pkg, matches.get(pkg)); drawStatus();
            }).setNegativeButton("Cancel", null).show();
    }
    private void openGame() {
        if (!State.capturing || !TouchService.connected) return;
        Intent launch = getPackageManager().getLaunchIntentForPackage(State.target(this));
        if (launch == null) { Toast.makeText(this, "Game unavailable", Toast.LENGTH_LONG).show(); return; }
        startActivity(launch);
    }
    private void requestProjection() {
        if (State.capturing) return;
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !State.prefs(this).getBoolean("askedNotification", false)) {
            State.prefs(this).edit().putBoolean("askedNotification", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
        } else launchProjectionConsent();
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == NOTIFICATION_REQUEST) launchProjectionConsent();
    }
    private void launchProjectionConsent() {
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        Intent ask = Build.VERSION.SDK_INT >= 34
            ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            : manager.createScreenCaptureIntent();
        startActivityForResult(ask, CAPTURE_REQUEST);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CAPTURE_REQUEST) return;
        if (result != RESULT_OK || data == null) {
            State.captureStatus = "Screen capture permission not granted"; drawStatus(); return;
        }
        if (State.capturing) return;
        Intent command = new Intent(this, CaptureService.class)
            .putExtra(CaptureService.EXTRA_CODE, result)
            .putExtra(CaptureService.EXTRA_DATA, data);
        startForegroundService(command);
    }
    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }
    private TextView text(String value, int size, String color) {
        TextView t = new TextView(this); t.setText(value); t.setTextSize(size);
        t.setTextColor(Color.parseColor(color)); t.setLineSpacing(dp(3), 1f);
        t.setPadding(0, dp(3), 0, dp(5)); return t;
    }
    private void card(LinearLayout body, String title, String details) {
        TextView t = text(title, 21, "#62D9B4"); t.setTypeface(null, Typeface.BOLD); body.addView(t);
        body.addView(text(details, 15, "#A6B7BF"));
    }
    private void addSpace(LinearLayout body, int height) {
        View space = new View(this); body.addView(space, new LinearLayout.LayoutParams(1, dp(height)));
    }
    private Button button(LinearLayout body, String label, View.OnClickListener listener, boolean primary) {
        Button b = new Button(this); b.setText(label); b.setAllCaps(false);
        GradientDrawable bg = new GradientDrawable(); bg.setCornerRadius(dp(12));
        bg.setColor(Color.parseColor(primary ? "#62D9B4" : "#263740"));
        b.setBackground(bg); b.setTextColor(Color.parseColor(primary ? "#101D1A" : "#E2F1EB"));
        b.setMinHeight(dp(48)); b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(50));
        lp.topMargin = dp(8); body.addView(b, lp); return b;
    }
}
