package cat.boldha.water;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import cat.narezany.mods.api.MargyCPlugin;
import cat.narezany.mods.api.PluginContext;

/** Pixel Water: пиксельная бутылочка поверх экранов Claude, считает выпитые бутылки за день. */
public final class PixelWater implements MargyCPlugin {
    private static final String TAG = "pixel-water-bottle";

    private PluginContext ctx;
    private Toast lastToast;

    @Override
    public void onCreate(final PluginContext c) {
        ctx = c;
        if (!ctx.getBoolean("enabled")) {
            return;
        }
        ctx.addActivityCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) { attach(a); }
            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
        Activity cur = ctx.currentActivity();
        if (cur != null) {
            attach(cur);
        }
        ctx.addPromptContext(new java.util.function.Supplier<String>() {
            @Override public String get() {
                if (!ctx.getBoolean("tell_claude")) return null;
                return "Context added automatically by the Pixel Water mod: today the user has drunk "
                        + count() + " of " + goal() + " bottles of water (their daily goal). "
                        + "Mention it only if relevant.";
            }
        });
        ctx.log("Pixel Water loaded, today: " + count());
    }

    // ---- данные ----

    private SharedPreferences p() { return ctx.prefs(); }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    int count() {
        if (!today().equals(p().getString("day", ""))) {
            p().edit().putString("day", today()).putInt("count", 0).apply();
            return 0;
        }
        return p().getInt("count", 0);
    }

    void setCount(int n) {
        p().edit().putString("day", today()).putInt("count", Math.max(0, n)).apply();
    }

    int goal() {
        int g = ctx.getInt("goal");
        return g > 0 ? g : 4;
    }

    // ---- вью ----

    private void attach(Activity a) {
        try {
            View decor = a.getWindow().getDecorView();
            if (!(decor instanceof ViewGroup)) return;
            ViewGroup root = (ViewGroup) decor;
            View existing = root.findViewWithTag(TAG);
            if (existing != null) {
                existing.invalidate();
                return;
            }
            Bottle b = new Bottle(a);
            b.setTag(TAG);
            root.addView(b, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            b.place(root);
        } catch (Throwable t) {
            ctx.log("Pixel Water attach error: " + t);
        }
    }

    private void toast(Context c, String s) {
        if (!ctx.getBoolean("toast")) return;
        if (lastToast != null) lastToast.cancel();
        lastToast = Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_SHORT);
        lastToast.show();
    }

    /** 10×16 пикселей. C — крышка, O — контур, S — блик, пробел — внутри (вода или стекло). */
    private static final String[] ART = {
            "...CCCC...",
            "...CCCC...",
            "...O  O...",
            "...O  O...",
            "..O    O..",
            ".O      O.",
            ".O S    O.",
            ".O S    O.",
            ".O      O.",
            ".O      O.",
            ".O      O.",
            ".O      O.",
            ".O      O.",
            ".O      O.",
            ".O      O.",
            "..OOOOOO..",
    };
    private static final int FIRST_INSIDE = 2, LAST_INSIDE = 14;

    private final class Bottle extends View {
        final Paint paint = new Paint();
        final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float px, pad, textH;
        final Handler h = new Handler(Looper.getMainLooper());
        final int slop;
        float downX, downY, startTX, startTY;
        boolean dragging, longDone;
        float bounce = 1f;

        final Runnable longPress = new Runnable() {
            @Override public void run() {
                longDone = true;
                int n = count();
                if (n > 0) {
                    setCount(n - 1);
                    toast(getContext(), "↩ Отменил. Сегодня: " + (n - 1) + " / " + goal());
                } else {
                    toast(getContext(), "Сегодня пока 0");
                }
                performHapticFeedback(0);
                invalidate();
            }
        };

        Bottle(Context c) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            String size = ctx.getString("size");
            float k = "Маленькая".equals(size) ? 2.5f : "Большая".equals(size) ? 4.5f : 3.5f;
            px = k * d;
            pad = 4 * d;
            textH = 13 * d * (k / 3.5f);
            text.setColor(0xFFFFFFFF);
            text.setTextSize(textH * 0.85f);
            text.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            text.setTextAlign(Paint.Align.CENTER);
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            setElevation(30 * d);
        }

        void place(final ViewGroup root) {
            root.post(new Runnable() {
                @Override public void run() {
                    float fx = p().getFloat("fx", 0.86f), fy = p().getFloat("fy", 0.42f);
                    setTranslationX(clamp(fx * root.getWidth(), 0, root.getWidth() - getWidth()));
                    setTranslationY(clamp(fy * root.getHeight(), 0, root.getHeight() - getHeight()));
                }
            });
        }

        @Override protected void onMeasure(int w, int hh) {
            setMeasuredDimension((int) (10 * px + 2 * pad), (int) (16 * px + 2 * pad + textH));
        }

        @Override protected void onDraw(Canvas cv) {
            int n = count(), g = goal();
            float w = getWidth(), hgt = getHeight();
            cv.save();
            cv.scale(bounce, bounce, w / 2, hgt / 2);

            paint.setColor(0x99000000);
            cv.drawRoundRect(new RectF(0, 0, w, hgt), pad * 2, pad * 2, paint);

            int insideRows = LAST_INSIDE - FIRST_INSIDE + 1;
            int water = (int) Math.ceil(Math.min(1f, n / (float) g) * insideRows);
            boolean done = n >= g;
            for (int r = 0; r < ART.length; r++) {
                for (int col = 0; col < 10; col++) {
                    char ch = ART[r].charAt(col);
                    int color;
                    if (ch == 'C') color = done ? 0xFF35B231 : 0xFF2A78D6;
                    else if (ch == 'O') color = 0xFFE8F4FF;
                    else if (ch == 'S') color = 0xCCFFFFFF;
                    else if (ch == ' ') {
                        boolean wet = r > LAST_INSIDE - water;
                        color = wet ? ((r + col) % 2 == 0 ? 0xFF4FC3F7 : 0xFF29B6F6) : 0x22FFFFFF;
                    } else continue;
                    paint.setColor(color);
                    float x = pad + col * px, y = pad + r * px;
                    cv.drawRect(x, y, x + px + 0.5f, y + px + 0.5f, paint);
                }
            }
            text.setColor(done ? 0xFF7CE07A : 0xFFFFFFFF);
            cv.drawText(n + "/" + g, w / 2, pad + 16 * px + textH * 0.9f, text);
            cv.restore();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            ViewGroup root = (ViewGroup) getParent();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX(); downY = e.getRawY();
                    startTX = getTranslationX(); startTY = getTranslationY();
                    dragging = false; longDone = false;
                    h.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && !longDone && Math.hypot(dx, dy) > slop) {
                        dragging = true;
                        h.removeCallbacks(longPress);
                    }
                    if (dragging && root != null) {
                        setTranslationX(clamp(startTX + dx, 0, root.getWidth() - getWidth()));
                        setTranslationY(clamp(startTY + dy, 0, root.getHeight() - getHeight()));
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    h.removeCallbacks(longPress);
                    if (dragging && root != null && root.getWidth() > 0) {
                        p().edit().putFloat("fx", getTranslationX() / root.getWidth())
                                .putFloat("fy", getTranslationY() / root.getHeight()).apply();
                    } else if (!longDone) {
                        drink();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    h.removeCallbacks(longPress);
                    return true;
            }
            return super.onTouchEvent(e);
        }

        void drink() {
            int n = count() + 1, g = goal();
            setCount(n);
            if (n == g) toast(getContext(), "🎉 Цель на сегодня выполнена! " + n + " / " + g);
            else toast(getContext(), "💧 +1 бутылка. Сегодня: " + n + " / " + g);
            performHapticFeedback(1);
            bounce = 1.18f;
            animateBack();
        }

        void animateBack() {
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    bounce = Math.max(1f, bounce - 0.03f);
                    invalidate();
                    if (bounce > 1f) h.postDelayed(this, 16);
                }
            }, 16);
            invalidate();
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(Math.max(lo, hi), v));
    }
}
