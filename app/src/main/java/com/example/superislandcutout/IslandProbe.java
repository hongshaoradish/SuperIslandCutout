package com.example.superislandcutout;

import android.content.res.Configuration;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * 第四步：超级岛容器的「运行期探测」。
 *
 * 这一版只产生日志，不改任何 View 的尺寸、位置、可见性。
 * 它不依赖任何小米私有类名，只 Hook 公开的 android.view.View 方法：
 *
 * 1. onAttachedToWindow：任何新加入窗口的 View 都会被看到（包括超级岛临时弹出的 Window）；
 * 2. onConfigurationChanged：旋转后清空去重表，保证新方向也能记录。
 *
 * 判定「像超级岛」用的是几何关系：候选 View 的屏幕矩形是否贴着 WindowInsets 里的
 * DisplayCutout 矩形。刘海坐标全部来自 WindowInsets，没有任何写死值。
 */
public final class IslandProbe {

    /** 每次进程启动最多打这么多行，防止把 SystemUI 日志刷爆。 */
    private static final int MAX_LINES = 400;

    /** 同一个类名 + 同一个屏幕矩形，在这个时间内只打一次。 */
    private static final long DEDUPE_WINDOW_MS = 3000L;

    /** 父链最多打印几层。 */
    private static final int MAX_CHAIN = 5;

    /** 小于这个尺寸（宽和高都小）的 View 视为噪音。 */
    private static final int MIN_SIZE_DP = 48;

    /** 与刘海矩形的距离在这个范围内算「贴近刘海」。 */
    private static final int NEAR_CUTOUT_DP = 12;

    private static final Object LOCK = new Object();

    /** 探测总开关：由设置界面 enabled && showDebug 决定。 */
    private static volatile boolean enabled = true;

