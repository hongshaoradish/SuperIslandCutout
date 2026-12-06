package com.example.superislandcutout;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Display;
import android.view.View;
import android.view.WindowInsets;

/**
 * 设置界面里的示意预览。
 *
 * 关键点：预览用的刘海矩形同样来自 WindowInsets（CutoutUtils.read），没有任何写死坐标；
 * 如果这个 Activity 窗口拿不到 displayCutout，就画虚线框表示「仅示意」，不假装是真实位置。
 *
 * 这里画的是「参数含义」：展开高度 = 超级岛从刘海边缘向屏幕内延伸的深度，
 * 左右延伸宽度 = 在刘海长度基础上向两侧各扩展多少。
 */
public class IslandPreviewView extends View {

    private final Paint screenFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint screenStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cutoutPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint islandPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF rect = new RectF();
    private final Point displaySize = new Point();

    private int expandHeightDp = Prefs.DEFAULT_EXPAND_HEIGHT_DP;
    private int sideExtendDp = Prefs.DEFAULT_SIDE_EXTEND_DP;

    public IslandPreviewView(Context context) {
        super(context);
        init();
    }

    /** XML 布局里用类名引用时必须提供带 AttributeSet 的构造函数。 */
    public IslandPreviewView(Context context, android.util.AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        screenFillPaint.setStyle(Paint.Style.FILL);
        screenFillPaint.setColor(Color.parseColor("#FFF7F7F7"));

        screenStrokePaint.setStyle(Paint.Style.STROKE);
        screenStrokePaint.setColor(Color.parseColor("#33000000"));

        cutoutPaint.setStyle(Paint.Style.FILL);
        cutoutPaint.setColor(Color.parseColor("#FF1F1F1F"));

        islandPaint.setStyle(Paint.Style.FILL);
        islandPaint.setColor(Color.parseColor("#CC3B7CFF"));

        placeholderPaint.setStyle(Paint.Style.STROKE);
        placeholderPaint.setColor(Color.parseColor("#66000000"));
        placeholderPaint.setPathEffect(new DashPathEffect(new float[]{12f, 12f}, 0f));
    }

    /** 参数变化时由 Activity 调用。 */
    public void setParams(int expandHeightDp, int sideExtendDp) {
        this.expandHeightDp = Prefs.clamp(expandHeightDp,
                Prefs.MIN_EXPAND_HEIGHT_DP, Prefs.MAX_EXPAND_HEIGHT_DP);
        this.sideExtendDp = Prefs.clamp(sideExtendDp,
                Prefs.MIN_SIDE_EXTEND_DP, Prefs.MAX_SIDE_EXTEND_DP);
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        // 首次排版时 insets 可能还没到，排一次保证能画
        post(this::invalidate);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        try {
            drawScene(canvas);
        } catch (Throwable t) {
            Logs.safeLog("IslandPreviewView.onDraw failed", t);
        }
    }

    private void drawScene(Canvas canvas) {
        float density = getResources().getDisplayMetrics().density;
        float padding = 12f * density;
        float contentW = getWidth() - padding * 2f;
        float contentH = getHeight() - padding * 2f;
        if (contentW <= 0f || contentH <= 0f) {
            return;
        }

        if (!resolveDisplaySize()) {
            return;
        }
        float scale = Math.min(contentW / displaySize.x, contentH / displaySize.y);
        if (scale <= 0f) {
            return;
        }

        float drawW = displaySize.x * scale;
        float drawH = displaySize.y * scale;
        float dx = (getWidth() - drawW) / 2f;
        float dy = (getHeight() - drawH) / 2f;

        canvas.save();
        canvas.translate(dx, dy);
        canvas.scale(scale, scale);

        float stroke = 2f / scale;
        screenStrokePaint.setStrokeWidth(stroke);
        rect.set(0f, 0f, displaySize.x, displaySize.y);
        float radius = 24f / scale;
        canvas.drawRoundRect(rect, radius, radius, screenFillPaint);
        canvas.drawRoundRect(rect, radius, radius, screenStrokePaint);

        CutoutUtils.Snapshot snapshot = readCutout();
        if (snapshot == null || snapshot.boundingRects.isEmpty()) {
            // 拿不到真实刘海：画一个虚线示意框，绝不假装是真实坐标
            float placeholderH = 26f * density;
            float placeholderW = displaySize.x * 0.32f;
            rect.set((displaySize.x - placeholderW) / 2f, 0f,
                    (displaySize.x + placeholderW) / 2f, placeholderH);
            placeholderPaint.setStrokeWidth(stroke);
            canvas.drawRoundRect(rect, radius, radius, placeholderPaint);
            canvas.restore();
            return;
        }

        for (Rect cutout : snapshot.boundingRects) {
            canvas.drawRect(cutout, cutoutPaint);
        }

        RectF island = computeIslandRect(snapshot, density);
        if (island != null) {
            canvas.drawRoundRect(island, radius, radius, islandPaint);
        }
        canvas.restore();
    }

    /**
     * 取当前窗口真实可用的刘海数据。窗口没有 cutout 时返回 null，由调用方走示意分支。
     */
    private CutoutUtils.Snapshot readCutout() {
        try {
            WindowInsets insets = getRootWindowInsets();
            if (insets == null || insets.getDisplayCutout() == null) {
                return null;
            }
            return CutoutUtils.read(insets);
        } catch (Throwable t) {
            Logs.safeLog("IslandPreviewView.readCutout failed", t);
            return null;
        }
    }

    /**
     * 由刘海所在边计算超级岛示意矩形：
     * 沿边方向 = 刘海长度 + 两侧延伸；垂直方向 = max(刘海深度, 展开高度)。
     */
    private RectF computeIslandRect(CutoutUtils.Snapshot snapshot, float density) {
        Rect cutout = snapshot.boundingRects.get(0);
        float extend = sideExtendDp * density;
        float expand = expandHeightDp * density;

        if (snapshot.safeInsetTop > 0) {
            return new RectF(
                    cutout.left - extend,
                    0f,
                    cutout.right + extend,
                    Math.max(cutout.bottom, expand));
        }
        if (snapshot.safeInsetBottom > 0) {
            return new RectF(
                    cutout.left - extend,
                    Math.min(cutout.top, displaySize.y - expand),
                    cutout.right + extend,
                    displaySize.y);
        }
        if (snapshot.safeInsetLeft > 0) {
            return new RectF(
                    0f,
                    cutout.top - extend,
                    Math.max(cutout.right, expand),
                    cutout.bottom + extend);
        }
        if (snapshot.safeInsetRight > 0) {
            return new RectF(
                    Math.min(cutout.left, displaySize.x - expand),
                    cutout.top - extend,
                    displaySize.x,
                    cutout.bottom + extend);
        }
        return null;
    }

    /** 当前显示屏的像素尺寸（随旋转变化，所以每次 onDraw 重新取）。 */
    private boolean resolveDisplaySize() {
        Display display = getDisplay();
        if (display == null) {
            displaySize.set(getWidth(), getHeight());
            return getWidth() > 0 && getHeight() > 0;
        }
        display.getRealSize(displaySize);
        return displaySize.x > 0 && displaySize.y > 0;
    }
}
