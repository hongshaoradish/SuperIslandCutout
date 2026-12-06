package com.example.superislandcutout;

import android.graphics.Rect;
import android.view.View;
import android.view.WindowInsets;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * 第四步（v0.5.3）：把「展开态超级岛整体」锚到屏幕左上角，宽度不越过摄像头孔。
 *
 * ===== 这一版为什么这么写（四次失败换来的结论，别再改回去）=====
 * 1. 移动哪个视图：
 *      PlayerIslandConstraintLayout / DynamicIslandContentFakeView → 只有内容动，圆角背景框不动；
 *      只有移动窗口根 DynamicIslandWindowView，背景框和内容才会一起动。
 * 2. 怎么算位置：
 *      getLocationOnScreen()          → 包含自身平移，反复计算会正反馈发散（窗口被推到屏幕外）；
 *      offsetDescendantRectToMyCoords → 包含目标视图自身的 scale/translation，同样会收敛到 0；
 *      本版改成 getLeft()/getTop() 沿父链累加（纯布局坐标，不含任何 transform），天然幂等。
 * 3. 什么时候算：
 *      attach 时窗口高度还是 0（实测 zero-window-size:3200x0），必须自带重试；
 *      用 PlayerIslandConstraintLayout 作为「展开态已出现」的信号（它确实有尺寸 1439x379）。
 * 4. 按类名找类会失败：miui.systemui.dynamicisland.* 是 MIUI 运行时插件类，
 *      注入期 findClass 必然 ClassNotFoundException。所以全部按类名字符串判断。
 */
public final class IslandShift {

    /** 展开态信号 & 几何来源：音乐卡本体（实测 1439x379，确实有尺寸）。 */
    private static final String TRIGGER_CLASS =
            "com.android.systemui.statusbar.notification.mediaisland.PlayerIslandConstraintLayout";

    /** 实际被平移/缩放的对象：岛窗口根，保证圆角背景框和内容一起动。 */
    private static final String WINDOW_ROOT_CLASS =
            "miui.systemui.dynamicisland.window.DynamicIslandWindowView";

    private static final long[] RETRY_DELAYS_MS =
            {0L, 100L, 200L, 300L, 500L, 800L, 1200L, 1600L, 2000L, 2500L};

    private static volatile boolean enabled;

    private static final Object LOCK = new Object();
    private static String lastSignature = "";
    private static View anchoredRoot;

    private static final java.util.Set<String> LOGGED_BAILS =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private static void bail(String reason) {
        if (LOGGED_BAILS.add(reason)) {
            Logs.log("island-anchor skipped: " + reason);
        }
    }

    private IslandShift() {
    }

    public static void configure(boolean enabled, int unusedExpandHeightDp) {
        IslandShift.enabled = enabled;
    }

