# SuperIslandCutout

> 小米平板 7 Ultra 超级岛位置适配

面向**小米平板 7 Ultra（jinghu / 25032RP42C，HyperOS 4.0 / Android 17，SDK 37）**的 LSPosed 模块，
目标是把 HyperOS 的「超级岛」适配到平板**长边刘海**上，并为人脸解锁提供展开/收缩动画。

> 当前状态：**第 1～3 步已验证可用；第 4 步（容器探测）已完成，位移（贴左上角）为实验功能、默认关闭；第 5 步未开始。**

## 硬性约束（设计上始终遵守）

1. 作用域**只有** `com.android.systemui`，其它包名在 `handleLoadPackage` 里立刻 return。
2. 不生成 `service.sh` / `system/`，不修改任何分区；整个模块就是一个普通 APK。
3. **不硬编码刘海坐标或尺寸**，所有屏幕区域都来自：
   `WindowInsets.getInsets(WindowInsets.Type.displayCutout())` 与 `DisplayCutout.getBoundingRects()`。
4. 横竖屏切换后重新读取 `WindowInsets`，绝不缓存旧尺寸。
5. 所有 Hook 回调 try-catch，异常只记日志，绝不抛到 SystemUI。
6. 日志统一走 `MainHook.log()` / `MainHook.safeLog()`（内部委托给 `Logs`）。
7. 所有可调参数从 SharedPreferences 读取，Hook 端有默认值兜底与空值保护。

## 工程结构

```
app/src/main/java/com/example/superislandcutout/
├── MainHook.java            Xposed 入口（xposed_init 指向它），负责注入与装配各步 Hook
├── Logs.java                双进程安全日志（反射探测 XposedBridge，普通应用进程只写 logcat）
├── Prefs.java               所有参数的唯一来源：键名 / 默认值 / 取值范围 / clamp / 读写
├── CutoutUtils.java         从 WindowInsets 读取刘海快照（含日志去重）
├── IslandProbe.java         第 4 步：容器运行期探测（只输出日志，不改界面）
├── IslandShift.java         第 4 步：贴左上角位移（实验，默认关闭）
├── SettingsActivity.java    设置界面（只读写 SharedPreferences）
└── IslandPreviewView.java   设置界面里的预览（同样用 WindowInsets 计算）
```

## 参数（集中在 `Prefs.java`）

| 键 | 默认 | 范围 | 说明 |
|---|---|---|---|
| `enabled` | true | — | 模块总开关 |
| `expand_height_dp` | 48 | 0–200 | 展开高度（第 4 步位移曾用它，现已不用于位移） |
| `side_extend_dp` | 0 | 0–240 | 左右延伸宽度 |
| `anim_duration_ms` | 320 | 0–2000（步长 20） | 动画时长（第 5 步用） |
| `show_debug` | true | — | 刘海探针 + 容器探针的总开关（关掉后不安装任何全量 Hook） |
| `anchor_top_left` | **false** | — | 实验：展开态超级岛贴到屏幕左上角 |
| `heads_up_top_left` | **true** | — | 弹窗通知（heads-up）贴到屏幕左上角 |

> 修改任何参数后**必须重启 SystemUI** 才生效（模块在进程启动时读取一次）。

## 构建

原工程依赖 Gradle wrapper，但本仓库**不包含 `gradlew` / `gradle-wrapper.jar`**（最初就缺失）。本机实测可用的构建方式：

- JDK **17**（不要用 JDK 25，Gradle 8.11.1 不支持）
- Gradle **8.11.1**
- Android SDK：`platforms;android-35`、`build-tools;35.0.0`、`platform-tools`

```bash
export JAVA_HOME=<jdk17>
export ANDROID_HOME=<sdk>
gradle :app:assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

注意事项（实测踩坑）：

- 工程路径含中文时 AGP 8.7.3 会直接拒绝，需要在 `gradle.properties` 加 `android.overridePathCheck=true`；
- 路径含中文时 aapt2 会打印 `Failed to stat ... android.jar`，但构建仍可成功；
- `sdkmanager` 在某些受限网络下下载 manifest 失败，可直接按
  `https://dl.google.com/android/repository/repository2-3.xml` 里的 URL 下载并解压到 `platforms/`、`build-tools/`。

## 安装与启用

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

1. 在 LSPosed 中启用「超级岛刘海适配」，作用域**只勾** `com.android.systemui`
2. 重启 SystemUI（或整机重启）
3. 日志：`adb logcat -s SuperIslandCutout`

## 验证方式（已实测通过的部分）

```
# 注入与版本
build=step4-v0.5.6

# 第 3 步：设置链路
settings file=/data/misc/apexdata/<uuid>/prefs/com.example.superislandcutout/superisland_settings.xml entries=6
settings values enabled=true expandHeightDp=141 sideExtendDp=58 animDurationMs=320 showDebug=true anchorTopLeft=false

# 第 2 步：刘海随旋转变化（横屏顶边 / 竖屏右边）
cutout source=onConfigurationChanged safeInsetLeft=0 safeInsetTop=43 safeInsetRight=0 safeInsetBottom=0 displayCutout=present boundingRects=[(1455,0,1745,43)]
cutout source=onConfigurationChanged safeInsetLeft=0 safeInsetTop=0 safeInsetRight=43 safeInsetBottom=0 displayCutout=present boundingRects=[(2093,1455,2136,1745)]
```

## 设备实测数据

- 面板 2136×3200，density 360dpi（scale 2.25）；状态栏 70px
- 刘海在**长边**：深 **43px**、长 **290px**，居中
- 四向 `WindowInsets`：`ROTATION_0 → right=43`、`ROTATION_90 → top=43`、`ROTATION_180 → left=43`、`ROTATION_270 → bottom=43`
- 因此「横屏时刘海在顶边」，不是用户最初描述的「在侧边」

## 已知问题

详见 [docs/进展与问题.md](docs/进展与问题.md)。摘要：

1. **贴左上角（实验）有副作用**：位移作用在岛窗口根，可能导致折叠态小胶囊被一起平移（曾出现小胶囊消失），现已加看门狗，**未完成复测**。
2. **超级岛位移会导致触控错位**：超级岛是独立窗口，`setTranslationX/Y` 只移动绘制，窗口的触控区域由 WindowManager 按窗口 frame 计算，不会跟着平移。**正确做法是窗口级移动（改 WindowManager.LayoutParams）**，已加入 `WindowParamProbe` 采集窗口参数，尚未实现。
3. 早期看门狗用 `isShown()` 判断，展开动画期间误判导致「左右乱闪」；v0.5.6 已改为连续两次确认，**未完成复测**。
4. **弹窗通知锚定**（`HeadsUpShift`）已实现但**未验证通过**：首次测试只出现 `heads-up-anchor reset (detached)`，说明 `isHeadsUp()`/父节点判定未命中，已加诊断日志待复测。
5. 微信进入时「先竖屏再横屏」：**与 `HyperOS 完美横屏应用计划`（Hyper_MagicWindow）模块冲突**，关闭该模块后即恢复正常（用户确认）。
6. `xposedsharedprefs` 生成的文件是 0660，SystemUI 读不到，App 侧需自行 chmod 兜底。
7. `miui.systemui.dynamicisland.*` 是 MIUI 运行时插件类，注入期 `findClass` 必然失败，只能运行时按类名判断。

## 免责与安全

- 全程未修改任何分区、未 remount、未 push 系统文件。
- 仅在平板上做过 `adb install` / `adb uninstall`（写入 `/data`）与只读的 `dumpsys` / `logcat`。
