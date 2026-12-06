package com.example.superislandcutout;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/**
 * 第三步：所有可调参数的唯一来源。
 *
 * 设计约束：
 * 1. 键名、默认值、取值范围全部集中在这里，设置界面和 Hook 端都只引用这里的常量；
 * 2. 读取一律经过 clamp + try-catch，任何脏数据、类型错乱、空值都退回默认值；
 * 3. 只存「逻辑参数」（dp / ms），不存任何屏幕坐标或刘海尺寸 —— 刘海尺寸永远来自 WindowInsets。
 */
public final class Prefs {

    /** 模块自身包名，Hook 端 XSharedPreferences 要用它定位配置文件。 */
    public static final String MODULE_PACKAGE = "com.example.superislandcutout";

    /** 设置文件名，两端必须一致。 */
    public static final String PREFS_NAME = "superisland_settings";

    // ---------------- 键名 ----------------
    public static final String KEY_ENABLED = "enabled";
    public static final String KEY_EXPAND_HEIGHT_DP = "expand_height_dp";
    public static final String KEY_SIDE_EXTEND_DP = "side_extend_dp";
    public static final String KEY_ANIM_DURATION_MS = "anim_duration_ms";
    public static final String KEY_SHOW_DEBUG = "show_debug";

    /** 第四步：把展开态超级岛贴到屏幕左上角（实验功能，默认关闭）。 */
    public static final String KEY_ANCHOR_TOP_LEFT = "anchor_top_left";

    /** 第四步扩展：把弹窗通知（heads-up）也贴到屏幕左上角。 */
    public static final String KEY_HEADS_UP_TOP_LEFT = "heads_up_top_left";

    // ---------------- 启用开关 ----------------
    public static final boolean DEFAULT_ENABLED = true;

    // ---------------- 展开高度（dp） ----------------
    public static final int DEFAULT_EXPAND_HEIGHT_DP = 48;
    public static final int MIN_EXPAND_HEIGHT_DP = 0;
    public static final int MAX_EXPAND_HEIGHT_DP = 200;

    // ---------------- 左右延伸宽度（dp） ----------------
    public static final int DEFAULT_SIDE_EXTEND_DP = 0;
    public static final int MIN_SIDE_EXTEND_DP = 0;
    public static final int MAX_SIDE_EXTEND_DP = 240;

    // ---------------- 动画时长（ms） ----------------
    public static final int DEFAULT_ANIM_DURATION_MS = 320;
    public static final int MIN_ANIM_DURATION_MS = 0;
    public static final int MAX_ANIM_DURATION_MS = 2000;
    public static final int ANIM_DURATION_STEP_MS = 20;

    // ---------------- 调试信息开关 ----------------
    public static final boolean DEFAULT_SHOW_DEBUG = true;

    /**
     * 贴左上角默认关闭。
     * 实测开启后会让折叠态小胶囊在部分场景下被一起平移（看不见但仍可点），
     * 微信进入时还会出现「先竖屏再横屏」的跳动，所以默认不做，需要单独打开验证。
     */
    public static final boolean DEFAULT_ANCHOR_TOP_LEFT = false;

    /** 弹窗通知贴左上角：默认开启（用户要求与超级岛一致）。 */
    public static final boolean DEFAULT_HEADS_UP_TOP_LEFT = true;

    private Prefs() {
    }

