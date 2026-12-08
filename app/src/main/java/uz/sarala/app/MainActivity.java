package uz.sarala.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int CAMERA = 11;
    private static final int GALLERY = 12;
    private static final int INK = 0xff17342a;
    private static final int FOREST = 0xff173f31;
    private static final int LEAF = 0xffc5f18c;
    private static final int BACKGROUND = 0xfff5f6ef;
    private static final int SURFACE = 0xffffffff;
    private static final int MUTED = 0xff4d6057;
    private static final int BORDER = 0xffdce5d8;
    private static final int TINT = 0xffe6eddc;
    private static final float MIN_SCORE = 0.60f;
    private static final float MIN_MARGIN = 0.15f;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private WasteClassifier classifier;
    private Uri cameraUri;
    private Uri currentUri;
    private boolean currentDemo;
    private int analysisVersion;
    private ImageView preview;
    private View placeholder;
    private TextView cameraButton;
    private TextView galleryButton;
    private TextView demoButton;
    private TextView resultTitle;
    private TextView advice;
    private ProgressBar progress;
    private LinearLayout scores;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            getWindow().setStatusBarContrastEnforced(false);
            getWindow().setNavigationBarContrastEnforced(false);
        }
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(params);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightStatusBars(true);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView())
                .setAppearanceLightNavigationBars(true);
        createScreen();
        if (state != null) {
            cameraUri = restoredUri(state, "camera");
            currentUri = restoredUri(state, "photo");
            currentDemo = state.getBoolean("demo");
            if (currentUri != null || currentDemo) analyze(currentUri, currentDemo);
        }
    }

    private static Uri restoredUri(Bundle state, String name) {
        String value = state.getString(name);
        return value == null ? null : Uri.parse(value);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (cameraUri != null) state.putString("camera", cameraUri.toString());
        if (currentUri != null) state.putString("photo", currentUri.toString());
        state.putBoolean("demo", currentDemo);
    }

    @Override protected void onDestroy() {
        worker.execute(() -> {
            if (classifier != null) classifier.close();
        });
        worker.shutdown();
        super.onDestroy();
    }

    private void createScreen() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setClipToPadding(false);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        setContentView(scroll);
        LinearLayout content = column();
        content.setPadding(dp(20), dp(12), dp(20), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(uz.sarala.app.R.drawable.ic_sarala);
        header.addView(logo, new LinearLayout.LayoutParams(dp(34), dp(34)));
        TextView brand = label("Sarala", 22, INK, true);
        LinearLayout.LayoutParams brandSize = new LinearLayout.LayoutParams(0, -2, 1f);
        brandSize.setMarginStart(dp(9));
        header.addView(brand, brandSize);
        TextView about = action("Model haqida", INK, TINT, () -> new AlertDialog.Builder(this)
                .setTitle("EfficientNet-B0")
                .setMessage("Model bitta buyumning suratini olti toifadan biriga ajratadi. "
                        + "EfficientNet-B0 tasvirdagi xususiyatlarni ajratadi, TrashNet’da "
                        + "o‘qitilgan qatlam esa toifa ballarini hisoblaydi. Surat telefonda tahlil qilinadi. "
                        + "Bir nechta buyum, xira rasm va notanish materiallarda model adashishi mumkin.")
                .setPositiveButton("Yopish", null).show());
        header.addView(about, new LinearLayout.LayoutParams(-2, -2));
        add(content, header, 0);

        TextView headline = label("Chiqindini\nsaralash", 37, INK, true);
        headline.setLetterSpacing(-0.045f);
        headline.setLineSpacing(0, 0.95f);
        add(content, headline, 21);
        TextView hint = label("Bitta buyumni suratga oling yoki galereyadan tanlang.", 15, MUTED, false);
        add(content, hint, 8);

        FrameLayout visual = new FrameLayout(this);
        visual.setBackground(background(FOREST, 24, 0));
        visual.setClipToOutline(true);
        placeholder = new Viewfinder();
        visual.addView(placeholder, new FrameLayout.LayoutParams(-1, -1));
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setContentDescription("Tahlil uchun tanlangan surat");
        preview.setVisibility(View.GONE);
        visual.addView(preview, new FrameLayout.LayoutParams(dp(218), -1, Gravity.CENTER));
        LinearLayout.LayoutParams visualSize = new LinearLayout.LayoutParams(-1, dp(218));
        visualSize.topMargin = dp(16);
        content.addView(visual, visualSize);

        LinearLayout actions = new LinearLayout(this);
        cameraButton = action("Suratga olish", FOREST, LEAF, this::openCamera);
        galleryButton = action("Galereya", INK, TINT, this::openGallery);
        cameraButton.setGravity(Gravity.CENTER);
        galleryButton.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams cameraSize = new LinearLayout.LayoutParams(0, -2, 1.15f);
        cameraSize.setMarginEnd(dp(8));
        actions.addView(cameraButton, cameraSize);
        actions.addView(galleryButton, new LinearLayout.LayoutParams(0, -2, 1f));
        add(content, actions, 11);

        demoButton = action("Namuna bilan sinash", FOREST, BACKGROUND, () -> analyze(null, true));
        demoButton.setGravity(Gravity.CENTER);
        add(content, demoButton, 2);

        LinearLayout results = column();
        results.setPadding(dp(16), dp(14), dp(16), dp(16));
        results.setBackground(background(SURFACE, 21, BORDER));
        resultTitle = label("Tahlil natijasi", 21, INK, true);
        resultTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(results, resultTitle, 0);
        advice = label("Surat tanlang. Material va saralash tavsiyasi shu yerda chiqadi.", 14, MUTED, false);
        add(results, advice, 5);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(FOREST));
        progress.setVisibility(View.GONE);
        add(results, progress, 10);
        scores = column();
        scores.setVisibility(View.GONE);
        add(results, scores, 14);
        add(content, results, 6);

        TextView offline = label("Oflayn ishlaydi · Surat telefonda qoladi", 13, MUTED, false);
        offline.setGravity(Gravity.CENTER);
        add(content, offline, 14);
    }

    private void openCamera() {
        try {
            File directory = new File(getCacheDir(), "camera");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cache unavailable");
            File photo = File.createTempFile("capture-", ".jpg", directory);
            cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".photos", photo);
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            intent.setClipData(ClipData.newRawUri("Sarala", cameraUri));
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, CAMERA);
        } catch (ActivityNotFoundException | IOException | SecurityException error) {
            deleteCapture(cameraUri);
            cameraUri = null;
            showMessage("Kamera ochilmadi. Galereyadan rasm tanlang.");
        }
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            startActivityForResult(intent, GALLERY);
        } catch (ActivityNotFoundException error) {
            showMessage("Rasm tanlash ilovasi topilmadi.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == CAMERA) {
            Uri captured = cameraUri;
            cameraUri = null;
            if (result == RESULT_OK && captured != null) analyze(captured, false);
            else deleteCapture(captured);
        } else if (request == GALLERY && result == RESULT_OK && data != null && data.getData() != null) {
            analyze(data.getData(), false);
        }
    }

    private void deleteCapture(Uri uri) {
        if (uri != null && (getPackageName() + ".photos").equals(uri.getAuthority())) {
            getContentResolver().delete(uri, null, null);
        }
    }

    private void analyze(Uri uri, boolean demo) {
        int version = ++analysisVersion;
        if (currentUri != null && !currentUri.equals(uri)) deleteCapture(currentUri);
        currentUri = uri;
        currentDemo = demo;
        setBusy(true);
        resultTitle.setText("Surat tahlil qilinmoqda");
        advice.setText("EfficientNet-B0 buyum xususiyatlarini tekshiryapti.");
        scores.setVisibility(View.GONE);
        preview.setImageDrawable(null);
        preview.setVisibility(View.GONE);
        placeholder.setVisibility(View.VISIBLE);
        worker.execute(() -> {
            try {
                ImageDecoder.Source source = demo
                        ? ImageDecoder.createSource(getAssets(), "demo.jpg")
                        : ImageDecoder.createSource(getContentResolver(), uri);
                Bitmap photo = ImageDecoder.decodeBitmap(source, (decoder, info, ignored) -> {
                    int w = info.getSize().getWidth();
                    int h = info.getSize().getHeight();
                    float scale = Math.min(1f, 1200f / Math.max(w, h));
                    decoder.setTargetSize(Math.max(1, Math.round(w * scale)),
                            Math.max(1, Math.round(h * scale)));
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    decoder.setTargetColorSpace(android.graphics.ColorSpace.get(
                            android.graphics.ColorSpace.Named.SRGB));
                });
                if (classifier == null) classifier = new WasteClassifier(getAssets());
                List<WasteClassifier.Prediction> predictions = classifier.classify(photo);
                runOnUiThread(() -> {
                    if (isDestroyed() || version != analysisVersion) {
                        photo.recycle();
                        return;
                    }
                    preview.setImageBitmap(photo);
                    preview.setVisibility(View.VISIBLE);
                    placeholder.setVisibility(View.GONE);
                    showResult(predictions);
                });
            } catch (IOException | RuntimeException | LinkageError error) {
                Log.w("Sarala", "Unable to analyze photo", error);
                runOnUiThread(() -> {
                    if (!isDestroyed() && version == analysisVersion) {
                        showMessage("Suratni tahlil qilib bo‘lmadi. Boshqa surat bilan qayta urinib ko‘ring.");
                    }
                });
            }
        });
    }

    private void showResult(List<WasteClassifier.Prediction> predictions) {
        setBusy(false);
        WasteClassifier.Prediction best = predictions.get(0);
        boolean confident = best.score() >= MIN_SCORE
                && best.score() - predictions.get(1).score() >= MIN_MARGIN;
        resultTitle.setText(confident ? best.material().label : "Material noaniq");
        advice.setText(confident ? best.material().advice
                : "Bitta buyumni markazga qo‘yib, yorug‘ joyda yaqinroq suratga oling.");
        scores.removeAllViews();
        add(scores, label("Model ballari", 13, MUTED, true), 0);
        for (WasteClassifier.Prediction prediction : predictions.subList(0, 3)) {
            LinearLayout row = new LinearLayout(this);
            TextView name = label(prediction.material().label, 14, INK, false);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            String percent = String.format(Locale.ROOT, "%.0f%%", prediction.score() * 100);
            row.addView(label(percent, 14, FOREST, true), new LinearLayout.LayoutParams(-2, -2));
            add(scores, row, 7);
        }
        scores.setVisibility(View.VISIBLE);
        if (resultTitle.getBottom() > 0) {
            resultTitle.post(() -> {
                android.graphics.Rect bounds = new android.graphics.Rect(0, 0,
                        resultTitle.getWidth(), resultTitle.getHeight() + dp(124));
                resultTitle.requestRectangleOnScreen(bounds, false);
            });
        }
    }

    private void showMessage(String message) {
        setBusy(false);
        scores.setVisibility(View.GONE);
        resultTitle.setText("Tahlil natijasi");
        advice.setText(message);
    }

    private void setBusy(boolean busy) {
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        for (TextView button : new TextView[]{cameraButton, galleryButton, demoButton}) {
            button.setEnabled(!busy);
            button.setAlpha(busy ? 0.55f : 1f);
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private void add(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.topMargin = dp(margin);
        parent.addView(view, size);
    }

    private TextView label(String text, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(sp);
        view.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private android.widget.Button action(String text, int color, int fill, Runnable click) {
        android.widget.Button view = new android.widget.Button(this);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(14);
        view.setAllCaps(false);
        view.setLetterSpacing(0);
        view.setMinHeight(dp(48));
        view.setMinimumHeight(dp(48));
        view.setMinWidth(0);
        view.setMinimumWidth(0);
        view.setPadding(dp(12), dp(9), dp(12), dp(9));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x23173f31),
                background(fill, 14, 0), background(Color.WHITE, 14, 0)));
        view.setOnClickListener(ignored -> click.run());
        return view;
    }

    private GradientDrawable background(int color, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (stroke != 0) drawable.setStroke(dp(1), stroke);
        return drawable;
    }

    private final class Viewfinder extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Viewfinder() {
            super(MainActivity.this);
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xff365746);
            for (int x = dp(14); x < getWidth(); x += dp(15)) {
                for (int y = dp(13); y < getHeight(); y += dp(15)) {
                    canvas.drawCircle(x, y, dp(1), paint);
                }
            }
            paint.setColor(0xff24513d);
            canvas.drawCircle(cx, cy, dp(52), paint);
            paint.setColor(LEAF);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            float half = dp(66);
            float arm = dp(16);
            for (int i = 0; i < 4; i++) {
                canvas.save();
                canvas.rotate(90f * i, cx, cy);
                canvas.drawLine(cx - half, cy - half, cx - half + arm, cy - half, paint);
                canvas.drawLine(cx - half, cy - half, cx - half, cy - half + arm, paint);
                canvas.restore();
            }
            canvas.drawRoundRect(cx - dp(22), cy - dp(14), cx + dp(22), cy + dp(15),
                    dp(5), dp(5), paint);
            canvas.drawCircle(cx, cy + dp(1), dp(8), paint);
            canvas.drawLine(cx - dp(8), cy - dp(19), cx + dp(8), cy - dp(19), paint);
        }
    }
}
