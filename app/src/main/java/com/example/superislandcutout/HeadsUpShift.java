package com.example.superislandcutout;

import android.graphics.Rect;
import android.view.View;
import android.view.WindowInsets;

import java.lang.reflect.Method;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * 第 4 步扩展：把「弹窗通知（heads-up）」也锚到屏幕左上角。
 *
 * 目标类（实测确认）：
 *   com.android.systemui.statusbar.notification.row.ExpandableNotificationRow
 *
 * 判定「这是弹窗通知」而不是「下拉栏里的通知行」的依据（来自实测日志）：
 *   - 弹窗通知的直接父节点是 NotificationStackScrollLayout：
 *       ExpandableNotificationRow <- NotificationStackScrollLayout <- SharedNotificationContainer
 *   - 下拉栏里的分组子通知则挂在 NotificationChildrenContainer 下：
 *       ExpandableNotificationRow <- NotificationChildrenContainer <- ExpandableNotificationRow
 *   另外再用反射调 isHeadsUp() 做二次确认，两个条件都满足才动手。
 *
 * 几何计算沿用 IslandShift 的教训：只用 getLeft()/getTop() 沿父链累加，
 * 不使用 getLocationOnScreen / offsetDescendantRectToMyCoords（两者都会把自身平移算进去，
 * 反复计算会正反馈）。
 */
public final class HeadsUpShift {

    private static final String ROW_CLASS =
            "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow";

    private static final String STACK_CLASS =
            "com.android.systemui.statusbar.notification.stack.NotificationStackScrollLayout";

    /** 等弹窗动画稳定后再贴，多次重试覆盖动画过程。 */
    private static final long[] RETRY_DELAYS_MS = {0L, 80L, 160L, 300L, 500L, 800L};

    private static volatile boolean enabled;

    private static final Object LOCK = new Object();
    private static String lastSignature = "";

    private static final java.util.Set<String> LOGGED_BAILS =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private static void bail(String reason) {
        if (LOGGED_BAILS.add(reason)) {
            Logs.log("heads-up-anchor skipped: " + reason);
        }
    }

    private HeadsUpShift() {
    }

