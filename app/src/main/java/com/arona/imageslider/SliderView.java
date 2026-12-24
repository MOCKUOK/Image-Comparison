package com.arona.imageslider;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

/**
 * 图片对比滑块核心视图。
 *
 * 两张图片共享同一套「画框 -> 屏幕」变换：左图按画框比例完整展示，
 * 右图等比居中裁切填满同一画框。缩放、平移只作用于画框变换，
 * 因此无论怎样缩放，分割线两侧始终严格对齐。
 */
public class SliderView extends View {

    public static final int SIDE_LEFT = 0;
    public static final int SIDE_RIGHT = 1;

    /** 对比方式：拖动分割线。 */
    public static final int COMPARE_SLIDER = 0;
    /** 对比方式：按住「对比」按钮瞬间切换到右图，松开回到左图。 */
    public static final int COMPARE_HOLD = 1;

    public interface Listener {
        /** 只有一张图时，点击空着的那一半触发。 */
        void onMissingImageTapped(int side);
    }

    /** 用归一化数值保存视图状态，方便重建 Activity 后恢复。 */
    public static class ViewState {
        public float dividerRatio = 0.5f;
        public float zoom = 1f;
        public float panXFrac = 0f;
        public float panYFrac = 0f;
        public boolean vertical = false;
        public int compareMode = COMPARE_SLIDER;
    }

    private static final float MAX_ZOOM = 20f;
    private static final int MODE_NONE = 0;
    private static final int MODE_DIVIDER_MAYBE = 1;
    private static final int MODE_DIVIDER = 2;
    private static final int MODE_PAN_MAYBE = 3;
    private static final int MODE_PAN = 4;

    private Bitmap leftBitmap;
    private Bitmap rightBitmap;
    private Listener listener;

    private float dividerRatio = 0.5f;
    private boolean vertical = false;
    private int compareMode = COMPARE_SLIDER;
    private boolean holdShowingRight = false;

    // 画框尺寸（以参考图片像素为单位）与当前缩放/平移状态。
    private float frameW = 1f;
    private float frameH = 1f;
    private float baseScale = 1f;
    private float fitW = 1f;
    private float fitH = 1f;
    private float zoom = 1f;
    private float panX = 0f;
    private float panY = 0f;
    private ViewState pendingState;

    private ValueAnimator resetAnimator;
    private ValueAnimator.AnimatorUpdateListener resetListener;

    // 手势状态
    private ScaleGestureDetector scaleDetector;
    private int touchSlop;
    private float handleSlop;
    private int mode = MODE_NONE;
    private boolean multiTouch = false;
    private boolean moved = false;
    private float downX, downY, lastTouchX, lastTouchY;
    private float dividerGrabOffset;
    private float lastFocusX, lastFocusY;
    private long lastTapTime = 0L;
    private float lastTapX, lastTapY;

    // 画笔与颜色
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix drawMatrix = new Matrix();
    private final Path clipPath = new Path();
    private final Path iconPath = new Path();

    private int sliderBgColor, placeholderBgColor, placeholderTextColor, labelBgColor,
            labelTextColor, handleFillColor, handleIconColor, dividerLineColor,
            dividerShadowColor, exportBgColor;

    public SliderView(Context context) {
        super(context);
        init(context);
    }

