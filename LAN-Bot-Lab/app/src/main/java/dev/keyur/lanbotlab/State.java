package dev.keyur.lanbotlab;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

final class State {
    private State() {}
    static volatile boolean capturing;
    static volatile long frames;
    static volatile long lastFrameAt;
    static volatile int frameWidth, frameHeight, meanLight;
    static volatile long signature;
    static volatile float fps;
    static volatile String captureStatus = "Not running";
    static volatile boolean visionEnabled = true;
    static volatile boolean gameForeground;
    static volatile VisionEngine.Result visionResult;
    static volatile String visionIssue = "";
    static boolean freshVision() {
        VisionEngine.Result v = visionResult;
        return v != null && gameForeground && capturing && visionEnabled &&
            SystemClock.elapsedRealtime() - v.frameAt < 650;
    }
    static String visionReport() {
        VisionEngine.Result v = visionResult;
        if (!visionEnabled) return "Vision off";
        if (!freshVision() || v == null) return visionIssue.isEmpty() ? "Vision waiting" : visionIssue;
        String gauge = v.hudVisible ? "HP " + v.health + "% · Fuel " + v.fuel + "%"
            : "HUD? " + v.hudBorders + "/4";
        return gauge + " · " + (v.diagnosticOnly ? "Probe " : "Markers ") +
            v.markers.size() + " · bars " + v.barCandidates + " · " + v.processingMs + "ms";
    }
    static volatile String touchStatus = "Touch service disabled";

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("diagnostics", Context.MODE_PRIVATE);
    }
    static String target(Context c) { return prefs(c).getString("target", ""); }
    static String targetLabel(Context c) { return prefs(c).getString("targetLabel", "No game selected"); }
    static void select(Context c, String pkg, String label) {
        prefs(c).edit().putString("target", pkg).putString("targetLabel", label)
                .remove("calPackage").apply();
    }
    static boolean readyFrame() {
        return capturing && lastFrameAt > 0 && SystemClock.elapsedRealtime() - lastFrameAt < 2000;
    }
    static String frameReport() {
        if (!capturing) return captureStatus;
        if (lastFrameAt == 0) return "Waiting for the first frame…";
        if (!readyFrame()) return "Capture stalled";
        return String.format(java.util.Locale.US, "%d × %d  ·  %.1f fps  ·  frames: %d\nSample brightness: %d/255",
                frameWidth, frameHeight, fps, frames, meanLight);
    }
}