    /** 设置界面用：拿到同一份 SharedPreferences。 */
    public static SharedPreferences open(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 全默认值，给「读不到任何东西」的极端情况兜底。 */
    public static Values defaults() {
        return new Values(
                DEFAULT_ENABLED,
                DEFAULT_EXPAND_HEIGHT_DP,
                DEFAULT_SIDE_EXTEND_DP,
                DEFAULT_ANIM_DURATION_MS,
                DEFAULT_SHOW_DEBUG,
                DEFAULT_ANCHOR_TOP_LEFT,
                DEFAULT_HEADS_UP_TOP_LEFT);
    }

    /**
     * 从任意 SharedPreferences 实现读取参数。
     * 设置界面传 context 的 prefs，Hook 端传 XSharedPreferences，两者共用这段逻辑。
     */
    public static Values read(SharedPreferences prefs) {
        if (prefs == null) {
            return defaults();
        }
        return new Values(
                safeBoolean(prefs, KEY_ENABLED, DEFAULT_ENABLED),
                clamp(safeInt(prefs, KEY_EXPAND_HEIGHT_DP, DEFAULT_EXPAND_HEIGHT_DP),
                        MIN_EXPAND_HEIGHT_DP, MAX_EXPAND_HEIGHT_DP),
                clamp(safeInt(prefs, KEY_SIDE_EXTEND_DP, DEFAULT_SIDE_EXTEND_DP),
                        MIN_SIDE_EXTEND_DP, MAX_SIDE_EXTEND_DP),
                clamp(safeInt(prefs, KEY_ANIM_DURATION_MS, DEFAULT_ANIM_DURATION_MS),
                        MIN_ANIM_DURATION_MS, MAX_ANIM_DURATION_MS),
                safeBoolean(prefs, KEY_SHOW_DEBUG, DEFAULT_SHOW_DEBUG),
                safeBoolean(prefs, KEY_ANCHOR_TOP_LEFT, DEFAULT_ANCHOR_TOP_LEFT),
                safeBoolean(prefs, KEY_HEADS_UP_TOP_LEFT, DEFAULT_HEADS_UP_TOP_LEFT));
    }

    /** 只由设置界面调用；Hook 端永远只读。 */
    public static boolean write(SharedPreferences prefs, Values values) {
        if (prefs == null || values == null) {
            return false;
        }
        try {
            SharedPreferences.Editor editor = prefs.edit();
            editor.putBoolean(KEY_ENABLED, values.enabled);
            editor.putInt(KEY_EXPAND_HEIGHT_DP,
                    clamp(values.expandHeightDp, MIN_EXPAND_HEIGHT_DP, MAX_EXPAND_HEIGHT_DP));
            editor.putInt(KEY_SIDE_EXTEND_DP,
                    clamp(values.sideExtendDp, MIN_SIDE_EXTEND_DP, MAX_SIDE_EXTEND_DP));
            editor.putInt(KEY_ANIM_DURATION_MS,
                    clamp(values.animDurationMs, MIN_ANIM_DURATION_MS, MAX_ANIM_DURATION_MS));
            editor.putBoolean(KEY_SHOW_DEBUG, values.showDebug);
            editor.putBoolean(KEY_ANCHOR_TOP_LEFT, values.anchorTopLeft);
            editor.putBoolean(KEY_HEADS_UP_TOP_LEFT, values.headsUpTopLeft);
            boolean ok = editor.commit();
            // commit 之后再放宽权限，否则新写出来的文件仍然是 0660
            makeReadableForHook(prefs);
            return ok;
        } catch (Throwable t) {
            Logs.safeLog("Prefs.write failed", t);
            return false;
        }
    }

    /**
     * 让 Hook 端（SystemUI，不同 uid）能读到这份设置。
     *
     * 背景：LSPosed 的 xposedsharedprefs 会把模块的 SharedPreferences 重定向到
     * /data/misc/apexdata/<uuid>/prefs/<pkg>/ 下，并期望它是 world-readable；
     * 实测这个文件是 0660（只有模块自己 uid 可读），SystemUI 读出来是空表，
     * 于是在 App 侧写完后自己 chmod 一次兜底。
     *
     * 拿路径的办法：反射 SharedPreferencesImpl.mFile。拿不到就只打日志，不影响保存。
     */
    private static void makeReadableForHook(SharedPreferences prefs) {
        try {
            java.lang.reflect.Field field = prefs.getClass().getDeclaredField("mFile");
            field.setAccessible(true);
            Object value = field.get(prefs);
            if (!(value instanceof File)) {
                Logs.log("prefs chmod skipped: mFile unavailable");
                return;
            }
            File file = (File) value;
            boolean readable = file.setReadable(true, false);
            Logs.log("prefs chmod file=" + file.getAbsolutePath()
                    + " worldReadable=" + readable
                    + " exists=" + file.exists());
        } catch (Throwable t) {
            // hidden API 限制时这里会失败，属于已知情况，记录但不影响保存流程
            Logs.safeLog("prefs chmod failed", t);
        }
    }

    public static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    private static int safeInt(SharedPreferences prefs, String key, int fallback) {
        try {
            return prefs.getInt(key, fallback);
        } catch (Throwable t) {
            // 类型不对（比如被外部写成了 String）时退回默认值，不让异常冒出去
            return fallback;
        }
    }

    private static boolean safeBoolean(SharedPreferences prefs, String key, boolean fallback) {
        try {
            return prefs.getBoolean(key, fallback);
        } catch (Throwable t) {
            return fallback;
        }
    }

    /** 一次读取得到的参数快照。 */
    public static final class Values {
        public final boolean enabled;
        public final int expandHeightDp;
        public final int sideExtendDp;
        public final int animDurationMs;
        public final boolean showDebug;
        public final boolean anchorTopLeft;
        public final boolean headsUpTopLeft;

        public Values(boolean enabled, int expandHeightDp, int sideExtendDp,
                      int animDurationMs, boolean showDebug, boolean anchorTopLeft,
                      boolean headsUpTopLeft) {
            this.enabled = enabled;
            this.expandHeightDp = clamp(expandHeightDp, MIN_EXPAND_HEIGHT_DP, MAX_EXPAND_HEIGHT_DP);
            this.sideExtendDp = clamp(sideExtendDp, MIN_SIDE_EXTEND_DP, MAX_SIDE_EXTEND_DP);
            this.animDurationMs = clamp(animDurationMs, MIN_ANIM_DURATION_MS, MAX_ANIM_DURATION_MS);
            this.showDebug = showDebug;
            this.anchorTopLeft = anchorTopLeft;
            this.headsUpTopLeft = headsUpTopLeft;
        }

        @Override
        public String toString() {
            return "enabled=" + enabled
                    + " expandHeightDp=" + expandHeightDp
                    + " sideExtendDp=" + sideExtendDp
                    + " animDurationMs=" + animDurationMs
                    + " showDebug=" + showDebug
                    + " anchorTopLeft=" + anchorTopLeft
                    + " headsUpTopLeft=" + headsUpTopLeft;
        }
    }
}
