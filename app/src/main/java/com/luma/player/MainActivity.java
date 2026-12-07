package com.luma.player;

import android.animation.ValueAnimator;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.Service;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.ScaleGestureDetector;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.Random;

/**
 * LUMA PLAYER v1.5 — black-and-white liquid-glass LibVLC player.
 * UI rebuilt to match the user's design reference: splash, home cards,
 * player overlay with side menu, settings, accessibility, quick panel.
 * Local files + direct HTTP/HTTPS streams only. Player only: no remote
 * downloading, no catalog/site integration, no hardcoded media.
 */
public class MainActivity extends Activity {
    private LibVLC libVLC;
    private MediaPlayer player;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // Settings (persisted)
    private int cacheSeconds = 120;
    private boolean hwAccel = true;
    private float defaultSpeed = 1.0f;
    private String aspectName = "Auto";
    private boolean nightMode = false;
    private boolean subtitleOn = true;
    private String subtitleStyle = "White Bold";
    private boolean audioDescription = false;
    private boolean gestureControl = true;
    private boolean tapToShow = true;
    private boolean autoRotation = false;
    private int zoomPercent = 100;
    private boolean screenReader = false;
    private boolean reduceMotion = false;
    private boolean shuffle = false;
    private int loopMode = 0; // 0 off, 1 loop one, 2 loop all
    private boolean muted = false;
    private int volumeBeforeMute = 100;
    private boolean backgroundPlay = true;
    private int rotationMode = 0; // 0 auto, 1 portrait, 2 landscape
    private boolean sleepEndOfVideo = false;
    private long abA = -1L;
    private long abB = -1L;
    private boolean eqEnabled = false;
    private int eqPreset = -1;
    private float eqPreAmp = 0f;
    private float[] eqBands = new float[0];
    private final List<String[]> queue = new ArrayList<>();
    private int queueIndex = -1;

    // Playback state
    private String currentUri = "";
    private String currentTitle = "";
    private boolean hasMedia = false;
    private boolean repeat = false;
    private boolean audioOnly = false;
    private boolean controlsLocked = false;
    private boolean controlsVisible = true;
    private boolean scrubbing = false;
    private int lastSpuTrack = -1;
    private Runnable sleepTask;
    private int sleepMinutes = 0;

