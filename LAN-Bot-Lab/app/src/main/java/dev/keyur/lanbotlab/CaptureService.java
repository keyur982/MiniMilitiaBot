package dev.keyur.lanbotlab;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;

import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CaptureService extends Service {
    static final String EXTRA_CODE = "projectionCode", EXTRA_DATA = "projectionData";
    private static final String STOP = "dev.keyur.lanbotlab.STOP_CAPTURE";
    private static final String CHANNEL = "projection";
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private int density, width, height;
    private long rateStart, rateCount;
    private boolean cleaning;
    private final ExecutorService visionWorker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean visionBusy = new AtomicBoolean(false);
    private final VisionEngine vision = new VisionEngine();
    private byte[] visionBytes;
    private long lastVisionAt;
    private volatile int visionGeneration;
    private static final int VISION_INTERVAL_MS = 125; // at most 8 analyses/s

    private final MediaProjection.Callback callback = new MediaProjection.Callback() {
        @Override public void onStop() { finish("Capture stopped by Android", false); }
        @Override public void onCapturedContentResize(int w, int h) {
            if (display != null && w > 0 && h > 0) {
                try { configureSurface(w, h); }
                catch (RuntimeException e) { finish("Capture resize failed", true); }
            }
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && STOP.equals(intent.getAction())) {
            finish("Stopped", true); return START_NOT_STICKY;
        }
        if (projection != null) return START_NOT_STICKY;
        if (intent == null) { stopSelf(); return START_NOT_STICKY; }
        try {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            Intent data = Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(EXTRA_DATA, Intent.class)
                : (Intent) intent.getParcelableExtra(EXTRA_DATA);
            if (data == null) throw new IllegalArgumentException("Missing consent");
            int code = intent.getIntExtra(EXTRA_CODE, 0);
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(code, data);
            if (projection == null) throw new IllegalStateException("Projection not available");
            projection.registerCallback(callback, main);
            density = getResources().getDisplayMetrics().densityDpi;
            Rect r = getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
            configureSurface(r.width(), r.height());
            display = projection.createVirtualDisplay("LAN Bot Lab capture", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
            if (display == null) throw new IllegalStateException("Display unavailable");
            State.frames = State.lastFrameAt = State.signature = 0;
            State.fps = 0; State.meanLight = 0; rateStart = SystemClock.elapsedRealtime(); rateCount = 0;
            State.captureStatus = "Running";
            State.capturing = true;
        } catch (RuntimeException e) {
            finish("Capture failed: " + e.getClass().getSimpleName(), true);
        }
        return START_NOT_STICKY;
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Screen capture",
            NotificationManager.IMPORTANCE_LOW));
        PendingIntent home = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent stop = PendingIntent.getService(this, 1,
            new Intent(this, CaptureService.class).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL)
            .setContentTitle("LAN Bot Lab · screen capture")
            .setContentText("Local diagnostic only. Nothing saved.")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(home).setOngoing(true)
            .addAction(new Notification.Action.Builder(null, "Stop", stop).build()).build();
    }

    private void configureSurface(int contentWidth, int contentHeight) {
        if (contentWidth <= 0 || contentHeight <= 0) throw new IllegalArgumentException("Invalid dimensions");
        float scale = Math.min(1f, 1280f / Math.max(contentWidth, contentHeight));
        int w = Math.max(2, Math.round(contentWidth * scale));
        int h = Math.max(2, Math.round(contentHeight * scale));
        if (reader != null && width == w && height == h) return;
        ImageReader replacement = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
        replacement.setOnImageAvailableListener(this::onImage, main);
        ImageReader old = reader;
        try {
            if (display != null) {
                display.setSurface(null);
                display.resize(w, h, density);
                display.setSurface(replacement.getSurface());
            }
        } catch (RuntimeException e) {
            replacement.close(); throw e;
        }
        reader = replacement; width = w; height = h;
        visionGeneration++; State.visionResult = null; State.visionIssue = "";
        State.frameWidth = w; State.frameHeight = h; State.lastFrameAt = 0;
        if (old != null) { old.setOnImageAvailableListener(null, null); old.close(); }
    }

    private void onImage(ImageReader source) {
        if (source != reader || cleaning) return;
        try (Image image = source.acquireLatestImage()) {
            if (image == null || !State.capturing) return;
            Image.Plane p = image.getPlanes()[0];
            ByteBuffer bytes = p.getBuffer();
            int pixelStride = p.getPixelStride(), rowStride = p.getRowStride();
            int sum = 0, count = 0;
            long hash = 0xcbf29ce484222325L;
            // Sample a sparse grid for telemetry. Vision separately reuses one RAM-only pixel buffer.
            for (int gy = 1; gy <= 8; gy++) {
                int y = gy * image.getHeight() / 9;
                for (int gx = 1; gx <= 12; gx++) {
                    int x = gx * image.getWidth() / 13;
                    int i = y * rowStride + x * pixelStride;
                    if (i + 2 >= bytes.limit()) continue;
                    int red = bytes.get(i) & 255, green = bytes.get(i+1) & 255, blue = bytes.get(i+2) & 255;
                    sum += (77*red + 150*green + 29*blue) >> 8;
                    hash ^= (red << 16) | (green << 8) | blue; hash *= 0x100000001b3L; count++;
                }
            }
            if (count == 0) return;
            long now = SystemClock.elapsedRealtime();
            State.meanLight = sum / count; State.signature = hash;
            State.frames++; State.lastFrameAt = now; rateCount++;
            maybeAnalyze(bytes, image.getWidth(), image.getHeight(), rowStride, pixelStride, now);
            if (now - rateStart >= 1000) {
                State.fps = (float)(rateCount * 1000.0 / (now - rateStart));
                rateCount = 0; rateStart = now;
            }
        } catch (RuntimeException e) { finish("Frame processing failed", true); }
    }

    private void maybeAnalyze(ByteBuffer bytes, int w, int h, int rowStride, int pixelStride, long now) {
        if (!State.gameForeground || !State.visionEnabled) return;
        if (h >= w) { State.visionIssue = "Vision: capture not landscape"; return; }
        if (now - lastVisionAt < VISION_INTERVAL_MS || !visionBusy.compareAndSet(false, true)) return;
        lastVisionAt = now;
        int ticket = visionGeneration;
        try {
            // Copy only the active analysis frame; never queue more than one.
            ByteBuffer snapshot = bytes.duplicate(); snapshot.position(0);
            int size = snapshot.remaining();
            // The final image row may omit trailing padding.
            if (visionBytes == null || visionBytes.length != size) visionBytes = new byte[size];
            snapshot.get(visionBytes);
            byte[] frame = visionBytes;
            visionWorker.execute(() -> {
                try {
                    VisionEngine.Result result = vision.analyze(frame, w, h, rowStride, pixelStride, now);
                    if (ticket == visionGeneration && State.capturing && State.gameForeground && State.visionEnabled) {
                        State.visionIssue = ""; State.visionResult = result;
                    }
                } catch (RuntimeException e) {
                    if (ticket == visionGeneration) { State.visionResult = null; State.visionIssue = "Vision error: " + e.getClass().getSimpleName(); }
                } finally { visionBusy.set(false); }
            });
        } catch (RuntimeException e) { visionBusy.set(false); State.visionResult = null; State.visionIssue = "Frame copy failed"; }
    }

    private void finish(String reason, boolean stopProjection) {
        if (cleaning) return;
        cleaning = true; visionGeneration++; State.visionResult = null; State.visionIssue = "";
        visionWorker.shutdown(); State.capturing = false; State.captureStatus = reason; State.lastFrameAt = 0;
        if (display != null) { display.release(); display = null; }
        if (reader != null) { reader.setOnImageAvailableListener(null, null); reader.close(); reader = null; }
        if (projection != null) {
            MediaProjection old = projection; projection = null;
            old.unregisterCallback(callback);
            if (stopProjection) old.stop();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy() { finish("Stopped", true); super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}
