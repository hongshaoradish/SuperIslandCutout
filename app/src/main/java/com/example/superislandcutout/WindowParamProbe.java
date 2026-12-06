package com.example.superislandcutout;

import android.view.View;
import android.view.ViewGroup;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;

/**
 * 窗口参数探针（诊断用）：打印超级岛窗口的 WindowManager.LayoutParams。
 *
 * 为什么需要：要把超级岛连同「触控区域」一起移到左上角，只能改窗口参数
 * （View 的 translation 只影响绘制，触控区是 WindowManager 按窗口 frame 算的）。
 * 但要改之前必须先知道这个窗口到底是：
 *   - 全屏窗口（3200×2136，靠内容自己定位）→ 改 x/y 没用，得改内容或 touchable region；
 *   - 还是小窗口（几百 px，gravity + x/y 定位）→ 直接改 gravity/x/y 即可。
 *
 * 只读日志，不改任何参数。
 */
public final class WindowParamProbe {

    private static final String WINDOW_GLOBAL = "android.view.WindowManagerGlobal";

    private static final java.util.Set<String> LOGGED =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private WindowParamProbe() {
    }

    public static boolean install(ClassLoader classLoader) {
        boolean hooked = false;
        try {
            Class<?> global = XposedHelpers.findClass(WINDOW_GLOBAL, classLoader);

            // 用 hookAllMethods 兼容不同 Android 版本的签名差异
            hooked |= hookAll(global, "addView", "addView");
            hooked |= hookAll(global, "updateViewLayout", "updateViewLayout");

            // 有些 ROM 的窗口是走 WindowManagerImpl 的，一起挂上
            try {
                Class<?> impl = XposedHelpers.findClass(
                        "android.view.WindowManagerImpl", classLoader);
                hooked |= hookAll(impl, "addView", "wmi-addView");
                hooked |= hookAll(impl, "updateViewLayout", "wmi-updateViewLayout");
            } catch (Throwable ignored) {
                // WindowManagerImpl 不可用时忽略
            }

            Logs.log("window-param probe " + (hooked ? "installed" : "NOT installed"));
            return hooked;
        } catch (Throwable t) {
            Logs.safeLog("WindowParamProbe.install failed", t);
            return false;
        }
    }

    /** 按方法名挂全部重载；回调里自己按参数类型取 View 与 LayoutParams。 */
    private static boolean hookAll(Class<?> clazz, String methodName, final String source) {
        try {
            de.robv.android.xposed.XposedBridge.hookAllMethods(
                    clazz, methodName, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                View view = null;
                                ViewGroup.LayoutParams lp = null;
                                for (Object arg : param.args) {
                                    if (view == null && arg instanceof View) {
                                        view = (View) arg;
                                    } else if (lp == null
                                            && arg instanceof ViewGroup.LayoutParams) {
                                        lp = (ViewGroup.LayoutParams) arg;
                                    }
                                }
                                logWindow(source, view, lp);
                            } catch (Throwable t) {
                                Logs.safeLog("WindowParamProbe callback failed", t);
                            }
                        }
                    });
            Logs.log("window-param probe hooked " + clazz.getSimpleName() + "#" + methodName);
            return true;
        } catch (Throwable t) {
            Logs.safeLog("WindowParamProbe.hookAll failed for " + methodName, t);
            return false;
        }
    }

    private static void logWindow(String source, View view, ViewGroup.LayoutParams lp) {
        if (view == null) {
            return;
        }
        String viewClass = view.getClass().getName();
        if (!viewClass.toLowerCase().contains("dynamicisland")) {
            return;
        }
        StringBuilder line = new StringBuilder(200);
        line.append("window-param source=").append(source)
                .append(" view=").append(viewClass);
        if (lp == null) {
            line.append(" lp=null");
        } else {
            line.append(" lpClass=").append(lp.getClass().getSimpleName())
                    .append(" w=").append(lp.width)
                    .append(" h=").append(lp.height);
            if (lp instanceof android.view.WindowManager.LayoutParams) {
                android.view.WindowManager.LayoutParams wlp =
                        (android.view.WindowManager.LayoutParams) lp;
                line.append(" type=").append(wlp.type)
                        .append(" gravity=").append(wlp.gravity)
                        .append(" x=").append(wlp.x)
                        .append(" y=").append(wlp.y)
                        .append(" flags=0x").append(Integer.toHexString(wlp.flags))
                        .append(" title=").append(wlp.getTitle());
            }
        }
        String text = line.toString();
        // 同样的内容只打一次，避免 updateViewLayout 高频刷屏
        String key = source + '|' + text.substring(text.indexOf("lpClass="));
        if (!LOGGED.add(key)) {
            return;
        }
        Logs.log(text);
    }
}