    public static void configure(boolean enabled) {
        HeadsUpShift.enabled = enabled;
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
                                if (!isRow(view)) {
                                    return;
                                }
                                for (long delay : RETRY_DELAYS_MS) {
                                    view.postDelayed(() -> applyAnchor(view, "attach+" + delay), delay);
                                }
                            } catch (Throwable t) {
                                Logs.safeLog("HeadsUpShift attach callback failed", t);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    viewClass, "onDetachedFromWindow", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View view = (View) param.thisObject;
                                if (isRow(view)) {
                                    resetRow(view, "detached");
                                }
                            } catch (Throwable t) {
                                Logs.safeLog("HeadsUpShift detach callback failed", t);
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
                                if (isRow(view)) {
                                    applyAnchor(view, "insets");
                                }
                            } catch (Throwable t) {
                                Logs.safeLog("HeadsUpShift insets callback failed", t);
                            }
                        }
                    });

            Logs.log("heads-up-anchor installed, target=" + ROW_CLASS);
            return true;
        } catch (Throwable t) {
            Logs.safeLog("HeadsUpShift.install failed", t);
            return false;
        }
    }

    private static boolean isRow(View view) {
        return view != null && ROW_CLASS.equals(view.getClass().getName());
    }

    /** 直接父节点是否为 NotificationStackScrollLayout（弹窗通知的直接容器）。 */
    private static boolean isDirectChildOfStack(View row) {
        Object parent = row.getParent();
        return parent instanceof View
                && STACK_CLASS.equals(parent.getClass().getName());
    }

    /** 反射调用 isHeadsUp()，失败返回 false（宁可不动，也不误伤下拉栏里的行）。 */
    private static boolean isHeadsUp(View row) {
        try {
            Method method = row.getClass().getMethod("isHeadsUp");
            Object value = method.invoke(row);
            return Boolean.TRUE.equals(value);
        } catch (Throwable t) {
            return false;
        }
    }

    private static View findRoot(View view) {
        View current = view;
        View root = view;
        for (int i = 0; i < 32 && current != null; i++) {
            root = current;
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        return root;
    }

    /** 纯布局坐标：沿父链累加 getLeft()/getTop()，不含任何 transform。 */
    private static boolean layoutBoundsInRoot(View view, View root, Rect out) {
        int left = 0;
        int top = 0;
        View current = view;
        for (int depth = 0; depth < 32; depth++) {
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

    private static void applyAnchor(View row, String via) {
        try {
            if (!enabled) {
                bail("disabled");
                return;
            }
            if (!row.isAttachedToWindow() || row.getWidth() <= 0 || row.getHeight() <= 0) {
                bail("not-attached-or-zero:" + row.getWidth() + "x" + row.getHeight());
                return;
            }
            Object parent = row.getParent();
            String parentClass = parent == null ? "null" : parent.getClass().getName();
            if (!isDirectChildOfStack(row)) {
                bail("parent-not-stack:" + parentClass);
                return;
            }
            if (!isHeadsUp(row)) {
                bail("isHeadsUp-false:" + parentClass);
                return;
            }
            View root = findRoot(row);
            if (root == null || root.getWidth() <= 0) {
                return;
            }
            Rect rect = new Rect();
            if (!layoutBoundsInRoot(row, root, rect) || rect.width() <= 0 || rect.height() <= 0) {
                return;
            }

            WindowInsets insets = row.getRootWindowInsets();
            int availableWidth = root.getWidth();
            if (insets != null && insets.getDisplayCutout() != null) {
                CutoutUtils.Snapshot snapshot = CutoutUtils.read(insets);
                if (!snapshot.boundingRects.isEmpty()) {
                    Rect cutout = snapshot.boundingRects.get(0);
                    boolean anchorRight = cutout.centerX() < root.getWidth() / 2;
                    int cutoutAvailable = anchorRight
                            ? root.getWidth() - cutout.right
                            : cutout.left;
                    if (cutoutAvailable > 0) {
                        availableWidth = cutoutAvailable;
                    }
                }
            }

            float scale = 1f;
            if (rect.width() > availableWidth) {
                scale = availableWidth / (float) rect.width();
                scale = Math.max(0.4f, Math.min(1f, scale));
            }

            // 弹窗通知贴左上角：平移后让它的左上角落在 (0,0)
            float translationX = -rect.left * scale;
            float translationY = -rect.top * scale;

            if (Math.abs(translationX) > root.getWidth() * 2
                    || Math.abs(translationY) > root.getHeight() * 2) {
                return;
            }

            row.setPivotX(0f);
            row.setPivotY(0f);
            row.setScaleX(scale);
            row.setScaleY(scale);
            row.setTranslationX(translationX);
            row.setTranslationY(translationY);

            logIfChanged(via, rect, availableWidth, scale, translationX, translationY);
        } catch (Throwable t) {
            Logs.safeLog("HeadsUpShift.applyAnchor failed", t);
        }
    }

    private static void resetRow(View row, String reason) {
        try {
            row.setTranslationX(0f);
            row.setTranslationY(0f);
            row.setScaleX(1f);
            row.setScaleY(1f);
            Logs.log("heads-up-anchor reset (" + reason + ")");
        } catch (Throwable t) {
            Logs.safeLog("HeadsUpShift.resetRow failed", t);
        }
    }

    private static void logIfChanged(String via, Rect rect, int availableWidth,
                                     float scale, float translationX, float translationY) {
        String signature = via + '|' + rect + '|' + Math.round(translationX) + ','
                + Math.round(translationY) + '|' + scale;
        synchronized (LOCK) {
            if (signature.equals(lastSignature)) {
                return;
            }
            lastSignature = signature;
        }
        Logs.log("heads-up-anchor via=" + via
                + " rowInWindow=" + rect
                + " availableW=" + availableWidth
                + " scale=" + scale
                + " translation=(" + Math.round(translationX) + "," + Math.round(translationY) + ")");
    }

    public static void onConfigurationChanged() {
        synchronized (LOCK) {
            lastSignature = "";
        }
    }
}