    // Current screen + player overlay refs
    private String screen = "splash";
    private VLCVideoLayout videoLayout;
    private FrameLayout playerRoot;
    private float zoomPanX = 0f, zoomPanY = 0f;
    private float pinchFocusX = 0f, pinchFocusY = 0f;
    private TextView playerTitle, statusText, curTime, totalTime, playPauseBtn;
    private SeekBar seekBar;
    private LinearLayout overlayTop, overlayCenter, overlayBottom, sideMenu;
    private HorizontalScrollView overlayToolbar;
    private LinearLayout toolbarRow;
    private TextView hwBtn;
    private TextView menuAudioValue, menuSubValue, menuSpeedValue, menuAspectValue;
    private TextView menuZoomValue, gestureBadge, fullscreenBtn;
    private View playerScrim;
    private boolean fullscreen = false;
    private boolean playerLandscape = false;
    private int bufferedPercent = 0;
    private long pendingResumeMs = 0L;
    private long lastResumeSave = 0L;
    private Runnable pendingSingleTap;
    private TextView miniTitle, miniTime, miniPlayBtn;
    private float downX, downY;
    private long lastTap = 0L;
    private boolean pendingDownloads = false;
    private int navTabIndex = 0;
    private int transitionDir = 0;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("luma_player", MODE_PRIVATE);
        loadSettings();
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyRotation();
        initPlayer();
        showSplash();
        handler.post(ticker);
    }

    private void loadSettings() {
        cacheSeconds = clamp(prefs.getInt("cache_seconds", 120), 5, 600);
        hwAccel = prefs.getBoolean("hw_accel", true);
        defaultSpeed = prefs.getFloat("default_speed", 1.0f);
        aspectName = prefs.getString("aspect", "Auto");
        nightMode = prefs.getBoolean("night_mode", false);
        subtitleOn = prefs.getBoolean("subtitle_on", true);
        subtitleStyle = prefs.getString("subtitle_style", "White Bold");
        audioDescription = prefs.getBoolean("audio_desc", false);
        gestureControl = prefs.getBoolean("gesture", true);
        tapToShow = prefs.getBoolean("tap_show", true);
        autoRotation = prefs.getBoolean("auto_rotation", false);
        zoomPercent = prefs.getInt("zoom", 100);
        screenReader = prefs.getBoolean("screen_reader", false);
        reduceMotion = prefs.getBoolean("reduce_motion", false);
        shuffle = prefs.getBoolean("shuffle", false);
        loopMode = clamp(prefs.getInt("loop_mode", 0), 0, 2);
        repeat = loopMode == 1;
        backgroundPlay = prefs.getBoolean("background_play", true);
        rotationMode = clamp(prefs.getInt("rotation_mode", 0), 0, 2);
        eqEnabled = prefs.getBoolean("eq_enabled", false);
        eqPreset = prefs.getInt("eq_preset", -1);
        eqPreAmp = prefs.getFloat("eq_preamp", 0f);
        String bands = prefs.getString("eq_bands", "");
        if (!bands.isEmpty()) {
            String[] parts = bands.split(",");
            eqBands = new float[parts.length];
            for (int i = 0; i < parts.length; i++) {
                try { eqBands[i] = Float.parseFloat(parts[i]); }
                catch (Exception ignored) { eqBands[i] = 0f; }
            }
        }
    }

    private void save(String key, Object value) {
        SharedPreferences.Editor e = prefs.edit();
        if (value instanceof Boolean) e.putBoolean(key, (Boolean) value);
        else if (value instanceof Integer) e.putInt(key, (Integer) value);
        else if (value instanceof Float) e.putFloat(key, (Float) value);
        else e.putString(key, String.valueOf(value));
        e.apply();
    }

    private void initPlayer() {
        ArrayList<String> options = new ArrayList<>();
        options.add(hwAccel ? "--avcodec-hw=any" : "--avcodec-hw=none");
        options.add("--no-video-title-show");
        libVLC = new LibVLC(this, options);
        player = new MediaPlayer(libVLC);
        player.setEventListener(event -> runOnUiThread(() -> onPlayerEvent(event)));
    }

    private void onPlayerEvent(MediaPlayer.Event event) {
        switch (event.type) {
            case MediaPlayer.Event.Playing:
                setStatus("Playing");
                applyEqualizer();
                if (pendingResumeMs > 10_000) {
                    long len = player.getLength();
                    if (len <= 0 || pendingResumeMs < len - 15_000) {
                        player.setTime(pendingResumeMs);
                        toast("Resumed at " + fmtTime(pendingResumeMs));
                    }
                    pendingResumeMs = 0L;
                }
                break;
            case MediaPlayer.Event.Buffering:
                bufferedPercent = (int) event.getBuffering();
                setStatus("Buffering " + bufferedPercent + "%");
                if (seekBar != null) {
                    seekBar.setSecondaryProgress(bufferedPercent * 10);
                }
                break;
            case MediaPlayer.Event.Paused:
                setStatus("Paused");
                stopPlaybackService();
                break;
            case MediaPlayer.Event.Stopped:
                setStatus("Stopped");
                break;
            case MediaPlayer.Event.EncounteredError:
                setStatus("Could not play this video");
                toast("Could not play this video");
                break;
            case MediaPlayer.Event.EndReached:
                if (!currentUri.isEmpty()) {
                    prefs.edit().remove("resume_" + currentUri.hashCode()).apply();
                }
                stopPlaybackService();
                if (sleepEndOfVideo) {
                    sleepEndOfVideo = false;
                    sleepMinutes = 0;
                    setStatus("Finished");
                    toast("Sleep timer ended");
                } else if (loopMode == 1 && hasMedia) {
                    player.setTime(0);
                    player.play();
                } else if (hasMedia && (loopMode == 2 || shuffle)
                        && queue.size() > 1) {
                    playQueueOffset(1, true);
                } else {
                    setStatus("Finished");
                }
                break;
            default:
                break;
        }
        refreshPlayButtons();
        refreshMenuValues();
    }

    private void setStatus(String s) {
        if (statusText != null) statusText.setText(s);
    }

    // ================= Splash =================

    private void showSplash() {
        screen = "splash";
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(new WaveView(this), matchParent());
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        TextView play = text("▶", 84, Color.WHITE, true);
        play.setGravity(Gravity.CENTER);
        play.setShadowLayer(dp(18), 0, 0, Color.WHITE);
        col.addView(play);
        TextView name = text("LUMA PLAYER", 34, Color.WHITE, true);
        name.setGravity(Gravity.CENTER);
        name.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams nlp = wrap();
        nlp.topMargin = dp(26);
        col.addView(name, nlp);
        TextView tag = text("Play Beyond Limits", 16, Color.LTGRAY, false);
        tag.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = wrap();
        tlp.topMargin = dp(8);
        col.addView(tag, tlp);
        ProgressBar bar = new ProgressBar(this);
        bar.getIndeterminateDrawable().setTint(Color.WHITE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(34), dp(34));
        blp.topMargin = dp(90);
        blp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(bar, blp);
        root.addView(col, matchParent());
        setContentView(root);
        animateIn(col);
        handler.postDelayed(() -> { if ("splash".equals(screen)) showHome(); },
                reduceMotion ? 500 : 1500);
    }

    // ================= Shell / navigation =================

    private FrameLayout shell(String activeTab) {
        setEdgeToEdge(false);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.addView(new WaveView(this), matchParent());
        return root;
    }

    private static final String[][] NAV_TABS = {
            {"⌂", "Home"}, {"♪", "Audio"}, {"⚙", "Settings"}, {"◉", "Accessibility"}};

    private int tabIndex(String name) {
        for (int i = 0; i < NAV_TABS.length; i++) {
            if (NAV_TABS[i][1].equals(name)) return i;
        }
        return 0;
    }

    private void navigateTab(int index) {
        transitionDir = Integer.compare(index, navTabIndex);
        navTabIndex = index;
        switch (NAV_TABS[index][1]) {
            case "Home": showHome(); break;
            case "Audio": showAudioScreen(); break;
            case "Settings": showSettings(); break;
            default: showAccessibility(); break;
        }
    }

    private View bottomNav(String active) {
        navTabIndex = tabIndex(active);
        return new LiquidNavView(this, navTabIndex);
    }

    /**
     * Floating liquid-glass tab bar (like the X/Twitter liquid-glass
     * reference): a bright glass bubble sits behind the selected tab,
     * slides/morphs with spring overshoot on tap, and can be tap-held
     * and dragged across tabs — stretching like liquid while dragging,
     * highlighting each tab it passes over, then snapping to the
     * nearest tab on release and navigating there.
     */
    private class LiquidNavView extends FrameLayout {
        private final int activeIndex;
        private final TextView[] icons = new TextView[NAV_TABS.length];
        private final TextView[] labels = new TextView[NAV_TABS.length];
        private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float bubbleCenter = -1f;
        private float stretch = 1f;
        private float highlightShift = 0f;
        private int prospective;
        private boolean dragging = false;
        private boolean animating = false;
        private boolean navigating = false;
        private float downX, grabOffset, lastMoveX;
        private long downTime;
        private ValueAnimator animator;

        LiquidNavView(Context context, int active) {
            super(context);
            this.activeIndex = active;
            this.prospective = active;
            setBackground(panelGlass(36));
            setMinimumHeight(dp(74));
            setContentDescription("Navigation");
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            row.setPadding(dp(8), dp(8), dp(8), dp(8));
            for (int i = 0; i < NAV_TABS.length; i++) {
                LinearLayout item = new LinearLayout(context);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setGravity(Gravity.CENTER);
                item.setPadding(0, dp(6), 0, dp(6));
                item.setContentDescription(NAV_TABS[i][1]);
                icons[i] = text(NAV_TABS[i][0], 20, Color.WHITE, true);
                icons[i].setGravity(Gravity.CENTER);
                labels[i] = text(NAV_TABS[i][1], 11, Color.WHITE, i == active);
                labels[i].setGravity(Gravity.CENTER);
                item.addView(icons[i]);
                item.addView(labels[i]);
                row.addView(item, new LinearLayout.LayoutParams(0, dp(58), 1f));
            }
            addView(row, matchParent());
            setWillNotDraw(false);
        }

        private float pad() { return dp(8); }
        private float itemW() { return (getWidth() - pad() * 2) / NAV_TABS.length; }
        private float centerOf(int i) { return pad() + itemW() * (i + 0.5f); }
        private int nearestIndex(float center) {
            int best = 0;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < NAV_TABS.length; i++) {
                float d = Math.abs(center - centerOf(i));
                if (d < bestDist) { bestDist = d; best = i; }
            }
            return best;
        }
        private int indexAt(float x) { return nearestIndex(x); }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (!dragging && !animating) {
                bubbleCenter = centerOf(activeIndex);
                prospective = activeIndex;
                stretch = 1f;
                updateEmphasis();
            }
        }

        private void updateEmphasis() {
            if (getWidth() == 0 || bubbleCenter < 0) return;
            for (int i = 0; i < NAV_TABS.length; i++) {
                float dist = Math.abs(bubbleCenter - centerOf(i)) / Math.max(1f, itemW());
                float closeness = Math.max(0f, 1f - dist);
                float alpha = 0.45f + 0.55f * closeness;
                float scale = reduceMotion ? 1f : 0.94f + 0.10f * closeness;
                icons[i].setAlpha(alpha);
                labels[i].setAlpha(alpha);
                icons[i].setScaleX(scale);
                icons[i].setScaleY(scale);
                labels[i].setScaleX(scale);
                labels[i].setScaleY(scale);
                int grey = (int) (150 + 105 * closeness);
                labels[i].setTextColor(Color.rgb(grey, grey, grey));
                labels[i].setTypeface(null, i == prospective
                        ? Typeface.BOLD : Typeface.NORMAL);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (getWidth() == 0) return;
            if (bubbleCenter < 0) bubbleCenter = centerOf(activeIndex);
            float bw = itemW() * stretch - dp(4);
            float bh = (getHeight() - pad() * 2)
                    * (reduceMotion ? 1f : Math.max(0.86f, 2f - stretch));
            RectF r = new RectF(bubbleCenter - bw / 2f, (getHeight() - bh) / 2f,
                    bubbleCenter + bw / 2f, (getHeight() + bh) / 2f);
            float radius = bh / 2f;
            // Bright frosted-glass bubble with shifting highlight.
            bubblePaint.setStyle(Paint.Style.FILL);
            bubblePaint.setShader(new LinearGradient(
                    r.left + highlightShift, r.top, r.right + highlightShift, r.bottom,
                    new int[]{Color.argb(165, 255, 255, 255),
                            Color.argb(70, 255, 255, 255),
                            Color.argb(120, 255, 255, 255)},
                    null, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(r, radius, radius, bubblePaint);
            bubblePaint.setShader(null);
            // Refraction edge.
            bubblePaint.setStyle(Paint.Style.STROKE);
            bubblePaint.setStrokeWidth(dp(1));
            bubblePaint.setColor(Color.argb(190, 255, 255, 255));
            canvas.drawRoundRect(r, radius, radius, bubblePaint);
            // Top specular highlight.
            bubblePaint.setStyle(Paint.Style.FILL);
            bubblePaint.setColor(Color.argb(90, 255, 255, 255));
            RectF hi = new RectF(r.left + bw * 0.16f + highlightShift * 0.4f,
                    r.top + bh * 0.10f, r.right - bw * 0.16f + highlightShift * 0.4f,
                    r.top + bh * 0.34f);
            canvas.drawRoundRect(hi, hi.height() / 2f, hi.height() / 2f, bubblePaint);
        }

        private void setBubble(float center, float newStretch, float shift) {
            bubbleCenter = center;
            stretch = reduceMotion ? 1f : newStretch;
            highlightShift = reduceMotion ? 0f : shift;
            prospective = nearestIndex(center);
            updateEmphasis();
            invalidate();
        }

        private void animateBubbleTo(int target, boolean navigateAfter) {
            if (animator != null) animator.cancel();
            final float from = bubbleCenter < 0 ? centerOf(activeIndex) : bubbleCenter;
            final float to = centerOf(target);
            final float distTabs = Math.abs(to - from) / Math.max(1f, itemW());
            if (reduceMotion) {
                setBubble(to, 1f, 0f);
                if (navigateAfter && target != activeIndex && !navigating) {
                    navigating = true;
                    navigateTab(target);
                }
                return;
            }
            animating = true;
            long duration = (long) (240 + 90 * distTabs);
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(duration);
            animator.setInterpolator(new OvershootInterpolator(1.15f));
            animator.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                float center = from + (to - from) * f;
                // Liquid stretch peaks mid-travel, relaxes on arrival.
                float travel = (float) Math.sin(Math.PI * Math.min(1f, Math.abs(f)));
                float st = 1f + 0.30f * travel * Math.min(1f, distTabs);
                float shift = (to - from) * 0.10f * travel;
                setBubble(center, st, shift);
            });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator a) {
                    animating = false;
                    setBubble(to, 1f, 0f);
                    if (navigateAfter && target != activeIndex && !navigating) {
                        navigating = true;
                        navigateTab(target);
                    }
                }
                @Override public void onAnimationCancel(android.animation.Animator a) {
                    animating = false;
                }
            });
            animator.start();
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (getWidth() == 0 || navigating) return true;
            float x = ev.getX();
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    if (animator != null) animator.cancel();
                    animating = false;
                    downX = x;
                    lastMoveX = x;
                    downTime = System.currentTimeMillis();
                    dragging = false;
                    float center = bubbleCenter < 0 ? centerOf(activeIndex) : bubbleCenter;
                    boolean insideBubble = Math.abs(x - center) <= itemW() / 2f;
                    grabOffset = insideBubble ? x - center : 0f;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    prospective = indexAt(x);
                    updateEmphasis();
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!dragging && Math.abs(x - downX) > dp(6)) dragging = true;
                    if (dragging) {
                        float desired = x - grabOffset;
                        float min = centerOf(0);
                        float max = centerOf(NAV_TABS.length - 1);
                        float center;
                        float overshoot = 0f;
                        if (desired < min) {
                            overshoot = min - desired;
                            center = reduceMotion ? min : min - overshoot * 0.35f;
                        } else if (desired > max) {
                            overshoot = desired - max;
                            center = reduceMotion ? max : max + overshoot * 0.35f;
                        } else {
                            center = desired;
                        }
                        float velocity = Math.abs(x - lastMoveX);
                        float st = 1f + Math.min(0.38f,
                                velocity / Math.max(1f, itemW()) * 0.9f
                                        + overshoot / Math.max(1f, itemW()) * 0.5f
                                        + 0.10f);
                        setBubble(center, st, (x - lastMoveX) * 0.6f);
                    }
                    lastMoveX = x;
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    long held = System.currentTimeMillis() - downTime;
                    if (!dragging) {
                        // Quick tap (or hold without moving): slide to tapped tab.
                        int target = indexAt(x);
                        if (target == activeIndex) {
                            animateBubbleTo(activeIndex, false);
                        } else {
                            animateBubbleTo(target, true);
                        }
                    } else {
                        // Release after drag: spring-snap to nearest tab.
                        int target = nearestIndex(bubbleCenter);
                        animateBubbleTo(target, true);
                    }
                    dragging = false;
                    performClick();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: {
                    dragging = false;
                    animateBubbleTo(activeIndex, false);
                    return true;
                }
                default:
                    return true;
            }
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }
    }

    private LinearLayout screenColumn(FrameLayout root, String activeTab, boolean withNav) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(12));
        root.addView(col, matchParent());
        return col;
    }

    private void addNav(LinearLayout col, String active) {
        if (hasMedia) col.addView(miniPlayerBar());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        col.addView(bottomNav(active), lp);
    }

    private LinearLayout headerRow(String title, boolean back, Runnable onBack) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (back) {
            TextView b = iconBtn("←");
            b.setOnClickListener(v -> onBack.run());
            row.addView(b);
        }
        TextView t = text(title, 22, Color.WHITE, true);
        t.setLetterSpacing(0.04f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(6);
        row.addView(t, lp);
        TextView search = iconBtn("⌕");
        search.setOnClickListener(v -> showSearchDialog());
        row.addView(search);
        TextView over = iconBtn("⋮");
        over.setOnClickListener(v -> showOverflowMenu());
        row.addView(over);
        return row;
    }

    // ================= Home =================

    private void showHome() {
        detachVideo();
        screen = "home";
        exitImmersive();
        FrameLayout root = shell("Home");
        LinearLayout col = screenColumn(root, "Home", true);
        col.addView(headerRow("LUMA PLAYER", false, null));
        ScrollView scroll = new ScrollView(this);
        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        cards.setPadding(0, dp(16), 0, dp(6));
        cards.addView(homeCard("◎", "Open URL", "Play video from any URL", v -> showOpenUrlDialog()));
        cards.addView(homeCard("▭", "Local Videos", "Browse your files", v -> openVideoFile()));
        cards.addView(homeCard("↓", "Downloads", "Your downloaded videos", v -> showDownloads()));
        cards.addView(homeCard("♥", "Favorites", "Your favorite videos", v -> showFavorites()));
        List<String[]> recent = loadList("recent");
        if (!recent.isEmpty()) {
            TextView h = text("Recent", 16, Color.WHITE, true);
            h.setPadding(dp(4), dp(14), 0, dp(8));
            cards.addView(h);
            for (String[] item : recent) cards.addView(mediaRow(item[1], item[0], false));
        }
        scroll.addView(cards);
        col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addNav(col, "Home");
        setContentView(root);
        animateIn(col);
    }

    private View homeCard(String icon, String title, String sub, View.OnClickListener click) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(18), dp(18), dp(14), dp(18));
        card.setBackground(glass(26, 88));
        TextView ic = text(icon, 34, Color.WHITE, true);
        ic.setGravity(Gravity.CENTER);
        card.addView(ic, new LinearLayout.LayoutParams(dp(54), dp(54)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(title, 20, Color.WHITE, true);
        TextView s = text(sub, 13, Color.LTGRAY, false);
        texts.addView(t);
        texts.addView(s);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(10);
        card.addView(texts, lp);
        card.addView(text("›", 26, Color.LTGRAY, false));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(14);
        card.setLayoutParams(clp);
        pressFx(card);
        card.setOnClickListener(click);
        return card;
    }

    private View mediaRow(String title, String uri, boolean favoriteList) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(12), dp(12), dp(12));
        row.setBackground(glass(20, 76));
        row.addView(text("▶", 18, Color.WHITE, true));
        TextView t = text(title, 15, Color.WHITE, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(12);
        row.addView(t, lp);
        TextView heart = iconBtn(isFavorite(uri) ? "♥" : "♡");
        heart.setOnClickListener(v -> {
            toggleFavorite(uri, title);
            if (favoriteList) showFavorites(); else showHome();
        });
        row.addView(heart);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(10);
        row.setLayoutParams(rlp);
        pressFx(row);
        row.setOnClickListener(v -> playMedia(uri, title));
        return row;
    }

    private void showFavorites() {
        screen = "favorites";
        FrameLayout root = shell("Home");
        LinearLayout col = screenColumn(root, "Home", true);
        col.addView(headerRow("Favorites", true, this::showHome));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(16), 0, dp(6));
        List<String[]> favs = loadList("favorites");
        if (favs.isEmpty()) {
            list.addView(emptyText("No favorites yet.\nTap ♡ on a video to add it here."));
        } else {
            for (String[] item : favs) list.addView(mediaRow(item[1], item[0], true));
        }
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addNav(col, "Home");
        setContentView(root);
        animateIn(col);
    }

    private void showDownloads() {
        if (!hasVideoPermission()) {
            pendingDownloads = true;
            requestVideoPermission();
            return;
        }
        screen = "downloads";
        FrameLayout root = shell("Home");
        LinearLayout col = screenColumn(root, "Home", true);
        col.addView(headerRow("Downloads", true, this::showHome));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(16), 0, dp(6));
        List<String[]> videos = queryDeviceVideos();
        if (videos.isEmpty()) {
            list.addView(emptyText("No downloaded videos found on this device."));
        } else {
            for (String[] item : videos) list.addView(mediaRow(item[1], item[0], false));
        }
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addNav(col, "Home");
        setContentView(root);
        animateIn(col);
    }

    private TextView emptyText(String s) {
        TextView t = text(s, 15, Color.LTGRAY, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(50), dp(10), dp(10));
        return t;
    }

    // ================= Player =================

    private void showPlayer() {
        screen = "player";
        controlsLocked = false;
        controlsVisible = true;
        setEdgeToEdge(true);
        FrameLayout root = new FrameLayout(this);
        playerRoot = root;
        root.setBackgroundColor(Color.BLACK);
        root.setClipChildren(true);
        root.setClipToPadding(true);
        videoLayout = new VLCVideoLayout(this);
        videoLayout.setBackgroundColor(Color.BLACK);
        if (nightMode) videoLayout.setAlpha(0.78f);
        root.addView(videoLayout, matchParent());
        player.attachViews(videoLayout, null, false, false);
        applyAspect();
        // Zoom is done by enlarging the video surface itself beyond the
        // display bounds (see applyVideoZoomLayout), NOT via
        // player.setScale(), which clips inside the pillarboxed surface
        // and could never reach the full display width.
        try { player.setScale(0f); } catch (Exception ignored) {}
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> {
            if (r - l != orr - ol || b - t != ob - ot) applyVideoZoomLayout();
        });
        root.post(this::applyVideoZoomLayout);

        // Gesture layer: single tap = show/hide controls, double-tap
        // left/right = -10s/+10s, centre = play/pause, horizontal swipe
        // = seek preview, vertical swipe = brightness (left) / volume
        // (right), pinch = zoom. Glass badge shows what is happening.
        View tapLayer = new View(this);
        final float[] gDown = new float[2];
        final long[] gDownTime = {0L};
        final int[] gMode = {0}; // 0 none, 1 seek, 2 brightness, 3 volume
        final long[] gStartTime = {0L};
        final long[] gSeekTarget = {0L};
        final int[] gStartLevel = {0};
        ScaleGestureDetector pinch = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScaleBegin(ScaleGestureDetector detector) {
                        pinchFocusX = detector.getFocusX();
                        pinchFocusY = detector.getFocusY();
                        return true;
                    }
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        if (controlsLocked) return true;
                        zoomPercent = clamp(Math.round(
                                zoomPercent * detector.getScaleFactor()), 50, 300);
                        // Two-finger drag pans the zoomed video.
                        zoomPanX += detector.getFocusX() - pinchFocusX;
                        zoomPanY += detector.getFocusY() - pinchFocusY;
                        pinchFocusX = detector.getFocusX();
                        pinchFocusY = detector.getFocusY();
                        applyZoom(false);
                        showGestureBadge("Zoom " + zoomPercent + "%");
                        return true;
                    }
                });
        tapLayer.setOnTouchListener((v, ev) -> {
            if (ev.getPointerCount() > 1) {
                gMode[0] = 0;
                return pinch.onTouchEvent(ev);
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    gDown[0] = ev.getX();
                    gDown[1] = ev.getY();
                    gDownTime[0] = System.currentTimeMillis();
                    gMode[0] = 0;
                    gStartTime[0] = player.getTime();
                    break;
                case MotionEvent.ACTION_MOVE: {
                    if (controlsLocked || !gestureControl) break;
                    float dx = ev.getX() - gDown[0];
                    float dy = ev.getY() - gDown[1];
                    if (gMode[0] == 0 && Math.hypot(dx, dy) > dp(26)) {
                        if (Math.abs(dx) > Math.abs(dy) * 1.25f) {
                            gMode[0] = 1;
                        } else if (gDown[0] < v.getWidth() / 2f) {
                            gMode[0] = 2;
                            gStartLevel[0] = brightnessPercent();
                        } else {
                            gMode[0] = 3;
                            gStartLevel[0] = volumePercent();
                        }
                    }
                    if (gMode[0] == 1) {
                        long len = player.getLength();
                        long delta = (long) (dx / Math.max(1, v.getWidth()) * 120_000L);
                        gSeekTarget[0] = Math.max(0,
                                Math.min(len > 0 ? len : Long.MAX_VALUE,
                                        gStartTime[0] + delta));
                        showGestureBadge((delta >= 0 ? "+" : "-")
                                + fmtTime(Math.abs(delta)) + "  •  "
                                + fmtTime(gSeekTarget[0]));
                    } else if (gMode[0] == 2) {
                        int level = clamp(gStartLevel[0]
                                + (int) (-dy / Math.max(1, v.getHeight()) * 100), 0, 100);
                        setBrightness(level);
                        showGestureBadge("Brightness " + level + "%");
                    } else if (gMode[0] == 3) {
                        int level = clamp(gStartLevel[0]
                                + (int) (-dy / Math.max(1, v.getHeight()) * 100), 0, 100);
                        setVolume(level);
                        showGestureBadge("Volume " + level + "%");
                    }
                    break;
                }
                case MotionEvent.ACTION_UP: {
                    if (gMode[0] == 1) {
                        player.setTime(gSeekTarget[0]);
                        hideGestureBadgeSoon();
                        gMode[0] = 0;
                        break;
                    }
                    if (gMode[0] != 0) {
                        hideGestureBadgeSoon();
                        gMode[0] = 0;
                        break;
                    }
                    long now = System.currentTimeMillis();
                    boolean tap = now - gDownTime[0] < 300
                            && Math.abs(ev.getX() - gDown[0]) < dp(40)
                            && Math.abs(ev.getY() - gDown[1]) < dp(40);
                    if (!tap || controlsLocked) break;
                    float x = ev.getX();
                    float w = Math.max(1, v.getWidth());
                    if (gestureControl && now - lastTap < 320) {
                        // Double tap: left -10s, right +10s, centre play/pause.
                        if (pendingSingleTap != null) {
                            handler.removeCallbacks(pendingSingleTap);
                            pendingSingleTap = null;
                        }
                        lastTap = 0L;
                        if (x < w * 0.4f) {
                            seekBy(-10_000L);
                            showGestureBadge("-10s");
                        } else if (x > w * 0.6f) {
                            seekBy(10_000L);
                            showGestureBadge("+10s");
                        } else {
                            togglePlayPause();
                            showGestureBadge(player.isPlaying() ? "▶" : "❚❚");
                        }
                        hideGestureBadgeSoon();
                    } else {
                        lastTap = now;
                        if (tapToShow) {
                            if (gestureControl) {
                                // Wait briefly so a double tap can win.
                                pendingSingleTap = () -> {
                                    if (System.currentTimeMillis() - lastTap >= 300) {
                                        setControlsVisible(!controlsVisible);
                                    }
                                };
                                handler.postDelayed(pendingSingleTap, 330);
                            } else {
                                setControlsVisible(!controlsVisible);
                            }
                        }
                    }
                    break;
                }
                case MotionEvent.ACTION_CANCEL:
                    gMode[0] = 0;
                    hideGestureBadgeSoon();
                    break;
                default:
                    break;
            }
            return true;
        });
        root.addView(tapLayer, matchParent());

        // Top bar
        overlayTop = new LinearLayout(this);
        overlayTop.setOrientation(LinearLayout.HORIZONTAL);
        overlayTop.setGravity(Gravity.CENTER_VERTICAL);
        overlayTop.setPadding(dp(12), dp(10), dp(12), dp(10));
        TextView back = iconBtn("←");
        back.setOnClickListener(v -> showHome());
        overlayTop.addView(back);
        playerTitle = text(currentTitle, 16, Color.WHITE, true);
        playerTitle.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        playerTitle.setSingleLine(true);
        playerTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(8);
        overlayTop.addView(playerTitle, tlp);
        TextView music = iconBtn("♪");
        music.setContentDescription("Audio track");
        music.setOnClickListener(v -> showTrackDialog(true));
        overlayTop.addView(music);
        TextView cc = chipBtn("CC");
        cc.setContentDescription("Subtitles");
        cc.setOnClickListener(v -> showTrackDialog(false));
        overlayTop.addView(cc);
        hwBtn = chipBtn(hwAccel ? "HW" : "SW");
        hwBtn.setContentDescription("Hardware decoder toggle");
        hwBtn.setOnClickListener(v -> {
            hwAccel = !hwAccel;
            save("hw_accel", hwAccel);
            hwBtn.setText(hwAccel ? "HW" : "SW");
            toast(hwAccel ? "Hardware decoder on — applies to next video"
                    : "Software decoder — applies to next video");
            refreshMenuValues();
        });
        overlayTop.addView(hwBtn);
        TextView over = iconBtn("⋮");
        over.setOnClickListener(v -> toggleSideMenu());
        overlayTop.addView(over);
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        root.addView(overlayTop, topLp);

        // MX Player-style feature toolbar: horizontally scrollable row of
        // plain icon + label options (no glass circles), under the top bar.
        overlayToolbar = new HorizontalScrollView(this);
        overlayToolbar.setHorizontalScrollBarEnabled(false);
        overlayToolbar.setPadding(dp(8), dp(6), dp(8), dp(10));
        toolbarRow = new LinearLayout(this);
        toolbarRow.setOrientation(LinearLayout.HORIZONTAL);
        toolbarRow.setGravity(Gravity.CENTER_VERTICAL);
        overlayToolbar.addView(toolbarRow);
        FrameLayout.LayoutParams tbLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tbLp.gravity = Gravity.TOP;
        tbLp.topMargin = dp(58);
        root.addView(overlayToolbar, tbLp);
        toolbarAnimatedOnce = false;
        populateToolbar();

        // Centre controls
        overlayCenter = new LinearLayout(this);
        overlayCenter.setOrientation(LinearLayout.HORIZONTAL);
        overlayCenter.setGravity(Gravity.CENTER);
        overlayCenter.addView(circleBtn("↺\n10", 64, v -> seekBy(-10_000L)));
        playPauseBtn = circleBtn(player.isPlaying() ? "❚❚" : "▶", 84, v -> togglePlayPause());
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(dp(84), dp(84));
        ppLp.leftMargin = dp(26); ppLp.rightMargin = dp(26);
        overlayCenter.addView(playPauseBtn, ppLp);
        overlayCenter.addView(circleBtn("↻\n10", 64, v -> seekBy(10_000L)));
        FrameLayout.LayoutParams cenLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cenLp.gravity = Gravity.CENTER;
        if (getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            cenLp.topMargin = dp(64);
        }
        root.addView(overlayCenter, cenLp);

        // Bottom bar
        overlayBottom = new LinearLayout(this);
        overlayBottom.setOrientation(LinearLayout.VERTICAL);
        overlayBottom.setPadding(dp(14), dp(8), dp(14), dp(12));
        statusText = text("", 12, Color.LTGRAY, false);
        statusText.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        overlayBottom.addView(statusText);
        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        curTime = text("00:00", 13, Color.WHITE, false);
        curTime.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        seekRow.addView(curTime);
        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        tintSeek(seekBar);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) {
                    long len = player.getLength();
                    if (len > 0) curTime.setText(fmtTime(len * p / 1000));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { scrubbing = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                scrubbing = false;
                long len = player.getLength();
                if (len > 0) player.setTime(len * s.getProgress() / 1000);
            }
        });
        LinearLayout.LayoutParams skLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        skLp.leftMargin = dp(8); skLp.rightMargin = dp(8);
        seekRow.addView(seekBar, skLp);
        totalTime = text("00:00", 13, Color.WHITE, false);
        totalTime.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        seekRow.addView(totalTime);
        overlayBottom.addView(seekRow);
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView lock = iconBtn("⚿");
        lock.setContentDescription("Lock controls");
        lock.setOnClickListener(v -> setLocked(true));
        btnRow.addView(lock);
        TextView fav = iconBtn(isFavorite(currentUri) ? "♥" : "♡");
        fav.setOnClickListener(v -> {
            toggleFavorite(currentUri, currentTitle);
            fav.setText(isFavorite(currentUri) ? "♥" : "♡");
        });
        btnRow.addView(fav);
        TextView rotate = iconBtn("⟳");
        rotate.setContentDescription("Rotate screen");
        rotate.setOnClickListener(v -> togglePlayerRotation());
        btnRow.addView(rotate);
        TextView zoom = iconBtn("⌕");
        zoom.setContentDescription("Zoom");
        zoom.setOnClickListener(v -> cycleZoom());
        btnRow.addView(zoom);
        View spacer = new View(this);
        btnRow.addView(spacer, new LinearLayout.LayoutParams(0, dp(10), 1f));
        TextView prev = iconBtn("⏮");
        prev.setContentDescription("Previous video");
        prev.setOnClickListener(v -> playQueueOffset(-1, false));
        btnRow.addView(prev);
        TextView bottomPlay = iconBtn(player.isPlaying() ? "❚❚" : "▶");
        bottomPlay.setContentDescription("Play or pause");
        bottomPlay.setOnClickListener(v -> {
            togglePlayPause();
            bottomPlay.setText(player.isPlaying() ? "❚❚" : "▶");
        });
        btnRow.addView(bottomPlay);
        TextView next = iconBtn("⏭");
        next.setContentDescription("Next video");
        next.setOnClickListener(v -> playQueueOffset(1, false));
        btnRow.addView(next);
        View spacer2 = new View(this);
        btnRow.addView(spacer2, new LinearLayout.LayoutParams(0, dp(10), 1f));
        TextView aspect = iconBtn("⇔");
        aspect.setContentDescription("Aspect ratio");
        aspect.setOnClickListener(v -> showAspectDialog());
        btnRow.addView(aspect);
        TextView pip = iconBtn("▭");
        pip.setContentDescription("Picture-in-Picture");
        pip.setOnClickListener(v -> enterPiP());
        btnRow.addView(pip);
        fullscreenBtn = iconBtn(fullscreen ? "⤡" : "⤢");
        fullscreenBtn.setContentDescription("Fullscreen");
        fullscreenBtn.setOnClickListener(v -> toggleFullscreen());
        btnRow.addView(fullscreenBtn);
        overlayBottom.addView(btnRow);
        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        botLp.gravity = Gravity.BOTTOM;
        root.addView(overlayBottom, botLp);

        // Unlock button (visible only when locked)
        TextView unlock = circleBtn("⚿", 52, v -> setLocked(false));
        unlock.setTag("unlock");
        unlock.setVisibility(View.GONE);
        FrameLayout.LayoutParams unLp = new FrameLayout.LayoutParams(dp(52), dp(52));
        unLp.gravity = Gravity.BOTTOM | Gravity.START;
        unLp.leftMargin = dp(16); unLp.bottomMargin = dp(16);
        root.addView(unlock, unLp);
        root.setTag(unlock);

        // Dim scrim behind the side menu: background video/controls can
        // never mix with menu text; tapping it closes the menu.
        playerScrim = new View(this);
        playerScrim.setBackgroundColor(Color.argb(165, 0, 0, 0));
        playerScrim.setVisibility(View.GONE);
        playerScrim.setOnClickListener(v -> hideSideMenu());
        root.addView(playerScrim, matchParent());

        // Right side menu (like the design), scrollable for all options
        sideMenu = buildSideMenu();
        sideMenu.setVisibility(View.GONE);
        ScrollView menuScroll = new ScrollView(this);
        menuScroll.setVerticalScrollBarEnabled(false);
        menuScroll.addView(sideMenu);
        menuScroll.setVisibility(View.GONE);
        menuScroll.setTag("sideMenuScroll");
        FrameLayout.LayoutParams smLp = new FrameLayout.LayoutParams(dp(278),
                dp(560));
        smLp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
        smLp.rightMargin = dp(14);
        root.addView(menuScroll, smLp);
        sideMenu.setTag(menuScroll);

        // Plain text badge for gesture feedback (-10s/+10s/brightness/...)
        gestureBadge = text("", 20, Color.WHITE, true);
        gestureBadge.setGravity(Gravity.CENTER);
        gestureBadge.setPadding(dp(26), dp(14), dp(26), dp(14));
        gestureBadge.setShadowLayer(dp(6), 0, dp(2), Color.BLACK);
        gestureBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        badgeLp.gravity = Gravity.CENTER;
        root.addView(gestureBadge, badgeLp);

        setContentView(root);
        animatePlayerOverlays();
        refreshMenuValues();
        refreshPlayButtons();
        updateProgress();
    }

    private LinearLayout buildSideMenu() {
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(8), dp(8), dp(8), dp(8));
        menu.setBackground(panelGlass(24));
        menuAudioValue = menuRow(menu, "♪", "Audio Track", "—", v -> showTrackDialog(true));
        menuSubValue = menuRow(menu, "CC", "Subtitle (CC)", "Off", v -> showTrackDialog(false));
        menuRow(menu, "CC", "External Subtitle", "Load .srt file",
                v -> { hideSideMenu(); openSubtitleFile(); });
        menuSpeedValue = menuRow(menu, "◷", "Playback Speed", "1.0x", v -> showSpeedDialog());
        menuAspectValue = menuRow(menu, "▭", "Aspect Ratio", aspectName, v -> showAspectDialog());
        menuZoomValue = menuRow(menu, "⌕", "Zoom", zoomPercent + "%", v -> cycleZoom());
        menuRow(menu, "⟳", "Rotate", playerLandscape ? "Landscape" : "Portrait",
                v -> { hideSideMenu(); togglePlayerRotation(); });
        menuRow(menu, "⤢", "Fullscreen", fullscreen ? "On" : "Off",
                v -> { hideSideMenu(); toggleFullscreen(); });
        menuRow(menu, "▦", "Decoder", hwAccel ? "Auto" : "Software", v -> showDecoderDialog());
        menuRow(menu, "◉", "Playback Info", "Codec, resolution, bitrate",
                v -> { hideSideMenu(); showPlaybackInfo(); });
        menuRow(menu, "⇄", "Shuffle", shuffle ? "On" : "Off",
                v -> { toggleShuffle(); hideSideMenu(); });
        menuRow(menu, "↻", "Loop", loopLabel(),
                v -> { cycleLoop(); hideSideMenu(); });
        menuRow(menu, "♪×", "Mute", muted ? "On" : "Off",
                v -> { toggleMute(); hideSideMenu(); });
        menuRow(menu, "A→B", "A-B Repeat", abLabel(),
                v -> { cycleABRepeat(); hideSideMenu(); });
        menuRow(menu, "∿", "Audio Effect", eqEnabled ? "On" : "Off",
                v -> { hideSideMenu(); showAudioEffectDialog(); });
        menuRow(menu, "☰", "Equalizer", eqEnabled ? "On" : "Off",
                v -> { hideSideMenu(); showEqualizerDialog(); });
        menuRow(menu, "♬", "Background Play", backgroundPlay ? "On" : "Off",
                v -> { toggleBackgroundPlay(); hideSideMenu(); });
        menuRow(menu, "✎", "Customise Items", "Toolbar buttons",
                v -> { hideSideMenu(); showCustomiseDialog(); });
        menuRow(menu, "⚙", "More Options", "", v -> {
            hideSideMenu();
            showQuickPanel();
        });
        return menu;
    }

    private TextView menuRow(LinearLayout parent, String icon, String title, String value,
                             View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(8), dp(10));
        TextView ic = text(icon, 17, Color.WHITE, true);
        ic.setGravity(Gravity.CENTER);
        row.addView(ic, new LinearLayout.LayoutParams(dp(34), dp(34)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 15, Color.WHITE, true));
        TextView val = text(value, 12, Color.LTGRAY, false);
        texts.addView(val);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(6);
        row.addView(texts, lp);
        row.addView(text("›", 20, Color.LTGRAY, false));
        pressFx(row);
        row.setOnClickListener(click);
        parent.addView(row);
        return val;
    }

    private View sideMenuContainer() {
        if (sideMenu != null && sideMenu.getTag() instanceof View) {
            return (View) sideMenu.getTag();
        }
        return sideMenu;
    }

    private void toggleSideMenu() {
        View container = sideMenuContainer();
        if (container == null) return;
        if (container.getVisibility() == View.VISIBLE) {
            hideSideMenu();
            return;
        }
        refreshMenuValues();
        container.setVisibility(View.VISIBLE);
        sideMenu.setVisibility(View.VISIBLE);
        if (playerScrim != null) {
            playerScrim.setVisibility(View.VISIBLE);
            playerScrim.setAlpha(0f);
            playerScrim.animate().alpha(1f).setDuration(reduceMotion ? 0 : 220).start();
        }
        if (!reduceMotion) {
            container.setTranslationX(dp(56));
            container.setAlpha(0f);
            container.animate().translationX(0).alpha(1f).setDuration(300)
                    .setInterpolator(new DecelerateInterpolator()).start();
            staggerIn(sideMenu);
        }
    }

    private void hideSideMenu() {
        View container = sideMenuContainer();
        if (container == null || container.getVisibility() != View.VISIBLE) return;
        if (playerScrim != null) {
            playerScrim.animate().alpha(0f).setDuration(reduceMotion ? 0 : 200)
                    .withEndAction(() -> playerScrim.setVisibility(View.GONE)).start();
        }
        if (reduceMotion) {
            container.setVisibility(View.GONE);
            return;
        }
        container.animate().translationX(dp(56)).alpha(0f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> {
                    container.setVisibility(View.GONE);
                    container.setTranslationX(0);
                    container.setAlpha(1f);
                }).start();
    }

    private void animatePlayerOverlays() {
        if (reduceMotion) return;
        View[] overlays = {overlayTop, overlayToolbar, overlayCenter, overlayBottom};
        for (int i = 0; i < overlays.length; i++) {
            View o = overlays[i];
            if (o == null) continue;
            o.setAlpha(0f);
            o.setTranslationY(i <= 1 ? -dp(18) : dp(18));
            o.animate().alpha(1f).translationY(0)
                    .setStartDelay(i * 60L).setDuration(320)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    private void showGestureBadge(String label) {
        if (gestureBadge == null) return;
        gestureBadge.setText(label);
        if (gestureBadge.getVisibility() != View.VISIBLE) {
            gestureBadge.setVisibility(View.VISIBLE);
            if (!reduceMotion) {
                gestureBadge.setAlpha(0f);
                gestureBadge.setScaleX(0.8f);
                gestureBadge.setScaleY(0.8f);
                gestureBadge.animate().alpha(1f).scaleX(1f).scaleY(1f)
                        .setDuration(180)
                        .setInterpolator(new OvershootInterpolator(1.6f)).start();
            }
        }
    }

    private void hideGestureBadgeSoon() {
        if (gestureBadge == null) return;
        handler.postDelayed(() -> {
            if (gestureBadge == null) return;
            if (reduceMotion) {
                gestureBadge.setVisibility(View.GONE);
            } else {
                gestureBadge.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f)
                        .setDuration(200)
                        .withEndAction(() -> {
                            gestureBadge.setVisibility(View.GONE);
                            gestureBadge.setAlpha(1f);
                            gestureBadge.setScaleX(1f);
                            gestureBadge.setScaleY(1f);
                        }).start();
            }
        }, 550);
    }

    private void refreshMenuValues() {
        if (menuAudioValue != null) menuAudioValue.setText(currentTrackName(true));
        if (menuSubValue != null) menuSubValue.setText(currentTrackName(false));
        if (menuSpeedValue != null) {
            menuSpeedValue.setText(String.format(Locale.US, "%.2gx", player.getRate()));
        }
        if (menuAspectValue != null) menuAspectValue.setText(aspectName);
        if (menuZoomValue != null) menuZoomValue.setText(zoomPercent + "%");
    }

    private String currentTrackName(boolean audio) {
        try {
            MediaPlayer.TrackDescription[] tracks =
                    audio ? player.getAudioTracks() : player.getSpuTracks();
            int cur = audio ? player.getAudioTrack() : player.getSpuTrack();
            if (tracks != null) {
                for (MediaPlayer.TrackDescription t : tracks) {
                    if (t.id == cur) {
                        if (t.id == -1) return "Off";
                        return t.name != null ? t.name : (audio ? "Audio " : "Subtitle ") + t.id;
                    }
                }
            }
        } catch (Exception ignored) {}
        return audio ? "Default" : "Off";
    }

    private void setControlsVisible(boolean visible) {
        controlsVisible = visible;
        View[] overlays = {overlayTop, overlayToolbar, overlayCenter, overlayBottom};
        for (int i = 0; i < overlays.length; i++) {
            View o = overlays[i];
            if (o == null) continue;
            if (visible) {
                o.setVisibility(View.VISIBLE);
                if (!reduceMotion) {
                    o.setAlpha(0f);
                    o.setTranslationY(i <= 1 ? -dp(16) : dp(16));
                    o.animate().alpha(1f).translationY(0).setDuration(260)
                            .setInterpolator(new DecelerateInterpolator()).start();
                }
            } else if (reduceMotion) {
                o.setVisibility(View.GONE);
            } else {
                final View target = o;
                o.animate().alpha(0f)
                        .translationY(i <= 1 ? -dp(16) : dp(16))
                        .setDuration(200)
                        .withEndAction(() -> {
                            target.setVisibility(View.GONE);
                            target.setAlpha(1f);
                            target.setTranslationY(0);
                        }).start();
            }
        }
        if (!visible) hideSideMenu();
    }

    private void setLocked(boolean locked) {
        controlsLocked = locked;
        setControlsVisible(!locked);
        View root = getWindow().getDecorView();
        // Unlock button is stored as tag on the player root FrameLayout.
        View content = findViewById(android.R.id.content);
        if (content instanceof ViewGroup && ((ViewGroup) content).getChildCount() > 0) {
            View playerRoot = ((ViewGroup) content).getChildAt(0);
            if (playerRoot.getTag() instanceof View) {
                ((View) playerRoot.getTag()).setVisibility(locked ? View.VISIBLE : View.GONE);
            }
        }
        toast(locked ? "Controls locked" : "Controls unlocked");
    }

    private void detachVideo() {
        if (videoLayout != null) {
            try { player.detachViews(); } catch (Exception ignored) {}
            videoLayout = null;
        }
        overlayTop = overlayCenter = overlayBottom = sideMenu = null;
        overlayToolbar = null;
        toolbarRow = null;
        hwBtn = null;
        gestureBadge = null;
        fullscreenBtn = null;
        playerScrim = null;
        menuZoomValue = null;
        seekBar = null;
        playPauseBtn = null;
        statusText = null;
    }

    // ================= Dialogs =================

    private AlertDialog glassDialog(String title, View content) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        box.setBackground(panelGlass(28));
        if (title != null) {
            TextView t = text(title, 20, Color.WHITE, true);
            t.setPadding(0, 0, 0, dp(12));
            box.addView(t);
        }
        box.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            // Strong dim (and real blur behind on Android 12+) so no
            // background text can mix with the dialog text.
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.78f);
            if (Build.VERSION.SDK_INT >= 31) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                window.getAttributes().setBlurBehindRadius(dp(42));
            }
            if (!reduceMotion) {
                window.setWindowAnimations(R.style.DialogAnim);
            }
        }
        dialog.setOnShowListener(d -> staggerIn(box));
        return dialog;
    }

    private void showOpenUrlDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        EditText input = new EditText(this);
        input.setHint("https://server.com/video.mkv");
        input.setHintTextColor(Color.GRAY);
        input.setTextColor(Color.WHITE);
        input.setSingleLine(true);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(glass(16, 70));
        if (currentUri.startsWith("http")) input.setText(currentUri);
        content.addView(input);
        TextView note = text("Direct HTTP/HTTPS media link. Buffer: "
                + fmtBuffer(cacheSeconds), 12, Color.LTGRAY, false);
        note.setPadding(dp(2), dp(10), dp(2), dp(4));
        content.addView(note);
        AlertDialog dialog = glassDialog("Open URL", content);
        LinearLayout buttons = dialogButtons(dialog, "Play", () -> {
            String u = input.getText().toString().trim();
            if (u.isEmpty()) { toast("Paste a video URL first"); return; }
            playMedia(u, titleFromUri(u));
        });
        content.addView(buttons);
        dialog.show();
    }

    private LinearLayout dialogButtons(AlertDialog dialog, String positive, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(14), 0, 0);
        TextView cancel = pillBtn("Cancel");
        cancel.setOnClickListener(v -> dialog.dismiss());
        row.addView(cancel);
        TextView ok = pillBtn(positive);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(10);
        ok.setLayoutParams(lp);
        ok.setOnClickListener(v -> { dialog.dismiss(); action.run(); });
        row.addView(ok);
        return row;
    }

    private void showTrackDialog(boolean audio) {
        MediaPlayer.TrackDescription[] tracks =
                audio ? player.getAudioTracks() : player.getSpuTracks();
        if (!hasMedia || tracks == null || tracks.length == 0) {
            toast(audio ? "No audio tracks detected yet" : "No subtitle tracks detected");
            return;
        }
        int current = audio ? player.getAudioTrack() : player.getSpuTrack();
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.VERTICAL);
        for (MediaPlayer.TrackDescription t : tracks) {
            RadioButton rb = new RadioButton(this);
            rb.setText(t.id == -1 ? "Off"
                    : (t.name != null ? t.name : (audio ? "Audio " : "Subtitle ") + t.id));
            rb.setTextColor(Color.WHITE);
            rb.setTextSize(16f);
            rb.setPadding(dp(8), dp(12), dp(8), dp(12));
            rb.setButtonTintList(grayTint());
            rb.setChecked(t.id == current);
            rb.setTag(t.id);
            group.addView(rb);
        }
        scroll.addView(group);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));
        AlertDialog dialog = glassDialog(audio ? "♪  Audio Track" : "CC  Subtitle", content);
        group.setOnCheckedChangeListener((g, checkedId) -> {
            RadioButton rb = g.findViewById(checkedId);
            if (rb != null && rb.getTag() instanceof Integer) {
                int id = (Integer) rb.getTag();
                if (audio) player.setAudioTrack(id);
                else {
                    player.setSpuTrack(id);
                    if (id != -1) lastSpuTrack = id;
                    subtitleOn = id != -1;
                    save("subtitle_on", subtitleOn);
                }
                refreshMenuValues();
            }
            dialog.dismiss();
        });
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, dp(10), 0, 0);
        TextView cancel = pillBtn("Cancel");
        cancel.setOnClickListener(v -> dialog.dismiss());
        buttons.addView(cancel);
        content.addView(buttons);
        dialog.show();
    }

    private void showSpeedDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        float[] rates = {0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f};
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        AlertDialog dialog = glassDialog("Playback Speed", content);
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 5; c++) {
                final float rate = rates[r * 5 + c];
                TextView chip = text(String.format(Locale.US, "%.2gx", rate),
                        14, Color.WHITE, true);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(4), dp(12), dp(4), dp(12));
                boolean active = Math.abs(player.getRate() - rate) < 0.01f;
                chip.setBackground(glass(16, active ? 190 : 70));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.leftMargin = dp(3); lp.rightMargin = dp(3); lp.bottomMargin = dp(8);
                chip.setLayoutParams(lp);
                pressFx(chip);
                chip.setOnClickListener(v -> {
                    setSpeed(rate);
                    dialog.dismiss();
                });
                row.addView(chip);
            }
            grid.addView(row);
        }
        content.addView(grid);
        TextView fineLabel = text("Fine speed: "
                + String.format(Locale.US, "%.2gx", player.getRate()),
                14, Color.WHITE, false);
        fineLabel.setPadding(dp(2), dp(8), 0, dp(2));
        content.addView(fineLabel);
        SeekBar fine = new SeekBar(this);
        fine.setMax(275);
        fine.setProgress(clamp(Math.round(player.getRate() * 100) - 25, 0, 275));
        tintSeek(fine);
        fine.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean user) {
                if (user) {
                    float rate = (p + 25) / 100f;
                    setSpeed(rate);
                    fineLabel.setText("Fine speed: "
                            + String.format(Locale.US, "%.2gx", rate));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        content.addView(fine);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, dp(10), 0, 0);
        TextView cancel = pillBtn("Done");
        cancel.setOnClickListener(v -> dialog.dismiss());
        buttons.addView(cancel);
        content.addView(buttons);
        dialog.show();
    }

    private void setSpeed(float rate) {
        rate = Math.max(0.25f, Math.min(3f, rate));
        try { player.setRate(rate); } catch (Exception ignored) {}
        defaultSpeed = rate;
        save("default_speed", defaultSpeed);
        refreshMenuValues();
        populateToolbar();
    }

    private void showAspectDialog() {
        String[] values = {"Auto", "16:9", "4:3", "Fill screen", "Original"};
        showChoiceDialog("Aspect Ratio", values, i -> {
            aspectName = values[i];
            save("aspect", aspectName);
            applyAspect();
            refreshMenuValues();
            toast("Aspect ratio: " + aspectName);
        });
    }

    private void applyAspect() {
        if (player == null) return;
        MediaPlayer.ScaleType scale;
        switch (aspectName) {
            case "16:9": scale = MediaPlayer.ScaleType.SURFACE_16_9; break;
            case "4:3": scale = MediaPlayer.ScaleType.SURFACE_4_3; break;
            case "Fill screen": scale = MediaPlayer.ScaleType.SURFACE_FIT_SCREEN; break;
            case "Original": scale = MediaPlayer.ScaleType.SURFACE_ORIGINAL; break;
            default: scale = MediaPlayer.ScaleType.SURFACE_BEST_FIT; break;
        }
        try { player.setVideoScale(scale); } catch (Exception ignored) {}
    }

    private void showDecoderDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(text("Auto (Recommended): VLC uses hardware decoding where "
                + "supported and falls back to software decoding.\n\n"
                + "Hardware Acceleration is currently " + (hwAccel ? "On" : "Off")
                + ". Changing it applies to the next video you open.",
                14, Color.LTGRAY, false));
        AlertDialog dialog = glassDialog("Decoder", content);
        content.addView(dialogButtons(dialog, "OK", () -> {}));
        dialog.show();
    }

    private interface ChoiceAction { void run(int index); }

    private void showChoiceDialog(String title, String[] values, ChoiceAction action) {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(rows);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                values.length > 7 ? dp(380)
                        : ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog dialog = glassDialog(title, content);
        for (int i = 0; i < values.length; i++) {
            final int idx = i;
            TextView row = text(values[i], 16, Color.WHITE, false);
            row.setPadding(dp(12), dp(14), dp(12), dp(14));
            row.setBackground(glass(16, 40));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            row.setLayoutParams(lp);
            pressFx(row);
            row.setOnClickListener(v -> { dialog.dismiss(); action.run(idx); });
            rows.addView(row);
        }
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        TextView cancel = pillBtn("Cancel");
        cancel.setOnClickListener(v -> dialog.dismiss());
        buttons.addView(cancel);
        content.addView(buttons);
        dialog.show();
    }

    private void showSearchDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        EditText input = new EditText(this);
        input.setHint("Search recent & favorites");
        input.setHintTextColor(Color.GRAY);
        input.setTextColor(Color.WHITE);
        input.setSingleLine(true);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(glass(16, 70));
        content.addView(input);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setPadding(0, dp(12), 0, 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(results);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));
        AlertDialog dialog = glassDialog("Search", content);
        Runnable fill = () -> {
            results.removeAllViews();
            String q = input.getText().toString().trim().toLowerCase(Locale.US);
            List<String[]> all = new ArrayList<>();
            all.addAll(loadList("favorites"));
            all.addAll(loadList("recent"));
            int shown = 0;
            for (String[] item : all) {
                if (q.isEmpty() || item[1].toLowerCase(Locale.US).contains(q)) {
                    TextView row = text("▶  " + item[1], 15, Color.WHITE, false);
                    row.setSingleLine(true);
                    row.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    row.setPadding(dp(12), dp(12), dp(12), dp(12));
                    row.setBackground(glass(16, 40));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.bottomMargin = dp(8);
                    row.setLayoutParams(lp);
                    pressFx(row);
                    row.setOnClickListener(v -> {
                        dialog.dismiss();
                        playMedia(item[0], item[1]);
                    });
                    results.addView(row);
                    shown++;
                }
            }
            if (shown == 0) results.addView(emptyText("Nothing found."));
        };
        fill.run();
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { fill.run(); }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        TextView cancel = pillBtn("Cancel");
        cancel.setOnClickListener(v -> dialog.dismiss());
        buttons.addView(cancel);
        content.addView(buttons);
        dialog.show();
    }

    private void showOverflowMenu() {
        String[] values = {"Open URL", "Local Videos", "Downloads", "Favorites",
                "Quick Panel", "About"};
        showChoiceDialog("LUMA PLAYER", values, i -> {
            switch (i) {
                case 0: showOpenUrlDialog(); break;
                case 1: openVideoFile(); break;
                case 2: showDownloads(); break;
                case 3: showFavorites(); break;
                case 4: showQuickPanel(); break;
                default: showAboutDialog(); break;
            }
        });
    }

    private void showAboutDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(text("LUMA PLAYER 1.5\nPlay Beyond Limits\n\n"
                + "Created by Walid Hossain", 15, Color.WHITE, false));
        AlertDialog dialog = glassDialog("About", content);
        content.addView(dialogButtons(dialog, "Instagram: @phobifez", () -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.instagram.com/phobifez")));
            } catch (Exception e) {
                toast("No browser found");
            }
        }));
        dialog.show();
    }

    // ================= Settings =================

    private void showSettings() {
        detachVideo();
        screen = "settings";
        exitImmersive();
        FrameLayout root = shell("Settings");
        LinearLayout col = screenColumn(root, "Settings", true);
        col.addView(headerRow("Settings", true, this::showHome));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(14), 0, dp(6));
        list.addView(sectionLabel("Playback"));
        LinearLayout playback = glassGroup();
        playback.addView(settingRow("⚙", "Decoder", "Auto (Recommended)", v -> showDecoderDialog()));
        playback.addView(toggleRow("▦", "Hardware Acceleration", hwAccel ? "On" : "Off",
                hwAccel, checked -> {
                    hwAccel = checked;
                    save("hw_accel", hwAccel);
                    toast("Hardware acceleration " + (checked ? "on" : "off")
                            + " — applies to next video");
                    showSettings();
                }));
        playback.addView(settingRow("▭", "Buffer Size", fmtBufferLong(cacheSeconds),
                v -> showBufferDialog()));
        playback.addView(settingRow("◷", "Playback Speed",
                String.format(Locale.US, "%.2gx", defaultSpeed), v -> showSpeedDialog()));
        playback.addView(settingRow("▭", "Aspect Ratio", aspectName, v -> showAspectDialog()));
        list.addView(playback);
        list.addView(sectionLabel("Appearance"));
        LinearLayout appearance = glassGroup();
        appearance.addView(toggleRow("☾", "Night Mode", "Black Theme", nightMode, checked -> {
            nightMode = checked;
            save("night_mode", nightMode);
            if (videoLayout != null) videoLayout.setAlpha(nightMode ? 0.78f : 1f);
            toast("Night mode " + (checked ? "on" : "off"));
        }));
        appearance.addView(settingRow("◐", "Theme", "Liquid Glass",
                v -> toast("Liquid Glass theme is active")));
        list.addView(appearance);
        list.addView(sectionLabel("About"));
        LinearLayout about = glassGroup();
        about.addView(settingRow("▶", "LUMA PLAYER 1.5", "Created by Walid Hossain",
                v -> showAboutDialog()));
        about.addView(settingRow("◎", "Instagram", "@phobifez", v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.instagram.com/phobifez")));
            } catch (Exception e) { toast("No browser found"); }
        }));
        list.addView(about);
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addNav(col, "Settings");
        setContentView(root);
        animateIn(col);
    }

    private void showBufferDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        TextView value = text(fmtBufferLong(cacheSeconds), 22, Color.WHITE, true);
        value.setGravity(Gravity.CENTER);
        content.addView(value);
        SeekBar seek = new SeekBar(this);
        seek.setMax(595);
        seek.setProgress(cacheSeconds - 5);
        tintSeek(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) value.setText(fmtBufferLong(p + 5));
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        content.addView(seek);
        content.addView(text("Buffer is applied as VLC network caching when a new "
                + "stream opens. Actual prebuffering depends on the server, "
                + "stream bitrate and connection speed.", 12, Color.LTGRAY, false));
        AlertDialog dialog = glassDialog("Buffer Size", content);
        content.addView(dialogButtons(dialog, "Save", () -> {
            cacheSeconds = seek.getProgress() + 5;
            save("cache_seconds", cacheSeconds);
            toast("Buffer " + fmtBuffer(cacheSeconds) + " will apply to the next stream");
            if ("settings".equals(screen)) showSettings();
        }));
        dialog.show();
    }

    // ================= Accessibility =================

    private void showAccessibility() {
        detachVideo();
        screen = "accessibility";
        exitImmersive();
        FrameLayout root = shell("Accessibility");
        LinearLayout col = screenColumn(root, "Accessibility", true);
        col.addView(headerRow("Accessibility", true, this::showHome));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(14), 0, dp(6));
        LinearLayout group = glassGroup();
        group.addView(toggleRow("CC", "Subtitle (CC)", subtitleOn ? "On" : "Off",
                subtitleOn, checked -> {
                    subtitleOn = checked;
                    save("subtitle_on", subtitleOn);
                    if (hasMedia) {
                        if (!checked) {
                            lastSpuTrack = player.getSpuTrack();
                            player.setSpuTrack(-1);
                        } else if (lastSpuTrack != -1) {
                            player.setSpuTrack(lastSpuTrack);
                        }
                    }
                    refreshMenuValues();
                }));
        group.addView(settingRow("▭", "Subtitle Style", subtitleStyle, v -> {
            String[] styles = {"White Bold", "White", "White Outline", "Large White"};
            showChoiceDialog("Subtitle Style", styles, i -> {
                subtitleStyle = styles[i];
                save("subtitle_style", subtitleStyle);
                toast("Subtitle style: " + subtitleStyle + " (applies to next video)");
                showAccessibility();
            });
        }));
        group.addView(toggleRow("♪", "Audio Description",
                audioDescription ? "On" : "Off", audioDescription, checked -> {
                    audioDescription = checked;
                    save("audio_desc", audioDescription);
                    if (checked && hasMedia) selectAudioDescriptionTrack();
                }));
        group.addView(toggleRow("↔", "Gesture Control", "Double Tap: 10s Skip",
                gestureControl, checked -> {
                    gestureControl = checked;
                    save("gesture", gestureControl);
                }));
        group.addView(toggleRow("☞", "Tap to Show Controls",
                tapToShow ? "On" : "Off", tapToShow, checked -> {
                    tapToShow = checked;
                    save("tap_show", tapToShow);
                }));
        group.addView(toggleRow("⟳", "Auto Rotation", autoRotation ? "On" : "Off",
                autoRotation, checked -> {
                    autoRotation = checked;
                    save("auto_rotation", autoRotation);
                    applyRotation();
                }));
        group.addView(settingRow("⌕", "Zoom", zoomPercent + "%", v -> {
            String[] zooms = {"100%", "125%", "150%", "200%"};
            int[] vals = {100, 125, 150, 200};
            showChoiceDialog("Zoom", zooms, i -> {
                zoomPercent = vals[i];
                applyZoom(false);
                showAccessibility();
            });
        }));
        group.addView(toggleRow("◉", "Screen Reader Support",
                screenReader ? "On" : "Off", screenReader, checked -> {
                    screenReader = checked;
                    save("screen_reader", screenReader);
                    toast(checked ? "Screen reader labels on" : "Screen reader labels off");
                }));
        group.addView(toggleRow("☾", "Reduce Motion", reduceMotion ? "On" : "Off",
                reduceMotion, checked -> {
                    reduceMotion = checked;
                    save("reduce_motion", reduceMotion);
                }));
        list.addView(group);
        TextView credit = text("Created by Walid Hossain  •  Instagram @phobifez",
                12, Color.LTGRAY, false);
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, dp(16), 0, dp(4));
        pressFx(credit);
        credit.setOnClickListener(v -> showAboutDialog());
        list.addView(credit);
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addNav(col, "Accessibility");
        setContentView(root);
        animateIn(col);
    }

    private void selectAudioDescriptionTrack() {
        try {
            MediaPlayer.TrackDescription[] tracks = player.getAudioTracks();
            if (tracks != null) {
                for (MediaPlayer.TrackDescription t : tracks) {
                    String n = t.name == null ? "" : t.name.toLowerCase(Locale.US);
                    if (n.contains("description") || n.contains("described")
                            || n.contains("audio description")) {
                        player.setAudioTrack(t.id);
                        toast("Audio description track selected");
                        return;
                    }
                }
            }
        } catch (Exception ignored) {}
        toast("No audio description track in this video");
    }

    // ================= Audio screen =================

    private void showAudioScreen() {
        detachVideo();
        screen = "audio";
        exitImmersive();
        FrameLayout root = shell("Audio");
        LinearLayout col = screenColumn(root, "Audio", true);
        col.addView(headerRow("Audio", true, this::showHome));
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(14), 0, dp(6));
        if (!hasMedia) {
            list.addView(emptyText("Play a video first, then audio tracks, "
                    + "subtitles and speed controls appear here."));
        }
        LinearLayout group = glassGroup();
        group.addView(settingRow("♪", "Audio Track", currentTrackName(true),
                v -> showTrackDialog(true)));
        group.addView(settingRow("CC", "Subtitle (CC)", currentTrackName(false),
                v -> showTrackDialog(false)));
        group.addView(settingRow("◷", "Playback Speed",
                String.format(Locale.US, "%.2gx", player.getRate()), v -> showSpeedDialog()));
        group.addView(settingRow("◐", "Audio Delay", "Adjust sync", v -> showAudioDelayDialog()));
        group.addView(toggleRow("♪", "Audio Only", audioOnly ? "On" : "Off", audioOnly,
                checked -> setAudioOnly(checked)));
        list.addView(group);
        scroll.addView(list);
        col.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addNav(col, "Audio");
        setContentView(root);
        animateIn(col);
    }

    private void showAudioDelayDialog() {
        String[] choices = {"-500 ms", "-250 ms", "0 ms", "+250 ms", "+500 ms"};
        long[] values = {-500000L, -250000L, 0L, 250000L, 500000L};
        showChoiceDialog("Audio Delay", choices, i -> {
            player.setAudioDelay(values[i]);
            toast("Audio delay " + choices[i]);
        });
    }

    private void setAudioOnly(boolean on) {
        audioOnly = on;
        try { player.setVideoTrackEnabled(!on); } catch (Exception ignored) {}
        toast(on ? "Audio only on" : "Audio only off");
    }


    // ================= MX-style feature toolbar =================

    private static final String[][] TOOLBAR_ITEMS = {
            {"customise", "✎", "Customise Items"},
            {"shuffle", "⇄", "Shuffle"},
            {"loop", "↻", "Loop"},
            {"mute", "♪×", "Mute"},
            {"sleep", "◷", "Sleep Timer"},
            {"ab", "A→B", "A-B Repeat"},
            {"audiofx", "∿", "Audio Effect"},
            {"equalizer", "☰", "Equalizer"},
            {"speed", "1x", "Speed"},
            {"screenshot", "◎", "Screenshot"},
            {"background", "♬", "Background Play"},
            {"rotation", "⟳", "Screen Rotation"}};
    private boolean toolbarAnimatedOnce = false;

    private List<String> toolbarOrder() {
        List<String> order = new ArrayList<>();
        String saved = prefs.getString("toolbar_order", "");
        if (!saved.isEmpty()) {
            for (String id : saved.split(",")) {
                for (String[] item : TOOLBAR_ITEMS) {
                    if (item[0].equals(id) && !order.contains(id)) order.add(id);
                }
            }
        }
        for (String[] item : TOOLBAR_ITEMS) {
            if (!order.contains(item[0])) order.add(item[0]);
        }
        return order;
    }

    private List<String> toolbarHidden() {
        List<String> hidden = new ArrayList<>();
        String saved = prefs.getString("toolbar_hidden", "");
        if (!saved.isEmpty()) hidden.addAll(Arrays.asList(saved.split(",")));
        return hidden;
    }

    private String[] toolbarItem(String id) {
        for (String[] item : TOOLBAR_ITEMS) if (item[0].equals(id)) return item;
        return TOOLBAR_ITEMS[0];
    }

    private boolean toolbarActive(String id) {
        switch (id) {
            case "shuffle": return shuffle;
            case "loop": return loopMode != 0;
            case "mute": return muted;
            case "sleep": return sleepMinutes > 0 || sleepEndOfVideo;
            case "ab": return abA >= 0;
            case "audiofx":
            case "equalizer": return eqEnabled;
            case "speed": return Math.abs(player.getRate() - 1f) > 0.01f;
            case "background": return backgroundPlay;
            case "rotation": return rotationMode != 0;
            default: return false;
        }
    }

    private void populateToolbar() {
        if (toolbarRow == null) return;
        toolbarRow.removeAllViews();
        List<String> hidden = toolbarHidden();
        int shown = 0;
        for (String id : toolbarOrder()) {
            if (hidden.contains(id) && !"customise".equals(id)) continue;
            String[] item = toolbarItem(id);
            boolean active = toolbarActive(id);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(dp(2), dp(2), dp(2), dp(2));
            String icon = "speed".equals(id)
                    ? String.format(Locale.US, "%.2gx", player.getRate())
                            .replace(".00x", "x").replace("0x", "x")
                    : item[1];
            if ("loop".equals(id) && loopMode == 1) icon = "↻1";
            if ("ab".equals(id) && abA >= 0 && abB < 0) icon = "A→";
            // Plain icon/text only — no glass circle behind the option.
            TextView circle = text(icon, icon.length() > 3 ? 15 : 22,
                    active ? Color.WHITE : Color.LTGRAY, true);
            circle.setGravity(Gravity.CENTER);
            circle.setShadowLayer(dp(5), 0, dp(1), Color.BLACK);
            boolean landscape = getResources().getConfiguration().orientation
                    == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            int circleSize = landscape ? 40 : 48;
            cell.addView(circle, new LinearLayout.LayoutParams(
                    dp(64), dp(circleSize)));
            TextView label = text(item[2], 11,
                    active ? Color.WHITE : Color.LTGRAY, active);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(2);
            label.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    dp(76), ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.topMargin = dp(2);
            cell.addView(label, llp);
            // Active state: white bold label + small dot (no filled circle).
            TextView dot = text("●", 6,
                    active ? Color.WHITE : Color.TRANSPARENT, true);
            dot.setGravity(Gravity.CENTER);
            dot.setShadowLayer(dp(3), 0, dp(1), Color.BLACK);
            cell.addView(dot, new LinearLayout.LayoutParams(
                    dp(76), ViewGroup.LayoutParams.WRAP_CONTENT));
            cell.setLayoutParams(new LinearLayout.LayoutParams(
                    dp(landscape ? 70 : 80),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            cell.setContentDescription(item[2]);
            pressFx(cell);
            final String itemId = id;
            cell.setOnClickListener(v -> toolbarAction(itemId));
            toolbarRow.addView(cell);
            if (!toolbarAnimatedOnce && !reduceMotion) {
                cell.setAlpha(0f);
                cell.setTranslationY(dp(22));
                cell.animate().alpha(1f).translationY(0)
                        .setStartDelay(Math.min(shown, 11) * 45L)
                        .setDuration(320)
                        .setInterpolator(new OvershootInterpolator(1.2f))
                        .start();
            }
            shown++;
        }
        toolbarAnimatedOnce = true;
    }

    private void toolbarAction(String id) {
        switch (id) {
            case "customise": showCustomiseDialog(); break;
            case "shuffle": toggleShuffle(); break;
            case "loop": cycleLoop(); break;
            case "mute": toggleMute(); break;
            case "sleep": showSleepTimerDialog(); break;
            case "ab": cycleABRepeat(); break;
            case "audiofx": showAudioEffectDialog(); break;
            case "equalizer": showEqualizerDialog(); break;
            case "speed": showSpeedDialog(); break;
            case "screenshot": takeScreenshot(); break;
            case "background": toggleBackgroundPlay(); break;
            case "rotation": togglePlayerRotation(); break;
            default: break;
        }
    }

    private void showCustomiseDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(text("Show, hide and reorder the player toolbar buttons.",
                13, Color.LTGRAY, false));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(10), 0, 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(380)));
        AlertDialog dialog = glassDialog("Customise Items", content);
        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            list.removeAllViews();
            List<String> order = toolbarOrder();
            List<String> hidden = toolbarHidden();
            for (int i = 0; i < order.size(); i++) {
                final int idx = i;
                final String id = order.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(6), dp(6), dp(6));
                row.setBackground(glass(16, 55));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(6);
                row.setLayoutParams(rlp);
                TextView name = text(toolbarItem(id)[2], 15, Color.WHITE, false);
                row.addView(name, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView up = iconBtn("↑");
                up.setOnClickListener(v -> {
                    if (idx > 0) {
                        List<String> o = toolbarOrder();
                        Collections.swap(o, idx, idx - 1);
                        save("toolbar_order", joinIds(o));
                        populateToolbar();
                        refresh[0].run();
                    }
                });
                row.addView(up);
                TextView down = iconBtn("↓");
                down.setOnClickListener(v -> {
                    List<String> o = toolbarOrder();
                    if (idx < o.size() - 1) {
                        Collections.swap(o, idx, idx + 1);
                        save("toolbar_order", joinIds(o));
                        populateToolbar();
                        refresh[0].run();
                    }
                });
                row.addView(down);
                Switch sw = new Switch(this);
                sw.setChecked(!hidden.contains(id));
                sw.setEnabled(!"customise".equals(id));
                sw.setThumbTintList(grayTint());
                sw.setTrackTintList(grayTint());
                sw.setContentDescription("Show " + toolbarItem(id)[2]);
                sw.setOnCheckedChangeListener((b, checked) -> {
                    List<String> h = toolbarHidden();
                    if (checked) h.remove(id);
                    else if (!h.contains(id)) h.add(id);
                    save("toolbar_hidden", joinIds(h));
                    populateToolbar();
                });
                row.addView(sw);
                list.addView(row);
            }
        };
        refresh[0].run();
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, dp(10), 0, 0);
        TextView reset = pillBtn("Reset");
        reset.setOnClickListener(v -> {
            prefs.edit().remove("toolbar_order").remove("toolbar_hidden").apply();
            populateToolbar();
            refresh[0].run();
            toast("Toolbar reset");
        });
        buttons.addView(reset);
        TextView done = pillBtn("Done");
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = dp(10);
        done.setLayoutParams(dlp);
        done.setOnClickListener(v -> dialog.dismiss());
        buttons.addView(done);
        content.addView(buttons);
        dialog.show();
    }

    private String joinIds(List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (sb.length() > 0) sb.append(",");
            sb.append(id);
        }
        return sb.toString();
    }

    // ================= Queue / shuffle / loop =================

    private void buildQueue(String currentUriValue, String currentTitleValue) {
        queue.clear();
        List<String[]> sources = new ArrayList<>();
        sources.addAll(loadList("recent"));
        sources.addAll(loadList("favorites"));
        if (hasVideoPermission()) sources.addAll(queryDeviceVideos());
        for (String[] item : sources) {
            boolean exists = false;
            for (String[] q : queue) if (q[0].equals(item[0])) exists = true;
            if (!exists) queue.add(item);
        }
        queueIndex = -1;
        for (int i = 0; i < queue.size(); i++) {
            if (queue.get(i)[0].equals(currentUriValue)) queueIndex = i;
        }
        if (queueIndex < 0) {
            queue.add(0, new String[]{currentUriValue,
                    currentTitleValue == null ? "Video" : currentTitleValue});
            queueIndex = 0;
        }
        if (shuffle) shuffleQueueKeepingCurrent();
    }

    private void shuffleQueueKeepingCurrent() {
        if (queue.size() <= 1 || queueIndex < 0) return;
        String[] current = queue.remove(queueIndex);
        Collections.shuffle(queue, new Random());
        queue.add(0, current);
        queueIndex = 0;
    }

    private void playQueueOffset(int offset, boolean auto) {
        if (queue.isEmpty()) buildQueue(currentUri, currentTitle);
        if (queue.size() <= 1) {
            toast("No other videos in the queue yet");
            return;
        }
        int next = queueIndex + offset;
        if (next >= queue.size()) next = 0;
        if (next < 0) next = queue.size() - 1;
        queueIndex = next;
        String[] item = queue.get(queueIndex);
        toast((offset > 0 ? "Next: " : "Previous: ") + item[1]);
        playMediaInternal(item[0], item[1], true);
    }

    private void toggleShuffle() {
        shuffle = !shuffle;
        save("shuffle", shuffle);
        if (queue.isEmpty()) buildQueue(currentUri, currentTitle);
        if (shuffle) shuffleQueueKeepingCurrent();
        else buildQueue(currentUri, currentTitle);
        toast("Shuffle " + (shuffle ? "on" : "off"));
        populateToolbar();
    }

    private String loopLabel() {
        return loopMode == 1 ? "Loop one"
                : loopMode == 2 ? "Loop all" : "Off";
    }

    private void cycleLoop() {
        loopMode = (loopMode + 1) % 3;
        repeat = loopMode == 1;
        save("loop_mode", loopMode);
        toast(loopMode == 0 ? "Loop off" : loopLabel());
        populateToolbar();
    }

    private void toggleMute() {
        muted = !muted;
        try {
            if (muted) {
                int v = player.getVolume();
                if (v > 0) volumeBeforeMute = v;
                player.setVolume(0);
            } else {
                player.setVolume(volumeBeforeMute > 0 ? volumeBeforeMute : 100);
            }
        } catch (Exception ignored) {}
        toast(muted ? "Muted" : "Sound on");
        populateToolbar();
    }

    private String abLabel() {
        if (abA < 0) return "Off";
        if (abB < 0) return "A " + fmtTime(abA) + " — tap to set B";
        return fmtTime(abA) + " → " + fmtTime(abB);
    }

    private void cycleABRepeat() {
        if (!hasMedia) { toast("Play a video first"); return; }
        if (abA < 0) {
            abA = player.getTime();
            toast("A-B Repeat: A set at " + fmtTime(abA));
            showGestureBadge("A " + fmtTime(abA));
        } else if (abB < 0) {
            long now = player.getTime();
            if (now <= abA + 1000) {
                toast("Move forward, then tap again to set B");
                return;
            }
            abB = now;
            toast("A-B Repeat: " + fmtTime(abA) + " → " + fmtTime(abB));
            showGestureBadge("A→B");
            player.setTime(abA);
        } else {
            abA = -1L;
            abB = -1L;
            toast("A-B Repeat off");
            showGestureBadge("A-B off");
        }
        hideGestureBadgeSoon();
        populateToolbar();
    }

    private void toggleBackgroundPlay() {
        backgroundPlay = !backgroundPlay;
        save("background_play", backgroundPlay);
        if (backgroundPlay) {
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 203);
            }
            toast("Background Play on");
        } else {
            stopPlaybackService();
            toast("Background Play off");
        }
        populateToolbar();
    }

    // ================= Equalizer / Audio Effect (LibVLC) =================

    private int eqBandCount() {
        try { return Math.max(0, MediaPlayer.Equalizer.getBandCount()); }
        catch (Exception e) { return 0; }
    }

    private void ensureEqBands() {
        int count = eqBandCount();
        if (count > 0 && eqBands.length != count) {
            float[] next = new float[count];
            System.arraycopy(eqBands, 0, next, 0,
                    Math.min(eqBands.length, count));
            eqBands = next;
        }
    }

    private void saveEq() {
        StringBuilder sb = new StringBuilder();
        for (float band : eqBands) {
            if (sb.length() > 0) sb.append(",");
            sb.append(band);
        }
        prefs.edit().putBoolean("eq_enabled", eqEnabled)
                .putInt("eq_preset", eqPreset)
                .putFloat("eq_preamp", eqPreAmp)
                .putString("eq_bands", sb.toString()).apply();
    }

    private void applyEqualizer() {
        if (player == null) return;
        try {
            if (!eqEnabled) {
                player.setEqualizer(null);
                return;
            }
            ensureEqBands();
            MediaPlayer.Equalizer eq = MediaPlayer.Equalizer.create();
            if (eq == null) return;
            eq.setPreAmp(eqPreAmp);
            for (int i = 0; i < eqBands.length; i++) eq.setAmp(i, eqBands[i]);
            player.setEqualizer(eq);
        } catch (Exception ignored) {}
    }

    private void showAudioEffectDialog() {
        int presets = 0;
        try { presets = MediaPlayer.Equalizer.getPresetCount(); }
        catch (Exception ignored) {}
        if (presets <= 0) {
            toast("Audio effects are not available on this device");
            return;
        }
        String[] values = new String[presets + 2];
        values[0] = "Off";
        values[1] = "Custom (Equalizer)";
        for (int i = 0; i < presets; i++) {
            String name = MediaPlayer.Equalizer.getPresetName(i);
            values[i + 2] = name == null ? "Preset " + (i + 1) : name;
        }
        showChoiceDialog("Audio Effect", values, i -> {
            if (i == 0) {
                eqEnabled = false;
                eqPreset = -1;
                saveEq();
                applyEqualizer();
                toast("Audio Effect off");
            } else if (i == 1) {
                showEqualizerDialog();
                return;
            } else {
                int preset = i - 2;
                try {
                    MediaPlayer.Equalizer eq =
                            MediaPlayer.Equalizer.createFromPreset(preset);
                    if (eq != null) {
                        ensureEqBands();
                        eqPreAmp = eq.getPreAmp();
                        for (int b = 0; b < eqBands.length; b++) {
                            eqBands[b] = eq.getAmp(b);
                        }
                        eqPreset = preset;
                        eqEnabled = true;
                        saveEq();
                        applyEqualizer();
                        toast("Audio Effect: " + values[i]);
                    }
                } catch (Exception e) {
                    toast("Could not apply that effect");
                }
            }
            populateToolbar();
        });
    }

    private void showEqualizerDialog() {
        ensureEqBands();
        if (eqBands.length == 0) {
            toast("Equalizer is not available on this device");
            return;
        }
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        LinearLayout enableRow = new LinearLayout(this);
        enableRow.setOrientation(LinearLayout.HORIZONTAL);
        enableRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView enableLabel = text("Equalizer", 16, Color.WHITE, true);
        enableRow.addView(enableLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch enable = new Switch(this);
        enable.setChecked(eqEnabled);
        enable.setThumbTintList(grayTint());
        enable.setTrackTintList(grayTint());
        enable.setOnCheckedChangeListener((b, checked) -> {
            eqEnabled = checked;
            saveEq();
            applyEqualizer();
            populateToolbar();
        });
        enableRow.addView(enable);
        content.addView(enableRow);
        LinearLayout sliders = new LinearLayout(this);
        sliders.setOrientation(LinearLayout.VERTICAL);
        sliders.setPadding(0, dp(8), 0, 0);
        sliders.addView(eqSliderRow("Preamp", eqPreAmp, value -> {
            eqPreAmp = value;
            eqPreset = -1;
            eqEnabled = true;
            enable.setChecked(true);
            saveEq();
            applyEqualizer();
        }));
        for (int i = 0; i < eqBands.length; i++) {
            final int band = i;
            float freq = 0f;
            try { freq = MediaPlayer.Equalizer.getBandFrequency(i); }
            catch (Exception ignored) {}
            String label = freq >= 1000
                    ? String.format(Locale.US, "%.1f kHz", freq / 1000f)
                    : Math.round(freq) + " Hz";
            sliders.addView(eqSliderRow(label, eqBands[i], value -> {
                eqBands[band] = value;
                eqPreset = -1;
                eqEnabled = true;
                enable.setChecked(true);
                saveEq();
                applyEqualizer();
            }));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(sliders);
        content.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360)));
        AlertDialog dialog = glassDialog("Equalizer", content);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, dp(10), 0, 0);
        TextView flat = pillBtn("Flat");
        flat.setOnClickListener(v -> {
            eqPreAmp = 0f;
            Arrays.fill(eqBands, 0f);
            eqPreset = -1;
            saveEq();
            applyEqualizer();
            dialog.dismiss();
            showEqualizerDialog();
        });
        buttons.addView(flat);
        TextView done = pillBtn("Done");
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.leftMargin = dp(10);
        done.setLayoutParams(dlp);
        done.setOnClickListener(v -> dialog.dismiss());
        buttons.addView(done);
        content.addView(buttons);
        dialog.show();
    }

    private interface EqAction { void run(float value); }

    private View eqSliderRow(String label, float initialDb, EqAction action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(4), dp(4), dp(4));
        TextView name = text(label, 13, Color.WHITE, false);
        row.addView(name, new LinearLayout.LayoutParams(dp(72),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        SeekBar seek = new SeekBar(this);
        seek.setMax(240);
        seek.setProgress(clamp(Math.round((initialDb + 12f) * 10f), 0, 240));
        tintSeek(seek);
        TextView value = text(String.format(Locale.US, "%+.1f dB", initialDb),
                12, Color.LTGRAY, false);
        value.setGravity(Gravity.END);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean user) {
                if (user) {
                    float db = p / 10f - 12f;
                    value.setText(String.format(Locale.US, "%+.1f dB", db));
                    action.run(db);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        row.addView(seek, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(value, new LinearLayout.LayoutParams(dp(64),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    // ================= Background Play service =================

    private void startPlaybackService() {
        if (!backgroundPlay || !hasMedia) return;
        try {
            Intent intent = new Intent(this, PlaybackService.class);
            intent.putExtra("title", currentTitle);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
            else startService(intent);
        } catch (Exception ignored) {
            // Playback still continues in the mini-player while the
            // process is alive if the service cannot start.
        }
    }

    private void stopPlaybackService() {
        try { stopService(new Intent(this, PlaybackService.class)); }
        catch (Exception ignored) {}
    }

    /** Foreground service that keeps background audio alive with a
     *  monochrome notification. Playback itself stays in LibVLC. */
    public static class PlaybackService extends Service {
        @Override public IBinder onBind(Intent intent) { return null; }

        @Override
        public int onStartCommand(Intent intent, int flags, int startId) {
            String title = intent != null
                    ? intent.getStringExtra("title") : null;
            if (title == null || title.isEmpty()) title = "Playing";
            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationManager nm = (NotificationManager)
                        getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.createNotificationChannel(new NotificationChannel(
                            "luma_playback", "LUMA PLAYER playback",
                            NotificationManager.IMPORTANCE_LOW));
                }
                builder = new Notification.Builder(this, "luma_playback");
            } else {
                builder = new Notification.Builder(this);
            }
            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23
                    ? PendingIntent.FLAG_IMMUTABLE : 0);
            Notification notification = builder
                    .setContentTitle("LUMA PLAYER")
                    .setContentText(title)
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentIntent(PendingIntent.getActivity(
                            this, 0, open, piFlags))
                    .setOngoing(true)
                    .setCategory(Notification.CATEGORY_SERVICE)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .build();
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(7101, notification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(7101, notification);
                }
            } catch (Exception ignored) {}
            return START_STICKY;
        }

        @Override
        public void onDestroy() {
            try { stopForeground(true); } catch (Exception ignored) {}
            super.onDestroy();
        }
    }

    // ================= Quick panel =================

    private void showQuickPanel() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        String[][] tiles = {
                {"☾", "Night Mode"}, {"◷", "Sleep Timer"},
                {"▭", "Picture-in-Picture"}, {"⚿", "Lock Screen"},
                {"◎", "Screenshot"}, {"♪", "Audio Only"},
                {"⟳", "Repeat"}, {"◐", "Speed+"},
                {"⟳", "Rotate"}, {"⤢", "Fullscreen"},
                {"⌕", "Zoom"}, {"◉", "Playback Info"}};
        AlertDialog[] holder = new AlertDialog[1];
        for (int r = 0; r < 3; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 4; c++) {
                int idx = r * 4 + c;
                LinearLayout tile = new LinearLayout(this);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.CENTER);
                tile.setPadding(dp(4), dp(12), dp(4), dp(12));
                boolean active = (idx == 0 && nightMode) || (idx == 5 && audioOnly)
                        || (idx == 6 && loopMode != 0) || (idx == 8 && playerLandscape)
                        || (idx == 9 && fullscreen);
                tile.setBackground(glass(20, active ? 175 : 85));
                TextView ic = text(tiles[idx][0], 22, Color.WHITE, true);
                ic.setGravity(Gravity.CENTER);
                TextView lb = text(tiles[idx][1], 10, Color.WHITE, false);
                lb.setGravity(Gravity.CENTER);
                tile.addView(ic);
                tile.addView(lb);
                if (idx == 7) {
                    TextView sp = text(String.format(Locale.US, "%.2gx", player.getRate()),
                            10, Color.LTGRAY, false);
                    sp.setGravity(Gravity.CENTER);
                    tile.addView(sp);
                }
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lp.leftMargin = dp(4); lp.rightMargin = dp(4); lp.bottomMargin = dp(8);
                tile.setLayoutParams(lp);
                pressFx(tile);
                tile.setOnClickListener(v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    quickAction(idx);
                });
                row.addView(tile);
            }
            content.addView(row);
        }
        content.addView(sliderRow("◐", brightnessPercent(), p -> setBrightness(p)));
        content.addView(sliderRow("♪", volumePercent(), p -> setVolume(p)));
        if (hasMedia) content.addView(miniPlayerBar());
        AlertDialog dialog = glassDialog(null, content);
        holder[0] = dialog;
        dialog.show();
    }

    private void quickAction(int idx) {
        switch (idx) {
            case 0:
                nightMode = !nightMode;
                save("night_mode", nightMode);
                if (videoLayout != null) videoLayout.setAlpha(nightMode ? 0.78f : 1f);
                toast("Night mode " + (nightMode ? "on" : "off"));
                break;
            case 1: showSleepTimerDialog(); break;
            case 2: enterPiP(); break;
            case 3:
                if ("player".equals(screen)) setLocked(true);
                else toast("Open the player to lock controls");
                break;
            case 4: takeScreenshot(); break;
            case 5: setAudioOnly(!audioOnly); break;
            case 6:
                cycleLoop();
                break;
            case 7: {
                float[] steps = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
                float cur = player.getRate();
                float next = steps[0];
                for (float s : steps) if (s > cur + 0.01f) { next = s; break; }
                player.setRate(next);
                defaultSpeed = next;
                save("default_speed", defaultSpeed);
                refreshMenuValues();
                toast("Speed " + String.format(Locale.US, "%.2gx", next));
                break;
            }
            case 8:
                if ("player".equals(screen)) togglePlayerRotation();
                else toast("Open the player to rotate");
                break;
            case 9:
                if ("player".equals(screen)) toggleFullscreen();
                else toast("Open the player for fullscreen");
                break;
            case 10: cycleZoom(); break;
            case 11: showPlaybackInfo(); break;
            default: break;
        }
    }

    private LinearLayout sliderRow(String icon, int percent,
                                   java.util.function.IntConsumer onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), dp(6), dp(4), dp(6));
        row.addView(text(icon, 18, Color.WHITE, true));
        SeekBar seek = new SeekBar(this);
        seek.setMax(100);
        seek.setProgress(percent);
        tintSeek(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) onChange.accept(p);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(10);
        row.addView(seek, lp);
        return row;
    }

    private int brightnessPercent() {
        float b = getWindow().getAttributes().screenBrightness;
        if (b < 0) return 70;
        return (int) (b * 100);
    }

    private void setBrightness(int percent) {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = Math.max(0.01f, percent / 100f);
        getWindow().setAttributes(lp);
    }

    private int volumePercent() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        return max == 0 ? 0 : cur * 100 / max;
    }

    private void setVolume(int percent) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, percent * max / 100, 0);
    }

    private void showSleepTimerDialog() {
        String[] choices = {"Off", "5 minutes", "10 minutes", "15 minutes",
                "30 minutes", "45 minutes", "60 minutes", "90 minutes",
                "End of video"};
        int[] minutes = {0, 5, 10, 15, 30, 45, 60, 90, -1};
        showChoiceDialog("Sleep Timer", choices, i -> {
            if (sleepTask != null) handler.removeCallbacks(sleepTask);
            sleepEndOfVideo = minutes[i] == -1;
            sleepMinutes = Math.max(0, minutes[i]);
            if (sleepEndOfVideo) {
                toast("Sleep timer: end of video");
            } else if (sleepMinutes > 0) {
                sleepTask = () -> {
                    player.pause();
                    sleepMinutes = 0;
                    populateToolbar();
                    toast("Sleep timer ended");
                };
                handler.postDelayed(sleepTask, sleepMinutes * 60_000L);
                toast("Sleep timer set: " + sleepMinutes + " minutes");
            } else {
                toast("Sleep timer off");
            }
            populateToolbar();
        });
    }

    private void enterPiP() {
        if (!hasMedia) { toast("Play a video first"); return; }
        if (Build.VERSION.SDK_INT < 26) {
            toast("Picture-in-Picture needs Android 8 or newer");
            return;
        }
        try {
            PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9)).build();
            enterPictureInPictureMode(params);
        } catch (Exception e) {
            toast("Picture-in-Picture not available");
        }
    }

    private void takeScreenshot() {
        if (!"player".equals(screen) || videoLayout == null) {
            toast("Open the player to take a screenshot");
            return;
        }
        if (Build.VERSION.SDK_INT < 26) {
            toast("Screenshot needs Android 8 or newer");
            return;
        }
        SurfaceView surface = findSurface(videoLayout);
        if (surface == null || surface.getWidth() == 0) {
            toast("No video frame to capture yet");
            return;
        }
        Bitmap bmp = Bitmap.createBitmap(surface.getWidth(), surface.getHeight(),
                Bitmap.Config.ARGB_8888);
        PixelCopy.request(surface, bmp, result -> {
            if (result == PixelCopy.SUCCESS) {
                try {
                    File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
                    if (dir != null && !dir.exists()) dir.mkdirs();
                    File out = new File(dir, "luma-" + System.currentTimeMillis() + ".png");
                    FileOutputStream fos = new FileOutputStream(out);
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    fos.close();
                    toast("Screenshot saved: " + out.getName());
                } catch (Exception e) {
                    toast("Screenshot failed");
                }
            } else {
                toast("Screenshot failed");
            }
        }, handler);
    }

    private SurfaceView findSurface(View v) {
        if (v instanceof SurfaceView) return (SurfaceView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                SurfaceView s = findSurface(g.getChildAt(i));
                if (s != null) return s;
            }
        }
        return null;
    }

    // ================= Mini player =================

    private View miniPlayerBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(10), dp(10), dp(10));
        bar.setBackground(panelGlass(22));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        bar.setLayoutParams(blp);
        TextView thumb = text("▶", 20, Color.WHITE, true);
        thumb.setGravity(Gravity.CENTER);
        thumb.setBackground(glass(14, 70));
        bar.addView(thumb, new LinearLayout.LayoutParams(dp(52), dp(42)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        miniTitle = text(currentTitle, 14, Color.WHITE, true);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        miniTime = text("00:00 / 00:00", 12, Color.LTGRAY, false);
        texts.addView(miniTitle);
        texts.addView(miniTime);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(12);
        bar.addView(texts, lp);
        miniPlayBtn = iconBtn(player.isPlaying() ? "❚❚" : "▶");
        miniPlayBtn.setOnClickListener(v -> togglePlayPause());
        bar.addView(miniPlayBtn);
        TextView close = iconBtn("✕");
        close.setOnClickListener(v -> {
            stopPlaybackService();
            player.stop();
            hasMedia = false;
            currentUri = "";
            currentTitle = "";
            showHome();
        });
        bar.addView(close);
        pressFx(bar);
        bar.setOnClickListener(v -> showPlayer());
        return bar;
    }

    // ================= Playback =================

    private void saveResumePosition() {
        try {
            if (hasMedia && player != null && !currentUri.isEmpty()) {
                long t = player.getTime();
                long len = player.getLength();
                if (t > 10_000 && (len <= 0 || t < len - 15_000)) {
                    prefs.edit().putLong("resume_" + currentUri.hashCode(), t).apply();
                }
            }
        } catch (Exception ignored) {}
    }

    private void playMedia(String uriString, String title) {
        playMediaInternal(uriString, title, false);
    }

    private void playMediaInternal(String uriString, String title,
                                   boolean fromQueue) {
        saveResumePosition();
        try {
            Uri uri = Uri.parse(uriString);
            String scheme = uri.getScheme();
            if (!"http".equals(scheme) && !"https".equals(scheme)
                    && !"content".equals(scheme) && !"file".equals(scheme)) {
                toast("Use an HTTP/HTTPS link or open a local file");
                return;
            }
            if (!fromQueue) buildQueue(uriString, title);
            abA = -1L;
            abB = -1L;
            pendingResumeMs = prefs.getLong("resume_" + uriString.hashCode(), 0L);
            bufferedPercent = 0;
            currentUri = uriString;
            currentTitle = title == null || title.isEmpty() ? titleFromUri(uriString) : title;
            hasMedia = true;
            addToList("recent", uriString, currentTitle);
            Media media = new Media(libVLC, uri);
            media.addOption(":network-caching=" + (cacheSeconds * 1000));
            media.addOption(hwAccel ? ":avcodec-hw=any" : ":avcodec-hw=none");
            media.addOption(":no-video-title-show");
            if ("Large White".equals(subtitleStyle)) {
                media.addOption(":freetype-fontsize=24");
            } else if ("White Bold".equals(subtitleStyle)) {
                media.addOption(":freetype-bold=1");
            }
            player.setMedia(media);
            media.release();
            player.setRate(defaultSpeed);
            if (audioOnly) {
                try { player.setVideoTrackEnabled(false); } catch (Exception ignored) {}
            }
            showPlayer();
            player.play();
            setStatus("Loading • Buffer " + fmtBuffer(cacheSeconds));
            if (audioDescription) {
                handler.postDelayed(this::selectAudioDescriptionTrack, 2500);
            }
            if (!subtitleOn) {
                handler.postDelayed(() -> {
                    lastSpuTrack = player.getSpuTrack();
                    player.setSpuTrack(-1);
                }, 2000);
            }
        } catch (Exception e) {
            toast("Unable to open video");
        }
    }

    private void openVideoFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("video/*");
        startActivityForResult(i, 101);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 101 && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            playMedia(uri.toString(), displayName(uri));
        }
        if (requestCode == 102 && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            boolean ok = false;
            try {
                ok = player.addSlave(
                        org.videolan.libvlc.interfaces.IMedia.Slave.Type.Subtitle,
                        uri, true);
            } catch (Exception ignored) {}
            subtitleOn = ok;
            save("subtitle_on", subtitleOn);
            refreshMenuValues();
            toast(ok ? "External subtitle loaded: " + displayName(uri)
                    : "Could not load that subtitle file");
        }
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception ignored) {}
        return titleFromUri(uri.toString());
    }

    private String titleFromUri(String u) {
        try {
            String seg = Uri.parse(u).getLastPathSegment();
            if (seg != null && !seg.isEmpty()) return Uri.decode(seg);
        } catch (Exception ignored) {}
        return "Video";
    }

    private void togglePlayPause() {
        if (!hasMedia) { toast("Play a video first"); return; }
        if (player.isPlaying()) player.pause();
        else player.play();
        refreshPlayButtons();
    }

    private void refreshPlayButtons() {
        boolean playing = player != null && player.isPlaying();
        if (playPauseBtn != null) playPauseBtn.setText(playing ? "❚❚" : "▶");
        if (miniPlayBtn != null) miniPlayBtn.setText(playing ? "❚❚" : "▶");
    }

    private void seekBy(long deltaMs) {
        if (!hasMedia) return;
        long t = player.getTime() + deltaMs;
        if (t < 0) t = 0;
        player.setTime(t);
        setStatus(deltaMs < 0 ? "-10 seconds" : "+10 seconds");
    }

    private void updateProgress() {
        if (player == null || !hasMedia) return;
        try {
            long len = player.getLength();
            long t = player.getTime();
            if (abA >= 0 && abB > abA && t >= abB) {
                player.setTime(abA);
                t = abA;
            }
            if (len > 0) {
                if (seekBar != null && !scrubbing) {
                    seekBar.setProgress((int) (t * 1000 / len));
                    seekBar.setSecondaryProgress(bufferedPercent * 10);
                }
                if (System.currentTimeMillis() - lastResumeSave > 5000) {
                    lastResumeSave = System.currentTimeMillis();
                    saveResumePosition();
                }
                if (curTime != null) curTime.setText(fmtTime(t));
                if (totalTime != null) totalTime.setText(fmtTime(len));
                if (miniTime != null) miniTime.setText(fmtTime(t) + " / " + fmtTime(len));
            }
            refreshPlayButtons();
        } catch (Exception ignored) {}
    }

    private void togglePlayerRotation() {
        // Toolbar/menu rotate: cycle Auto -> Portrait -> Landscape.
        rotationMode = (rotationMode + 1) % 3;
        save("rotation_mode", rotationMode);
        applyRotationMode();
        showGestureBadge("Rotation: " + rotationLabel());
        hideGestureBadgeSoon();
        populateToolbar();
    }

    private String rotationLabel() {
        return rotationMode == 1 ? "Portrait"
                : rotationMode == 2 ? "Landscape" : "Auto";
    }

    private void applyRotationMode() {
        playerLandscape = rotationMode == 2;
        if (rotationMode == 1) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        } else if (rotationMode == 2) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
        }
    }

    /**
     * Full-display zoom: the video surface itself is laid out larger
     * than the display and centred, so zooming crops overflow at the
     * real display edges instead of clipping inside the pillarboxed
     * area. At 125%+ a 16:9 video on a wider phone covers the full
     * display width; pinch goes to 300% with two-finger pan.
     */
    private void applyVideoZoomLayout() {
        if (videoLayout == null || playerRoot == null) return;
        int rootW = playerRoot.getWidth();
        int rootH = playerRoot.getHeight();
        if (rootW <= 0 || rootH <= 0) return;
        float z = zoomPercent / 100f;
        int w = Math.round(rootW * z);
        int h = Math.round(rootH * z);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.gravity = Gravity.CENTER;
        videoLayout.setLayoutParams(lp);
        float maxPanX = Math.max(0, (w - rootW) / 2f);
        float maxPanY = Math.max(0, (h - rootH) / 2f);
        zoomPanX = Math.max(-maxPanX, Math.min(maxPanX, zoomPanX));
        zoomPanY = Math.max(-maxPanY, Math.min(maxPanY, zoomPanY));
        videoLayout.setTranslationX(zoomPanX);
        videoLayout.setTranslationY(zoomPanY);
    }

    /** Edge-to-edge player window incl. display-cutout area. */
    private void setEdgeToEdge(boolean edge) {
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams attrs = getWindow().getAttributes();
                attrs.layoutInDisplayCutoutMode = edge
                        ? WindowManager.LayoutParams
                                .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        : WindowManager.LayoutParams
                                .LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
                getWindow().setAttributes(attrs);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(!edge);
            }
        } catch (Exception ignored) {}
    }

    private void applyZoom(boolean announce) {
        if (zoomPercent <= 100) { zoomPanX = 0f; zoomPanY = 0f; }
        applyVideoZoomLayout();
        save("zoom", zoomPercent);
        refreshMenuValues();
        if (announce) {
            showGestureBadge("Zoom " + zoomPercent + "%");
            hideGestureBadgeSoon();
        }
    }

    private void cycleZoom() {
        int[] steps = {100, 125, 150, 200, 250, 300};
        int next = steps[0];
        for (int step : steps) {
            if (step > zoomPercent + 1) { next = step; break; }
        }
        zoomPercent = next;
        applyZoom(true);
    }

    private void openSubtitleFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, 102);
    }

    private void showPlaybackInfo() {
        StringBuilder info = new StringBuilder();
        info.append(currentTitle).append("\n\n");
        try {
            long len = player.getLength();
            info.append("Duration: ").append(len > 0 ? fmtTime(len) : "—").append("\n");
            info.append("Position: ").append(fmtTime(player.getTime())).append("\n");
            info.append("Speed: ").append(String.format(Locale.US, "%.2gx",
                    player.getRate())).append("\n");
            info.append("Buffer setting: ").append(fmtBufferLong(cacheSeconds))
                    .append(" (buffered ").append(bufferedPercent).append("%)\n");
            org.videolan.libvlc.interfaces.IMedia.VideoTrack vt =
                    player.getCurrentVideoTrack();
            if (vt != null) {
                info.append("\nVideo: ").append(vt.codec == null ? "—" : vt.codec)
                        .append("  ").append(vt.width).append("×").append(vt.height);
                if (vt.frameRateDen > 0) {
                    info.append("  ").append(String.format(Locale.US, "%.2f fps",
                            (double) vt.frameRateNum / vt.frameRateDen));
                }
                if (vt.bitrate > 0) {
                    info.append("\nVideo bitrate: ")
                            .append(vt.bitrate / 1000).append(" kbps");
                }
            }
            info.append("\nAudio track: ").append(currentTrackName(true));
            info.append("\nSubtitle: ").append(currentTrackName(false));
            info.append("\nAspect: ").append(aspectName)
                    .append("   Zoom: ").append(zoomPercent).append("%");
            info.append("\nDecoder: ").append(hwAccel
                    ? "Auto (hardware where supported)" : "Software");
        } catch (Exception ignored) {
            info.append("Playback information is not available yet.");
        }
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(text(info.toString(), 14, Color.LTGRAY, false));
        AlertDialog dialog = glassDialog("Playback Info", content);
        content.addView(dialogButtons(dialog, "OK", () -> {}));
        dialog.show();
    }

    private void toggleFullscreen() {
        fullscreen = !fullscreen;
        int flags = View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        getWindow().getDecorView().setSystemUiVisibility(fullscreen ? flags : 0);
        if (fullscreenBtn != null) fullscreenBtn.setText(fullscreen ? "⤡" : "⤢");
        setEdgeToEdge(true);
        if (playerRoot != null) playerRoot.post(this::applyVideoZoomLayout);
        if (fullscreen) {
            playerLandscape = true;
            rotationMode = 2;
            save("rotation_mode", rotationMode);
            setRequestedOrientation(
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            setControlsVisible(true);
            showGestureBadge("Fullscreen");
        } else {
            showGestureBadge("Exit fullscreen");
        }
        hideGestureBadgeSoon();
    }

    private void exitImmersive() {
        fullscreen = false;
        getWindow().getDecorView().setSystemUiVisibility(0);
        applyRotation();
    }

    private void applyRotation() {
        if ("player".equals(screen)) {
            applyRotationMode();
        } else {
            setRequestedOrientation(autoRotation
                    ? ActivityInfo.SCREEN_ORIENTATION_SENSOR
                    : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    @Override
    public void onBackPressed() {
        if ("player".equals(screen)) {
            if (sideMenuContainer() != null
                    && sideMenuContainer().getVisibility() == View.VISIBLE) {
                hideSideMenu();
            } else if (controlsLocked) {
                setLocked(false);
            } else {
                showHome();
            }
        } else if (!"home".equals(screen) && !"splash".equals(screen)) {
            showHome();
        } else {
            super.onBackPressed();
        }
    }

    // ================= Lists / storage =================

    private List<String[]> loadList(String key) {
        List<String[]> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new String[]{o.getString("uri"), o.getString("title")});
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void saveList(String key, List<String[]> list) {
        try {
            JSONArray arr = new JSONArray();
            for (String[] item : list) {
                JSONObject o = new JSONObject();
                o.put("uri", item[0]);
                o.put("title", item[1]);
                arr.put(o);
            }
            prefs.edit().putString(key, arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void addToList(String key, String uri, String title) {
        List<String[]> list = loadList(key);
        list.removeIf(item -> item[0].equals(uri));
        list.add(0, new String[]{uri, title});
        while (list.size() > 50) list.remove(list.size() - 1);
        saveList(key, list);
    }

    private boolean isFavorite(String uri) {
        if (uri == null || uri.isEmpty()) return false;
        for (String[] item : loadList("favorites")) {
            if (item[0].equals(uri)) return true;
        }
        return false;
    }

    private void toggleFavorite(String uri, String title) {
        if (uri == null || uri.isEmpty()) return;
        List<String[]> list = loadList("favorites");
        boolean removed = list.removeIf(item -> item[0].equals(uri));
        if (!removed) list.add(0, new String[]{uri, title});
        saveList("favorites", list);
        toast(removed ? "Removed from Favorites" : "Added to Favorites");
    }

    private boolean hasVideoPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (Build.VERSION.SDK_INT >= 23) {
            return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    private void requestVideoPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.READ_MEDIA_VIDEO}, 202);
        } else if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 202);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 202 && pendingDownloads) {
            pendingDownloads = false;
            if (hasVideoPermission()) showDownloads();
            else toast("Permission needed to list downloaded videos");
        }
    }

    private List<String[]> queryDeviceVideos() {
        List<String[]> out = new ArrayList<>();
        Uri collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String[] projection = {MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME};
        try (Cursor c = getContentResolver().query(collection, projection, null, null,
                MediaStore.Video.Media.DATE_MODIFIED + " DESC")) {
            if (c != null) {
                int idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID);
                int nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME);
                while (c.moveToNext() && out.size() < 100) {
                    long id = c.getLong(idCol);
                    String name = c.getString(nameCol);
                    Uri uri = ContentUris.withAppendedId(collection, id);
                    out.add(new String[]{uri.toString(), name == null ? "Video" : name});
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    // ================= UI helpers =================

    private LinearLayout glassGroup() {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setPadding(dp(8), dp(6), dp(8), dp(6));
        g.setBackground(glass(26, 82));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(16);
        g.setLayoutParams(lp);
        return g;
    }

    private TextView sectionLabel(String s) {
        TextView t = text(s, 16, Color.WHITE, true);
        t.setPadding(dp(4), dp(6), 0, dp(10));
        return t;
    }

    private View settingRow(String icon, String title, String value,
                            View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(12), dp(8), dp(12));
        TextView ic = text(icon, 18, Color.WHITE, true);
        ic.setGravity(Gravity.CENTER);
        row.addView(ic, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 16, Color.WHITE, false));
        texts.addView(text(value, 12, Color.LTGRAY, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(8);
        row.addView(texts, lp);
        row.addView(text("›", 22, Color.LTGRAY, false));
        pressFx(row);
        row.setOnClickListener(click);
        return row;
    }

    private interface ToggleAction { void run(boolean checked); }

    private View toggleRow(String icon, String title, String value, boolean checked,
                           ToggleAction action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(8), dp(10));
        TextView ic = text(icon, 17, Color.WHITE, true);
        ic.setGravity(Gravity.CENTER);
        row.addView(ic, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 16, Color.WHITE, false));
        texts.addView(text(value, 12, Color.LTGRAY, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(8);
        row.addView(texts, lp);
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setThumbTintList(grayTint());
        sw.setTrackTintList(grayTint());
        sw.setContentDescription(title);
        sw.setOnCheckedChangeListener((b, isChecked) -> action.run(isChecked));
        row.addView(sw);
        pressFx(row);
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        return row;
    }

    private android.content.res.ColorStateList grayTint() {
        return new android.content.res.ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{Color.WHITE, Color.GRAY});
    }

    private void tintSeek(SeekBar seek) {
        seek.getProgressDrawable().setTint(Color.WHITE);
        seek.setSecondaryProgressTintList(
                android.content.res.ColorStateList.valueOf(Color.GRAY));
        if (seek.getThumb() != null) seek.getThumb().setTint(Color.WHITE);
    }

    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView iconBtn(String symbol) {
        TextView t = text(symbol, 20, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        t.setShadowLayer(dp(5), 0, dp(1), Color.BLACK);
        pressFx(t);
        return t;
    }

    private TextView chipBtn(String label) {
        // Plain text (CC / HW) — no glass pill behind it.
        TextView t = text(label, 14, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        t.setShadowLayer(dp(5), 0, dp(1), Color.BLACK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(4);
        t.setLayoutParams(lp);
        pressFx(t);
        return t;
    }

    private TextView pillBtn(String label) {
        TextView t = text(label, 15, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(22), dp(12), dp(22), dp(12));
        t.setBackground(glass(24, 100));
        pressFx(t);
        return t;
    }

    private TextView circleBtn(String symbol, int sizeDp, View.OnClickListener click) {
        // Plain large icon/text — no glass circle behind pause/skip.
        TextView t = text(symbol, sizeDp >= 80 ? 40 : 17, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setShadowLayer(dp(6), 0, dp(2), Color.BLACK);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        pressFx(t);
        t.setOnClickListener(click);
        return t;
    }

    private void pressFx(View v) {
        v.setOnTouchListener((view, ev) -> {
            if (reduceMotion) return false;
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.94f).scaleY(0.94f).alpha(0.82f)
                        .setDuration(90).start();
            } else if (ev.getAction() == MotionEvent.ACTION_UP
                    || ev.getAction() == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180)
                        .setInterpolator(new DecelerateInterpolator()).start();
            }
            return false;
        });
    }

    private void animateIn(View v) {
        if (reduceMotion) { transitionDir = 0; return; }
        v.setAlpha(0f);
        v.setTranslationY(dp(14));
        v.setTranslationX(transitionDir * dp(30));
        transitionDir = 0;
        v.animate().alpha(1f).translationY(0).translationX(0).setDuration(340)
                .setInterpolator(new DecelerateInterpolator()).start();
        if (v instanceof ViewGroup) staggerIn((ViewGroup) v);
    }

    /**
     * Frosted liquid-glass panel that stays effectively opaque: dark
     * gradient glass with a bright rim, so background text/video can
     * never show through and mix with foreground text.
     */
    private GradientDrawable panelGlass(int radius) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(248, 42, 42, 46),
                        Color.argb(244, 20, 20, 23),
                        Color.argb(250, 10, 10, 12)});
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), Color.argb(110, 255, 255, 255));
        return d;
    }

    /** Fade/slide a container's children in one after another. */
    private void staggerIn(ViewGroup group) {
        if (reduceMotion) return;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            child.setAlpha(0f);
            child.setTranslationY(dp(16));
            child.animate().alpha(1f).translationY(0)
                    .setStartDelay(Math.min(i, 8) * 40L)
                    .setDuration(280)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    /**
     * Clear liquid glass: dark frosted gradient with a bright rim and
     * top highlight. Alpha is boosted so foreground text/icons stay
     * readable over bright video — no washed-out transparency and no
     * background text mixing through.
     */
    private GradientDrawable glass(int radius, int alpha) {
        int top = clamp(alpha + 125, 150, 242);
        int mid = clamp(alpha + 105, 135, 232);
        int bot = clamp(alpha + 118, 145, 240);
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(top, 74, 74, 80),
                        Color.argb(mid, 34, 34, 38),
                        Color.argb(bot, 14, 14, 17)});
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), Color.argb(150, 255, 255, 255));
        return d;
    }

    /** Circular toolbar button glass; active = bright white glass. */
    private GradientDrawable circleGlass(boolean active) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                active
                        ? new int[]{Color.argb(245, 255, 255, 255),
                                Color.argb(235, 205, 205, 210),
                                Color.argb(245, 150, 150, 158)}
                        : new int[]{Color.argb(228, 66, 66, 72),
                                Color.argb(222, 30, 30, 34),
                                Color.argb(230, 12, 12, 15)});
        d.setShape(GradientDrawable.OVAL);
        d.setStroke(dp(1), Color.argb(active ? 200 : 140, 255, 255, 255));
        return d;
    }

    private GradientDrawable topScrim() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(225, 0, 0, 0), Color.argb(120, 0, 0, 0), Color.TRANSPARENT});
    }

    private GradientDrawable bottomScrim() {
        return new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{Color.argb(232, 0, 0, 0), Color.argb(130, 0, 0, 0), Color.TRANSPARENT});
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    static String fmtBuffer(int totalSeconds) {
        int m = totalSeconds / 60;
        int s = totalSeconds % 60;
        if (m == 0) return s + " sec";
        return m + " min " + String.format(Locale.US, "%02d", s) + " sec";
    }

    static String fmtBufferLong(int totalSeconds) {
        int m = totalSeconds / 60;
        int s = totalSeconds % 60;
        if (m == 0) return s + " Seconds";
        if (s == 0) return m + (m == 1 ? " Minute" : " Minutes");
        return m + " min " + s + " sec";
    }

    private static String fmtTime(long ms) {
        if (ms < 0) ms = 0;
        long totalSec = ms / 1000;
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    /** Monochrome liquid-wave background, like the design reference. */
    private class WaveView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        WaveView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            canvas.drawColor(Color.BLACK);
            // Soft radial glow top-right (moon-like light in the reference).
            paint.setStyle(Paint.Style.FILL);
            for (int i = 5; i >= 1; i--) {
                paint.setColor(Color.argb(7, 255, 255, 255));
                canvas.drawCircle(w * 0.82f, h * 0.16f, dp(46) * i / 2f, paint);
            }
            // Layered liquid waves along the bottom.
            float[] bases = {0.62f, 0.72f, 0.82f, 0.92f};
            int[] alphas = {26, 38, 52, 70};
            for (int layer = 0; layer < bases.length; layer++) {
                Path path = new Path();
                float base = h * bases[layer];
                path.moveTo(0, base);
                path.cubicTo(w * 0.25f, base - dp(70), w * 0.38f, base + dp(55),
                        w * 0.58f, base - dp(18));
                path.cubicTo(w * 0.76f, base - dp(80), w * 0.88f, base + dp(30),
                        w, base - dp(36));
                path.lineTo(w, h);
                path.lineTo(0, h);
                path.close();
                paint.setColor(Color.argb(alphas[layer], 255, 255, 255));
                canvas.drawPath(path, paint);
                // Bright liquid edge highlight.
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setColor(Color.argb(110, 255, 255, 255));
                Path edge = new Path();
                edge.moveTo(0, base);
                edge.cubicTo(w * 0.25f, base - dp(70), w * 0.38f, base + dp(55),
                        w * 0.58f, base - dp(18));
                edge.cubicTo(w * 0.76f, base - dp(80), w * 0.88f, base + dp(30),
                        w, base - dp(36));
                canvas.drawPath(edge, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        saveResumePosition();
        boolean inPip = Build.VERSION.SDK_INT >= 24
                && isInPictureInPictureMode();
        if (!backgroundPlay && !inPip) {
            try {
                if (player != null && player.isPlaying()) player.pause();
            } catch (Exception ignored) {}
            stopPlaybackService();
        } else if (backgroundPlay && hasMedia && player != null
                && player.isPlaying()) {
            // Background Play on: keep audio going with a foreground
            // service notification while the app is in the background.
            startPlaybackService();
        }
    }

    @Override
    protected void onDestroy() {
        stopPlaybackService();
        handler.removeCallbacks(ticker);
        if (sleepTask != null) handler.removeCallbacks(sleepTask);
        try {
            if (player != null) {
                player.stop();
                player.detachViews();
                player.release();
            }
            if (libVLC != null) libVLC.release();
        } catch (Exception ignored) {}
        super.onDestroy();
    }
}
