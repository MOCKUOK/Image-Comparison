package com.arona.imageslider;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 图片对比滑块主界面。
 *
 * 纯平台 API 实现：系统照片选择器 / SAF 选图（无需存储权限），
 * 后台线程解码并按需采样，保存到相册在 Android 10+ 走 MediaStore 分区存储。
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK_BOTH = 1001;
    private static final int REQ_PICK_LEFT = 1002;
    private static final int REQ_PICK_RIGHT = 1003;
    private static final int REQ_STORAGE_PERMISSION = 2001;

    /** 解码后图片最大边长，兼顾清晰度与内存占用。 */
    private static final int MAX_IMAGE_DIMENSION = 3200;

    private SliderView slider;
    private View rootView;
    private View emptyState;
    private View loadingOverlay;
    private LinearLayout actionPick;
    private LinearLayout actionOrientation;
    private LinearLayout actionMode;
    private TextView labelMode;
    private ImageView iconMode;
    private TextView btnHoldCompare;
    private LinearLayout actionReset;
    private LinearLayout actionSave;
    private TextView labelOrientation;
    private TextView btnPickBoth;

    private boolean vertical = false;
    private boolean loading = false;
    private boolean saving = false;
    private boolean activityDestroyed = false;
    private boolean pendingSaveAfterPermission = false;
    private int loadGeneration = 0;

    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static class RetainedState {
        Bitmap left;
        Bitmap right;
        SliderView.ViewState viewState;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setupWindow();

        rootView = findViewById(R.id.root);
        slider = findViewById(R.id.slider);
        emptyState = findViewById(R.id.empty_state);
        loadingOverlay = findViewById(R.id.loading_overlay);
        actionPick = findViewById(R.id.action_pick);
        actionOrientation = findViewById(R.id.action_orientation);
        actionMode = findViewById(R.id.action_mode);
        labelMode = findViewById(R.id.label_mode);
        iconMode = findViewById(R.id.icon_mode);
        btnHoldCompare = findViewById(R.id.btn_hold_compare);
        actionReset = findViewById(R.id.action_reset);
        actionSave = findViewById(R.id.action_save);
        labelOrientation = findViewById(R.id.label_orientation);
        btnPickBoth = findViewById(R.id.btn_pick_both);

        slider.setListener(new SliderView.Listener() {
            @Override
            public void onMissingImageTapped(int side) {
                if (loading) return;
                launchPicker(side == SliderView.SIDE_LEFT ? REQ_PICK_LEFT : REQ_PICK_RIGHT);
            }
        });

        actionOrientation.setOnClickListener(v -> toggleOrientation());
        btnPickBoth.setOnClickListener(v -> {
            if (!loading) launchPicker(REQ_PICK_BOTH);
        });
        actionPick.setOnClickListener(v -> {
            if (loading) return;
            if (!slider.hasAny()) {
                launchPicker(REQ_PICK_BOTH);
                return;
            }
            String[] items = {
                    getString(R.string.action_pick_both),
                    getString(vertical ? R.string.action_pick_top : R.string.action_pick_left),
                    getString(vertical ? R.string.action_pick_bottom : R.string.action_pick_right)
            };
            new AlertDialog.Builder(this)
                    .setTitle(R.string.action_pick)
                    .setItems(items, (dialog, which) -> {
                        if (which == 0) launchPicker(REQ_PICK_BOTH);
                        else if (which == 1) launchPicker(REQ_PICK_LEFT);
                        else launchPicker(REQ_PICK_RIGHT);
                    })
                    .show();
        });
        actionMode.setOnClickListener(v -> {
            if (loading) return;
            boolean toHold = !slider.isHoldMode();
            slider.setCompareMode(toHold ? SliderView.COMPARE_HOLD : SliderView.COMPARE_SLIDER);
            applyModeUi();
            updateUi();
            if (toHold && slider.hasBoth()) toast(R.string.toast_hold_hint);
        });
        btnHoldCompare.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    slider.setHoldShowingRight(true);
                    v.setAlpha(0.75f);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    slider.setHoldShowingRight(false);
                    v.setAlpha(1f);
                    return true;
                default:
                    return true;
            }
        });
        actionReset.setOnClickListener(v -> {
            if (loading || !slider.hasAny()) return;
            slider.animateReset();
        });
        actionSave.setOnClickListener(v -> requestSave());

        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof RetainedState) {
            RetainedState state = (RetainedState) retained;
            if (state.left != null) slider.setLeftBitmap(state.left, false);
            if (state.right != null) slider.setRightBitmap(state.right, false);
            if (state.viewState != null) {
                vertical = state.viewState.vertical;
                slider.setVertical(vertical);
                final SliderView.ViewState vs = state.viewState;
                slider.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!activityDestroyed) slider.restoreState(vs);
                    }
                });
            }
        }

        applyOrientationUi();
        applyModeUi();
        updateUi();
    }

    private void applyModeUi() {
        boolean hold = slider.isHoldMode();
        labelMode.setText(hold ? R.string.action_mode_hold : R.string.action_mode_slider);
        int tint = getResources().getColor(hold ? R.color.accent : R.color.text_primary, getTheme());
        iconMode.setColorFilter(tint);
        labelMode.setTextColor(tint);
        actionMode.setContentDescription(getString(hold ? R.string.action_mode_hold : R.string.action_mode_slider));
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        if (slider == null || !slider.hasAny()) return null;
        RetainedState state = new RetainedState();
        state.left = slider.getLeftBitmap();
        state.right = slider.getRightBitmap();
        state.viewState = slider.captureState();
        return state;
    }

    @Override
    protected void onDestroy() {
        activityDestroyed = true;
        mainHandler.removeCallbacksAndMessages(null);
        ioExecutor.shutdownNow();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 边到边与系统栏

    private void setupWindow() {
        Window window = getWindow();
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int bg = getResources().getColor(R.color.bg, getTheme());

        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            if (Build.VERSION.SDK_INT >= 29) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(night ? 0 : mask, mask);
            }
            final View decorContent = findViewById(android.R.id.content);
            decorContent.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout());
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                }
            });
            decorContent.requestApplyInsets();
        } else {
            window.setStatusBarColor(bg);
            if (night) {
                window.setNavigationBarColor(bg);
            } else if (Build.VERSION.SDK_INT >= 26) {
                window.setNavigationBarColor(bg);
            } else {
                // Android 7.x 无法把导航栏图标变深色，浅色主题下用深色导航栏保证可读。
                window.setNavigationBarColor(Color.parseColor("#FF111827"));
            }
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            if (!night) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    // ---------------------------------------------------------------- 方向与界面状态

    private void toggleOrientation() {
        vertical = !vertical;
        slider.setVertical(vertical);
        applyOrientationUi();
    }

    private void applyOrientationUi() {
        int res = vertical ? R.string.orientation_vertical : R.string.orientation_horizontal;
        labelOrientation.setText(res);
        actionOrientation.setContentDescription(getString(R.string.orientation_cd, getString(res)));
    }

    private void updateUi() {
        if (slider == null) return;
        boolean any = slider.hasAny();
        boolean left = slider.hasLeft();
        boolean right = slider.hasRight();
        boolean both = slider.hasBoth();

        emptyState.setVisibility(any ? View.GONE : View.VISIBLE);
        loadingOverlay.setVisibility(loading ? View.VISIBLE : View.GONE);

        actionPick.setEnabled(!loading);
        actionPick.setAlpha(loading ? 0.4f : 1f);

        boolean resetEnabled = any && !loading;
        actionReset.setEnabled(resetEnabled);
        actionReset.setAlpha(resetEnabled ? 1f : 0.4f);

        boolean modeEnabled = any && !loading;
        actionMode.setEnabled(modeEnabled);
        actionMode.setAlpha(modeEnabled ? 1f : 0.4f);
        btnHoldCompare.setVisibility(slider.isHoldMode() && both && !loading ? View.VISIBLE : View.GONE);
        if (!slider.isHoldMode() || !both) slider.setHoldShowingRight(false);

        boolean saveEnabled = both && !loading && !saving;
        actionSave.setEnabled(saveEnabled);
        actionSave.setAlpha(saveEnabled ? 1f : 0.4f);
    }

    private void setLoading(boolean value) {
        loading = value;
        updateUi();
    }

    private void toast(int resId) {
        Toast.makeText(getApplicationContext(), resId, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- 选图

    private void launchPicker(int requestCode) {
        boolean multiple = (requestCode == REQ_PICK_BOTH);
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Intent picker = new Intent(MediaStore.ACTION_PICK_IMAGES);
                picker.setType("image/*");
                if (multiple) {
                    picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    picker.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 2);
                }
                startActivityForResult(picker, requestCode);
                return;
            } catch (ActivityNotFoundException e) {
                // 部分定制系统没有照片选择器，继续走文档选择器。
            } catch (SecurityException e) {
                // 同上，交给备用方案。
            }
        }
        try {
            startActivityForResult(buildDocumentIntent(multiple), requestCode);
        } catch (ActivityNotFoundException e) {
            toast(R.string.toast_picker_unavailable);
        }
    }

    private Intent buildDocumentIntent(boolean multiple) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        if (multiple) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        return intent;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode != REQ_PICK_BOTH && requestCode != REQ_PICK_LEFT && requestCode != REQ_PICK_RIGHT) return;

        ArrayList<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        }
        if (uris.isEmpty() && data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;

        final int gen = ++loadGeneration;
        if (requestCode == REQ_PICK_BOTH) {
            if (uris.size() >= 2) {
                loadPairAsync(uris.get(0), uris.get(1), gen);
            } else {
                // 只选了一张：先放成 A，再引导选 B。
                loadSingleAsync(uris.get(0), SliderView.SIDE_LEFT, gen, true);
            }
        } else if (requestCode == REQ_PICK_LEFT) {
            loadSingleAsync(uris.get(0), SliderView.SIDE_LEFT, gen, false);
        } else {
            loadSingleAsync(uris.get(0), SliderView.SIDE_RIGHT, gen, false);
        }
    }

    private void loadSingleAsync(final Uri uri, final int side, final int generation,
                                 final boolean askForSecond) {
        setLoading(true);
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = null;
                int error = 0;
                try {
                    bitmap = decodeBitmap(uri);
                    if (bitmap == null) error = 1;
                } catch (OutOfMemoryError e) {
                    error = 2;
                } catch (Throwable t) {
                    error = 1;
                }
                final Bitmap decoded = bitmap;
                final int finalError = error;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (activityDestroyed || isFinishing() || isDestroyed()) {
                            recycleQuietly(decoded);
                            return;
                        }
                        if (generation != loadGeneration) {
                            recycleQuietly(decoded);
                            return;
                        }
                        setLoading(false);
                        if (decoded == null) {
                            toast(finalError == 2 ? R.string.toast_load_oom : R.string.toast_load_failed);
                            updateUi();
                            return;
                        }
                        if (side == SliderView.SIDE_LEFT) {
                            slider.setLeftBitmap(decoded, true);
                        } else {
                            slider.setRightBitmap(decoded, false);
                        }
                        updateUi();
                        if (askForSecond && !slider.hasRight()) {
                            toast(R.string.toast_choose_second);
                            launchPicker(REQ_PICK_RIGHT);
                        }
                    }
                });
            }
        });
    }

    private void loadPairAsync(final Uri first, final Uri second, final int generation) {
        setLoading(true);
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap a = null;
                Bitmap b = null;
                int error = 0;
                try {
                    a = decodeBitmap(first);
                } catch (OutOfMemoryError e) {
                    error = 2;
                } catch (Throwable t) {
                    error = 1;
                }
                try {
                    b = decodeBitmap(second);
                } catch (OutOfMemoryError e) {
                    error = 2;
                } catch (Throwable t) {
                    if (error == 0) error = 1;
                }
                final Bitmap firstBitmap = a;
                final Bitmap secondBitmap = b;
                final int finalError = error;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (activityDestroyed || isFinishing() || isDestroyed() || generation != loadGeneration) {
                            recycleQuietly(firstBitmap);
                            recycleQuietly(secondBitmap);
                            return;
                        }
                        setLoading(false);
                        if (firstBitmap == null && secondBitmap == null) {
                            toast(finalError == 2 ? R.string.toast_load_oom : R.string.toast_load_failed);
                            updateUi();
                            return;
                        }
                        if (firstBitmap != null) slider.setLeftBitmap(firstBitmap, true);
                        if (secondBitmap != null) slider.setRightBitmap(secondBitmap, false);
                        updateUi();
                        if (firstBitmap == null || secondBitmap == null) {
                            toast(finalError == 2 ? R.string.toast_load_oom : R.string.toast_load_failed);
                        }
                    }
                });
            }
        });
    }

    // ---------------------------------------------------------------- 图片解码

    /**
     * 按需采样解码 + 依据 EXIF 修正方向。只读取一次 bounds，再读取像素和 EXIF。
     * 最大边长限制在 MAX_IMAGE_DIMENSION 左右，避免大图 OOM。
     */
    private Bitmap decodeBitmap(Uri uri) throws IOException {
        ContentResolver resolver = getApplicationContext().getContentResolver();

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = resolver.openInputStream(uri);
        if (in == null) return null;
        try {
            BitmapFactory.decodeStream(in, null, bounds);
        } finally {
            closeQuietly(in);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int sample = 1;
        while (Math.max(bounds.outWidth / sample, bounds.outHeight / sample) > MAX_IMAGE_DIMENSION) {
            sample *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inDither = false;
        Bitmap decoded;
        in = resolver.openInputStream(uri);
        if (in == null) return null;
        try {
            decoded = BitmapFactory.decodeStream(in, null, options);
        } finally {
            closeQuietly(in);
        }
        if (decoded == null) return null;

        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try {
            InputStream exifIn = resolver.openInputStream(uri);
            if (exifIn != null) {
                try {
                    ExifInterface exif = new ExifInterface(exifIn);
                    orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL);
                } finally {
                    closeQuietly(exifIn);
                }
            }
        } catch (Throwable ignored) {
            // 读取 EXIF 失败不影响正常显示。
        }

        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.setScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.setRotate(180f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.setScale(1f, -1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.setRotate(90f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(-90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.setRotate(-90f);
                break;
            default:
                break;
        }
        if (matrix.isIdentity()) return decoded;

        try {
            Bitmap rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.getWidth(), decoded.getHeight(), matrix, true);
            if (rotated != decoded) decoded.recycle();
            return rotated;
        } catch (OutOfMemoryError | IllegalArgumentException e) {
            // 旋转失败时退回未旋转的图片，至少保证可用。
            return decoded;
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void closeQuietly(OutputStream out) {
        if (out != null) {
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void recycleQuietly(Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) {
            try {
                bitmap.recycle();
            } catch (Throwable ignored) {
            }
        }
    }

    // ---------------------------------------------------------------- 保存到相册

    private void requestSave() {
        if (loading || saving) return;
        if (!slider.hasBoth()) {
            toast(R.string.toast_need_both);
            return;
        }
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingSaveAfterPermission = true;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE_PERMISSION);
            return;
        }
        performSave();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_STORAGE_PERMISSION) return;
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (pendingSaveAfterPermission) {
            pendingSaveAfterPermission = false;
            if (granted) {
                performSave();
            } else {
                toast(R.string.toast_storage_denied);
            }
        }
    }

    private void performSave() {
        if (saving) return;
        final Bitmap export = slider.exportBitmap();
        if (export == null) {
            toast(R.string.toast_save_failed);
            return;
        }
        saving = true;
        updateUi();
        final android.content.Context appContext = getApplicationContext();
        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                boolean ok;
                try {
                    ok = writeBitmapToGallery(appContext, export);
                } catch (Throwable t) {
                    ok = false;
                } finally {
                    recycleQuietly(export);
                }
                final boolean success = ok;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        saving = false;
                        if (activityDestroyed || isFinishing() || isDestroyed()) return;
                        updateUi();
                        toast(success ? R.string.toast_saved : R.string.toast_save_failed);
                    }
                });
            }
        });
    }

    /** 写入系统相册：Android 10+ 使用分区存储（MediaStore）；旧系统插入公共图片目录。 */
    private static boolean writeBitmapToGallery(android.content.Context context, Bitmap bitmap) {
        String fileName = "compare_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");

        Uri collection;
        if (Build.VERSION.SDK_INT >= 29) {
            collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ImageSlider");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        } else {
            collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
            values.put(MediaStore.Images.Media.TITLE, fileName);
            values.put(MediaStore.Images.Media.DATE_ADDED, System.currentTimeMillis() / 1000L);
        }

        Uri uri = null;
        try {
            uri = resolver.insert(collection, values);
            if (uri == null) return false;
            OutputStream out = resolver.openOutputStream(uri);
            if (out == null) throw new IOException("openOutputStream returned null");
            boolean compressed;
            try {
                compressed = bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out);
                out.flush();
            } finally {
                closeQuietly(out);
            }
            if (!compressed) throw new IOException("Bitmap.compress failed");
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, done, null, null);
            }
            return true;
        } catch (Throwable t) {
            if (uri != null) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
            }
            return false;
        }
    }
}
