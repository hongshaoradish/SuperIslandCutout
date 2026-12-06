package com.example.superislandcutout;

import android.content.res.Configuration;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 最小可加载模块入口，并在第二步增加 WindowInsets / DisplayCutout 调试探针。
 *
 * 设计原则（后续每一步都沿用）：
 * 1. 作用域只有 com.android.systemui，其它包名立刻 return；
 * 2. 所有入口回调整体包 try-catch，异常只记日志，绝不向外抛，避免 SystemUI 进程崩溃；
 * 3. 不打任何常量坐标，所有尺寸来自 DisplayCutout。
 *
 * 入口类名必须与 assets/xposed_init 中的内容完全一致。
 */
public class MainHook implements IXposedHookLoadPackage {

    /** logcat 过滤用：adb logcat -s SuperIslandCutout */
    public static final String TAG = "SuperIslandCutout";

    /** 版本标记，用来确认设备上跑的是不是最新打出来的 APK */
    public static final String BUILD_TAG = "step4-v0.6.1-winprobe";

    private static final String PKG_SYSTEMUI = "com.android.systemui";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !PKG_SYSTEMUI.equals(lpparam.packageName)) {
            return; // 作用域外，什么都不做
        }

        try {
            // 走到这里说明 LSPosed 已经把这个模块注入到 SystemUI 进程了
            log("========== injected ==========");
            log("build=" + BUILD_TAG);
            log("package=" + lpparam.packageName);
            log("process=" + lpparam.processName);
            log("isFirstApplication=" + lpparam.isFirstApplication);
            log("classLoader=" + (lpparam.classLoader == null ? "null" : "ok"));
            log("sdk=" + Build.VERSION.SDK_INT
                    + " release=" + Build.VERSION.RELEASE
                    + " device=" + Build.DEVICE
                    + " model=" + Build.MODEL);

            // 第三步：先读设置，后面的探针是否安装都取决于设置
            Prefs.Values settings = applySettings();

            // 第二步的刘海探针现在也受「显示刘海调试信息」控制。
            // 它是全量 Hook（SystemUI 里每个 View 的 onApplyWindowInsets / onConfigurationChanged
            // 都会进回调），微信启动时会产生明显卡顿，可能影响 MIUI 的横屏保持逻辑，
            // 所以必须能一键关掉。
            if (settings.showDebug) {
                installCutoutDebugHooks(lpparam.classLoader);
                log("========== cutout probe installed (step 2) ==========");
            } else {
                log("========== cutout probe skipped (step 2): showDebug=false ==========");
            }

            // 第四步：先探测（已确认真实类名），再对超级岛本体做位移。第五步再做人脸解锁动画。
            boolean probeEnabled = settings.enabled && settings.showDebug;
            IslandProbe.setEnabled(probeEnabled);
            if (probeEnabled) {
                IslandProbe.install(lpparam.classLoader);
                log("========== island probe installed (step 4) ==========");
            } else {
                log("========== island probe skipped (step 4): enabled="
                        + settings.enabled + " showDebug=" + settings.showDebug + " ==========");
            }

            boolean anchorEnabled = settings.enabled && settings.anchorTopLeft;
            IslandShift.configure(anchorEnabled, settings.expandHeightDp);
            if (anchorEnabled) {
                boolean shiftInstalled = IslandShift.install(lpparam.classLoader);
                log("========== island shift " + (shiftInstalled ? "installed" : "NOT installed")
                        + " (step 4) ==========");
            } else {
                log("========== island shift skipped (step 4): anchorTopLeft="
                        + settings.anchorTopLeft + " ==========");
            }

            // 第四步扩展：弹窗通知（heads-up）也贴到屏幕左上角
            boolean headsUpEnabled = settings.enabled && settings.headsUpTopLeft;
            HeadsUpShift.configure(headsUpEnabled);
            if (headsUpEnabled) {
                boolean headsUpInstalled = HeadsUpShift.install(lpparam.classLoader);
                log("========== heads-up shift " + (headsUpInstalled ? "installed" : "NOT installed")
                        + " (step 4) ==========");
            } else {
                log("========== heads-up shift skipped (step 4): headsUpTopLeft="
                        + settings.headsUpTopLeft + " ==========");
            }

            // 窗口参数探针：为「窗口级移动」收集超级岛窗口的真实 LayoutParams
            if (settings.showDebug) {
                WindowParamProbe.install(lpparam.classLoader);
            }

        } catch (Throwable t) {
            // 兜底：即使上面的日志本身炸了（极少数 ROM 上 Build 字段异常），也不能让 SystemUI 挂
            safeLog("handleLoadPackage failed", t);
        }
    }

    /**
     * 不依赖小米 SystemUI 类名的探测：
     * 1. WindowInsets 每次重新应用时读取当前根窗口 Insets；
     * 2. View 收到 onConfigurationChanged 后，再读一次根窗口 Insets。
     */
    private static void installCutoutDebugHooks(ClassLoader classLoader) {
        try {
            Class<?> viewClass = XposedHelpers.findClass("android.view.View", classLoader);

            XposedHelpers.findAndHookMethod(
                    viewClass,
                    "onApplyWindowInsets",
                    WindowInsets.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View view = (View) param.thisObject;
                                if (view != null) {
                                    view.post(() -> dumpCurrentRootInsets("onApplyWindowInsets", view));
                                }
                            } catch (Throwable t) {
                                safeLog("onApplyWindowInsets callback failed", t);
                            }
                        }
                    });

            XposedHelpers.findAndHookMethod(
                    viewClass,
                    "onConfigurationChanged",
                    Configuration.class,
                    new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View view = (View) param.thisObject;
                                if (view != null) {
                                    // 旋转后让位移重新算一次并重新打日志
                                    IslandShift.onConfigurationChanged();
                                    view.post(() -> dumpCurrentRootInsets("onConfigurationChanged", view));
                                }
                            } catch (Throwable t) {
                                safeLog("onConfigurationChanged callback failed", t);
                            }
                        }
                    });
        } catch (Throwable t) {
            safeLog("installCutoutDebugHooks failed", t);
        }
    }

    /**
     * 第三步：通过 XSharedPreferences 读取设置界面写入的参数。
     *
     * 要点：
     * 1. 读不到时全部退回 Prefs 里的默认值，绝不抛异常；
     * 2. 每次都 reload，拿到的是设置界面最后一次保存的内容；
     * 3. 这里只读不写，Hook 端永远不去改用户的设置文件。
     */
    private static Prefs.Values applySettings() {
        try {
            log("========== settings link (step 3) ==========");

            XSharedPreferences xprefs = new XSharedPreferences(Prefs.MODULE_PACKAGE, Prefs.PREFS_NAME);
            // Xposed API 82 的 reload() 是 void，不返回是否成功，只能靠下面读到的内容判断
            xprefs.reload();

            String file = "unknown";
            try {
                file = xprefs.getFile() == null ? "null" : xprefs.getFile().getAbsolutePath();
            } catch (Throwable t) {
                file = "unavailable";
            }

            int entryCount = -1;
            try {
                entryCount = xprefs.getAll() == null ? -1 : xprefs.getAll().size();
            } catch (Throwable t) {
                entryCount = -1;
            }

            log("settings file=" + file + " entries=" + entryCount
                    + " readable=" + (entryCount >= 0));

            Prefs.Values values = Prefs.read(xprefs);
            CutoutUtils.setDebugEnabled(values.showDebug);
            log("settings values " + values);
            log("settings defaults " + Prefs.defaults());

            if (entryCount <= 0) {
                // 文件读不到或还没保存过：上面打印的就是默认值，这里明确提示，避免误判成用户配置
                log("settings note: no entries readable, values above are defaults"
                        + " (需要在设置界面点一次保存)");
            }
            return values;
        } catch (Throwable t) {
            // 任何异常都退回默认值，保证后面的 Hook 有确定的行为
            CutoutUtils.setDebugEnabled(Prefs.DEFAULT_SHOW_DEBUG);
            safeLog("applySettings failed, fallback to defaults", t);
            return Prefs.defaults();
        }
    }

    /** 每次都从当前根窗口取最新 WindowInsets，不使用注入时缓存的尺寸。 */
    private static void dumpCurrentRootInsets(String source, View view) {
        try {
            if (view == null || !view.isAttachedToWindow()) {
                return;
            }

            WindowInsets windowInsets = view.getRootWindowInsets();
            if (windowInsets != null) {
                CutoutUtils.dump(source, windowInsets);
            }
        } catch (Throwable t) {
            safeLog("dumpCurrentRootInsets failed", t);
        }
    }

    /** 同时写 LSPosed 日志页（XposedBridge.log）和 logcat（Log.i），两边都能查。 */
    public static void log(String msg) {
        Logs.log(msg);
    }

    /** 异常专用日志：用 error 级别，并带堆栈。 */
    public static void safeLog(String msg, Throwable t) {
        Logs.safeLog(msg, t);
    }
}