    public static boolean install(ClassLoader classLoader) {
        try {
            Class<?> viewClass = XposedHelpers.findClass("android.view.View", classLoader);

            XposedHelpers.findAndHookMethod(
                    viewClass, "onAttachedToWindow", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                final View view = (View) param.thisObject;
                                if (!isTrigger(view)) {
                                    return;
                                }
                                Logs.log("island-anchor trigger attached");
                                for (long delay : RETRY_DELAYS_MS) {
                                    view.postDelayed(
                                            () -> applyAnchor(view, "attach+" + delay), delay);
                                }
                            } catch (Throwable t) {
                                Logs.safeLog("IslandShift attach callback failed", t);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    viewClass, "onDetachedFromWindow", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (isTrigger((View) param.thisObject)) {
                                    resetRoot("trigger-detached");
                                }
                            } catch (Throwable t) {
                                Logs.safeLog("IslandShift detach callback failed", t);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    viewClass, "onVisibilityChanged", View.class, int.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View changed = (View) param.thisObject;
                                if (isTrigger(changed) && changed.getVisibility() != View.VISIBLE) {
                                    resetRoot("trigger-hidden");
                                }
                            } catch (Throwable t) {
                                Logs.safeLog("IslandShift visibility callback failed", t);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    viewClass, "onApplyWindowInsets", WindowInsets.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View view = (View) param.thisObject;
                                if (isTrigger(view)) {
                                    applyAnchor(view, "insets");
                                }
                            } catch (Throwable t) {
                                Logs.safeLog("IslandShift insets callback failed", t);
                            }
                        }
                    });

            Logs.log("island-anchor installed (view-level), trigger=" + TRIGGER_CLASS);
            return true;
        } catch (Throwable t) {
            Logs.safeLog("IslandShift.install failed", t);
            return false;
        }
    }

    private static boolean isTrigger(View view) {
        return view != null && TRIGGER_CLASS.equals(view.getClass().getName());
    }

    private static View findWindowRoot(View view) {
        View current = view;
        for (int depth = 0; depth < 24 && current != null; depth++) {
            if (WINDOW_ROOT_CLASS.equals(current.getClass().getName())) {
                return current;
            }
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /**
     * 纯布局坐标：从 view 往上累加 getLeft()/getTop() 到 root。
     * 不含任何 translation / scale，所以重复调用结果恒定，不会正反馈。
     */
    private static boolean layoutBoundsInRoot(View view, View root, Rect out) {
        int left = 0;
        int top = 0;
        View current = view;
        for (int depth = 0; depth < 24; depth++) {
            if (current == null) {
                return false;
            }
            if (current == root) {
                out.set(left, top, left + view.getWidth(), top + view.getHeight());
                return true;
            }
            left += current.getLeft();
            top += current.getTop();
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    private static void applyAnchor(View trigger, String via) {
        try {
            if (!enabled) {
                bail("disabled");
                return;
            }
            if (!trigger.isAttachedToWindow() || trigger.getVisibility() != View.VISIBLE) {
                bail("not-visible");
                return;
            }
            if (trigger.getWidth() <= 0 || trigger.getHeight() <= 0) {
                bail("trigger-zero-size:" + trigger.getWidth() + "x" + trigger.getHeight());
                return;
            }
            View root = findWindowRoot(trigger);
            if (root == null) {
                bail("window-root-not-found");
                return;
            }
            int windowWidth = root.getWidth();
            int windowHeight = root.getHeight();
            if (windowWidth <= 0 || windowHeight <= 0) {
                bail("zero-window-size:" + windowWidth + "x" + windowHeight);
                return;
            }

            Rect rect = new Rect();
            if (!layoutBoundsInRoot(trigger, root, rect)) {
                bail("layout-bounds-failed");
                return;
            }
            if (rect.width() <= 0 || rect.height() <= 0) {
                bail("empty-layout-bounds:" + rect);
                return;
            }

            WindowInsets insets = trigger.getRootWindowInsets();
            if (insets == null || insets.getDisplayCutout() == null) {
                bail("no-cutout-insets");
                return;
            }
            CutoutUtils.Snapshot snapshot = CutoutUtils.read(insets);
            if (snapshot.boundingRects.isEmpty()) {
                bail("empty-bounding-rects");
                return;
            }
            Rect cutout = new Rect(snapshot.boundingRects.get(0));
            if (cutout.left < 0 || cutout.top < 0
                    || cutout.right > windowWidth || cutout.bottom > windowHeight) {
                bail("cutout-out-of-window:" + cutout + " win=" + windowWidth + "x" + windowHeight);
                return;
            }

            boolean anchorRight = cutout.centerX() < windowWidth / 2;
            int availableWidth = anchorRight ? windowWidth - cutout.right : cutout.left;
            if (availableWidth <= 0) {
                bail("no-available-width");
                return;
            }

            float scale = 1f;
            if (rect.width() > availableWidth) {
                scale = availableWidth / (float) rect.width();
                scale = Math.max(0.3f, Math.min(1f, scale));
            }

            float targetX = anchorRight ? (windowWidth - rect.width() * scale) : 0f;
            float translationX = targetX - rect.left * scale;
            float translationY = -rect.top * scale;

            if (Math.abs(translationX) > windowWidth || Math.abs(translationY) > windowHeight) {
                Logs.log("island-anchor refused: tx=" + Math.round(translationX)
                        + " ty=" + Math.round(translationY));
                resetRoot("out-of-range");
                return;
            }

            root.setPivotX(0f);
            root.setPivotY(0f);
            root.setScaleX(scale);
            root.setScaleY(scale);
            root.setTranslationX(translationX);
            root.setTranslationY(translationY);
            anchoredRoot = root;

            logIfChanged(via, rect, cutout, availableWidth, scale, translationX, translationY);
            scheduleWatchdog(trigger);
        } catch (Throwable t) {
            Logs.safeLog("IslandShift.applyAnchor failed", t);
        }
    }

    /**
     * 看门狗：展开态结束后把窗口根还原。
     *
     * 注意不能只看 isShown()：超级岛展开动画过程中 isShown() 会短暂为 false，
     * 早期版本因此出现「贴上→还原→贴上」的左右乱闪（日志里 200ms 一次 apply/reset 交替）。
     * 现在改成：只看 attach/窗口可见性，并且**连续两次**判定为消失才还原。
     */
    private static volatile boolean watchdogRunning;
    private static int goneStreak;

    private static void scheduleWatchdog(final View trigger) {
        try {
            if (watchdogRunning) {
                return;
            }
            watchdogRunning = true;
            goneStreak = 0;
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                if (anchoredRoot == null) {
                                    watchdogRunning = false;
                                    goneStreak = 0;
                                    return;
                                }
                                boolean gone = trigger == null
                                        || !trigger.isAttachedToWindow()
                                        || trigger.getWindowVisibility() != View.VISIBLE
                                        || trigger.getVisibility() != View.VISIBLE;
                                if (gone) {
                                    goneStreak++;
                                    if (goneStreak >= 2) {
                                        resetRoot("watchdog-stable");
                                        watchdogRunning = false;
                                        goneStreak = 0;
                                        return;
                                    }
                                } else {
                                    goneStreak = 0;
                                }
                                new android.os.Handler(android.os.Looper.getMainLooper())
                                        .postDelayed(this, 400L);
                            } catch (Throwable t) {
                                watchdogRunning = false;
                            }
                        }
                    }, 600L);
        } catch (Throwable ignored) {
            watchdogRunning = false;
        }
    }

    private static void resetRoot(String reason) {
        try {
            View root = anchoredRoot;
            anchoredRoot = null;
            if (root == null) {
                return;
            }
            root.setTranslationX(0f);
            root.setTranslationY(0f);
            root.setScaleX(1f);
            root.setScaleY(1f);
            Logs.log("island-anchor reset (" + reason + ")");
        } catch (Throwable t) {
            Logs.safeLog("IslandShift.resetRoot failed", t);
        }
    }

    private static void logIfChanged(String via, Rect rect, Rect cutout, int availableWidth,
                                     float scale, float translationX, float translationY) {
        String signature = via + '|' + rect + '|' + Math.round(translationX) + ','
                + Math.round(translationY) + '|' + scale;
        synchronized (LOCK) {
            if (signature.equals(lastSignature)) {
                return;
            }
            lastSignature = signature;
        }
        Logs.log("island-anchor via=" + via
                + " triggerInWindow=" + rect
                + " cutout=" + cutout
                + " availableW=" + availableWidth
                + " scale=" + scale
                + " rootTranslation=(" + Math.round(translationX) + ","
                + Math.round(translationY) + ")");
    }

    public static void onConfigurationChanged() {
        synchronized (LOCK) {
            lastSignature = "";
            LOGGED_BAILS.clear();
        }
    }
}
