package io.github.quan0505.daednext;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.*;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native Camera2 + gallery QR scanner with zero third-party or storage permission dependencies. */
public final class QrScanActivity extends Activity {
    static final String EXTRA_MODE = "mode";
    static final String EXTRA_RESULT = "qr_text";
    private static final int REQ_CAMERA = 301;
    private static final int REQ_GALLERY = 302;

    private TextureView previewView;
    private ScanOverlayView overlayView;
    private TextView statusLabel;
    private Button torchButton;
    private LinearLayout permissionBox;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private final ExecutorService decodeWorker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean decoding = new AtomicBoolean(false);
    private final AtomicBoolean finished = new AtomicBoolean(false);

    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private CaptureRequest.Builder previewBuilder;
    private ImageReader imageReader;
    private String cameraId;
    private Size previewSize;
    private Size analysisSize;
    private int sensorOrientation = 90;
    private boolean hasFlash;
    private boolean torchOn;
    private long frameIndex;

    @Override protected void attachBaseContext(Context base) { super.attachBaseContext(L10n.attach(base)); }

    @Override protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.AppTheme);
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(0xff090a10);
        getWindow().setNavigationBarColor(0xff090a10);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        String mode = getIntent().getStringExtra(EXTRA_MODE);
        String titleText = "nodes".equals(mode) ? L10n.tr("扫码导入节点")
                : "subscription".equals(mode) ? L10n.tr("扫码添加订阅")
                : L10n.tr("扫码添加节点 / 订阅");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff090a10);
        root.setFitsSystemWindows(true);
        setContentView(root);

        previewView = new TextureView(this);
        root.addView(previewView, new FrameLayout.LayoutParams(-1, -1));

        overlayView = new ScanOverlayView(this);
        root.addView(overlayView, new FrameLayout.LayoutParams(-1, -1));

        // Top bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(14), dp(16), dp(10));

        Button backBtn = pillButton(L10n.tr("返回"), false);
        backBtn.setOnClickListener(v -> finish());
        topBar.addView(backBtn, new LinearLayout.LayoutParams(-2, dp(42)));

        TextView title = new TextView(this);
        title.setText(titleText);
        title.setTextSize(17);
        title.setTextColor(0xfff6f5fa);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1);
        tp.leftMargin = dp(8);
        tp.rightMargin = dp(8);
        topBar.addView(title, tp);

        torchButton = pillButton(L10n.tr("手电筒"), false);
        torchButton.setVisibility(View.INVISIBLE);
        torchButton.setOnClickListener(v -> toggleTorch());
        topBar.addView(torchButton, new LinearLayout.LayoutParams(-2, dp(42)));
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // Permission fallback card (centered)
        permissionBox = new LinearLayout(this);
        permissionBox.setOrientation(LinearLayout.VERTICAL);
        permissionBox.setGravity(Gravity.CENTER_HORIZONTAL);
        permissionBox.setPadding(dp(22), dp(22), dp(22), dp(22));
        permissionBox.setBackground(pillShape(0xe6171820, 0xff2f3142, 24));
        permissionBox.setVisibility(View.GONE);

        TextView permTitle = new TextView(this);
        permTitle.setText(L10n.tr("需要相机权限以实时扫码"));
        permTitle.setTextSize(17);
        permTitle.setTextColor(0xfff6f5fa);
        permTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        permTitle.setGravity(Gravity.CENTER);
        permissionBox.addView(permTitle);

        TextView permDesc = new TextView(this);
        permDesc.setText(L10n.tr("授权后可对准二维码直接识别，也可随时点击下方按钮从相册识别截图。"));
        permDesc.setTextSize(13);
        permDesc.setTextColor(0xffb4b4c6);
        permDesc.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dpP = new LinearLayout.LayoutParams(-1, -2);
        dpP.topMargin = dp(8);
        dpP.bottomMargin = dp(16);
        permissionBox.addView(permDesc, dpP);

        Button grantBtn = pillButton(L10n.tr("授予相机权限"), true);
        grantBtn.setOnClickListener(v -> requestCameraPermission());
        permissionBox.addView(grantBtn, new LinearLayout.LayoutParams(-1, dp(48)));

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
        boxLp.leftMargin = dp(28);
        boxLp.rightMargin = dp(28);
        root.addView(permissionBox, boxLp);

        // Bottom controls
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setGravity(Gravity.CENTER_HORIZONTAL);
        bottomBar.setPadding(dp(24), dp(12), dp(24), dp(26));

        statusLabel = new TextView(this);
        statusLabel.setText(L10n.tr("将节点或订阅二维码置于框内，自动识别"));
        statusLabel.setTextSize(13);
        statusLabel.setTextColor(0xffd6d5e4);
        statusLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.bottomMargin = dp(16);
        bottomBar.addView(statusLabel, sp);

        Button galleryBtn = pillButton(L10n.tr("从相册选择图片"), true);
        galleryBtn.setOnClickListener(v -> openGallery());
        bottomBar.addView(galleryBtn, new LinearLayout.LayoutParams(-1, dp(50)));

        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        previewView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                if (hasCameraPermission()) openCamera();
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                configureTransform(width, height);
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });

        if (!hasCameraPermission()) {
            requestCameraPermission();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        startCameraThread();
        if (hasCameraPermission()) {
            permissionBox.setVisibility(View.GONE);
            overlayView.setScanning(true);
            if (previewView.isAvailable()) openCamera();
        } else {
            overlayView.setScanning(false);
        }
    }

    @Override protected void onPause() {
        overlayView.setScanning(false);
        closeCamera();
        stopCameraThread();
        super.onPause();
    }

    @Override protected void onDestroy() {
        decodeWorker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestCameraPermission() {
        if (Build.VERSION.SDK_INT >= 23) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAMERA) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                permissionBox.setVisibility(View.GONE);
                overlayView.setScanning(true);
                if (previewView.isAvailable()) openCamera();
            } else {
                permissionBox.setVisibility(View.VISIBLE);
                overlayView.setScanning(false);
                statusLabel.setText(L10n.tr("未授予相机权限，可直接从相册识别二维码"));
            }
        }
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, REQ_GALLERY);
        } catch (Exception e) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.setType("image/*");
            try { startActivityForResult(fallback, REQ_GALLERY); }
            catch (Exception ignored) { Toast.makeText(this, L10n.tr("无法打开系统图片选择器"), Toast.LENGTH_SHORT).show(); }
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_GALLERY && resultCode == RESULT_OK && data != null && data.getData() != null) {
            decodeGalleryImage(data.getData());
        }
    }

    private void decodeGalleryImage(Uri uri) {
        statusLabel.setText(L10n.tr("正在识别图片中的二维码…"));
        decodeWorker.execute(() -> {
            String decoded = null;
            try {
                decoded = decodeUri(uri);
            } catch (Exception ignored) {}
            final String result = decoded;
            main.post(() -> {
                if (isDestroyed() || finished.get()) return;
                if (result != null && !result.trim().isEmpty()) {
                    deliverResult(result.trim());
                } else {
                    statusLabel.setText(L10n.tr("未在图片中识别到二维码，请换一张清晰图片重试"));
                    Toast.makeText(this, L10n.tr("未识别到二维码"), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private String decodeUri(Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int w = bounds.outWidth, h = bounds.outHeight;
        if (w <= 0 || h <= 0) return null;
        int sample = 1;
        while (Math.max(w / sample, h / sample) > 1600) sample <<= 1;

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bmp;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            bmp = BitmapFactory.decodeStream(in, null, opts);
        }
        if (bmp == null) return null;
        try {
            int bw = bmp.getWidth(), bh = bmp.getHeight();
            int[] pixels = new int[bw * bh];
            bmp.getPixels(pixels, 0, bw, 0, 0, bw, bh);
            String res = QrCodeDecoder.decodeArgb(pixels, bw, bh);
            if (res != null) return res;

            // Try centered 65% crop for full-screen screenshots with UI chrome around the QR
            int cw = (int) (bw * 0.65f), ch = (int) (bh * 0.65f);
            if (cw >= 80 && ch >= 80) {
                int cx = (bw - cw) / 2, cy = (bh - ch) / 2;
                int[] crop = new int[cw * ch];
                bmp.getPixels(crop, 0, cw, cx, cy, cw, ch);
                res = QrCodeDecoder.decodeArgb(crop, cw, ch);
                if (res != null) return res;
            }
            return null;
        } finally {
            bmp.recycle();
        }
    }

    private void startCameraThread() {
        if (cameraThread != null) return;
        cameraThread = new HandlerThread("QrCamera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
    }

    private void stopCameraThread() {
        if (cameraThread == null) return;
        cameraThread.quitSafely();
        try { cameraThread.join(500); } catch (InterruptedException ignored) {}
        cameraThread = null;
        cameraHandler = null;
    }

    private void openCamera() {
        if (cameraDevice != null || finished.get()) return;
        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) {
            statusLabel.setText(L10n.tr("当前设备不可用相机，请从相册选择图片"));
            return;
        }
        try {
            cameraId = selectBackCamera(manager);
            if (cameraId == null) {
                statusLabel.setText(L10n.tr("未找到可用摄像头，请从相册选择图片"));
                return;
            }
            CameraCharacteristics cc = manager.getCameraCharacteristics(cameraId);
            Integer orient = cc.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = orient == null ? 90 : orient;
            Boolean flash = cc.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            hasFlash = flash != null && flash;
            main.post(() -> torchButton.setVisibility(hasFlash ? View.VISIBLE : View.INVISIBLE));

            StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) return;
            previewSize = chooseOptimalSize(map.getOutputSizes(SurfaceTexture.class), 1920, 1080);
            analysisSize = chooseOptimalSize(map.getOutputSizes(ImageFormat.YUV_420_888), 1280, 720);
            configureTransform(previewView.getWidth(), previewView.getHeight());

            imageReader = ImageReader.newInstance(analysisSize.getWidth(), analysisSize.getHeight(), ImageFormat.YUV_420_888, 2);
            imageReader.setOnImageAvailableListener(this::onCameraFrame, cameraHandler);

            manager.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    cameraDevice = camera;
                    createPreviewSession();
                }
                @Override public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    cameraDevice = null;
                }
                @Override public void onError(CameraDevice camera, int error) {
                    camera.close();
                    cameraDevice = null;
                    main.post(() -> statusLabel.setText(L10n.tr("相机启动失败，请重试或从相册选择图片")));
                }
            }, cameraHandler);
        } catch (SecurityException se) {
            permissionBox.setVisibility(View.VISIBLE);
        } catch (Exception e) {
            statusLabel.setText(L10n.tr("相机初始化失败，请从相册选择图片"));
        }
    }

    private String selectBackCamera(CameraManager manager) throws CameraAccessException {
        String fallback = null;
        for (String id : manager.getCameraIdList()) {
            CameraCharacteristics cc = manager.getCameraCharacteristics(id);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) return id;
            if (fallback == null) fallback = id;
        }
        return fallback;
    }

    private Size chooseOptimalSize(Size[] choices, int maxW, int maxH) {
        if (choices == null || choices.length == 0) return new Size(1280, 720);
        Size best = null;
        long bestArea = 0;
        for (Size s : choices) {
            int w = s.getWidth(), h = s.getHeight();
            if (w <= maxW && h <= maxH && w >= 480 && h >= 360) {
                long area = (long) w * h;
                if (area > bestArea) { bestArea = area; best = s; }
            }
        }
        return best != null ? best : choices[0];
    }

    private void configureTransform(int viewW, int viewH) {
        if (previewSize == null || viewW == 0 || viewH == 0) return;
        Matrix matrix = new Matrix();
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        boolean swapped = (sensorOrientation == 90 || sensorOrientation == 270)
                && (rotation == Surface.ROTATION_0 || rotation == Surface.ROTATION_180);
        float bufW = swapped ? previewSize.getHeight() : previewSize.getWidth();
        float bufH = swapped ? previewSize.getWidth() : previewSize.getHeight();
        float scale = Math.max(viewW / bufW, viewH / bufH);
        float sx = (bufW * scale) / viewW;
        float sy = (bufH * scale) / viewH;
        matrix.setScale(sx, sy, viewW / 2f, viewH / 2f);
        main.post(() -> previewView.setTransform(matrix));
    }

    private void createPreviewSession() {
        if (cameraDevice == null || imageReader == null || !previewView.isAvailable()) return;
        try {
            SurfaceTexture texture = previewView.getSurfaceTexture();
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            Surface previewSurface = new Surface(texture);
            Surface readerSurface = imageReader.getSurface();

            previewBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewBuilder.addTarget(previewSurface);
            previewBuilder.addTarget(readerSurface);
            previewBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            previewBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            if (torchOn && hasFlash) {
                previewBuilder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH);
            }

            cameraDevice.createCaptureSession(Arrays.asList(previewSurface, readerSurface),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession session) {
                            if (cameraDevice == null) return;
                            captureSession = session;
                            try { session.setRepeatingRequest(previewBuilder.build(), null, cameraHandler); }
                            catch (Exception ignored) {}
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession session) {
                            main.post(() -> statusLabel.setText(L10n.tr("相机预览配置失败，请从相册选择图片")));
                        }
                    }, cameraHandler);
        } catch (Exception ignored) {}
    }

    private void toggleTorch() {
        if (!hasFlash || captureSession == null || previewBuilder == null) return;
        torchOn = !torchOn;
        torchButton.setText(torchOn ? L10n.tr("关灯") : L10n.tr("手电筒"));
        try {
            previewBuilder.set(CaptureRequest.FLASH_MODE,
                    torchOn ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            captureSession.setRepeatingRequest(previewBuilder.build(), null, cameraHandler);
        } catch (Exception ignored) {}
    }

    private void onCameraFrame(ImageReader reader) {
        Image image = reader.acquireLatestImage();
        if (image == null) return;
        if (finished.get() || !decoding.compareAndSet(false, true)) {
            image.close();
            return;
        }
        try {
            int w = image.getWidth(), h = image.getHeight();
            Image.Plane yPlane = image.getPlanes()[0];
            ByteBuffer buf = yPlane.getBuffer();
            int rowStride = yPlane.getRowStride();
            int pixelStride = yPlane.getPixelStride();
            // Extract center square ROI on odd frames for speed, full frame on even frames
            boolean centerOnly = ((frameIndex++) & 1) == 0;
            final int cropW, cropH, left, top;
            if (centerOnly) {
                int side = (int) (Math.min(w, h) * 0.78f);
                cropW = side; cropH = side;
                left = (w - side) / 2; top = (h - side) / 2;
            } else {
                cropW = w; cropH = h; left = 0; top = 0;
            }
            byte[] luma = new byte[cropW * cropH];
            if (pixelStride == 1) {
                for (int row = 0; row < cropH; row++) {
                    buf.position((top + row) * rowStride + left);
                    buf.get(luma, row * cropW, cropW);
                }
            } else {
                for (int row = 0; row < cropH; row++) {
                    int base = (top + row) * rowStride + left * pixelStride;
                    int dst = row * cropW;
                    for (int col = 0; col < cropW; col++) {
                        luma[dst + col] = buf.get(base + col * pixelStride);
                    }
                }
            }
            decodeWorker.execute(() -> {
                try {
                    String decoded = QrCodeDecoder.decodeLuminance(luma, cropW, cropH);
                    if (decoded != null && !decoded.trim().isEmpty()) {
                        main.post(() -> deliverResult(decoded.trim()));
                    }
                } catch (Exception ignored) {
                } finally {
                    decoding.set(false);
                }
            });
        } catch (Exception ignored) {
            decoding.set(false);
        } finally {
            image.close();
        }
    }

    private void deliverResult(String text) {
        if (!finished.compareAndSet(false, true)) return;
        overlayView.setScanning(false);
        Intent out = new Intent();
        out.putExtra(EXTRA_RESULT, text);
        setResult(RESULT_OK, out);
        finish();
    }

    private void closeCamera() {
        torchOn = false;
        if (captureSession != null) { try { captureSession.close(); } catch (Exception ignored) {} captureSession = null; }
        if (cameraDevice != null) { try { cameraDevice.close(); } catch (Exception ignored) {} cameraDevice = null; }
        if (imageReader != null) { try { imageReader.close(); } catch (Exception ignored) {} imageReader = null; }
    }

    private int dp(float n) { return (int) (n * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable pillShape(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private Button pillButton(String label, boolean primary) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(14);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextColor(primary ? 0xff101119 : 0xfff6f5fa);
        b.setBackground(pillShape(primary ? 0xfff4f3fa : 0xaa1d1f2b, primary ? 0xfff4f3fa : 0x55b4aeff, 22));
        b.setPadding(dp(16), 0, dp(16), 0);
        return b;
    }

    /** Opal-styled translucent mask, corner brackets, and animated scan line. */
    private static final class ScanOverlayView extends View {
        private final Paint maskPaint = new Paint();
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private boolean scanning;
        private float progress;
        private long lastTick;

        ScanOverlayView(Context c) {
            super(c);
            maskPaint.setColor(0x99090a10);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setColor(0x55b4aeff);
            borderPaint.setStrokeWidth(dp(1.2f));
            cornerPaint.setStyle(Paint.Style.STROKE);
            cornerPaint.setColor(0xffb4aeff);
            cornerPaint.setStrokeWidth(dp(3.5f));
            cornerPaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeWidth(dp(2.2f));
        }

        void setScanning(boolean active) {
            this.scanning = active && animationsEnabled();
            this.lastTick = SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }

        private boolean animationsEnabled() {
            try {
                return Settings.Global.getFloat(getContext().getContentResolver(),
                        Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
            } catch (Exception ignored) {
                return true;
            }
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float size = Math.min(w * 0.70f, h * 0.42f);
            float left = (w - size) / 2f;
            float top = (h - size) * 0.44f;
            box.set(left, top, left + size, top + size);
            float r = dp(18);

            // Dimmed outer mask around viewfinder box
            canvas.drawRect(0, 0, w, box.top, maskPaint);
            canvas.drawRect(0, box.bottom, w, h, maskPaint);
            canvas.drawRect(0, box.top, box.left, box.bottom, maskPaint);
            canvas.drawRect(box.right, box.top, w, box.bottom, maskPaint);

            canvas.drawRoundRect(box, r, r, borderPaint);

            // Corner brackets
            float cl = dp(24);
            float l = box.left, t = box.top, ri = box.right, b = box.bottom;
            canvas.drawLine(l, t + cl, l, t, cornerPaint); canvas.drawLine(l, t, l + cl, t, cornerPaint);
            canvas.drawLine(ri - cl, t, ri, t, cornerPaint); canvas.drawLine(ri, t, ri, t + cl, cornerPaint);
            canvas.drawLine(l, b - cl, l, b, cornerPaint); canvas.drawLine(l, b, l + cl, b, cornerPaint);
            canvas.drawLine(ri - cl, b, ri, b, cornerPaint); canvas.drawLine(ri, b, ri, b - cl, cornerPaint);

            if (scanning) {
                long now = SystemClock.uptimeMillis();
                float dt = Math.min(80, Math.max(0, now - lastTick)) / 1800f;
                lastTick = now;
                progress = (progress + dt) % 1.0f;
                float y = box.top + dp(12) + progress * (box.height() - dp(24));
                linePaint.setShader(new LinearGradient(box.left + dp(16), y, box.right - dp(16), y,
                        new int[]{0x00b4aeff, 0xeeb4aeff, 0x00b4aeff}, null, Shader.TileMode.CLAMP));
                canvas.drawLine(box.left + dp(16), y, box.right - dp(16), y, linePaint);
                postInvalidateOnAnimation();
            }
        }
    }
}
