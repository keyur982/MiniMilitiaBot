package dev.keyur.lanbotlab;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class TouchService extends AccessibilityService {
    static volatile boolean connected;
    private static final long DRAG_MS = 110;
    private static final long HOLD_MS = 1500;
    private static final int CAL_FORMAT = 2;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windows;
    private LinearLayout panel;
    private CalibrationView calibration;
    private VisionLayer visionLayer;
    private Button visionButton;
    private TextView info;
    private String foreground = "";
    private String calibratedPackage = "";
    private boolean busy;
    private int generation;
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            syncOverlay();
            handler.postDelayed(this, 100);
        }
    };

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        windows = getSystemService(WindowManager.class);
        connected = true;
        State.touchStatus = "Ready; select game and start capture";
        handler.removeCallbacks(heartbeat);
        handler.post(heartbeat);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence source = event.getPackageName();
        if (source == null) { foreground = ""; syncOverlay(); return; }
        String pkg = source.toString();
        CharSequence clazz = event.getClassName();
        // The service's non-focusable overlay may produce accessibility events.
        // It is not a foreground app; the actual setup Activity is.
        if (pkg.equals(getPackageName()) && (panel != null || calibration != null || visionLayer != null)
                && (clazz == null || !MainActivity.class.getName().contentEquals(clazz))) return;
        foreground = pkg;
        syncOverlay();
    }
    private boolean targetActive() {
        String target = State.target(this);
        return !target.isEmpty() && target.equals(foreground) &&
            State.capturing && getSystemService(PowerManager.class).isInteractive() &&
            !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    private void syncOverlay() {
        if (windows == null) return;
        boolean active = targetActive();
        State.gameForeground = active && calibration == null;
        if (!active) {
            State.visionResult = null;
            removeVision();
            if (panel != null || calibration != null || busy) cancelPending();
            removePanel(); removeCalibration();
            return;
        }
        if (calibration != null) { removeVision(); return; }
        if (State.visionEnabled) {
            if (visionLayer == null) showVision();
            if (visionLayer != null) visionLayer.invalidate();
        } else removeVision();
        if (panel == null) showPanel();
        if (info != null) {
            String stat = State.readyFrame()
                ? String.format(java.util.Locale.US, "%.1f fps · %d × %d", State.fps, State.frameWidth, State.frameHeight)
                : "Waiting for captured frame";
            info.setText(stat + " · " + State.touchStatus + "\n" + State.visionReport());
            if (visionButton != null) visionButton.setText(State.visionEnabled ? "Vision on" : "Vision off");
        }
    }
    private Rect screen() { return windows.getMaximumWindowMetrics().getBounds(); }
    @SuppressWarnings("deprecation")
    private int rotation() { return windows.getDefaultDisplay().getRotation(); }
    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private WindowManager.LayoutParams overlayParams(int width, int height) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(width, height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE |
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL |
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        return lp;
    }
    private void showPanel() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(5), dp(3), dp(5), dp(3));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E6222F35")); bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.parseColor("#6689A59D")); outer.setBackground(bg);
        info = new TextView(this); info.setTextColor(Color.WHITE); info.setTextSize(10f);
        info.setGravity(Gravity.CENTER); outer.addView(info);
        LinearLayout buttons = new LinearLayout(this); buttons.setGravity(Gravity.CENTER);
        outer.addView(buttons);
        visionButton = action(buttons, State.visionEnabled ? "Vision on" : "Vision off", v -> {
            State.visionEnabled = !State.visionEnabled;
            State.visionResult = null; syncOverlay();
        });
        action(buttons, "Calibrate", v -> startCalibration());
        action(buttons, "Move", v -> beginTest(true, false));
        action(buttons, "Aim", v -> beginTest(false, true));
        action(buttons, "Both hold", v -> beginTest(true, true));
        action(buttons, "Stop", v -> stopSession());
        WindowManager.LayoutParams lp = overlayParams(-2, -2);
        // Keep the health/fuel/ammo HUD at the top unobstructed.
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL; lp.y = dp(6);
        try {
            windows.addView(outer, lp); panel = outer;
            if (!busy && State.touchStatus.startsWith("Ready")) State.touchStatus = "Ready";
        } catch (RuntimeException e) {
            panel = null; info = null; State.touchStatus = "Overlay unavailable";
        }
    }
    private Button action(LinearLayout row, String text, View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(text); b.setTextSize(11); b.setAllCaps(false); b.setMinWidth(0);
        b.setMinimumWidth(0); b.setPadding(dp(8), 0, dp(8), 0);
        b.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(text.equals("Stop") ? "#9F3F43" : "#3D5960"));
        g.setCornerRadius(dp(6)); b.setBackground(g); b.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(35));
        lp.setMargins(dp(2), dp(2), dp(2), dp(2)); row.addView(b, lp); return b;
    }
    private void removePanel() {
        if (panel != null) {
            try { windows.removeViewImmediate(panel); } catch (RuntimeException ignored) {}
        }
        panel = null; info = null; visionButton = null;
    }
    private void startCalibration() {
        if (!targetActive() || busy) return;
        if (!State.readyFrame()) { State.touchStatus = "Wait for a live frame"; return; }
        Rect r = screen();
        if (r.width() <= r.height()) { State.touchStatus = "Enter landscape gameplay first"; return; }
        removePanel(); removeVision();
        State.gameForeground = false; State.visionResult = null;
        calibratedPackage = State.target(this);
        CalibrationView next = new CalibrationView(r, rotation(), calibratedPackage);
        WindowManager.LayoutParams lp = overlayParams(-1, -1);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        try {
            windows.addView(next, lp); calibration = next;
        } catch (RuntimeException e) { State.touchStatus = "Calibration overlay failed"; syncOverlay(); }
    }
    private void showVision() {
        VisionLayer next = new VisionLayer();
        WindowManager.LayoutParams lp = overlayParams(-1, -1);
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        try { windows.addView(next, lp); visionLayer = next; }
        catch (RuntimeException e) { visionLayer = null; }
    }
    private void removeVision() {
        if (visionLayer != null) {
            try { windows.removeViewImmediate(visionLayer); } catch (RuntimeException ignored) {}
        }
        visionLayer = null;
    }
    private final class VisionLayer extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] location = new int[2];
        VisionLayer() {
            super(TouchService.this);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            VisionEngine.Result result = State.visionResult;
            if (result == null || !State.freshVision()) return;
            Rect bounds = screen();
            float sx = bounds.width() / (float)result.width, sy = bounds.height() / (float)result.height;
            // Never map an app-window or stale orientation capture onto the wrong screen geometry.
            if (Math.abs(sx/sy-1f) > .035f) return;
            getLocationOnScreen(location);
            paint.setColor(result.diagnosticOnly ? Color.rgb(255, 166, 42) : Color.rgb(0, 230, 197));
            paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(dp(2));
            for (VisionEngine.Marker m : result.markers) {
                float cx=bounds.left+sx*m.x-location[0];
                float cy=bounds.top+sy*m.y-location[1];
                float half=Math.max(dp(14),result.height*.060f*sx);
                float top=cy-result.height*.031f*sy, bottom=cy+result.height*.010f*sy;
                float left=cx-half, right=cx+half, corner=dp(7);
                // Nonwhite, nonred corner marks around label/bar, not guessed avatar hitboxes.
                canvas.drawLine(left,top,left+corner,top,paint);
                canvas.drawLine(left,top,left,top+corner,paint);
                canvas.drawLine(right-corner,top,right,top,paint);
                canvas.drawLine(right,top,right,top+corner,paint);
                canvas.drawLine(left,bottom,left+corner,bottom,paint);
                canvas.drawLine(left,bottom-corner,left,bottom,paint);
                canvas.drawLine(right-corner,bottom,right,bottom,paint);
                canvas.drawLine(right,bottom-corner,right,bottom,paint);
            }
        }
    }
    private void removeCalibration() {
        if (calibration != null) {
            try { windows.removeViewImmediate(calibration); } catch (RuntimeException ignored) {}
        }
        calibration = null;
    }

    private void saveCalibration(Rect screen, int rotation, String target, PointF[] points) {
        SharedPreferences.Editor editor = State.prefs(this).edit()
            .putString("calPackage", target).putInt("calWidth", screen.width())
            .putInt("calHeight", screen.height()).putInt("calRotation", rotation)
            .putInt("calFormat", CAL_FORMAT);
        for (int i=0; i<points.length; i++)
            editor.putFloat("calX"+i, points[i].x).putFloat("calY"+i, points[i].y);
        editor.apply();
        State.touchStatus = "Calibrated — choose a hold test";
    }
    private PointF[] loadCalibration(Rect screen) {
        SharedPreferences p = State.prefs(this);
        if (!State.target(this).equals(p.getString("calPackage", "")) ||
            p.getInt("calWidth", -1) != screen.width() ||
            p.getInt("calHeight", -1) != screen.height() ||
            p.getInt("calRotation", -1) != rotation() ||
            p.getInt("calFormat", -1) != CAL_FORMAT) return null;
        PointF[] pts = new PointF[4];
        for(int i=0;i<4;i++) pts[i]=new PointF(p.getFloat("calX"+i,-1),p.getFloat("calY"+i,-1));
        if (!validPair(screen,pts[0],pts[1],false) || !validPair(screen,pts[2],pts[3],true)) return null;
        return pts;
    }
    private boolean validCenter(Rect s, PointF p) {
        return p.x > s.left + dp(12) && p.x < s.right - dp(12) &&
            p.y > s.top + dp(22) && p.y < s.bottom - dp(12);
    }
    private boolean sameSide(Rect s, PointF p, boolean right) {
        return right ? p.x > s.centerX() : p.x < s.centerX();
    }
    private boolean validPair(Rect s, PointF center, PointF end, boolean right) {
        if (!validCenter(s, center) || !validCenter(s, end) ||
            !sameSide(s,center,right) || !sameSide(s,end,right)) return false;
        double distance=Math.hypot(end.x-center.x,end.y-center.y);
        return distance >= s.height()*.06 && distance <= s.height()*.28;
    }
    private GestureDescription.StrokeDescription drag(PointF from,PointF to) {
        Path path = new Path(); path.moveTo(from.x,from.y); path.lineTo(to.x,to.y);
        return new GestureDescription.StrokeDescription(path,0,DRAG_MS,true);
    }
    private GestureDescription.StrokeDescription hold(
        GestureDescription.StrokeDescription prior, PointF to, long duration) {
        // A zero-length path holds the existing pointer at the previous endpoint.
        Path path = new Path(); path.moveTo(to.x,to.y);
        return prior.continueStroke(path,0,duration,false);
    }
    private void releasePrior(GestureDescription.StrokeDescription left,
                              GestureDescription.StrokeDescription right,PointF[] coords) {
        // Fallback if Android declines the planned continuation. Best effort only:
        // a disconnected accessibility service may prevent release dispatch.
        try {
            GestureDescription.Builder release=new GestureDescription.Builder();
            if(left!=null)release.addStroke(hold(left,coords[1],1));
            if(right!=null)release.addStroke(hold(right,coords[3],1));
            dispatchGesture(release.build(),null,handler);
        } catch(RuntimeException ignored) {}
    }
    private void finishTest(int ticket,String message) {
        if(ticket==generation){busy=false;State.touchStatus=message;}
    }
    private void dispatchHeldTest(int ticket, PointF[] coords, boolean move, boolean aim) {
        // A finite two-part gesture: rapid deflection, followed immediately by a
        // stationary continuation. The final continuation always releases.
        final GestureDescription.StrokeDescription left=move?drag(coords[0],coords[1]):null;
        final GestureDescription.StrokeDescription right=aim?drag(coords[2],coords[3]):null;
        GestureDescription.Builder first=new GestureDescription.Builder();
        if(left!=null)first.addStroke(left);
        if(right!=null)first.addStroke(right);
        State.touchStatus="Dragging…";
        try {
            boolean accepted=dispatchGesture(first.build(),new GestureResultCallback(){
                @Override public void onCompleted(GestureDescription g) {
                    // Even a canceled/stopped test must release any continued pointers.
                    // The release-only branch does not start a new touch.
                    boolean safe=ticket==generation && targetActive() && State.readyFrame()
                        && loadCalibration(screen())!=null;
                    long duration=safe?HOLD_MS:1;
                    GestureDescription.Builder next=new GestureDescription.Builder();
                    try {
                        if(left!=null)next.addStroke(hold(left,coords[1],duration));
                        if(right!=null)next.addStroke(hold(right,coords[3],duration));
                        if(safe)State.touchStatus="Holding for 1.5 seconds…";
                        boolean continued=dispatchGesture(next.build(),new GestureResultCallback(){
                            @Override public void onCompleted(GestureDescription g){
                                finishTest(ticket,safe?"Hold completed — verify game response":"Released");
                            }
                            @Override public void onCancelled(GestureDescription g){
                                finishTest(ticket,"Hold canceled by Android");
                            }
                        },handler);
                        if(!continued){
                            releasePrior(left,right,coords);
                            finishTest(ticket,"Hold rejected — stop test");
                        }
                    } catch(RuntimeException e){
                        releasePrior(left,right,coords);
                        finishTest(ticket,"Hold failed — stop test");
                    }
                }
                @Override public void onCancelled(GestureDescription g){
                    finishTest(ticket,"Drag canceled by Android");
                }
            },handler);
            if(!accepted)finishTest(ticket,"Android rejected drag");
        } catch(RuntimeException e){
            finishTest(ticket,"Touch test failed: "+e.getClass().getSimpleName());
        }
    }
    private void beginTest(boolean move, boolean aim) {
        if (busy || !targetActive()) return;
        if (!State.readyFrame()) { State.touchStatus = "No fresh captured frame"; return; }
        Rect r = screen();
        if (r.width() <= r.height()) { State.touchStatus = "Landscape required"; return; }
        if (loadCalibration(r)==null) { State.touchStatus = "Recalibrate four points first"; return; }
        busy=true;
        int ticket=++generation;
        State.touchStatus=(move&&aim?"Dual":move?"Move":"Aim")+" hold test queued";
        handler.postDelayed(() -> {
            if(ticket!=generation||!targetActive()||!State.readyFrame()){
                finishTest(ticket,"Test canceled");return;
            }
            PointF[] pts=loadCalibration(screen());
            if(pts==null){finishTest(ticket,"Calibration invalid");return;}
            dispatchHeldTest(ticket,pts,move,aim);
        },350);
        handler.postDelayed(() -> {
            if(ticket==generation&&busy){
                ++generation;busy=false;
                State.touchStatus="Test timed out — touch screen to cancel";
            }
        },3500);
    }
    private void cancelPending() { generation++; busy = false; State.touchStatus = "Test canceled"; }
    private void stopSession() {
        cancelPending();
        stopService(new Intent(this, CaptureService.class));
        State.gameForeground = false; State.visionResult = null;
        removePanel(); removeCalibration(); removeVision();
        State.touchStatus = "Stopped";
    }
    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        cancelPending(); removePanel(); removeCalibration(); removeVision(); State.visionResult = null; syncOverlay();
    }
    @Override public void onInterrupt() {
        cancelPending(); foreground = ""; State.gameForeground = false; State.visionResult = null; removePanel(); removeCalibration(); removeVision();
    }
    @Override public void onDestroy() {
        connected = false; handler.removeCallbacksAndMessages(null);
        cancelPending(); State.gameForeground = false; State.visionResult = null; removePanel(); removeCalibration(); removeVision();
        stopService(new Intent(this, CaptureService.class));
        State.touchStatus = "Touch service disabled";
        super.onDestroy();
    }

    private final class CalibrationView extends View {
        private final Rect bounds;
        private final int startingRotation;
        private final String target;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final PointF[] points=new PointF[4];
        private int step=0;
        private String feedback="";
        private final String[] prompts={
            "1/4  Tap LEFT joystick center",
            "2/4  Tap a point on/past the LEFT joystick rim",
            "3/4  Tap RIGHT joystick center",
            "4/4  Tap a point on/past the RIGHT joystick rim"
        };
        CalibrationView(Rect screen, int rotation, String target) {
            super(TouchService.this);
            this.bounds = new Rect(screen); this.startingRotation = rotation; this.target = target;
            setContentDescription("Calibration: select left joystick center and direction, then right joystick center and direction.");
            setClickable(true);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(Color.argb(35, 0, 0, 0));
            paint.setColor(Color.argb(232, 20, 32, 37)); paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(dp(16), dp(12), getWidth()-dp(16), dp(104), dp(12), dp(12), paint);
            paint.setColor(Color.WHITE); paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(15)); paint.setFakeBoldText(true);
            canvas.drawText(prompts[Math.min(step,3)],getWidth()/2f,dp(40),paint);
            paint.setTextSize(dp(11)); paint.setFakeBoldText(false);
            String hint = step%2==0 ? "Choose actual resting center. Tap here to cancel."
                : "Pick direction and full deflection — tap here to cancel.";
            canvas.drawText(hint,getWidth()/2f,dp(64),paint);
            if(!feedback.isEmpty()){
                paint.setColor(Color.rgb(255,200,130));
                canvas.drawText(feedback,getWidth()/2f,dp(85),paint);
            }
            int[] loc=new int[2]; getLocationOnScreen(loc);
            paint.setColor(Color.parseColor("#62D9B4")); paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(3));
            for(int i=0;i<step;i++){
                PointF p=points[i];
                canvas.drawCircle(p.x-loc[0],p.y-loc[1],dp(i%2==0?12:7),paint);
                if(i%2==1){
                    PointF c=points[i-1];
                    canvas.drawLine(c.x-loc[0],c.y-loc[1],p.x-loc[0],p.y-loc[1],paint);
                }
            }
            paint.setStyle(Paint.Style.FILL);
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked()!=MotionEvent.ACTION_UP) return true;
            if(!targetActive()||!target.equals(State.target(TouchService.this))||
                !bounds.equals(screen())||startingRotation!=rotation()){
                removeCalibration();syncOverlay();return true;
            }
            if(event.getY()<=dp(106)){
                State.touchStatus="Calibration canceled";removeCalibration();syncOverlay();return true;
            }
            PointF raw=new PointF(event.getRawX(),event.getRawY());
            boolean right=step>=2;
            if(!validCenter(bounds,raw)||!sameSide(bounds,raw,right)){
                feedback="Tap on the indicated half of the game screen.";invalidate();return true;
            }
            if(step%2==1 && !validPair(bounds,points[step-1],raw,right)){
                feedback="Use a full joystick deflection, not another center tap.";invalidate();return true;
            }
            feedback="";points[step++]=raw;
            if(step==4){
                saveCalibration(bounds,startingRotation,target,points);
                removeCalibration();syncOverlay();
            }else invalidate();
            return true;
        }
        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