    public SliderView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public SliderView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        setFocusable(true);
        setClickable(true);
        sliderBgColor = color(R.color.slider_bg);
        placeholderBgColor = color(R.color.placeholder_bg);
        placeholderTextColor = color(R.color.placeholder_text);
        labelBgColor = color(R.color.label_bg);
        labelTextColor = color(R.color.label_text);
        handleFillColor = color(R.color.handle_fill);
        handleIconColor = color(R.color.handle_icon);
        dividerLineColor = color(R.color.divider_line);
        dividerShadowColor = color(R.color.divider_shadow);
        exportBgColor = color(R.color.export_bg);

        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        handleSlop = dp(30f);
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        iconPaint.setStyle(Paint.Style.STROKE);
        iconPaint.setStrokeCap(Paint.Cap.ROUND);
        iconPaint.setStrokeJoin(Paint.Join.ROUND);
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);

        scaleDetector = new ScaleGestureDetector(context, new ScaleListener());
        scaleDetector.setQuickScaleEnabled(false);
        scaleDetector.setStylusScaleEnabled(false);
    }

    private int color(int resId) {
        return getResources().getColor(resId, getContext().getTheme());
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private float sp(float value) {
        return value * getResources().getDisplayMetrics().scaledDensity;
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : (value > max ? max : value);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public boolean hasLeft() {
        return leftBitmap != null;
    }

    public boolean hasRight() {
        return rightBitmap != null;
    }

    public boolean hasBoth() {
        return leftBitmap != null && rightBitmap != null;
    }

    public boolean hasAny() {
        return leftBitmap != null || rightBitmap != null;
    }

    public Bitmap getLeftBitmap() {
        return leftBitmap;
    }

    public Bitmap getRightBitmap() {
        return rightBitmap;
    }

    public boolean isVertical() {
        return vertical;
    }

    public float getDividerRatio() {
        return dividerRatio;
    }

    public float getZoom() {
        return zoom;
    }

    // ---------------------------------------------------------------- 图片与画框

    /** 设置左图（A）。resetView 为 true 时同时复位缩放。 */
    public void setLeftBitmap(Bitmap bitmap, boolean resetView) {
        if (leftBitmap == bitmap) {
            if (resetView) resetTransformNow();
            invalidate();
            return;
        }
        Bitmap old = leftBitmap;
        leftBitmap = bitmap;
        if (old != null) old.recycle();
        updateFrame();
        if (resetView) {
            resetTransformNow();
        } else {
            clampPan();
            invalidate();
        }
    }

    /** 设置右图（B）。左图存在时保持当前缩放；只有右图时把它当作参考画框并复位。 */
    public void setRightBitmap(Bitmap bitmap, boolean resetView) {
        boolean rightWasReference = (leftBitmap == null);
        if (rightBitmap == bitmap) {
            if (resetView || rightWasReference) resetTransformNow();
            invalidate();
            return;
        }
        Bitmap old = rightBitmap;
        rightBitmap = bitmap;
        if (old != null) old.recycle();
        updateFrame();
        if (resetView || rightWasReference) {
            resetTransformNow();
        } else {
            clampPan();
            invalidate();
        }
    }

    private void updateFrame() {
        float nw = 1f, nh = 1f;
        if (leftBitmap != null) {
            nw = leftBitmap.getWidth();
            nh = leftBitmap.getHeight();
        } else if (rightBitmap != null) {
            nw = rightBitmap.getWidth();
            nh = rightBitmap.getHeight();
        }
        if (nw <= 0f) nw = 1f;
        if (nh <= 0f) nh = 1f;
        frameW = nw;
        frameH = nh;
        updateBase();
    }

    private void updateBase() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || frameW <= 0f || frameH <= 0f) {
            baseScale = 1f;
            fitW = frameW;
            fitH = frameH;
            return;
        }
        float inset = dp(8f);
        float availW = Math.max(1f, w - 2f * inset);
        float availH = Math.max(1f, h - 2f * inset);
        float s = Math.min(availW / frameW, availH / frameH);
        baseScale = Math.max(s, 0.0001f);
        fitW = 0f;
        fitH = 0f;
        Bitmap[] bmps = {leftBitmap, rightBitmap};
        for (Bitmap b : bmps) {
            if (b == null) continue;
            float bs = Math.min(availW / b.getWidth(), availH / b.getHeight());
            fitW = Math.max(fitW, b.getWidth() * bs);
            fitH = Math.max(fitH, b.getHeight() * bs);
        }
        if (fitW <= 0f) { fitW = frameW * baseScale; fitH = frameH * baseScale; }
    }

    private void clampPan() {
        if (zoom <= 1.0001f) {
            zoom = 1f;
            panX = 0f;
            panY = 0f;
            return;
        }
        updateBase();
        float maxX = Math.max(0f, (fitW * zoom - getWidth()) / 2f);
        float maxY = Math.max(0f, (fitH * zoom - getHeight()) / 2f);
        panX = clamp(panX, -maxX, maxX);
        panY = clamp(panY, -maxY, maxY);
    }

    // ---------------------------------------------------------------- 缩放与复位

    public void setVertical(boolean isVertical) {
        if (vertical == isVertical) return;
        vertical = isVertical;
        invalidate();
    }

    public void setCompareMode(int mode) {
        int m = (mode == COMPARE_HOLD) ? COMPARE_HOLD : COMPARE_SLIDER;
        if (compareMode == m) return;
        compareMode = m;
        holdShowingRight = false;
        invalidate();
    }

    public int getCompareMode() {
        return compareMode;
    }

    public boolean isHoldMode() {
        return compareMode == COMPARE_HOLD;
    }

    /** 按住对比按钮时为 true（显示右图），松开为 false（显示左图）。 */
    public void setHoldShowingRight(boolean showing) {
        if (holdShowingRight == showing) return;
        holdShowingRight = showing;
        if (compareMode == COMPARE_HOLD) invalidate();
    }

    public void setDividerRatio(float ratio) {
        float r = clamp(ratio, 0f, 1f);
        if (dividerRatio != r) {
            dividerRatio = r;
            invalidate();
        }
    }

    public void resetTransformNow() {
        cancelResetAnimation();
        zoom = 1f;
        panX = 0f;
        panY = 0f;
        invalidate();
    }

    /** 双击 / 复位按钮：平滑回到适应屏幕状态。 */
    public void animateReset() {
        cancelResetAnimation();
        if (zoom <= 1.001f && Math.abs(panX) < 0.5f && Math.abs(panY) < 0.5f) {
            zoom = 1f;
            panX = 0f;
            panY = 0f;
            invalidate();
            return;
        }
        final float z0 = zoom;
        final float x0 = panX;
        final float y0 = panY;
        resetListener = new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float f = (float) animation.getAnimatedValue();
                zoom = z0 + (1f - z0) * f;
                panX = x0 * (1f - f);
                panY = y0 * (1f - f);
                if (f >= 0.999f) {
                    zoom = 1f;
                    panX = 0f;
                    panY = 0f;
                } else {
                    clampPan();
                }
                invalidate();
            }
        };
        resetAnimator = ValueAnimator.ofFloat(0f, 1f);
        resetAnimator.setDuration(220L);
        resetAnimator.setInterpolator(new DecelerateInterpolator());
        resetAnimator.addUpdateListener(resetListener);
        resetAnimator.start();
    }

    private void cancelResetAnimation() {
        if (resetAnimator != null) {
            resetAnimator.cancel();
            resetAnimator.removeUpdateListener(resetListener);
            resetAnimator = null;
            resetListener = null;
        }
    }

    // ---------------------------------------------------------------- 状态保存

    public ViewState captureState() {
        ViewState state = new ViewState();
        state.dividerRatio = dividerRatio;
        state.zoom = zoom;
        int w = Math.max(1, getWidth());
        int h = Math.max(1, getHeight());
        state.panXFrac = panX / w;
        state.panYFrac = panY / h;
        state.vertical = vertical;
        state.compareMode = compareMode;
        return state;
    }

    public void restoreState(ViewState state) {
        if (state == null) return;
        cancelResetAnimation();
        dividerRatio = clamp(state.dividerRatio, 0f, 1f);
        vertical = state.vertical;
        compareMode = (state.compareMode == COMPARE_HOLD) ? COMPARE_HOLD : COMPARE_SLIDER;
        holdShowingRight = false;
        zoom = clamp(state.zoom, 1f, MAX_ZOOM);
        if (getWidth() <= 0 || getHeight() <= 0) {
            // 视图还没完成首次布局：先记下来，等 onSizeChanged 再换算平移量。
            pendingState = state;
            invalidate();
            return;
        }
        pendingState = null;
        updateBase();
        panX = state.panXFrac * getWidth();
        panY = state.panYFrac * getHeight();
        if (zoom <= 1.0001f) {
            zoom = 1f;
            panX = 0f;
            panY = 0f;
        } else {
            clampPan();
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (oldw > 0 && oldh > 0 && w > 0 && h > 0) {
            panX *= (float) w / (float) oldw;
            panY *= (float) h / (float) oldh;
        }
        updateBase();
        if (pendingState != null && w > 0 && h > 0) {
            panX = pendingState.panXFrac * w;
            panY = pendingState.panYFrac * h;
            pendingState = null;
            if (zoom <= 1.0001f) {
                zoom = 1f;
                panX = 0f;
                panY = 0f;
            } else {
                clampPan();
            }
            invalidate();
        } else {
            clampPan();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelResetAnimation();
        super.onDetachedFromWindow();
    }

    // ---------------------------------------------------------------- 手势处理

    private void zoomInternal(float factor, float focusX, float focusY) {
        if (factor <= 0f || !hasAny() || getWidth() <= 0 || getHeight() <= 0) return;
        float newZoom = clamp(zoom * factor, 1f, MAX_ZOOM);
        if (Math.abs(newZoom - zoom) < 0.00001f) return;
        updateBase();
        float rx = focusX - getWidth() / 2f;
        float ry = focusY - getHeight() / 2f;
        float k = newZoom / zoom;
        panX = rx - (rx - panX) * k;
        panY = ry - (ry - panY) * k;
        zoom = newZoom;
        if (zoom <= 1.0001f) {
            zoom = 1f;
            panX = 0f;
            panY = 0f;
        }
        clampPan();
    }

    private void panInternal(float dx, float dy) {
        if (!hasAny() || zoom <= 1f) return;
        panX += dx;
        panY += dy;
        clampPan();
    }

    private float dividerCoord() {
        return (vertical ? getHeight() : getWidth()) * dividerRatio;
    }

    private boolean isOnDivider(float x, float y) {
        float coord = vertical ? y : x;
        return Math.abs(coord - dividerCoord()) <= handleSlop;
    }

    private void updateDividerFromTouch(MotionEvent e) {
        float raw = vertical ? e.getY() : e.getX();
        float size = vertical ? getHeight() : getWidth();
        if (size <= 0f) return;
        float r = clamp((raw + dividerGrabOffset) / size, 0f, 1f);
        if (r != dividerRatio) {
            dividerRatio = r;
            invalidate();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!hasAny()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelResetAnimation();
        }
        scaleDetector.onTouchEvent(event);

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = lastTouchX = event.getX();
                downY = lastTouchY = event.getY();
                moved = false;
                multiTouch = false;
                if (compareMode == COMPARE_SLIDER && isOnDivider(downX, downY)) {
                    mode = MODE_DIVIDER_MAYBE;
                    dividerGrabOffset = dividerCoord() - (vertical ? downY : downX);
                } else {
                    mode = MODE_PAN_MAYBE;
                }
                break;

            case MotionEvent.ACTION_POINTER_DOWN:
                multiTouch = true;
                moved = true;
                mode = MODE_NONE;
                lastTapTime = 0L;
                break;

            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() > 1) {
                    // 双指手势全部交给 ScaleGestureDetector（缩放 + 跟随焦点平移）。
                    lastTouchX = event.getX();
                    lastTouchY = event.getY();
                    break;
                }
                if (mode == MODE_DIVIDER_MAYBE || mode == MODE_DIVIDER) {
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    if (mode == MODE_DIVIDER_MAYBE && Math.hypot(dx, dy) > touchSlop) {
                        mode = MODE_DIVIDER;
                        moved = true;
                        lastTapTime = 0L;
                        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    }
                    if (mode == MODE_DIVIDER) {
                        updateDividerFromTouch(event);
                    }
                } else if (mode == MODE_PAN_MAYBE || mode == MODE_PAN) {
                    float dx = event.getX() - lastTouchX;
                    float dy = event.getY() - lastTouchY;
                    if (mode == MODE_PAN_MAYBE) {
                        float totalX = event.getX() - downX;
                        float totalY = event.getY() - downY;
                        if (Math.hypot(totalX, totalY) > touchSlop) {
                            mode = MODE_PAN;
                            moved = true;
                            lastTapTime = 0L;
                        }
                    }
                    if (mode == MODE_PAN && zoom > 1f) {
                        panInternal(dx, dy);
                        invalidate();
                    }
                }
                lastTouchX = event.getX();
                lastTouchY = event.getY();
                break;

            case MotionEvent.ACTION_POINTER_UP:
                // 抬起一根手指后，剩余手指不再触发拖动，避免画面跳动。
                mode = MODE_NONE;
                multiTouch = true;
                break;

            case MotionEvent.ACTION_UP:
                if (!multiTouch) {
                    if (mode == MODE_PAN_MAYBE && !moved) {
                        handleTap(downX, downY);
                    } else if (mode == MODE_DIVIDER_MAYBE) {
                        lastTapTime = 0L;
                    }
                }
                mode = MODE_NONE;
                multiTouch = false;
                break;

            case MotionEvent.ACTION_CANCEL:
                mode = MODE_NONE;
                multiTouch = false;
                break;

            default:
                break;
        }
        return true;
    }

    private void handleTap(float x, float y) {
        if (!hasBoth()) {
            float coord = dividerCoord();
            boolean firstRegion = vertical ? (y < coord) : (x < coord);
            if (!hasLeft() && firstRegion) {
                performClick();
                if (listener != null) listener.onMissingImageTapped(SIDE_LEFT);
                return;
            }
            if (!hasRight() && !firstRegion) {
                performClick();
                if (listener != null) listener.onMissingImageTapped(SIDE_RIGHT);
                return;
            }
        }
        long now = SystemClock.uptimeMillis();
        float threshold = Math.max(dp(44f), touchSlop * 2f);
        if (now - lastTapTime <= ViewConfiguration.getDoubleTapTimeout()
                && Math.hypot(x - lastTapX, y - lastTapY) <= threshold) {
            lastTapTime = 0L;
            performClick();
            animateReset();
        } else {
            lastTapTime = now;
            lastTapX = x;
            lastTapY = y;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private class ScaleListener extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override
        public boolean onScaleBegin(ScaleGestureDetector detector) {
            if (!hasAny()) return false;
            cancelResetAnimation();
            mode = MODE_NONE;
            multiTouch = true;
            moved = true;
            lastTapTime = 0L;
            lastFocusX = detector.getFocusX();
            lastFocusY = detector.getFocusY();
            return true;
        }

        @Override
        public boolean onScale(ScaleGestureDetector detector) {
            if (!hasAny()) return true;
            float fx = detector.getFocusX();
            float fy = detector.getFocusY();
            float dx = fx - lastFocusX;
            float dy = fy - lastFocusY;
            lastFocusX = fx;
            lastFocusY = fy;
            zoomInternal(detector.getScaleFactor(), fx, fy);
            panInternal(dx, dy);
            invalidate();
            return true;
        }
    }

    // ---------------------------------------------------------------- 导出对比图

    /**
     * 把当前画面（含分割线、A/B 标签、当前缩放与平移）渲染成一张高清位图。
     * 需要在主线程调用；压缩与写入相册在后台线程完成。
     */
    public Bitmap exportBitmap() {
        if (!hasBoth() || getWidth() <= 0 || getHeight() <= 0) return null;
        int w = getWidth();
        int h = getHeight();
        updateBase();
        float k = Math.min(2048f / w, 3000f / h);
        if (!(k > 0f)) k = 1f;
        int outW = Math.max(1, Math.round(w * k));
        int outH = Math.max(1, Math.round(h * k));
        try {
            Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            drawScene(canvas, outW, outH, baseScale * k, zoom, panX * k, panY * k,
                    0f, exportBgColor, k);
            return out;
        } catch (OutOfMemoryError e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- 绘制

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        updateBase();
        drawScene(canvas, w, h, baseScale, zoom, panX, panY, dp(24f), sliderBgColor, 1f);
    }

    private void drawScene(Canvas canvas, float w, float h, float baseScaleValue,
                           float zoomValue, float panXPx, float panYPx,
                           float cornerRadius, int bgColor, float uiScale) {
        int save = canvas.save();
        if (cornerRadius > 0f) {
            clipPath.reset();
            clipPath.addRoundRect(0f, 0f, w, h, cornerRadius, cornerRadius, Path.Direction.CW);
            canvas.clipPath(clipPath);
        }
        canvas.drawColor(bgColor);
        if (leftBitmap == null && rightBitmap == null) {
            canvas.restoreToCount(save);
            return;
        }

        float divider = (vertical ? h : w) * dividerRatio;
        float s = baseScaleValue * zoomValue;
        float fw = frameW * s;
        float fh = frameH * s;
        float fl = w / 2f + panXPx - fw / 2f;
        float ft = h / 2f + panYPx - fh / 2f;

        if (compareMode == COMPARE_HOLD) {
            // 切换模式：整幅只显示一张图（默认左图，按住对比按钮显示右图），无分割线。
            // 两图共用同一画框变换，切换瞬间严格对齐、无跳动。
            boolean showRight = holdShowingRight && rightBitmap != null;
            Bitmap bmp = showRight ? rightBitmap : leftBitmap;
            int side = showRight ? SIDE_RIGHT : SIDE_LEFT;
            if (bmp == null) {
                bmp = (side == SIDE_LEFT) ? rightBitmap : leftBitmap;
                side = (side == SIDE_LEFT) ? SIDE_RIGHT : SIDE_LEFT;
            }
            drawSide(canvas, bmp, side, w, h, divider, zoomValue, panXPx, panYPx, uiScale);
            canvas.restoreToCount(save);
            return;
        }

        // A 侧：左图（左右模式）或上图（上下模式）
        canvas.save();
        if (vertical) canvas.clipRect(0f, 0f, w, divider);
        else canvas.clipRect(0f, 0f, divider, h);
        drawSide(canvas, leftBitmap, SIDE_LEFT, w, h, divider, zoomValue, panXPx, panYPx, uiScale);
        canvas.restore();

        // B 侧：右图或下图
        canvas.save();
        if (vertical) canvas.clipRect(0f, divider, w, h);
        else canvas.clipRect(divider, 0f, w, h);
        drawSide(canvas, rightBitmap, SIDE_RIGHT, w, h, divider, zoomValue, panXPx, panYPx, uiScale);
        canvas.restore();

        drawDivider(canvas, w, h, divider, uiScale);
        canvas.restoreToCount(save);
    }

    private void drawSide(Canvas canvas, Bitmap bmp, int side, float w, float h,
                          float divider, float zoomValue, float panXPx, float panYPx,
                          float uiScale) {
        if (bmp == null) {
            drawPlaceholder(canvas, side, w, h, divider, uiScale);
            return;
        }

        // 每张图各自等比完整适配画面（contain），居中显示，绝不裁切；
        // 两图比例不同时各自最大化展示，缩放/平移以画面中心为基准联动。
        float inset = dp(8f) * uiScale;
        float availW = Math.max(1f, w - 2f * inset);
        float availH = Math.max(1f, h - 2f * inset);
        float fit = Math.min(availW / bmp.getWidth(), availH / bmp.getHeight());
        float sc = fit * zoomValue;
        float dw = bmp.getWidth() * sc;
        float dh = bmp.getHeight() * sc;
        float dx = w / 2f + panXPx - dw / 2f;
        float dy = h / 2f + panYPx - dh / 2f;
        drawMatrix.reset();
        drawMatrix.setScale(sc, sc);
        drawMatrix.postTranslate(dx, dy);
        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint);

        drawBadge(canvas, side, w, h, uiScale);
    }

    private void drawPlaceholder(Canvas canvas, int side, float w, float h,
                                 float divider, float uiScale) {
        fillPaint.setColor(placeholderBgColor);
        canvas.drawRect(0f, 0f, w, h, fillPaint);

        float cx, cy, regionW, regionH;
        if (!vertical) {
            regionW = (side == SIDE_LEFT) ? divider : (w - divider);
            regionH = h;
            cx = (side == SIDE_LEFT) ? divider / 2f : (divider + w) / 2f;
            cy = h / 2f;
        } else {
            regionW = w;
            regionH = (side == SIDE_LEFT) ? divider : (h - divider);
            cx = w / 2f;
            cy = (side == SIDE_LEFT) ? divider / 2f : (divider + h) / 2f;
        }
        float r = dp(23f) * uiScale;
        if (regionW < r * 2f + dp(10f) * uiScale || regionH < dp(96f) * uiScale) {
            return;
        }

        float iconCy = cy - dp(17f) * uiScale;
        strokePaint.setColor(placeholderTextColor);
        strokePaint.setStrokeWidth(dp(2.2f) * uiScale);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawCircle(cx, iconCy, r, strokePaint);
        float arm = r * 0.42f;
        canvas.drawLine(cx - arm, iconCy, cx + arm, iconCy, strokePaint);
        canvas.drawLine(cx, iconCy - arm, cx, iconCy + arm, strokePaint);

        String label = getContext().getString(side == SIDE_LEFT ? R.string.placeholder_a : R.string.placeholder_b);
        textPaint.setColor(placeholderTextColor);
        textPaint.setTextSize(sp(13f) * uiScale);
        float tw = textPaint.measureText(label);
        if (tw <= regionW - dp(14f) * uiScale) {
            canvas.drawText(label, cx, cy + dp(31f) * uiScale, textPaint);
        }
    }

    private void drawBadge(Canvas canvas, int side, float w, float h, float uiScale) {
        int res;
        if (side == SIDE_LEFT) {
            res = vertical ? R.string.badge_a_hint_vertical : R.string.badge_a_hint;
        } else {
            res = vertical ? R.string.badge_b_hint_vertical : R.string.badge_b_hint;
        }
        String label = getContext().getString(res);
        textPaint.setColor(labelTextColor);
        textPaint.setTextSize(sp(11.5f) * uiScale);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float tw = textPaint.measureText(label);
        float margin = dp(12f) * uiScale;
        float padH = dp(10f) * uiScale;
        float bw = tw + padH * 2f;
        float bh = Math.max(dp(26f) * uiScale, (fm.descent - fm.ascent) + dp(9f) * uiScale);
        float x, y;
        if (!vertical) {
            x = (side == SIDE_LEFT) ? margin : (w - margin - bw);
            y = margin;
        } else {
            x = margin;
            y = (side == SIDE_LEFT) ? margin : (h - margin - bh);
        }
        fillPaint.setColor(labelBgColor);
        canvas.drawRoundRect(x, y, x + bw, y + bh, bh / 2f, bh / 2f, fillPaint);
        float baseline = y + bh / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, x + bw / 2f, baseline, textPaint);
    }

    private void drawDivider(Canvas canvas, float w, float h, float divider, float uiScale) {
        float cx = vertical ? w / 2f : divider;
        float cy = vertical ? divider : h / 2f;

        // 分割线：先画一层半透明深色阴影，再画白色主线
        strokePaint.setStrokeCap(Paint.Cap.BUTT);
        strokePaint.setColor(dividerShadowColor);
        strokePaint.setStrokeWidth(dp(4.5f) * uiScale);
        if (vertical) canvas.drawLine(0f, cy, w, cy, strokePaint);
        else canvas.drawLine(cx, 0f, cx, h, strokePaint);
        strokePaint.setColor(dividerLineColor);
        strokePaint.setStrokeWidth(dp(2f) * uiScale);
        if (vertical) canvas.drawLine(0f, cy, w, cy, strokePaint);
        else canvas.drawLine(cx, 0f, cx, h, strokePaint);

        // 圆形拖动手柄
        float r = dp(21f) * uiScale;
        fillPaint.setColor(Color.argb(52, 0, 0, 0));
        canvas.drawCircle(cx, cy + dp(1.5f) * uiScale, r + dp(1.2f) * uiScale, fillPaint);
        fillPaint.setColor(handleFillColor);
        canvas.drawCircle(cx, cy, r, fillPaint);

        // 手柄上的双向箭头
        iconPaint.setColor(handleIconColor);
        iconPaint.setStrokeWidth(dp(2.4f) * uiScale);
        float gap = dp(1.6f) * uiScale;
        float tip = dp(5.6f) * uiScale;
        float arm = dp(6.6f) * uiScale;
        iconPath.reset();
        if (!vertical) {
            iconPath.moveTo(cx + gap, cy - arm);
            iconPath.lineTo(cx - tip, cy);
            iconPath.lineTo(cx + gap, cy + arm);
            iconPath.moveTo(cx - gap, cy - arm);
            iconPath.lineTo(cx + tip, cy);
            iconPath.lineTo(cx - gap, cy + arm);
        } else {
            iconPath.moveTo(cx - arm, cy + gap);
            iconPath.lineTo(cx, cy - tip);
            iconPath.lineTo(cx + arm, cy + gap);
            iconPath.moveTo(cx - arm, cy - gap);
            iconPath.lineTo(cx, cy + tip);
            iconPath.lineTo(cx + arm, cy - gap);
        }
        canvas.drawPath(iconPath, iconPaint);
    }
}
