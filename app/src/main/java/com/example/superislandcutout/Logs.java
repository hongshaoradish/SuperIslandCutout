package com.example.superislandcutout;

import android.util.Log;

import java.lang.reflect.Method;

/**
 * 统一日志出口，被两个进程共用：
 *
 * - Hook 端（SystemUI 进程）：XposedBridge 可用，双通道写 LSPosed 日志页 + logcat；
 * - 设置界面（本应用进程）：XposedBridge 根本不存在（api 是 compileOnly），
 *   这里用反射 + try-catch 探测，拿不到就只写 logcat，绝不让 NoClassDefFoundError 冒出来。
 *
 * 注意：不要在这个类里直接 import 任何 de.robv.android.xposed.* 类型，
 * 否则设置界面进程加载本类时同样会炸。
 */
public final class Logs {

    /** logcat 过滤用：adb logcat -s SuperIslandCutout */
    public static final String TAG = "SuperIslandCutout";

    private static final String XPOSED_BRIDGE = "de.robv.android.xposed.XposedBridge";

    private Logs() {
    }

    /** 同时写 LSPosed 日志页（可用时）和 logcat。 */
    public static void log(String msg) {
        String safeMsg = msg == null ? "null" : msg;
        writeXposed(safeMsg);
        try {
            Log.i(TAG, safeMsg);
        } catch (Throwable ignored) {
            // logcat 都写不了就真没办法了，静默
        }
    }

    /** 异常专用日志：error 级别，带堆栈。 */
    public static void safeLog(String msg, Throwable t) {
        String safeMsg = msg == null ? "null" : msg;
        String stack;
        try {
            stack = t == null ? "(no throwable)" : Log.getStackTraceString(t);
        } catch (Throwable ignored) {
            stack = "(stack unavailable)";
        }
        writeXposed(TAG + " E: " + safeMsg + '\n' + stack);
        try {
            Log.e(TAG, safeMsg, t);
        } catch (Throwable ignored) {
        }
    }

    /** 反射调用 XposedBridge.log，失败安静降级，不向上抛。 */
    private static void writeXposed(String message) {
        try {
            Class<?> bridge = Class.forName(XPOSED_BRIDGE);
            Method log = bridge.getMethod("log", String.class);
            log.invoke(null, TAG + ": " + message);
        } catch (Throwable ignored) {
            // 普通应用进程里必然走到这里，属于预期行为
        }
    }
}