    private static final Map<String, Long> SEEN = new LinkedHashMap<String, Long>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > 512;
        }
    };

    private static int lineCount;
    private static boolean capLogged;
    private static long lastDedupeReset;

    private IslandProbe() {
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            Logs.log("island-probe disabled by settings");
        }
    }

    public static void install(ClassLoader classLoader) {
        try {
            Class<?> viewClass = XposedHelpers.findClass("android.view.View", classLoader);

            XposedHelpers.findAndHookMethod(viewClass, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!enabled) {
                            return;
                        }
                        final View view = (View) param.thisObject;
                        if (view == null || !isInterestingClass(view)) {
                            return;
                        }
                        // 等这一帧排完再量尺寸，避免拿到 0
                        view.post(() -> inspect(view));
                    } catch (Throwable t) {
                        Logs.safeLog("island-probe onAttachedToWindow callback failed", t);
                    }
                }
            });

            XposedHelpers.findAndHookMethod(
                    viewClass, "onConfigurationChanged", Configuration.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                resetDedupe();
                            } catch (Throwable t) {
                                Logs.safeLog("island-probe onConfigurationChanged callback failed", t);
                            }
                        }
                    });

            Logs.log("island-probe hooks installed");
        } catch (Throwable t) {
            Logs.safeLog("IslandProbe.install failed", t);
        }
    }

    /** 过滤掉框架控件；但保留 androidx.compose 的宿主 View（超级岛可能用 Compose 写）。 */
    private static boolean isInterestingClass(View view) {
        String name = view.getClass().getName();
        if (name.startsWith("android.widget.")
                || name.startsWith("android.view.")
                || name.startsWith("android.webkit.")
                || name.startsWith("android.app.")) {
            return false;
        }
        return true;
    }

    private static void inspect(View view) {
        try {
            if (!enabled || view == null || !view.isAttachedToWindow()) {
                return;
            }
            int width = view.getWidth();
            int height = view.getHeight();
            if (width <= 0 || height <= 0) {
                return;
            }

            float density = view.getResources().getDisplayMetrics().density;
            int[] location = new int[2];
            view.getLocationOnScreen(location);
            Rect screenRect = new Rect(location[0], location[1],
                    location[0] + width, location[1] + height);

            boolean windowRoot = view.getRootView() == view || view.getParent() == null;

            // 刘海矩形：从当前根窗口的 WindowInsets 现取，再换算到屏幕坐标
            List<Rect> cutoutBands = cutoutBandsOnScreen(view);

            int distance = minDistance(screenRect, cutoutBands);
            boolean nearCutout = distance >= 0 && distance <= NEAR_CUTOUT_DP * density;
            boolean bigEnough = width >= MIN_SIZE_DP * density || height >= MIN_SIZE_DP * density;

            // 既不贴刘海、也不是窗口根、又不够大 → 纯噪音，直接丢
            if (!nearCutout && !windowRoot && !bigEnough) {
                return;
            }

            String className = view.getClass().getName();
            String key = className + '|' + screenRect + '|' + nearCutout;
            if (!shouldLog(key)) {
                return;
            }

            StringBuilder line = new StringBuilder(160);
            line.append("island-probe hit=").append(nearCutout ? 'Y' : 'N')
                    .append(" class=").append(className)
                    .append(" size=").append(width).append('x').append(height)
                    .append(" screen=(").append(screenRect.left).append(',')
                    .append(screenRect.top).append(',')
                    .append(screenRect.right).append(',')
                    .append(screenRect.bottom).append(')')
                    .append(" cutout=").append(describeBands(cutoutBands))
                    .append(" dist=").append(distance < 0 ? "na" : distance);
            if (windowRoot) {
                line.append(" window-root=Y");
                line.append(" lp=").append(describeLayoutParams(view));
            }
            if (nearCutout || windowRoot) {
                line.append(" chain=").append(parentChain(view));
            }
            Logs.log(line.toString());
        } catch (Throwable t) {
            Logs.safeLog("island-probe inspect failed", t);
        }
    }

    /** 当前 View 所属窗口的刘海矩形列表（屏幕坐标）。拿不到就返回空表。 */
    private static List<Rect> cutoutBandsOnScreen(View view) {
        List<Rect> result = new ArrayList<>();
        try {
            WindowInsets insets = view.getRootWindowInsets();
            if (insets == null || insets.getDisplayCutout() == null) {
                return result;
            }
            CutoutUtils.Snapshot snapshot = CutoutUtils.read(insets);
            if (snapshot.boundingRects.isEmpty()) {
                return result;
            }
            View root = view.getRootView();
            int[] rootLocation = new int[2];
            if (root != null) {
                root.getLocationOnScreen(rootLocation);
            }
            for (Rect rect : snapshot.boundingRects) {
                Rect onScreen = new Rect(rect);
                onScreen.offset(rootLocation[0], rootLocation[1]);
                result.add(onScreen);
            }
        } catch (Throwable t) {
            Logs.safeLog("island-probe cutoutBandsOnScreen failed", t);
        }
        return result;
    }

    /** 两个矩形之间的最近距离；相交为 0，无刘海数据为 -1。 */
    private static int minDistance(Rect rect, List<Rect> bands) {
        if (bands.isEmpty()) {
            return -1;
        }
        int best = Integer.MAX_VALUE;
        for (Rect band : bands) {
            if (Rect.intersects(rect, band)) {
                return 0;
            }
            int dx = Math.max(0, Math.max(band.left - rect.right, rect.left - band.right));
            int dy = Math.max(0, Math.max(band.top - rect.bottom, rect.top - band.bottom));
            best = Math.min(best, Math.max(dx, dy));
        }
        return best == Integer.MAX_VALUE ? -1 : best;
    }

    private static boolean shouldLog(String key) {
        synchronized (LOCK) {
            if (capLogged) {
                return false;
            }
            long now = System.currentTimeMillis();
            Long last = SEEN.get(key);
            if (last != null && now - last < DEDUPE_WINDOW_MS) {
                return false;
            }
            SEEN.put(key, now);
            lineCount++;
            if (lineCount >= MAX_LINES) {
                capLogged = true;
                Logs.log("island-probe cap reached (" + MAX_LINES + " lines),"
                        + " further probe lines suppressed until next SystemUI start");
            }
            return true;
        }
    }

    private static void resetDedupe() {
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (now - lastDedupeReset < 300L) {
                return;
            }
            lastDedupeReset = now;
            SEEN.clear();
            Logs.log("island-probe dedupe reset after configuration change");
        }
    }

    private static String parentChain(View view) {
        StringBuilder builder = new StringBuilder();
        View current = view;
        for (int depth = 0; depth < MAX_CHAIN && current != null; depth++) {
            if (builder.length() > 0) {
                builder.append(" <- ");
            }
            builder.append(current.getClass().getName());
            Object parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
            if (!(parent instanceof View) && parent != null) {
                builder.append(" <- ").append(parent.getClass().getName());
            }
        }
        return builder.toString();
    }

    private static String describeLayoutParams(View view) {
        try {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (params == null) {
                return "null";
            }
            return params.getClass().getSimpleName() + "(w=" + params.width + ",h=" + params.height + ")";
        } catch (Throwable t) {
            return "unavailable";
        }
    }

    private static String describeBands(List<Rect> bands) {
        if (bands.isEmpty()) {
            return "none";
        }
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < bands.size(); i++) {
            if (i > 0) {
                builder.append(", ");
            }
            Rect rect = bands.get(i);
            builder.append('(').append(rect.left).append(',')
                    .append(rect.top).append(',')
                    .append(rect.right).append(',')
                    .append(rect.bottom).append(')');
        }
        return builder.append(']').toString();
    }

    /** 仅用于调试：当前记录了多少行（暂未使用，保留给后续步骤排查）。 */
    static int recordedLines() {
        synchronized (LOCK) {
            return lineCount;
        }
    }

    /** 清掉不再需要的引用（避免静态表无限增长）。 */
    static void trim() {
        synchronized (LOCK) {
            Iterator<Map.Entry<String, Long>> iterator = SEEN.entrySet().iterator();
            long now = System.currentTimeMillis();
            while (iterator.hasNext()) {
                if (now - iterator.next().getValue() > DEDUPE_WINDOW_MS) {
                    iterator.remove();
                }
            }
        }
    }
}
