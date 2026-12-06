package com.example.superislandcutout;

import android.graphics.Insets;
import android.graphics.Rect;
import android.view.DisplayCutout;
import android.view.WindowInsets;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 第二步：只负责从当前 WindowInsets 中读取刘海信息。
 *
 * 所有尺寸都在调用时重新读取，不保存旧刘海坐标。
 */
public final class CutoutUtils {

    private static final Object LOG_LOCK = new Object();
    private static String lastLogKey;

    /**
     * 「显示刘海调试信息」开关的运行时值。
     * 默认 true，保持第二步行为；由 MainHook 读取 XSharedPreferences 后写入。
     * 放在这里而不是 MainHook，是因为 MainHook 依赖 Xposed API，
     * 设置界面进程不能碰它（否则 NoClassDefFoundError）。
     */
    private static volatile boolean debugEnabled = true;

    private CutoutUtils() {
    }

    public static void setDebugEnabled(boolean enabled) {
        debugEnabled = enabled;
    }

    public static boolean isDebugEnabled() {
        return debugEnabled;
    }

    /**
     * 读取一份当前刘海快照。
     *
     * safeInset* 来自 WindowInsets.getInsets(Type.displayCutout())；
     * boundingRects 来自 DisplayCutout.getBoundingRects()。
     */
    public static Snapshot read(WindowInsets windowInsets) {
        if (windowInsets == null) {
            throw new IllegalArgumentException("windowInsets == null");
        }

        Insets safeInsets = windowInsets.getInsets(WindowInsets.Type.displayCutout());
        DisplayCutout displayCutout = windowInsets.getDisplayCutout();

        List<Rect> boundingRects = new ArrayList<>();
        if (displayCutout != null) {
            List<Rect> rects = displayCutout.getBoundingRects();
            if (rects != null) {
                for (Rect rect : rects) {
                    if (rect != null) {
                        boundingRects.add(new Rect(rect));
                    }
                }
            }
        }

        return new Snapshot(
                safeInsets.left,
                safeInsets.top,
                safeInsets.right,
                safeInsets.bottom,
                displayCutout != null,
                boundingRects
        );
    }

    /**
     * 输出当前刘海数值。相同来源、相同数值只打印一次，避免 Insets 高频回调刷屏。
     * 横竖屏切换后数值变化时会重新打印。
     */
    public static void dump(String source, WindowInsets windowInsets) {
        try {
            // 第三步接上设置界面里的「显示刘海调试信息」开关；默认开，保持第二步行为
            if (!debugEnabled) {
                return;
            }

            Snapshot snapshot = read(windowInsets);
            String safeSource = source == null ? "unknown" : source;
            String logKey = safeSource + '|' + snapshot.signature();

            synchronized (LOG_LOCK) {
                if (logKey.equals(lastLogKey)) {
                    return;
                }
                lastLogKey = logKey;
            }

            Logs.log("cutout"
                    + " source=" + safeSource
                    + " safeInsetLeft=" + snapshot.safeInsetLeft
                    + " safeInsetTop=" + snapshot.safeInsetTop
                    + " safeInsetRight=" + snapshot.safeInsetRight
                    + " safeInsetBottom=" + snapshot.safeInsetBottom
                    + " displayCutout=" + (snapshot.hasDisplayCutout ? "present" : "null")
                    + " boundingRects=" + snapshot.boundingRectsAsString());
        } catch (Throwable t) {
            Logs.safeLog("CutoutUtils.dump failed", t);
        }
    }

    /** 当前 WindowInsets 对应的刘海快照。 */
    public static final class Snapshot {
        public final int safeInsetLeft;
        public final int safeInsetTop;
        public final int safeInsetRight;
        public final int safeInsetBottom;
        public final boolean hasDisplayCutout;
        public final List<Rect> boundingRects;

        private Snapshot(
                int safeInsetLeft,
                int safeInsetTop,
                int safeInsetRight,
                int safeInsetBottom,
                boolean hasDisplayCutout,
                List<Rect> boundingRects
        ) {
            this.safeInsetLeft = safeInsetLeft;
            this.safeInsetTop = safeInsetTop;
            this.safeInsetRight = safeInsetRight;
            this.safeInsetBottom = safeInsetBottom;
            this.hasDisplayCutout = hasDisplayCutout;
            this.boundingRects = Collections.unmodifiableList(new ArrayList<>(boundingRects));
        }

        private String signature() {
            StringBuilder builder = new StringBuilder();
            builder.append(safeInsetLeft).append(',')
                    .append(safeInsetTop).append(',')
                    .append(safeInsetRight).append(',')
                    .append(safeInsetBottom).append(',')
                    .append(hasDisplayCutout).append('|');

            for (Rect rect : boundingRects) {
                builder.append(rect.left).append(',')
                        .append(rect.top).append(',')
                        .append(rect.right).append(',')
                        .append(rect.bottom).append(';');
            }
            return builder.toString();
        }

        private String boundingRectsAsString() {
            if (boundingRects.isEmpty()) {
                return "[]";
            }

            StringBuilder builder = new StringBuilder("[");
            for (int i = 0; i < boundingRects.size(); i++) {
                if (i > 0) {
                    builder.append(", ");
                }
                Rect rect = boundingRects.get(i);
                builder.append('(')
                        .append(rect.left).append(',')
                        .append(rect.top).append(",")
                        .append(rect.right).append(',')
                        .append(rect.bottom).append(')');
            }
            return builder.append(']').toString();
        }
    }
}
